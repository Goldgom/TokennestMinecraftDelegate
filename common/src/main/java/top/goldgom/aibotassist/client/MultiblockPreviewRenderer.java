package top.goldgom.aibotassist.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.StationEntity;

/** Renders a true seamless 3D BlockState scene directly into GUI space with neighbor face culling and translucency. */
public final class MultiblockPreviewRenderer {
    private MultiblockPreviewRenderer() {}

    public static Map<BlockPos, BlockState> buildStationScene(int grade, boolean includeWireless, boolean includeBusSample) {
        int clampedGrade = Math.clamp(grade, 1, 3);
        Direction front = Direction.NORTH;
        BlockPos termOrigin = new BlockPos(3, 0, 0);
        Map<BlockPos, BlockState> map = new LinkedHashMap<>();
        for (var spec : StationEntity.blueprintForGrade(front, clampedGrade)) {
            BlockPos pos = StationEntity.offset(termOrigin, front, spec.side(), spec.up(), spec.depth());
            BlockState state = spec.block().defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, spec.outward());
            }
            map.put(pos, state);
        }
        if (includeWireless) {
            map.put(StationEntity.wirelessPos(termOrigin, front), StationBlocks.WIRELESS.get().defaultBlockState());
        }
        if (includeBusSample && clampedGrade >= 2) {
            // Show data_interface + connected data_link stub on rear wing corner
            BlockPos ifacePos = StationEntity.offset(termOrigin, front, 3, 0, 3);
            map.put(ifacePos, StationBlocks.INTERFACE.get().defaultBlockState());
            BlockPos cablePos = ifacePos.west();
            BlockState cable = StationBlocks.DATA_PIPE.get().defaultBlockState();
            if (cable.hasProperty(BlockStateProperties.EAST)) {
                cable = cable.setValue(BlockStateProperties.EAST, true).setValue(BlockStateProperties.WEST, true);
            }
            map.put(cablePos, cable);
        }
        return map;
    }

    public static Map<BlockPos, BlockState> buildExecutorScene(boolean includeWireless, boolean includeBusSample) {
        Direction front = Direction.NORTH;
        BlockPos execOrigin = new BlockPos(2, 0, 0);
        Map<BlockPos, BlockState> map = new LinkedHashMap<>();
        for (var spec : StationEntity.executorBlueprint(front)) {
            BlockPos pos = StationEntity.offset(execOrigin, front, spec.side(), spec.up(), spec.depth());
            BlockState state = spec.block().defaultBlockState();
            if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
                state = state.setValue(BlockStateProperties.HORIZONTAL_FACING, spec.outward());
            }
            map.put(pos, state);
        }
        if (includeWireless) {
            map.put(StationEntity.executorWirelessPos(execOrigin, front), StationBlocks.WIRELESS.get().defaultBlockState());
        }
        if (includeBusSample) {
            BlockPos ifacePos = StationEntity.offset(execOrigin, front, 0, 0, 3);
            map.put(ifacePos, StationBlocks.INTERFACE.get().defaultBlockState());
            BlockPos cablePos = ifacePos.south();
            BlockState cable = StationBlocks.DATA_PIPE.get().defaultBlockState();
            if (cable.hasProperty(BlockStateProperties.NORTH)) {
                cable = cable.setValue(BlockStateProperties.NORTH, true).setValue(BlockStateProperties.SOUTH, true);
            }
            map.put(cablePos, cable);
        }
        return map;
    }

    public static void renderFormedPreview(GuiGraphics g, boolean executor, int grade, float screenX, float screenY, float scale, float yawDeg) {
        var mc = Minecraft.getInstance();
        var buffers = g.bufferSource();
        float animTicks = (System.currentTimeMillis() % 100000L) * 0.03f;
        float centerY = executor ? 2.0f : (grade >= 3 ? 3.0f : (grade == 2 ? 2.4f : 2.0f));
        float centerZ = executor ? 1.5f : (grade >= 3 ? 2.4f : (grade == 2 ? 2.0f : 1.5f));

        g.flush();
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        mc.gameRenderer.lightTexture().turnOnLightLayer();

        PoseStack pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(screenX, screenY, 180f);
            pose.scale(scale, -scale, scale);
            pose.mulPose(Axis.XP.rotationDegrees(24f));
            pose.mulPose(Axis.YP.rotationDegrees(yawDeg));
            pose.translate(0f, -centerY, -centerZ);
            StationMultiblockRenderer.renderGuiPreview(pose, buffers, executor, grade, animTicks);
            buffers.endBatch();
        } finally {
            pose.popPose();
            RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableCull();
            RenderSystem.disableDepthTest();
        }
    }

    public static void renderExecutor(GuiGraphics g, int maxLayer, float screenX, float screenY, float scale, float yawDeg) {
        Map<BlockPos, BlockState> full = buildExecutorScene(true, true);
        renderSliced(g, full, maxLayer, screenX, screenY, scale, yawDeg);
    }

    public static void renderStation(GuiGraphics g, int grade, int maxLayer, float screenX, float screenY, float scale, float yawDeg) {
        Map<BlockPos, BlockState> full = buildStationScene(Math.clamp(grade, 1, 3), true, grade >= 2);
        renderSliced(g, full, maxLayer, screenX, screenY, scale, yawDeg);
    }

    private static void renderSliced(GuiGraphics g, Map<BlockPos, BlockState> full, int maxLayer,
                                     float screenX, float screenY, float scale, float yawDeg) {
        Map<BlockPos, BlockState> visible = new LinkedHashMap<>();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (var e : full.entrySet()) {
            BlockPos p = e.getKey();
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
            if (p.getY() <= maxLayer) visible.put(p, e.getValue());
        }
        if (visible.isEmpty()) return;
        float cx = (minX + maxX + 1) * 0.5f;
        float cy = (minY + maxY + 1) * 0.5f;
        float cz = (minZ + maxZ + 1) * 0.5f;
        renderBlocks(g, visible, screenX, screenY, scale, 26f, yawDeg, cx, cy, cz);
    }

    public static void renderBlocks(GuiGraphics g, Map<BlockPos, BlockState> blocks,
                                    float screenX, float screenY, float scale,
                                    float pitchDeg, float yawDeg, float centerX, float centerY, float centerZ) {
        var mc = Minecraft.getInstance();
        var dispatcher = mc.getBlockRenderer();
        var view = new VirtualView(blocks);
        var buffers = g.bufferSource();
        var random = RandomSource.create(42L);

        g.flush();
        RenderSystem.enableDepthTest();
        RenderSystem.disableCull();
        mc.gameRenderer.lightTexture().turnOnLightLayer();

        PoseStack pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(screenX, screenY, 180f);
            pose.scale(scale, -scale, scale);
            pose.mulPose(Axis.XP.rotationDegrees(pitchDeg));
            pose.mulPose(Axis.YP.rotationDegrees(yawDeg));
            pose.translate(-centerX, -centerY, -centerZ);

            List<Map.Entry<BlockPos, BlockState>> translucent = new ArrayList<>();
            for (var entry : blocks.entrySet()) {
                BlockState state = entry.getValue();
                if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) continue;
                RenderType chunkLayer = ItemBlockRenderTypes.getChunkRenderType(state);
                if (chunkLayer == RenderType.translucent()) {
                    translucent.add(entry);
                    continue;
                }
                BlockPos pos = entry.getKey();
                pose.pushPose();
                pose.translate(pos.getX(), pos.getY(), pos.getZ());
                RenderType guiLayer = chunkLayer == RenderType.solid() ? RenderType.solid() : RenderType.cutout();
                dispatcher.renderBatched(state, pos, view, pose, buffers.getBuffer(guiLayer), true, random);
                pose.popPose();
            }
            buffers.endBatch();

            for (var entry : translucent) {
                BlockPos pos = entry.getKey();
                BlockState state = entry.getValue();
                pose.pushPose();
                pose.translate(pos.getX(), pos.getY(), pos.getZ());
                dispatcher.renderBatched(state, pos, view, pose, buffers.getBuffer(RenderType.translucent()), true, random);
                pose.popPose();
            }
            buffers.endBatch();
        } finally {
            pose.popPose();
            RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            RenderSystem.enableCull();
            RenderSystem.disableDepthTest();
        }
    }

    private static final class VirtualView implements BlockAndTintGetter {
        private final Map<BlockPos, BlockState> blocks;
        VirtualView(Map<BlockPos, BlockState> blocks) { this.blocks = blocks; }
        @Override public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }
        @Override public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public int getHeight() { return 16; }
        @Override public int getMinBuildHeight() { return -4; }
        @Override public float getShade(Direction face, boolean shade) {
            if (!shade) return 1.0f;
            return switch (face) {
                case UP -> 1.0f;
                case NORTH, SOUTH -> 0.86f;
                case EAST, WEST -> 0.72f;
                case DOWN -> 0.55f;
            };
        }
        @Override public int getBrightness(LightLayer layer, BlockPos pos) {
            return layer == LightLayer.SKY ? 15 : 14;
        }
        @Override public int getRawBrightness(BlockPos pos, int skyDarken) { return 15; }
        @Override public LevelLightEngine getLightEngine() {
            throw new UnsupportedOperationException();
        }
        @Override public int getBlockTint(BlockPos pos, ColorResolver resolver) { return -1; }
    }
}
