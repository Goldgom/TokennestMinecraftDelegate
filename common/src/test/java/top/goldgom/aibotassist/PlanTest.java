package top.goldgom.aibotassist;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlanTest {
    private String block(String x, String y, String z, String id) {
        return "{\"x\":"+x+",\"y\":"+y+",\"z\":"+z+",\"block\":\""+id+"\"}";
    }
    private String json(String blocks) { return "{\"reply\":\"你好\",\"blocks\":["+blocks+"]}"; }
    @Test void chatHasNoWorldActions() { assertTrue(Plan.parse(json("")).blocks().isEmpty()); }
    @Test void validMaterials() {
        Plan p = Plan.parse(json(block("1","0","3","minecraft:oak_planks")+","+block("2","0","3","minecraft:oak_planks")));
        assertEquals(2, p.materials().get("minecraft:oak_planks"));
    }
    @Test void acceptsRegisteredIdSyntaxWithoutWhitelist() { assertDoesNotThrow(() -> Plan.parse(json(block("1","0","3","minecraft:command_block")))); }
    @Test void acceptsAllWellFormedBlockIds() {
        for (String id : new String[]{"minecraft:air","minecraft:tnt","minecraft:lava","minecraft:chest"})
            assertDoesNotThrow(() -> Plan.parse(json(block("1","0","3",id))));
    }
    @Test void rejectsDuplicatePositions() { String b=block("1","0","3","minecraft:oak_planks"); assertThrows(Exception.class, () -> Plan.parse(json(b+","+b))); }
    @Test void rejectsFractionsAndOverflow() {
        for (String x : new String[]{"0.5","2147483648","-2147483648","129","-129"})
            assertThrows(Exception.class, () -> Plan.parse(json(block(x,"0","3","minecraft:oak_planks"))));
    }
    @Test void acceptsRadiusBoundary() { assertEquals(1, Plan.parse(json(block("16","-16","16","minecraft:glass"))).blocks().size()); }
    private String volume(int edge) {return "{\"reply\":\"\",\"volumes\":[{\"kind\":\"box\",\"from\":{\"x\":0,\"y\":0,\"z\":0},\"to\":{\"x\":"+(edge-1)+",\"y\":"+(edge-1)+",\"z\":"+(edge-1)+"},\"block\":\"minecraft:stone\"}]}";}
    @Test void defaultUnlimitedAndCustomLimitsApplyToExpandedVolumes() {
        assertEquals(4096,Plan.parse(volume(16)).blocks().size());
        assertEquals(4913,Plan.parse(volume(17)).blocks().size());
        assertEquals(4913,Plan.parse(volume(17),0).blocks().size());
        assertEquals(4913,Plan.parse(volume(17),5000).blocks().size());
        assertThrows(IllegalArgumentException.class,()->Plan.parse(volume(16),100));
        assertThrows(IllegalArgumentException.class,()->Plan.parse(volume(16),-1));
    }
    @Test void explicitDetailOverridesVolumeWithoutDuplicateCostAndEllipsoidHasDepth() {
        var p=com.google.gson.JsonParser.parseString(volume(3)).getAsJsonObject();
        p.add("blocks",com.google.gson.JsonParser.parseString("["+block("1","1","1","minecraft:gold_block")+"]"));
        assertEquals(27,Plan.parse(p.toString()).blocks().size());assertEquals(1,Plan.parse(p.toString()).materials().get("minecraft:gold_block"));
        p.remove("blocks");p.getAsJsonArray("volumes").get(0).getAsJsonObject().addProperty("kind","ellipsoid");
        var ellipsoid=Plan.parse(p.toString());assertTrue(ellipsoid.blocks().size()<27);
        assertEquals(3,ellipsoid.blocks().stream().map(Plan.Placement::z).distinct().count());
    }
    @Test void removalsCountTowardTheSelectedLimitAndUnlimitedKeepsCoordinateValidation() {
        var p=com.google.gson.JsonParser.parseString(volume(16)).getAsJsonObject();
        p.add("removals",com.google.gson.JsonParser.parseString("[{\"x\":-1,\"y\":0,\"z\":0}]"));
        assertEquals(1,Plan.parse(p.toString()).removals().size());
        assertEquals(1,Plan.parse(p.toString(),4097).removals().size());
        assertEquals(5832,Plan.parse(volume(18),0).blocks().size());
        assertThrows(IllegalArgumentException.class,()->Plan.parse(json(block("1.5","0","0","minecraft:stone")),0));
    }

    @Test void rejectsInvalidAndOversizedResponses() {
        for (String s : new String[]{"not json","{}","{\"reply\":\"x\"}","x".repeat(100001)}) assertThrows(Exception.class, () -> Plan.parse(s));
    }
    @Test void smallLegacyPlanFitsSingleMinecraftPacket() {
        var blocks = new java.util.ArrayList<Plan.Placement>();
        for (int x=-16;x<0;x++) for (int z=-16;z<0;z++) blocks.add(new Plan.Placement(x,-16,z,"minecraft:polished_andesite"));
        String plan = AIBotAssist.JSON.toJson(new Plan("",blocks));
        com.google.gson.JsonObject packet = new com.google.gson.JsonObject();
        packet.addProperty("action","plan"); packet.addProperty("id",java.util.UUID.randomUUID().toString()); packet.addProperty("plan",plan);
        assertTrue(packet.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32700);
    }
    @Test void volumesSupportBlockStatePropertiesForCompactLinesAndBuses() {
        String raw = "{\"reply\":\"排线\",\"volumes\":[{\"kind\":\"box\",\"from\":{\"x\":0,\"y\":1,\"z\":0},\"to\":{\"x\":7,\"y\":1,\"z\":0},\"block\":\"minecraft:repeater\",\"properties\":{\"facing\":\"west\",\"delay\":\"2\"}}]}";
        Plan parsed = Plan.parse(raw);
        assertEquals(8, parsed.blocks().size());
        for (Plan.Placement b : parsed.blocks()) {
            assertEquals("west", b.properties().get("facing"));
            assertEquals("2", b.properties().get("delay"));
        }
    }
    @Test void parsesInlineBracketBlockStatesAndOptionalReplyForGeminiStrictPlans() {
        String raw = """
            {"volumes":[{"kind":"box","from":{"x":0,"y":0,"z":0},"to":{"x":3,"y":0,"z":0},"block":"repeater[facing=east,delay=3]"}],
             "blocks":[{"x":1,"y":1,"z":0,"block":"minecraft:lever[face=floor,facing=north]"},{"x":2,"y":1,"z":0,"block":"oak_wall_sign","state":"facing=south"}]}
            """;
        Plan parsed = Plan.parse(raw);
        assertEquals(6, parsed.blocks().size());
        var byCoord = new java.util.HashMap<String, Plan.Placement>();
        parsed.blocks().forEach(b -> byCoord.put(b.x() + "," + b.y() + "," + b.z(), b));
        assertEquals("minecraft:repeater", byCoord.get("0,0,0").block());
        assertEquals("east", byCoord.get("0,0,0").properties().get("facing"));
        assertEquals("3", byCoord.get("0,0,0").properties().get("delay"));
        assertEquals("minecraft:lever", byCoord.get("1,1,0").block());
        assertEquals("floor", byCoord.get("1,1,0").properties().get("face"));
        assertEquals("minecraft:oak_wall_sign", byCoord.get("2,1,0").block());
        assertEquals("south", byCoord.get("2,1,0").properties().get("facing"));
    }
    @Test void airInVolumesAndBlocksCarvesVoxelsAndBecomesRemovalsInsteadOfSolidPlacements() {
        String raw = """
            {"volumes":[
               {"kind":"box","from":{"x":0,"y":0,"z":0},"to":{"x":2,"y":2,"z":2},"block":"minecraft:stone"},
               {"kind":"box","from":{"x":1,"y":1,"z":1},"to":{"x":1,"y":1,"z":1},"block":"minecraft:air"}
             ],
             "blocks":[
               {"x":0,"y":0,"z":0,"block":"air"},
               {"x":5,"y":1,"z":-3,"block":"minecraft:cave_air"}
             ],
             "removals":[{"x":5,"y":1,"z":-3}]}
            """;
        Plan parsed = Plan.parse(raw);
        // 27 stone minus center (1,1,1) minus corner (0,0,0) = 25 stone placements
        assertEquals(25, parsed.blocks().size());
        assertFalse(parsed.materials().containsKey("minecraft:air"));
        assertFalse(parsed.materials().containsKey("minecraft:cave_air"));
        // (1,1,1), (0,0,0), and deduplicated (5,1,-3) become removals so existing world blocks there are cleared if non-air
        assertEquals(3, parsed.removals().size());
    }
}
