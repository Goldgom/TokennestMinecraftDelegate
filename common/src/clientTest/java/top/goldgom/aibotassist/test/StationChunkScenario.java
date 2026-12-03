package top.goldgom.aibotassist.test;

import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import top.goldgom.aibotassist.StationEntity;

/** Both witnesses are far outside spawn, the player and the test structure's forced area. */
public final class StationChunkScenario {
    public static void run(GameTestHelper test) {
        var level=test.getLevel();
        var anchor=new ChunkPos(test.absolutePos(BlockPos.ZERO));
        var rackChunk=new ChunkPos(anchor.x+64,anchor.z+64);
        var emptyChunk=new ChunkPos(anchor.x+72,anchor.z+64);
        var rack=new BlockPos(rackChunk.getMinBlockX()+8,100,rackChunk.getMinBlockZ()+8);
        test.assertTrue(level.setChunkForced(rackChunk.x,rackChunk.z,true) && level.setChunkForced(emptyChunk.x,emptyChunk.z,true),
            "Remote fixture chunks already occupied");
        StationEntity.placeStructure(level,rack,Direction.NORTH,true);
        test.runAtTickTime(60,()->{
            level.setChunkForced(rackChunk.x,rackChunk.z,false);
            level.setChunkForced(emptyChunk.x,emptyChunk.z,false);
        });
        test.runAtTickTime(240,()->{
            test.assertTrue(level.getChunkSource().getChunkNow(emptyChunk.x,emptyChunk.z)==null,"Control chunk did not unload");
            test.assertTrue(level.getChunkSource().getChunkNow(rackChunk.x,rackChunk.z)!=null,"Remote workstation unloaded");
            for(int z=0;z<=3;z++)for(int x=-2;x<=2;x++)for(int y=0;y<=4;y++)
                level.removeBlock(StationEntity.offset(rack,Direction.NORTH,x,y,z),false);
        });
        test.runAtTickTime(480,()->{
            test.assertTrue(level.getChunkSource().getChunkNow(rackChunk.x,rackChunk.z)==null,"Workstation ticket leaked after removal");
            test.succeed();
        });
    }
}
