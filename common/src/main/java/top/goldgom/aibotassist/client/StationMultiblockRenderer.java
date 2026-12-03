package top.goldgom.aibotassist.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import top.goldgom.aibotassist.StationBlocks;
import top.goldgom.aibotassist.StationEntity;

/** Formed station cabinets share the same textured geometry in the world and in the guide. */
public final class StationMultiblockRenderer implements BlockEntityRenderer<StationEntity> {
    public static final ResourceLocation TEX_SERVER_G1 =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/server_megastructure_g1.png");
    public static final ResourceLocation TEX_SERVER_G2 =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/server_megastructure_g2.png");
    public static final ResourceLocation TEX_SERVER_G3 =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/server_megastructure_g3.png");
    public static final ResourceLocation TEX_SERVER_EMISSIVE =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/server_megastructure_emissive.png");
    public static final ResourceLocation TEX_EXECUTOR =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/executor_megastructure.png");
    public static final ResourceLocation TEX_EXECUTOR_EMISSIVE =
        ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/executor_megastructure_emissive.png");

    private record UvRect(float u0, float v0, float u1, float v1) {
        static UvRect px(int x0, int y0, int x1, int y1) {
            return new UvRect(x0 / 256f, y0 / 256f, x1 / 256f, y1 / 256f);
        }
    }

    // 8 Non-repeating architectural UV zones on the 256x256 complete structure texture sheets
    private static final UvRect UV_HULL          = UvRect.px(0, 0, 128, 96);
    private static final UvRect UV_GLASS         = UvRect.px(128, 0, 256, 96);
    private static final UvRect UV_CONSOLE       = UvRect.px(0, 96, 96, 176);
    private static final UvRect UV_RADIATOR      = UvRect.px(96, 96, 176, 176);
    private static final UvRect UV_WING          = UvRect.px(176, 96, 256, 176);
    private static final UvRect UV_DECK          = UvRect.px(0, 176, 128, 256);
    private static final UvRect UV_CORE          = UvRect.px(128, 176, 192, 256);
    private static final UvRect UV_PORT_POWER    = UvRect.px(192, 176, 224, 216);
    private static final UvRect UV_PORT_COOLANT  = UvRect.px(224, 176, 256, 216);
    private static final UvRect UV_PORT_EXCHANGE = UvRect.px(192, 216, 224, 256);
    private static final UvRect UV_PORT_DATA     = UvRect.px(224, 216, 256, 256);

    private static final ResourceLocation SCREEN = ResourceLocation.fromNamespaceAndPath("aibotassist", "textures/entity/rack_screen.png");
    private static float boxInflate = 0.0f;

    public StationMultiblockRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public boolean shouldRenderOffScreen(StationEntity blockEntity) {
        // Always register controllers in globalBlockEntities from initial chunk compile,
        // even before VisualGrade sync arrives or across 16x16x16 subchunk boundaries!
        return blockEntity.isMultiblockController();
    }

    @Override
    public int getViewDistance() {
        return 160;
    }

    @Override
    public boolean shouldRender(StationEntity blockEntity, Vec3 cameraPos) {
        return Vec3.atCenterOf(blockEntity.getBlockPos()).closerThan(cameraPos, 160.0);
    }

    /**
     * MUST take erased BlockEntity so the bytecode descriptor matches NeoForge's
     * IBlockEntityRendererExtension.getRenderBoundingBox(Lnet/minecraft/world/level/block/entity/BlockEntity;)Lnet/minecraft/world/phys/AABB;
     * without needing a javac generic bridge method in :common!
     */
    public AABB getRenderBoundingBox(net.minecraft.world.level.block.entity.BlockEntity blockEntity) {
        BlockPos p = blockEntity.getBlockPos();
        if (blockEntity instanceof StationEntity se && se.isMultiblockController()) {
            return new AABB(p.getX() - 8.0, p.getY() - 2.0, p.getZ() - 8.0,
                            p.getX() + 9.0, p.getY() + 9.0, p.getZ() + 9.0);
        }
        return new AABB(p.getX(), p.getY(), p.getZ(), p.getX() + 1.0, p.getY() + 1.0, p.getZ() + 1.0);
    }

