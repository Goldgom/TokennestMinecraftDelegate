package top.goldgom.aibotassist;

import com.google.gson.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import top.goldgom.aibotassist.api.AgentCapability;
import top.goldgom.aibotassist.api.AgentServerExtensions;
import top.goldgom.aibotassist.api.client.AgentClientExtensions;
import top.goldgom.aibotassist.client.CapabilityExtensions;
import top.goldgom.aibotassist.client.ClientIntegrations;
import top.goldgom.aibotassist.client.ClientVision;

import static org.junit.jupiter.api.Assertions.*;

class CapabilityAuthorizationTest {
    @Test
    void dronePacketKeepsEveryWorksiteAndOnlyBeamsDuringItsVisit() {
        var home = new net.minecraft.world.phys.Vec3(0.25, 80.75, -2.5);
        var stops = new ArrayList<List<net.minecraft.core.BlockPos>>();
        var work = new ArrayList<Integer>();
        for (int i = 0; i < 20; i++) {
            stops.add(List.of(new net.minecraft.core.BlockPos(i*3,80,5), new net.minecraft.core.BlockPos(-i*3,80,15)));
            work.add(6);
        }
        var route = DroneFlight.plan(home, 1234, stops, work, false);
        var client = DroneFlight.read(route.packet("minecraft:overworld"));
        assertEquals(route,client);
        for (int lane = 0; lane < 2; lane++) {
            assertEquals(home,client.pose(lane,0).position());
            for (int w = 0; w < stops.size(); w++) {
                assertNull(client.pose(lane,client.waves().get(w).arrival()-1).beam());
                var atPlacement = client.pose(lane,route.placementTick(w)-route.start());
                assertEquals(stops.get(w).get(lane).getCenter(),atPlacement.beam());
                assertTrue(atPlacement.position().distanceTo(atPlacement.beam()) < 1);
            }
            assertTrue(client.pose(lane,client.end()-client.start()).position().distanceTo(home)<1e-8);
        }
    }

    @Test
    void onlySubagentsRequireHardwareAndRetainTheirSavedItemAndProtocolBit() {
        for (var capability : AgentCapability.values()) {
            boolean delegation = capability == AgentCapability.ORCHESTRATION;
            assertEquals(delegation, StationChip.of(capability) != null);
            assertEquals(!delegation, StationChip.isUnlocked(0, capability));
            assertTrue(StationChip.isUnlocked(1 << capability.ordinal(), capability));
        }
        assertFalse(StationChip.available(0, "delegate_planning"));
        assertTrue(StationChip.available(StationChip.DELEGATION_BIT, "delegate_planning"));
        assertEquals("aibotassist:orchestration_chip", StationChip.savedItemId("aibotassist:delegation_chip"));
    }

