package top.goldgom.aibotassist;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CandleBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HotWaterCoolingTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        return Files.isDirectory(cwd.resolve("common")) ? cwd : cwd.getParent();
    }

    @Test
    void coolingAgeAndProgressMappingStayBounded() {
        assertEquals(0, HotWaterCooling.ageForProgress(0));
        assertEquals(0, HotWaterCooling.ageForProgress(1199));
        assertEquals(1, HotWaterCooling.ageForProgress(1200));
        assertEquals(2, HotWaterCooling.ageForProgress(2400));
        assertEquals(3, HotWaterCooling.ageForProgress(3600));
        assertEquals(3, HotWaterCooling.ageForProgress(HotWaterCooling.MAX_PROGRESS));
        assertEquals(1200, HotWaterCooling.progressForAge(1));
        assertEquals(3600, HotWaterCooling.progressForAge(5));
    }

    @Test
    void heatSourcesSlowOrPauseCoolingWhileHeatSinksAccelerate() {
        // Normal cooling: 12/tick -> 400 ticks (20s)
        assertEquals(12, HotWaterCooling.netCoolingRate(false, 0));
        // Heat sink: 48/tick -> 100 ticks (5s)
        assertEquals(48, HotWaterCooling.netCoolingRate(true, 0));
        // Adjacent strong heat source pauses cooling (0/tick)
        assertEquals(0, HotWaterCooling.netCoolingRate(false, 12));
        // Distant strong heat source or weak heat source slows cooling
        assertEquals(6, HotWaterCooling.netCoolingRate(false, 6));
        assertEquals(8, HotWaterCooling.netCoolingRate(false, 4));
        // Strong heat slows down heat-sink cooling without dipping below zero
        assertEquals(36, HotWaterCooling.netCoolingRate(true, 12));
        assertEquals(0, HotWaterCooling.netCoolingRate(true, 60));
    }

    @Test
    void connectedPoolSizeAndHeatReduceCoolingRate() {
        assertEquals(12, HotWaterCooling.componentCoolingRate(12, 1, 1));
        assertEquals(6, HotWaterCooling.componentCoolingRate(48, 4, 4));
        assertEquals(0, HotWaterCooling.componentCoolingRate(0, 2, 2));
        assertEquals(2, HotWaterCooling.componentCoolingRate(6, 2, 2));
        assertEquals(30, HotWaterCooling.componentCoolingRate(60, 2, 1));
        // Non-zero slow component never rounds down to 0 (never falsely pauses)
        assertEquals(1, HotWaterCooling.componentCoolingRate(1, 4, 4));
    }

    @Test
    void heatContributionRespectsLitStateAndDistance() {
        assertEquals(12, HotWaterCooling.heatContribution(Blocks.MAGMA_BLOCK.defaultBlockState(), false, 1));
        assertEquals(6, HotWaterCooling.heatContribution(Blocks.LAVA.defaultBlockState(), false, 2));
        assertEquals(3, HotWaterCooling.heatContribution(Blocks.FIRE.defaultBlockState(), false, 3));
        assertEquals(0, HotWaterCooling.heatContribution(Blocks.LAVA.defaultBlockState(), false, 4));

        var litCampfire = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, true);
        var unlitCampfire = Blocks.CAMPFIRE.defaultBlockState().setValue(CampfireBlock.LIT, false);
        assertEquals(12, HotWaterCooling.heatContribution(litCampfire, false, 1));
        assertEquals(0, HotWaterCooling.heatContribution(unlitCampfire, false, 1));

        var litFurnace = Blocks.FURNACE.defaultBlockState().setValue(AbstractFurnaceBlock.LIT, true);
        var unlitFurnace = Blocks.FURNACE.defaultBlockState().setValue(AbstractFurnaceBlock.LIT, false);
        assertEquals(12, HotWaterCooling.heatContribution(litFurnace, false, 1));
        assertEquals(0, HotWaterCooling.heatContribution(unlitFurnace, false, 1));

        assertEquals(4, HotWaterCooling.heatContribution(Blocks.TORCH.defaultBlockState(), false, 1));
        assertEquals(2, HotWaterCooling.heatContribution(Blocks.LANTERN.defaultBlockState(), false, 2));

        var litCandle = Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, true);
        var unlitCandle = Blocks.CANDLE.defaultBlockState().setValue(CandleBlock.LIT, false);
        assertEquals(4, HotWaterCooling.heatContribution(litCandle, false, 1));
        assertEquals(0, HotWaterCooling.heatContribution(unlitCandle, false, 1));

        // Active thermal generator vs idle
        assertEquals(12, HotWaterCooling.heatContribution(Blocks.STONE.defaultBlockState(), true, 1));
        assertEquals(0, HotWaterCooling.heatContribution(Blocks.STONE.defaultBlockState(), false, 1));
    }

    @Test
    void hotWaterAdvancementTagsAndAssetsAreValid() throws Exception {
        Path res = repoRoot().resolve("common/src/main/resources");

        var adv = JsonParser.parseString(Files.readString(
            res.resolve("data/aibotassist/advancement/drink_hot_water.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        var display = adv.getAsJsonObject("display");
        assertTrue(display.get("hidden").getAsBoolean());
        assertEquals("challenge", display.get("frame").getAsString());
        assertEquals("aibotassist:hot_water_bottle", display.getAsJsonObject("icon").get("id").getAsString());
        assertEquals("minecraft:consume_item",
            adv.getAsJsonObject("criteria").getAsJsonObject("drink_hot_water").get("trigger").getAsString());

        var zh = JsonParser.parseString(Files.readString(
            res.resolve("assets/aibotassist/lang/zh_cn.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("烫烫烫烫烫", zh.get("advancements.aibotassist.drink_hot_water.title").getAsString());

        assertTrue(Files.isRegularFile(res.resolve("data/minecraft/tags/fluid/water.json")));
        assertTrue(Files.isRegularFile(res.resolve("data/minecraft/tags/block/cauldrons.json")));
        assertTrue(Files.isRegularFile(res.resolve("data/aibotassist/tags/block/heat_sources.json")));
        assertTrue(Files.isRegularFile(res.resolve("data/aibotassist/tags/block/weak_heat_sources.json")));
        assertTrue(Files.isRegularFile(res.resolve("data/aibotassist/loot_table/blocks/hot_water_cauldron.json")));
        assertTrue(Files.isRegularFile(res.resolve("assets/aibotassist/blockstates/hot_water_cauldron.json")));
        assertTrue(Files.isRegularFile(res.resolve("assets/aibotassist/models/item/hot_water_bottle.json")));
    }
}