    @Override
    public void render(StationEntity entity, float partialTick, PoseStack pose, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        if (!entity.isMultiblockController()) return;
        int grade = entity.visualGrade();
        if (grade <= 0) return;

        var level = entity.getLevel();
        float animTicks = (level != null ? (level.getGameTime() % 12000 + partialTick) : (System.currentTimeMillis() % 100000L) * 0.02f);
        Direction front = StationEntity.frontOf(entity.getBlockState());
        boolean executor = entity.isExecutionController();
        boolean online = entity.visualOnline();
        boolean working = entity.visualWorking();
        boolean wireless = entity.visualWireless() || entity.wireless();
        // Brighten ambient light slightly from surrounding open space so recessed faces don't go pitch-black
        int structureLight = level != null ? Math.max(packedLight, sampleAmbientLight(level, entity.getBlockPos(), front)) : LightTexture.FULL_BRIGHT;

        pose.pushPose();
        pose.translate(0.5f, 0.0f, 0.5f);
        pose.mulPose(Axis.YP.rotationDegrees(yawForFront(front)));

        if (executor) {
            renderExecutorMegastructure(pose, buffers, structureLight, packedOverlay, animTicks, online, working, wireless,
                level, entity.getBlockPos(), front);
        } else {
            renderServerMegastructure(pose, buffers, structureLight, packedOverlay, Math.clamp(grade, 1, 3),
                animTicks, online, wireless, entity.screenModel(), level, entity.getBlockPos(), front);
        }

        pose.popPose();
    }

    /** Standalone GUI preview entrypoint (e.g., JEI Formed Appearance view). */
    public static void renderGuiPreview(PoseStack pose, MultiBufferSource buffers, boolean executor, int grade, float animTicks) {
        int light = LightTexture.pack(15, 15);
        int overlay = OverlayTexture.NO_OVERLAY;
        if (executor) {
            renderExecutorMegastructure(pose, buffers, light, overlay, animTicks, true, false, true, null, BlockPos.ZERO, Direction.NORTH);
        } else {
            renderServerMegastructure(pose, buffers, light, overlay, Math.clamp(grade, 1, 3), animTicks, true, true, "", null, BlockPos.ZERO, Direction.NORTH);
        }
    }

    private static float yawForFront(Direction front) {
        return switch (front) {
            case WEST  -> 90f;
            case SOUTH -> 180f;
            case EAST  -> 270f;
            default    -> 0f;
        };
    }

