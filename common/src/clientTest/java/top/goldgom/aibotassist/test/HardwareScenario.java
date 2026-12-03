package top.goldgom.aibotassist.test;

import top.goldgom.aibotassist.*;

import java.util.List;
import java.util.UUID;
import com.google.gson.JsonObject;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class HardwareScenario {
    public static void run(GameTestHelper t) {
        var level=t.getLevel();
        var front=Direction.NORTH;
        var pos=t.absolutePos(new BlockPos(4,12,4));
        StationEntity.placeStructure(level,pos,front,false);
        var rack=(StationEntity)level.getBlockEntity(pos);
        var power=StationEntity.powerPos(pos,front);
        var cooling=StationEntity.coolantPos(pos,front);
        var data=(StationEntity)level.getBlockEntity(StationEntity.offset(pos,front,-1,2,1));
        UUID id=data.dataId();
        var dataPos=data.getBlockPos();
        var loose=Block.getDrops(data.getBlockState(),level,dataPos,data).getFirst();
        t.assertTrue(loose.getMaxStackSize()==1 && id.equals(loose.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA).copyTag().getUUID("AIBotDataId")),"Data module lost its identity in loot");
        level.removeBlock(dataPos,false);
        t.assertTrue(rack.grade()==0,"Missing data module did not invalidate rack");
        var module=StationBlocks.DATA_MODULE.get();
        level.setBlockAndUpdate(dataPos,module.defaultBlockState());
        module.setPlacedBy(level,dataPos,module.defaultBlockState(),null,loose);
        t.assertTrue(((StationEntity)level.getBlockEntity(dataPos)).dataId().equals(id),"Reinstalled module did not restore its UUID");
        var duplicate=dataPos.above(3);
        level.setBlockAndUpdate(duplicate,module.defaultBlockState());
        module.setPlacedBy(level,duplicate,module.defaultBlockState(),null,loose.copy());
        t.assertTrue(!((StationEntity)level.getBlockEntity(duplicate)).dataId().equals(id),"Two installed modules share an identity");
        var facing=BlockStateProperties.FACING;
        level.setBlockAndUpdate(power.west(),StationBlocks.ENERGY_PIPE.get().defaultBlockState());
        level.setBlockAndUpdate(power.west(2),StationBlocks.GENERATOR.get().defaultBlockState());
        var generator=(StationEntity)level.getBlockEntity(power.west(2));
        generator.setItem(0,new ItemStack(Items.COAL));
        level.setBlockAndUpdate(cooling.west().below(),Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(cooling.west(),StationBlocks.EXTRACTOR.get().defaultBlockState().setValue(facing,Direction.EAST));
        var port=rack.portsOfType(1, StationBlocks.EXCHANGE.get()).getFirst();
        var intake=port.getBlockPos().east();
        level.setBlockAndUpdate(intake,StationBlocks.ITEM_PIPE.get().defaultBlockState());
        level.setBlockAndUpdate(intake.east(),Blocks.CHEST.defaultBlockState());
        var chest=(ChestBlockEntity)level.getBlockEntity(intake.east());
        chest.setItem(0,new ItemStack(Items.COBBLESTONE,21));
        t.runAtTickTime(42,()->{
            var pe=(StationEntity)level.getBlockEntity(power);
            var ce=(StationEntity)level.getBlockEntity(cooling);
            int initial=pe.stored();
            t.assertTrue(initial>=80 && ce.fluid(false)==StationEntity.BUCKET,
                "Standalone power and water did not reach the rack: fe="+initial+", water="+ce.fluid(false)
                    +", energyPipe="+level.getBlockState(power.west())+", generator="+level.getBlockState(power.west(2)));
            int small=WorkstationRules.modelLoad("Qwen3-30B-A3B");
            t.assertTrue(rack.consumeLoad(small).isEmpty(),"Small inference could not run");
            t.assertTrue(initial-pe.stored()==20,"Small MoE energy should follow its active parameter count");
            int lite=WorkstationRules.modelLoad("models/gemini-2.5-flash-lite");
            t.assertTrue(rack.consumeLoad(lite).isEmpty() && initial-pe.stored()==48 && ce.fluid(true)==486,
                "Flash-Lite must reserve 60 units and use 48 FE and 6 mB at the base rack");
            t.assertTrue(rack.consumeLoad(WorkstationRules.modelLoad("deepseek-v4-flash")).isEmpty(),"Flash could not run");
            t.assertTrue(initial-pe.stored()==80 && ce.fluid(true)==810,"Flash should fill one rack without charging twice");
            t.assertTrue(port.countItem(Items.COBBLESTONE)==21 && chest.isEmpty(),"Logistics lost or duplicated cargo");
            t.succeed();
        });
    }
    private HardwareScenario(){}
}
