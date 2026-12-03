package top.goldgom.aibotassist;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class BuildSlicesTest {
    @BeforeAll static void bootstrap(){SharedConstants.tryDetectVersion();Bootstrap.bootStrap();}
    @Test void strictConstructionSeparatesCellsAndKeepsDoorHalvesTogether() {
        var expanded = SpecialPlacement.expand(List.of(new Plan.Placement(0, 0, 0, "minecraft:stone"),
            new Plan.Placement(0, 1, 0, "minecraft:oak_door")));
        var slices = BuildSlices.partition(expanded, 1);
        assertEquals(List.of(1, 2), slices.stream().map(List::size).toList());
        assertTrue(SpecialPlacement.isUpperOrHead(slices.getLast().getLast()));
    }

    @Test void full4096PlanExecutesAsBoundedSlicesWithNoMissingOrDuplicateVoxels() {
        var blocks=new ArrayList<Plan.Placement>();for(int y=15;y>=0;y--)for(int x=0;x<16;x++)for(int z=0;z<16;z++)blocks.add(new Plan.Placement(x,y,z,"minecraft:stone"));
        var batches=BuildSlices.partition(SpecialPlacement.expand(blocks));assertEquals(64,batches.size());
        assertTrue(batches.stream().allMatch(b->b.size()<=64));
        var flattened=batches.stream().flatMap(List::stream).toList();assertEquals(4096,new HashSet<>(flattened).size());
        for(int i=1;i<flattened.size();i++)assertTrue(flattened.get(i-1).y()<=flattened.get(i).y());
    }
    @Test void doorAndBedPairsNeverCrossTickBoundaries() {
        var blocks=new ArrayList<Plan.Placement>();
        for(int i=0;i<63;i++)blocks.add(new Plan.Placement(i%16,0,i/16,"minecraft:stone"));
        blocks.add(new Plan.Placement(-1,0,0,"minecraft:oak_door"));blocks.add(new Plan.Placement(-3,0,0,"minecraft:red_bed"));
        var batches=BuildSlices.partition(SpecialPlacement.expand(blocks));assertEquals(2,batches.size());
        assertEquals(63,batches.getFirst().size());assertEquals(4,batches.get(1).size());
        for(var batch:batches)assertFalse(SpecialPlacement.isUpperOrHead(batch.getFirst()));
        assertEquals(2,SpecialPlacement.costs(batches.get(1)).values().stream().mapToInt(Integer::intValue).sum());
    }
    @Test void structuralSupportsAlwaysPrecedeSameYWallTorchesAndCeilingAttachments() {
        var input = List.of(
            new Plan.Placement(49, 121, -36, "minecraft:redstone_wall_torch", Map.of("facing", "north"), ""),
            new Plan.Placement(50, 124, -36, "minecraft:lever", Map.of("face", "ceiling", "facing", "north"), ""),
            new Plan.Placement(49, 121, -35, "minecraft:light_blue_concrete"),
            new Plan.Placement(50, 125, -36, "minecraft:smooth_stone")
        );
        var flattened = BuildSlices.partition(SpecialPlacement.expand(input)).stream().flatMap(List::stream).toList();
        assertEquals(4, flattened.size());
        // Both structural blocks (light_blue_concrete at y=121 and smooth_stone ceiling at y=125) must come before wall torch & ceiling lever!
        assertEquals("minecraft:light_blue_concrete", flattened.get(0).block());
        assertEquals("minecraft:smooth_stone", flattened.get(1).block());
        assertEquals("minecraft:redstone_wall_torch", flattened.get(2).block());
        assertEquals("minecraft:lever", flattened.get(3).block());
    }
}