    private static int sampleAmbientLight(net.minecraft.world.level.Level level, BlockPos origin, Direction front) {
        BlockPos frontAir = origin.relative(front);
        BlockPos topAir = origin.above(4);
        int blockL = Math.max(level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, frontAir),
            level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, topAir));
        int skyL = Math.max(level.getBrightness(net.minecraft.world.level.LightLayer.SKY, frontAir),
            level.getBrightness(net.minecraft.world.level.LightLayer.SKY, topAir));
        return LightTexture.pack(Math.max(8, blockL), skyL);
    }

    // =========================================================================
    // 1. AI COMPUTE SERVER MEGASTRUCTURE (Grades I, II, III)
    // =========================================================================

    private static void renderServerMegastructure(
        PoseStack pose, MultiBufferSource buffers, int light, int overlay, int grade,
        float time, boolean online, boolean wireless, String model,
        BlockGetter level, BlockPos controllerPos, Direction front
    ) {
        ResourceLocation mainTex = switch (grade) {
            case 3 -> TEX_SERVER_G3;
            case 2 -> TEX_SERVER_G2;
            default -> TEX_SERVER_G1;
        };

        // Pass 1: Solid Hull Geometry
        VertexConsumer solid = buffers.getBuffer(RenderType.entityCutoutNoCull(mainTex));
        drawServerHullGeometry(pose, solid, light, overlay, grade, 255);
        if (wireless) {
            drawWirelessSpire(pose, solid, light, overlay, 0f, 3.0f, 1.0f);
        }
        drawDynamicPortBezels(pose, solid, light, overlay, false, grade, level, controllerPos, front, 255);

        // Pass 2: Fullbright Emissive Circuit & Telemetry Overlay (offset 2mm outward to prevent oblique z-fighting)
        int emAlpha = online ? 165 : 0;
        VertexConsumer emissive = buffers.getBuffer(RenderType.entityTranslucent(TEX_SERVER_EMISSIVE));
        boxInflate = 0.002f;
        try {
            drawServerHullGeometry(pose, emissive, LightTexture.FULL_BRIGHT, overlay, grade, emAlpha);
            drawDynamicPortBezels(pose, emissive, LightTexture.FULL_BRIGHT, overlay, false, grade, level, controllerPos, front, emAlpha);
        } finally {
            boxInflate = 0.0f;
        }

        // The display chassis occupies the front window between the two rack rails.
        drawMonitor(pose, buffers, light, overlay, online, model, false, time);
        VertexConsumer trans = buffers.getBuffer(RenderType.entityTranslucent(mainTex));
        // Lateral panoramic chamber windows & rear viewport
        box(pose, trans, -1.48f, 0.96f, 0.62f, -1.40f, 2.04f, 2.38f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 200);
        box(pose, trans,  1.40f, 0.96f, 0.62f,  1.48f, 2.04f, 2.38f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 200);
        box(pose, trans, -0.62f, 0.96f, 3.38f,  0.62f, 2.02f, 3.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 205);
        if (grade >= 2) {
            // Gull-wing forward sensor canopies & rear matrix chamber glass
            box(pose, trans, -3.46f, 1.95f, 1.56f, -2.54f, 2.92f, 2.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 195);
            box(pose, trans,  2.54f, 1.95f, 1.56f,  3.46f, 2.92f, 2.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 195);
            box(pose, trans, -1.35f, 0.96f, 4.38f,  1.35f, 2.02f, 4.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 200);
        }

    }

    private static void drawServerHullGeometry(PoseStack pose, VertexConsumer vc, int light, int overlay,
                                               int grade, int alpha) {
        box(pose, vc, -0.66f, 0.98f, -0.48f, 0.66f, 2.02f, -0.26f, UV_DECK, UV_CONSOLE, UV_HULL, light, overlay, alpha);
        // 1) Stepped Cruciform Foundation Plinth & Recessed Operator Console Desk (depth=0..3)
        box(pose, vc, -1.50f, 0.00f, -0.48f, 1.50f, 0.52f, 0.52f, UV_DECK, UV_WING, UV_WING, light, overlay, alpha);
        // Slanted wide-screen operator console display across (-1.28..1.28)
        pose.pushPose();
        pose.translate(0f, 0.72f, -0.14f);
        pose.mulPose(Axis.XP.rotationDegrees(-26f));
        box(pose, vc, -1.32f, -0.28f, -0.14f, 1.32f, 0.34f, 0.14f, UV_DECK, UV_CONSOLE, UV_HULL, light, overlay, alpha);
        pose.popPose();

        // Twin Forward Ascend Blade Towers & Upper Management Bridge framing front panoramic viewport
        box(pose, vc, -1.50f, 0.52f, -0.46f, -0.64f, 2.98f, 0.52f, UV_DECK, UV_WING, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  0.64f, 0.52f, -0.46f,  1.50f, 2.98f, 0.52f, UV_DECK, UV_WING, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.64f, 2.06f, -0.48f,  0.64f, 3.00f, 0.52f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);

        // 2) Central Quantum Core Monolith (lower memory vault base + 4 corner pillars + upper neural crown)
        box(pose, vc, -1.50f, 0.00f, 0.50f, 1.50f, 0.96f, 2.52f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -1.50f, 2.04f, 0.50f, 1.50f, 3.00f, 2.52f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        // 4 structural corner piers around the panoramic core chamber
        box(pose, vc, -1.50f, 0.96f, 0.50f, -1.24f, 2.04f, 0.76f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  1.24f, 0.96f, 0.50f,  1.50f, 2.04f, 0.76f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -1.50f, 0.96f, 2.26f, -1.24f, 2.04f, 2.52f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  1.24f, 0.96f, 2.26f,  1.50f, 2.04f, 2.52f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);

        // 3) Twin Lateral Finned Outrigger Pods (side = ±2, depth = 1..2, up = 0..1) + Angled Shoulder Shrouds
        box(pose, vc, -2.50f, 0.00f, 0.52f, -1.50f, 1.98f, 2.50f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);
        box(pose, vc,  1.50f, 0.00f, 0.52f,  2.50f, 1.98f, 2.50f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);
        if (grade == 1) {
            // Sleek angled bevel shrouds on Grade 1 outrigger shoulders
            pose.pushPose();
            pose.translate(-1.95f, 2.12f, 1.50f);
            pose.mulPose(Axis.ZP.rotationDegrees(-28f));
            box(pose, vc, -0.52f, -0.14f, -0.92f, 0.52f, 0.14f, 0.92f, UV_WING, UV_WING, UV_WING, light, overlay, alpha);
            pose.popPose();

            pose.pushPose();
            pose.translate(1.95f, 2.12f, 1.50f);
            pose.mulPose(Axis.ZP.rotationDegrees(28f));
            box(pose, vc, -0.52f, -0.14f, -0.92f, 0.52f, 0.14f, 0.92f, UV_WING, UV_WING, UV_WING, light, overlay, alpha);
            pose.popPose();
        }

        // 4) Tapered Rear Reactor Tail (depth = 3) & Cantilevered Dorsal Cryo-Fin
        box(pose, vc, -1.48f, 0.00f, 2.52f,  1.48f, 0.96f, 3.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -1.48f, 0.96f, 2.52f, -0.62f, 2.02f, 3.48f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  0.62f, 0.96f, 2.52f,  1.48f, 2.02f, 3.48f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.56f, 2.02f, 2.52f,  0.56f, 3.02f, 3.50f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);

        // Each roof air outlet is a low louvered cap on a plain sheet-metal plenum.
        for (float cx : new float[]{-1f, 1f, 0f}) {
            float cz = cx == 0 ? 2f : 1f;
            box(pose, vc, cx-.42f,3f,cz-.42f, cx+.42f,3.68f,cz+.42f, UV_DECK,UV_WING,UV_WING,light,overlay,alpha);
            box(pose, vc, cx-.44f,3.68f,cz-.44f, cx+.44f,3.96f,cz+.44f, UV_DECK,UV_RADIATOR,UV_WING,light,overlay,alpha);
        }
        if (grade < 2) return;
        box(pose, vc, -.46f,3.96f,1.54f, .46f,4.96f,2.46f, UV_DECK,UV_WING,UV_RADIATOR,light,overlay,alpha);

        // ================= GRADE 2: SWEPT-GULL-WING NEURAL MATRIX =================
        // Inner upper wing shoulders & rear wing bays (side = ±2)
        box(pose, vc, -2.50f, 1.98f, 0.54f, -1.50f, 3.00f, 3.48f, UV_DECK, UV_HULL, UV_WING, light, overlay, alpha);
        box(pose, vc,  1.50f, 1.98f, 0.54f,  2.50f, 3.00f, 3.48f, UV_DECK, UV_HULL, UV_WING, light, overlay, alpha);
        box(pose, vc, -2.50f, 0.00f, 2.50f, -1.50f, 1.98f, 3.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc,  1.50f, 0.00f, 2.50f,  2.50f, 1.98f, 3.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);

        // Outer Cantilevered Gull-Wings (side = ±3: floating forward radiator at depth=2, landing strut at depth=3, swept tail feather at depth=4)
        box(pose, vc, -3.48f, 0.98f, 1.54f, -2.50f, 1.95f, 2.50f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);
        box(pose, vc,  2.50f, 0.98f, 1.54f,  3.48f, 1.95f, 2.50f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);
        box(pose, vc, -3.50f, 0.00f, 2.50f, -2.50f, 3.00f, 3.50f, UV_DECK, UV_WING, UV_HULL, light, overlay, alpha);
        box(pose, vc,  2.50f, 0.00f, 2.50f,  3.50f, 3.00f, 3.50f, UV_DECK, UV_WING, UV_HULL, light, overlay, alpha);
        box(pose, vc, -3.44f, 1.00f, 3.50f, -2.54f, 2.08f, 4.46f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);
        box(pose, vc,  2.54f, 1.00f, 3.50f,  3.44f, 2.08f, 4.46f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);

        // Angled aerodynamic wing-root diagonal struts
        for (float sign : new float[]{-1f, 1f}) {
            pose.pushPose();
            pose.translate(sign * 2.95f, 0.58f, 2.05f);
            pose.mulPose(Axis.XP.rotationDegrees(-32f));
            box(pose, vc, -0.36f, -0.14f, -0.58f, 0.36f, 0.14f, 0.58f, UV_WING, UV_WING, UV_WING, light, overlay, alpha);
            pose.popPose();
        }

        // Rear Matrix Spine (depth = 4) & 5th-Story Dorsal Arch
        box(pose, vc, -1.48f, 2.02f, 2.52f, -0.56f, 3.00f, 3.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc,  0.56f, 2.02f, 2.52f,  1.48f, 3.00f, 3.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -0.58f, 0.00f, 3.48f,  0.58f, 0.96f, 4.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -0.58f, 2.02f, 3.48f,  0.58f, 3.00f, 4.48f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -0.54f, 3.00f, 2.46f,  0.54f, 4.02f, 3.48f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);

        if (grade < 3) return;

        // ================= GRADE 3: CELESTIAL SINGULARITY CATHEDRAL =================
        // Twin Rear Cryo-Reactor Towers (depth = 4, side = ±2..±1)
        box(pose, vc, -2.50f, 0.00f, 3.50f, -0.58f, 3.00f, 4.50f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);
        box(pose, vc,  0.58f, 0.00f, 3.50f,  2.50f, 3.00f, 4.50f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);

        // Forked Elevated Cryo-Exhaust Tail (depth = 5, open ground tunnel below y=1.0!)
        box(pose, vc, -2.48f, 0.98f, 4.50f,  2.48f, 2.02f, 5.48f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -2.46f, 2.02f, 4.50f, -1.52f, 3.02f, 5.46f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.54f, 2.02f, 4.50f,  0.54f, 3.04f, 5.46f, UV_DECK, UV_CORE, UV_HULL, light, overlay, alpha);
        box(pose, vc,  1.52f, 2.02f, 4.50f,  2.46f, 3.02f, 5.46f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);

        // Upper Wing Spires (up = 3, side = ±3..±2) & 4th-Story Quantum Chamber
        box(pose, vc, -3.46f, 3.00f, 2.54f, -1.52f, 4.02f, 3.46f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);
        box(pose, vc,  1.52f, 3.00f, 2.54f,  3.46f, 4.02f, 3.46f, UV_DECK, UV_RADIATOR, UV_WING, light, overlay, alpha);
        box(pose, vc, -1.48f, 3.00f, 1.54f, -0.56f, 4.00f, 4.48f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  0.56f, 3.00f, 1.54f,  1.48f, 4.00f, 4.48f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.56f, 3.00f, 3.48f,  0.56f, 4.02f, 4.48f, UV_DECK, UV_CORE, UV_RADIATOR, light, overlay, alpha);

        // 5th-Story Suspended Singularity Halo Bridge & 6th-Story Cathedral Apex Frame
        box(pose, vc, -2.46f, 4.00f, 2.52f,  2.46f, 5.00f, 3.48f, UV_DECK, UV_WING, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.52f, 4.00f, 3.48f,  0.52f, 5.00f, 4.46f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.50f, 5.00f, 2.50f, 0.50f, 5.88f, 3.50f, UV_DECK, UV_WING, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc, -0.52f, 5.88f, 2.48f, 0.52f, 6.00f, 3.52f, UV_DECK, UV_WING, UV_WING, light, overlay, alpha);
    }

    private static void drawMonitor(PoseStack pose, MultiBufferSource buffers, int light, int overlay,
                                    boolean online, String family, boolean executing, float time) {
        // The screen sheet uses 64x48 pixel tiles, arranged four across and four down.
        int tile = !online && family.isEmpty() ? 0 : switch (family) {
            case "" -> executing ? 11 : ((int)(time / 12) % 2 == 0 ? 1 : 2);
            case "claude" -> 3;
            case "deepseek" -> 4;
            case "openai" -> 5;
            case "gemini" -> 6;
            case "grok" -> 7;
            case "qwen" -> 8;
            case "mistral" -> 9;
            default -> 10;
        };
        int column = tile % 4, row = tile / 4;
        var uv = new UvRect(column / 4f, row / 4f, (column + 1) / 4f, (row + 1) / 4f);
        float z = -0.486f;
        var vc = buffers.getBuffer(tile == 0 ? RenderType.entityCutoutNoCull(SCREEN) : RenderType.entityTranslucentEmissive(SCREEN));
        quad(pose.last(), vc, 0.64f, 1.02f, z, -0.64f, 1.02f, z,
            -0.64f, 1.98f, z, 0.64f, 1.98f, z, uv, 255, 255, 255, 255, overlay,
            tile == 0 ? light : LightTexture.FULL_BRIGHT, 0, 0, -1);
        if (tile >= 3) {
            // Three phosphor pixels along the lower edge cycle while the task is active.
            int phase = (int)(time / 5) % 3;
            UvRect indicator = new UvRect(phase / 4f, 0.75f, (phase + 1) / 4f, 1f);
            float x = 0.39f, y = 1.13f, face = z - 0.001f;
            quad(pose.last(), vc, x,y,face, x-0.18f,y,face, x-0.18f,y+0.04f,face, x,y+0.04f,face,
                indicator,255,255,255,255,overlay,LightTexture.FULL_BRIGHT,0,0,-1);
        }
    }

    private static void renderExecutorMegastructure(
        PoseStack pose, MultiBufferSource buffers, int light, int overlay,
        float time, boolean online, boolean working, boolean wireless,
        BlockGetter level, BlockPos controllerPos, Direction front
    ) {
        // Pass 1: Solid Mecha-Hangar Geometry
        VertexConsumer solid = buffers.getBuffer(RenderType.entityCutoutNoCull(TEX_EXECUTOR));
        drawExecutorHullGeometry(pose, solid, light, overlay, time, working, 255);
        if (wireless) {
            drawWirelessSpire(pose, solid, light, overlay, 0f, 3.0f, 2.0f);
        }
        drawDynamicPortBezels(pose, solid, light, overlay, true, 1, level, controllerPos, front, 255);

        // Pass 2: Fullbright Emissive Runway, Radar & Servo Plasma Overlay (offset 2mm outward to prevent oblique z-fighting)
        int emAlpha = online ? 165 : 0;
        VertexConsumer emissive = buffers.getBuffer(RenderType.entityTranslucent(TEX_EXECUTOR_EMISSIVE));
        boxInflate = 0.002f;
        try {
            drawExecutorHullGeometry(pose, emissive, LightTexture.FULL_BRIGHT, overlay, time, working, emAlpha);
            drawDynamicPortBezels(pose, emissive, LightTexture.FULL_BRIGHT, overlay, true, 1, level, controllerPos, front, emAlpha);
        } finally {
            boxInflate = 0.0f;
        }

        drawMonitor(pose, buffers, light, overlay, online, "", working, time);
        VertexConsumer trans = buffers.getBuffer(RenderType.entityTranslucent(TEX_EXECUTOR));
        box(pose, trans, -1.48f, 0.98f,  0.60f, -1.40f, 2.00f, 2.40f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 195);
        box(pose, trans,  1.40f, 0.98f,  0.60f,  1.48f, 2.00f, 2.40f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 195);
        box(pose, trans, -2.48f, 0.98f,  1.54f, -1.52f, 1.98f, 2.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 190);
        box(pose, trans,  1.52f, 0.98f,  1.54f,  2.48f, 1.98f, 2.46f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 190);
        box(pose, trans, -0.56f, 2.02f,  1.54f,  0.56f, 2.98f, 2.48f, UV_GLASS, UV_GLASS, UV_GLASS, light, overlay, 195);


    }

    private static void drawExecutorHullGeometry(PoseStack pose, VertexConsumer vc, int light, int overlay,
                                                 float time, boolean working, int alpha) {
        box(pose, vc, -0.66f, 0.98f, -0.48f, 0.66f, 2.02f, -0.26f, UV_DECK, UV_CONSOLE, UV_HULL, light, overlay, alpha);
        // 1) Tactical Flight Command Console & Front Armor Bulkhead (depth=0)
        box(pose, vc, -1.50f, 0.00f, -0.48f, 1.50f, 0.54f, 0.52f, UV_DECK, UV_WING, UV_WING, light, overlay, alpha);
        pose.pushPose();
        pose.translate(0f, 0.74f, -0.14f);
        pose.mulPose(Axis.XP.rotationDegrees(-25f));
        box(pose, vc, -0.82f, -0.26f, -0.14f, 0.82f, 0.30f, 0.14f, UV_DECK, UV_CONSOLE, UV_HULL, light, overlay, alpha);
        pose.popPose();

        // 2) Articulated Twin Forward Hydraulic Servo Claws (side = ±2 lower pincers & side = ±1 upper arms)
        float clawSwing = working ? Mth.sin(time * 0.32f) * 12f : Mth.sin(time * 0.05f) * 2.5f;
        for (float sign : new float[]{-1f, 1f}) {
            // Lower wide-stance hydraulic pincer arm at (±2, 0, 0)
            pose.pushPose();
            pose.translate(sign * 1.95f, 0.48f, 0.25f);
            pose.mulPose(Axis.YP.rotationDegrees(sign * clawSwing));
            box(pose, vc, -0.48f, -0.46f, -0.76f, 0.48f, 0.46f, 0.28f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, alpha);
            pose.popPose();

            // Upper articulated servo shoulder & cutter arm at (±1, 1, 0)
            pose.pushPose();
            pose.translate(sign * 1.06f, 1.48f, 0.20f);
            pose.mulPose(Axis.XP.rotationDegrees(working ? Mth.cos(time * 0.32f + sign) * 9f : 0f));
            box(pose, vc, -0.42f, -0.46f, -0.68f, 0.42f, 0.48f, 0.32f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);
            pose.popPose();

            // Forward optical sensor pods at (±1, 2, 0)
            box(pose, vc, sign * 1.06f - 0.38f, 2.00f, -0.42f, sign * 1.06f + 0.38f, 2.88f, 0.42f,
                UV_DECK, UV_WING, UV_HULL, light, overlay, alpha);
        }

        // 3) Central Android Stasis Bay Base, Lateral Logistics Pods & 4-Bay Drone Hangars (depth=1..3)
        box(pose, vc, -2.50f, 0.00f, 0.50f,  2.50f, 0.98f, 2.50f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        // Lateral upper armor pods at (±2, 1, 1)
        box(pose, vc, -2.50f, 0.98f, 0.50f, -1.50f, 2.00f, 1.52f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  1.50f, 0.98f, 0.50f,  2.50f, 2.00f, 1.52f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        // Rear Robot Core bulkhead at (0, 1, 2) & flanking armor
        box(pose, vc, -1.48f, 0.98f, 1.85f,  1.48f, 2.00f, 2.50f, UV_DECK, UV_HULL, UV_CORE, light, overlay, alpha);

        // Forked Rear Drone Bays & Thruster Pylons at depth=3 (open exhaust channel in upper center!)
        box(pose, vc, -1.50f, 0.00f, 2.50f,  1.50f, 0.98f, 3.50f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc, -1.48f, 0.98f, 2.50f, -0.54f, 2.02f, 3.48f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);
        box(pose, vc,  0.54f, 0.98f, 2.50f,  1.48f, 2.02f, 3.48f, UV_DECK, UV_RADIATOR, UV_HULL, light, overlay, alpha);

        // 4) 3rd-Story Flight Control Gantry Bridge (up=2, depth=1..2)
        box(pose, vc, -2.50f, 2.00f, 0.50f,  2.50f, 3.00f, 1.52f, UV_DECK, UV_HULL, UV_WING, light, overlay, alpha);
        box(pose, vc, -1.50f, 2.00f, 1.52f, -0.56f, 3.00f, 2.50f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
        box(pose, vc,  0.56f, 2.00f, 1.52f,  1.50f, 3.00f, 2.50f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);

        // 5) 4th-Story Wide-Stance Twin Radar Gantry Towers (±2, 3, 1) & Rear Wireless Cradle (±1, 3, 2)
        box(pose, vc, -1.46f, 3.00f, 1.56f, -0.58f, 3.96f, 2.46f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);
        box(pose, vc,  0.58f, 3.00f, 1.56f,  1.46f, 3.96f, 2.46f, UV_DECK, UV_HULL, UV_RADIATOR, light, overlay, alpha);


        for (float sign : new float[]{-1f, 1f}) {
            float tx = sign * 2.0f;
            // Pedestal base
            box(pose, vc, tx - 0.42f, 3.00f, 0.58f, tx + 0.42f, 3.36f, 1.42f, UV_DECK, UV_HULL, UV_HULL, light, overlay, alpha);
            // Fixed sensor housing
            pose.pushPose();
            pose.translate(tx, 3.64f, 1.00f);
            box(pose, vc, -0.34f, -0.28f, -0.34f, 0.34f, 0.30f, 0.34f, UV_DECK, UV_WING, UV_RADIATOR, light, overlay, alpha);
            pose.popPose();
        }
    }

    private static void drawWirelessSpire(PoseStack pose, VertexConsumer vc, int light, int overlay,
                                          float x, float y, float z) {
        box(pose, vc, x - 0.36f, y, z - 0.36f, x + 0.36f, y + 0.22f, z + 0.36f, UV_DECK, UV_HULL, UV_HULL, light, overlay, 255);
        box(pose, vc, x - 0.10f, y + 0.22f, z - 0.10f, x + 0.10f, y + 0.96f, z + 0.10f, UV_DECK, UV_RADIATOR, UV_RADIATOR, light, overlay, 255);
        box(pose, vc, x - 0.14f, y + 0.90f, z - 0.14f, x + 0.14f, y + 1.00f, z + 0.14f,
            UV_DECK, UV_WING, UV_WING, light, overlay, 255);
    }

    private static void drawDynamicPortBezels(
        PoseStack pose, VertexConsumer vc, int light, int overlay,
        boolean executor, int grade, BlockGetter level, BlockPos controllerPos, Direction front, int alpha
    ) {
        var specs = executor
            ? StationEntity.executorBlueprint(Direction.NORTH)
            : StationEntity.blueprintForGrade(Direction.NORTH, grade);

        for (var spec : specs) {
            boolean flexible = executor
                ? StationEntity.isExecutorFlexibleShellSlot(spec.block())
                : StationEntity.isFlexibleShellSlot(spec.block());
            if (!flexible) continue;

            Block actualBlock;
            if (level != null) {
                BlockPos wp = StationEntity.offset(controllerPos, front, spec.side(), spec.up(), spec.depth());
                actualBlock = level.getBlockState(wp).getBlock();
            } else {
                actualBlock = spec.block();
            }

            UvRect portUv = portUvFor(actualBlock);
            if (portUv == null) continue;

            // Render a raised flush port socket collar on this cell's outward shell faces
            float cx = -spec.side();
            float cy = spec.up();
            float cz = spec.depth();
            box(pose, vc,
                cx - 0.515f, cy + 0.08f, cz - 0.515f,
                cx + 0.515f, cy + 0.92f, cz + 0.515f,
                portUv, portUv, portUv, light, overlay, alpha);
        }
    }

    private static UvRect portUvFor(Block b) {
        if (b == StationBlocks.POWER.get()) return UV_PORT_POWER;
        if (b == StationBlocks.COOLANT.get()) return UV_PORT_COOLANT;
        if (b == StationBlocks.EXCHANGE.get()) return UV_PORT_EXCHANGE;
        if (b == StationBlocks.INTERFACE.get()) return UV_PORT_DATA;
        return null;
    }

    private static void box(PoseStack pose, VertexConsumer vc,
                            float x0, float y0, float z0, float x1, float y1, float z1,
                            UvRect topBotUv, UvRect frontBackUv, UvRect leftRightUv,
                            int light, int overlay, int alpha) {
        if (boxInflate != 0.0f) {
            x0 -= boxInflate; y0 -= boxInflate; z0 -= boxInflate;
            x1 += boxInflate; y1 += boxInflate; z1 += boxInflate;
        }
        var p = pose.last();
        int r = 255, g = 255, b = 255;

        // North (-Z, front face in local model space)
        quad(p, vc, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, frontBackUv, r, g, b, alpha, overlay, light, 0, 0, -1);
        // South (+Z, rear face)
        quad(p, vc, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, frontBackUv, r, g, b, alpha, overlay, light, 0, 0, 1);
        // West (-X, portSide face)
        quad(p, vc, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, leftRightUv, 232, 238, 248, alpha, overlay, light, -1, 0, 0);
        // East (+X, otherSide face)
        quad(p, vc, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, leftRightUv, 232, 238, 248, alpha, overlay, light, 1, 0, 0);
        // Up (+Y)
        quad(p, vc, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, topBotUv, r, g, b, alpha, overlay, light, 0, 1, 0);
        // Down (-Y)
        quad(p, vc, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1, topBotUv, 195, 204, 218, alpha, overlay, light, 0, -1, 0);
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer vc,
                             float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             UvRect uv, int r, int g, int b, int a, int overlay, int light,
                             float nx, float ny, float nz) {
        vertex(pose, vc, x0, y0, z0, uv.u0(), uv.v1(), r, g, b, a, overlay, light, nx, ny, nz);
        vertex(pose, vc, x1, y1, z1, uv.u1(), uv.v1(), r, g, b, a, overlay, light, nx, ny, nz);
        vertex(pose, vc, x2, y2, z2, uv.u1(), uv.v0(), r, g, b, a, overlay, light, nx, ny, nz);
        vertex(pose, vc, x3, y3, z3, uv.u0(), uv.v0(), r, g, b, a, overlay, light, nx, ny, nz);
    }

    private static void vertex(PoseStack.Pose pose, VertexConsumer vc,
                               float x, float y, float z, float u, float v,
                               int r, int g, int b, int a, int overlay, int light,
                               float nx, float ny, float nz) {
        vc.addVertex(pose, x, y, z)
          .setColor(r, g, b, a)
          .setUv(u, v)
          .setOverlay(overlay)
          .setLight(light)
          .setNormal(pose, nx, ny, nz);
    }
}