    @Test
    void everyBuiltinServerAndClientToolHasExplicitCapabilityOrDynamicDispatcher() {
        AgentToolCatalog.ensureRegistered();
        ClientIntegrations.append(new JsonArray(), true);

        Set<String> dynamicDispatchers = Set.of("run_extension", "run_server_extension", "read_skill");
        for (String serverTool : AgentToolCatalog.NAMES) {
            if (dynamicDispatchers.contains(serverTool)) {
                assertThrows(IllegalArgumentException.class, () -> StationChip.forTool(serverTool));
            } else {
                // Must not throw: returns null only for REASONING base tools, or exact StationChip otherwise
                StationChip chip = StationChip.forTool(serverTool);
                if (chip != null) assertNotEquals(AgentCapability.REASONING, chip.capability);
            }
        }
        for (String clientTool : ClientIntegrations.NAMES) {
            if (dynamicDispatchers.contains(clientTool)) {
                assertThrows(IllegalArgumentException.class, () -> StationChip.forTool(clientTool));
            } else {
                StationChip chip = StationChip.forTool(clientTool);
                if (chip != null) assertNotEquals(AgentCapability.REASONING, chip.capability);
            }
        }
        for (var tool : List.of(ClientVision.TOOL, ClientVision.MAP_TOOL, "observe_world", "craft_items", "plan_resources", "archive_memory")) {
            assertNull(StationChip.forTool(tool));
            assertTrue(StationChip.available(0, tool));
        }

        // Verify distance-proportional drone flight duration (farther targets take noticeably longer)
        int nearStrict = DroneEffects.flightTicks(4.0, true, 4);
        int midStrict  = DroneEffects.flightTicks(24.0, true, 4);
        int farStrict  = DroneEffects.flightTicks(64.0, true, 4);
        assertTrue(nearStrict < midStrict && midStrict < farStrict,
            "Drone flight ticks must increase with distance: " + nearStrict + " < " + midStrict + " < " + farStrict);
        assertTrue(DroneEffects.flightTicks(48.0, false, 64) > DroneEffects.flightTicks(4.0, false, 64));

        // Verify cybernetic robot fakeplayer profile detection & 64x64 skin texture
        var robotProfile = new com.mojang.authlib.GameProfile(UUID.randomUUID(), "AI_12345678");
        robotProfile.getProperties().put(FakePlayerService.ROBOT_PROPERTY,
            new com.mojang.authlib.properties.Property(FakePlayerService.ROBOT_PROPERTY, "1"));
        assertTrue(FakePlayerService.isRobotProfile(robotProfile));
        var normalProfile = new com.mojang.authlib.GameProfile(UUID.randomUUID(), "Steve");
        assertFalse(FakePlayerService.isRobotProfile(normalProfile));

        // Drone batch concurrency & effective rate scale monotonically with installed drone count
        assertEquals(1, SurvivalAccess.droneBatchSize(1));
        assertEquals(3, SurvivalAccess.droneBatchSize(8));
        assertEquals(32, SurvivalAccess.droneBatchSize(128));
        assertTrue(SurvivalAccess.effectiveRate(8, 16) > SurvivalAccess.effectiveRate(8, 1));

        // Grade 1 / 2 / 3 port quota rules and single-port throughput limits
        assertEquals(new WorkstationRules.PortRule(1, 1, 1, 8), WorkstationRules.portRule(1));
        assertEquals(new WorkstationRules.PortRule(2, 2, 2, 14), WorkstationRules.portRule(2));
        assertEquals(new WorkstationRules.PortRule(4, 4, 3, 22), WorkstationRules.portRule(3));
        assertTrue(new StationEntity.PortCounts(1, 1, 1, 0).meets(WorkstationRules.portRule(1)));
        assertFalse(new StationEntity.PortCounts(0, 1, 1, 0).meets(WorkstationRules.portRule(1)));
        assertFalse(new StationEntity.PortCounts(1, 2, 2, 0).meets(WorkstationRules.portRule(2)));
        assertTrue(new StationEntity.PortCounts(2, 2, 2, 1).meets(WorkstationRules.portRule(2)));
        assertFalse(new StationEntity.PortCounts(3, 4, 3, 0).meets(WorkstationRules.portRule(3)));
        assertTrue(new StationEntity.PortCounts(4, 4, 3, 2).meets(WorkstationRules.portRule(3)));
        assertFalse(new StationEntity.PortCounts(8, 8, 5, 4).meets(WorkstationRules.portRule(3)));
        assertTrue(new StationEntity.PortCounts(1, 0, 1, 1).meets(WorkstationRules.EXEC_PORT_RULE));
        assertFalse(new StationEntity.PortCounts(0, 0, 1, 1).meets(WorkstationRules.EXEC_PORT_RULE));
    }

    @Test
    void clientAndServerExtensionApisEnforceExplicitCapabilityAndPerOperationFiltering() throws Exception {
        assertEquals(2, AgentClientExtensions.API_VERSION);

        assertThrows(NullPointerException.class, () ->
            AgentClientExtensions.register("nullcap_mod", "Null Cap", b ->
                b.operation("bad", null, "desc", "{}", a -> new JsonObject())));
        assertThrows(NullPointerException.class, () ->
            AgentServerExtensions.register("nullsrv_mod", "bad", null, "desc", "{}",
                AgentServerExtensions.Access.PLAYER, p -> true, (p, a) -> new JsonObject()));

        String modId = "cap_auth_ext";
        try {
            AgentClientExtensions.register(modId, "Cap Auth Test", b -> {
                b.skill("redstone_guide", AgentCapability.CONSTRUCTION, "Redstone Guide", "Build logic", List.of("gate"), "Use repeater.");
                b.operation("toggle_gate", AgentCapability.ACTUATION, "Flip gate", "{x,y,z}", a -> {
                    var ok = new JsonObject();
                    ok.addProperty("status", "completed");
                    return ok;
                });
            });
            AgentServerExtensions.register(modId, "pulse", AgentCapability.ACTUATION, "Pulse block", "{}",
                AgentServerExtensions.Access.PLAYER, p -> true, (p, a) -> new JsonObject());

            JsonObject extArgs = new JsonObject();
            extArgs.addProperty("id", modId + ":toggle_gate");
            assertEquals(AgentCapability.ACTUATION, CapabilityExtensions.capabilityOf(extArgs));
            assertEquals(AgentCapability.ACTUATION, AgentServerExtensions.capabilityOf(modId + ":pulse"));
            assertNull(AgentServerExtensions.capabilityOf(modId + ":nonexistent"));

            JsonObject skillArgs = new JsonObject();
            skillArgs.addProperty("name", modId + ":redstone_guide");
            assertEquals(AgentCapability.CONSTRUCTION, AgentSkills.capabilityOf(skillArgs, null));
            assertEquals(AgentCapability.REASONING, AgentSkills.capabilityOf(new JsonObject(), null));

            assertTrue(CapabilityExtensions.hasAnyUnlockedClientOperation(0));
            JsonObject allowedSkill = AgentSkills.read(skillArgs, null, true, Set.of(), 0);
            assertEquals("completed", allowedSkill.get("status").getAsString());
            assertEquals("Use repeater.", allowedSkill.get("content").getAsString());
        } finally {
            AgentClientExtensions.setDisabled(Set.of(modId));
        }
    }
}
