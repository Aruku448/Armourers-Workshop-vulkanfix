package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.api.client.IGraphicsElement;
import moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClip;
import moe.plushie.armourers_workshop.compat.client.renderer.graphics.AbstractGraphicsRenderable;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.other.ConcurrentRenderingContext;
import moe.plushie.armourers_workshop.core.client.texture.SmartTextureManager;
import moe.plushie.armourers_workshop.core.client.texture.TextureAnimationController;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.core.utils.TickUtils;
import moe.plushie.armourers_workshop.utils.RenderSystem;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.submit.TranslucentSubmit;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.neoforged.neoforge.client.submit.RenderPhaseKeys;
import org.jetbrains.annotations.Nullable;

public record SkinPartElement(BakedSkinPart part, SkinPaintScheme scheme, int light, int overlay,
                              int outlineColor, float priority, boolean visible) implements IGraphicsElement, AbstractGraphicsRenderable {

    public static SkinPartElement newInstance(BakedSkinPart part, BakedSkin skin, SkinPaintScheme scheme, ConcurrentRenderingContext context, boolean visible) {
        return new SkinPartElement(part, scheme, context.lightmap(), context.overlay(), context.outlineColor(),
                part.renderPolygonOffset() + context.itemSource().renderPriority(), visible);
    }

    public static void clearCache() {
        RenderSystem.safeCall(SkinMeshCache::clear);
    }

    @Override
    public void render(PoseStack stack, SubmitNodeCollector collector, @Nullable CameraRenderState camera) {
        var requirements = part.requirements(scheme);
        if (!visible) {
            // Compile alternate poses (e.g. bow draw stages) before the first frame that needs them.
            // Keep the mesh on the CPU until a visible draw requests the upload.
            part.quads().forEach((type, quads) -> SkinMeshCache.request(part, type, requirements, scheme, quads));
            return;
        }

        // SubmitNodeStorage delegates vanilla methods to order zero, but submitSpecial
        // must go directly to its ordered collection. PiP supplies its own draw order.
        var ordered = NativeGuiClip.ordered(collector);
        var target = ordered == collector ? collector.order(0) : ordered;
        var pose = stack.last().copy();
        part.quads().forEach((type, quads) -> {
            var mesh = SkinMeshCache.request(part, type, requirements, scheme, quads);
            if (!mesh.ready()) return;

            SmartTextureManager.getInstance().pin(type);
            var offset = TextureAnimationController.of(type).getTextureMatrix(TickUtils.animationTick()).m31;
            var instance = new SkinFeatureRenderer.Instance(pose, light, overlay, outlineColor, offset, priority);
            if (type.isTranslucent()) {
                var box = part.renderShape().bounds();
                float distance = TranslucentSubmit.computeDistanceToCameraSq(pose.pose(), box.midX(), box.midY(), box.midZ());
                target.submitSpecial(RenderPhaseKeys.TRANSLUCENT_MODELS, new SkinFeatureRenderer.Draw(mesh, type.get(), instance, distance));
            } else {
                target.submitSpecial(RenderPhaseKeys.SOLID, new SkinFeatureRenderer.Draw(mesh, type.get(), instance, 0));
            }
            if ((outlineColor >>> 24) != 0) {
                type.outline().ifPresent(outline -> target.submitSpecial(RenderPhaseKeys.OUTLINE,
                        new SkinFeatureRenderer.Draw(mesh, outline.get(), instance, 0)));
            }
        });
    }
}
