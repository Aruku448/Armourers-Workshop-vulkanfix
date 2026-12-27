package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.compat.client.gui.renderer.GuiRenderSmoke;
import moe.plushie.armourers_workshop.core.client.bake.BakedGeometryQuads;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderTypes;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.collection.SkinGeometrySetV1;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTransform;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintColor;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintTypes;
import moe.plushie.armourers_workshop.core.utils.OpenDirection;
import moe.plushie.armourers_workshop.init.ModConstants;
import moe.plushie.armourers_workshop.init.ModTextures;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Vector4f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.ArrayList;
import java.util.List;

/** Opt-in client fixture. Uses the real baker, submit phases and GPU, without opening a world. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class SkinRenderSmoke {
    private static final List<BakedSkinPart> PARTS = new ArrayList<>();
    private static int frame;
    private static int round;
    private static boolean waiting;
    private static SkinMesh previous;
    private static CompletableFuture<Void> gui;
    private static int[] beforeReload;

    private static void bake() {
        var parent = new SkinPaintScheme();
        var paint = SkinPaintColor.of(0xffff3030);
        parent.setColor(SkinPaintTypes.DYE_1, paint);
        var child = new SkinPaintScheme();
        child.setReference(parent);
        var snapshot = child.snapshot();
        parent.setColor(SkinPaintTypes.DYE_1, SkinPaintColor.of(0xff30ff30));
        if (!paint.equals(snapshot.getResolvedColor(SkinPaintTypes.DYE_1))) throw new AssertionError("Mutable dye reference");

        var cubes = new SkinGeometrySetV1(4);
        var types = List.of(SkinGeometryTypes.BLOCK_SOLID, SkinGeometryTypes.BLOCK_GLOWING,
                SkinGeometryTypes.BLOCK_GLASS, SkinGeometryTypes.BLOCK_GLASS_GLOWING);
        int[] paints = {0xffff3030, 0xff30ff30, 0xff5050ff, 0xffffcc30};
        for (int i = 0; i < types.size(); i++) {
            var cube = cubes.get(i);
            cube.setType(types.get(i));
            cube.setBoundingBox(new OpenRectangle3f(i * 2, 0, 0, 1, 1, 1));
            for (var dir : OpenDirection.values()) cube.setPaintColor(dir, SkinPaintColor.of(paints[i]));
        }
        var part = new SkinPart.Builder(SkinPartTypes.BLOCK).geometries(cubes).build();
        BakedGeometryQuads.from(part).forEach((type, transform, quads) ->
                PARTS.add(new BakedSkinPart(part, new SkinPartTransform(part, transform), quads)));
        if (PARTS.isEmpty()) throw new AssertionError("No test skin geometry");
    }

    private static void checkHiddenParts() {
        var stats = new SkinFrameStats();
        var storage = new SubmitNodeStorage();
        var pose = new PoseStack();
        SkinFrameStats.active = stats;
        try {
            for (var part : PARTS) {
                part.setShouldRender(false);
                new SkinPartElement(part, SkinPaintScheme.EMPTY, 0xf000f0, 0xa0000, 0xff33aaff, 1, part.isVisible()).render(pose, storage, null);
            }
        } finally {
            SkinFrameStats.active = null;
            PARTS.forEach(part -> part.setShouldRender(true));
        }
        // All four materials are cold on first use and again after resource reload.
        if (stats.requests != 4 || stats.misses != 4 || stats.vertexBytes != 0) {
            throw new AssertionError("Hidden mesh requests=" + stats.requests + ", misses=" + stats.misses + ", upload=" + stats.vertexBytes);
        }
        storage.drainPhases(phase -> { throw new AssertionError("Hidden geometry submitted for drawing"); });
    }

    @SubscribeEvent
    public static void draw(RenderFrameEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (waiting || mc.gui.overlay() != null || mc.gui.screen() == null) return;
        if (PARTS.isEmpty()) {
            var deviceInfo = RenderSystem.getDevice().getDeviceInfo();
            if (!"Vulkan".equalsIgnoreCase(deviceInfo.backendName())) throw new AssertionError("Expected Vulkan, got " + deviceInfo);
            bake();
            gui = GuiRenderSmoke.draw();
        }
        if (gui.isDone()) gui.join();
        var device = RenderSystem.getDevice();
        if (frame++ == 0) {
            checkHiddenParts();
            for (var geometry : List.of(SkinGeometryTypes.CUBE, SkinGeometryTypes.MESH)) {
                for (int variant = 0; variant < 4; variant++) {
                    var type = SkinRenderTypes.geometry(geometry, ModTextures.CUBE, (variant & 1) != 0, (variant & 2) != 0);
                    for (var material : List.of(type, type.outline().orElseThrow())) {
                        var pipeline = SkinFeatureRenderer.pipeline(material.get().pipeline(), material.get().isOutline());
                        if (!device.precompilePipeline(pipeline).isValid()) throw new AssertionError(pipeline);
                    }
                }
            }
        }
        var target = new TextureTarget("Skin smoke", 256, 64, true, GpuFormat.RGBA8_UNORM);
        device.createCommandEncoder().clearColorAndDepthTextures(target.getColorTexture(), new Vector4f(), target.getDepthTexture(), 0);
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        var lights = RenderSystem.getShaderLights();
        RenderSystem.backupProjectionMatrix();
        try (var projectionBuffer = new ProjectionMatrixBuffer("Skin smoke")) {
            var projection = new Projection();
            projection.setupOrtho(1, 1000, 256, 64, true);
            RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.ORTHOGRAPHIC);
            RenderSystem.outputColorTextureOverride = target.getColorTextureView();
            RenderSystem.outputDepthTextureOverride = target.getDepthTextureView();
            mc.gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
            // World, hands and GUI item slots can each dispatch before a single GPU submit.
            // Exceed the three uniform ring slots and verify the last draw by readback.
            if (frame == 16) {
                for (int i = 0; i < 4; i++) {
                    var slot = new SubmitNodeStorage();
                    var part = PARTS.getFirst();
                    var offscreen = new PoseStack();
                    offscreen.translate(-100, 0, -100);
                    new SkinPartElement(part, SkinPaintScheme.EMPTY, 0xf000f0, 0xa0000, 0, 1, part.isVisible()).render(offscreen, slot, null);
                    mc.gameRenderer.featureRenderDispatcher().renderAllFeatures(slot);
                }
            }
            var storage = new SubmitNodeStorage();
            var pose = new PoseStack();
            pose.translate(16, 4, -100);
            pose.scale(32, 24, 24);
            for (var part : PARTS) {
                var element = new SkinPartElement(part, SkinPaintScheme.EMPTY, 0xf000f0, 0xa0000, 0xff33aaff, 1, part.isVisible());
                element.render(pose, storage, null);
                pose.pushPose();
                pose.translate(0, 1.35f, 0);
                element.render(pose, storage, null);
                pose.popPose();
            }
            try (var prepared = mc.gameRenderer.featureRenderDispatcher().prepareFrame(storage)) {
                prepared.executeSolid();
                prepared.executeTranslucent();
                if (frame == 8) {
                    if (!prepared.hasAnyOutline()) throw new AssertionError("No outline phase");
                    prepared.executeOutline();
                }
            }
            for (var part : PARTS) {
                part.quads().forEach((type, faces) -> {
                    if (type != SkinRenderTypes.BLOCK_FACE_SOLID) return;
                    var mesh = SkinMeshCache.request(part, type, null, SkinPaintScheme.EMPTY, faces).prepare();
                    if (mesh == null) return;
                    if (previous != null && previous != mesh) throw new AssertionError("Mesh changed during reuse");
                    previous = mesh;
                });
            }
        } finally {
            RenderSystem.outputColorTextureOverride = color;
            RenderSystem.outputDepthTextureOverride = depth;
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.setShaderLights(lights);
        }

        if (frame == 8) {
            Screenshot.takeScreenshot(target, image -> {
                try (image) {
                    int actual = image.getPixel(32, 16);
                    if (actual != 0xff33aaff) throw new AssertionError("Unexpected outline " + Integer.toHexString(actual));
                }
            });
        }
        if (frame == 16) {
            if (previous == null) throw new AssertionError("No uploaded vertices");
            waiting = true;
            Screenshot.takeScreenshot(target, image -> {
                try (image) {
                    image.writeToFile(Path.of("skin-" + round + ".png"));
                    if (round == 0) beforeReload = image.getPixels();
                    else if (!java.util.Arrays.equals(beforeReload, image.getPixels())) throw new AssertionError("Changed after reload");
                    for (int i = 0; i < 4; i++) {
                        int x = 32 + 64 * i;
                        if ((image.getPixel(x, 16) & 0xffffff) == 0 || (image.getPixel(x, 48) & 0xffffff) == 0) {
                            throw new AssertionError("Missing instance of material " + i);
                        }
                        if ((image.getPixel(x, 32) & 0xffffff) != 0) throw new AssertionError("Incorrect pose");
                    }
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
                mc.schedule(() -> {
                    if (++round == 2) {
                        if (!gui.isDone()) throw new AssertionError("GUI readback was not delivered");
                        gui.join();
                        try {
                            Files.writeString(Path.of("skin-ok"), "Vulkan skin and GUI checks passed\n");
                        } catch (IOException ex) {
                            throw new UncheckedIOException(ex);
                        }
                        System.out.println("PASS: Vulkan hidden meshes, multiple dispatches per frame, cache reuse and resource reload");
                        mc.stop();
                        return;
                    }
                    mc.reloadResourcePacks().whenComplete((ignored, error) -> mc.schedule(() -> {
                        if (error != null) throw new AssertionError("Reload failed", error);
                        if (!previous.vertices().isClosed()) throw new AssertionError("Stale VBO after reload");
                        previous = null;
                        frame = 0;
                        waiting = false;
                    }));
                });
            });
        }
        target.destroyBuffers();
    }
}
