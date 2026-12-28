package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.apple.library.coregraphics.CGGraphicsElement;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.api.client.IBufferSource;
import moe.plushie.armourers_workshop.api.client.IGraphicsElement;
import moe.plushie.armourers_workshop.api.core.math.IPoseStack;
import moe.plushie.armourers_workshop.compat.client.math.AbstractPoseStack;
import moe.plushie.armourers_workshop.compat.client.renderer.graphics.AbstractGraphicsRenderer;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractBufferSource;
import moe.plushie.armourers_workshop.core.client.gui.element.ClipGuiElement;
import moe.plushie.armourers_workshop.core.client.gui.element.EntityGuiElement;
import moe.plushie.armourers_workshop.core.client.gui.element.SkinGuiElement;
import moe.plushie.armourers_workshop.core.client.gui.element.StateGuiElement.Flush;
import moe.plushie.armourers_workshop.core.client.other.SceneGraphicsContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

public class AbstractComposeGuiGraphicsRenderer extends PictureInPictureRenderer<AbstractComposeGuiGraphicsState> {

    @Override
    public void prepare(AbstractComposeGuiGraphicsState state, GuiRenderState gui, FeatureRenderDispatcher dispatcher, int guiScale) {
        // NeoForge's PiP pool reserves an independent target per state until the blits have finished.
        if (!state.isEmpty() && state.x1() > state.x0() && state.y1() > state.y0()) {
            super.prepare(state, gui, dispatcher, guiScale);
        }
    }

    @Override
    protected void renderToTexture(AbstractComposeGuiGraphicsState state, PoseStack stack, SubmitNodeCollector collector) {
        if (!(collector instanceof SubmitNodeStorage storage)) {
            throw new IllegalArgumentException("AW PiP requires an executable submit storage");
        }
        // Undo PiP's Z flip before AW applies its own model transforms.
        stack.scale(1.0f, 1.0f, -1.0f);
        stack.translate((state.x0() - state.x1()) * 0.5f, state.y0() - state.y1(), 0);
        var target = RenderSystem.outputColorTextureOverride;
        var pose = AbstractPoseStack.wrap(stack);
        var source = AbstractBufferSource.wrap(collector);
        var gameRenderer = Minecraft.getInstance().gameRenderer;
        var dispatcher = new OffscreenDispatcherImpl(pose, source, collector, () -> gameRenderer.featureRenderDispatcher().renderAllFeatures(storage));
        var previous = AbstractBufferSource.setActiveCollector(collector);
        try (var scope = NativeGuiClip.beginTarget(stack.last().pose(), target.getWidth(0), target.getHeight(0))) {
            state.forEach((snapshot, element) -> {
                if (element instanceof Flush) {
                    dispatcher.flush();
                    return;
                }
                if (element instanceof ClipGuiElement) {
                    dispatcher.flush();
                    element.render(pose, source);
                    NativeGuiClip.applyScissor();
                    return;
                }
                // Adjacent 2D draws share a native pass. Models and entities have their own
                // phases and lighting, so finish the preceding batch before submitting them.
                boolean preview = element instanceof IGraphicsElement || element instanceof EntityGuiElement;
                if (preview) dispatcher.flush();
                pose.pushPose();
                var previousLights = RenderSystem.getShaderLights();
                try {
                    pose.multiply(snapshot.ctm().pose());
                    pose.multiply(snapshot.ctm().normal());
                    if (element instanceof SkinGuiElement) {
                        gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
                    }
                    dispatcher.submit(element);
                    if (preview) dispatcher.flush();
                } finally {
                    RenderSystem.setShaderLights(previousLights);
                    pose.popPose();
                }
            });
            dispatcher.flush();
        } finally {
            AbstractBufferSource.setActiveCollector(previous);
        }
    }

    public float getNear() {
        return -10000.0f;
    }

    public float getFar() {
        return 10000.0f;
    }

    @Override
    protected String getTextureLabel() {
        return "Armourer's Workshop GUI";
    }

    @Override
    public Class<AbstractComposeGuiGraphicsState> getRenderStateClass() {
        return AbstractComposeGuiGraphicsState.class;
    }

    static final class OffscreenDispatcherImpl {
        private final IPoseStack pose;
        private final IBufferSource source;
        private final SubmitNodeCollector collector;
        private final Runnable execute;
        private SceneGraphicsContext scene;
        private boolean pending;

        OffscreenDispatcherImpl(IPoseStack pose, IBufferSource source, SubmitNodeCollector collector, Runnable execute) {
            this.pose = pose;
            this.source = source;
            this.collector = collector;
            this.execute = execute;
        }

        void submit(CGGraphicsElement element) {
            if (element instanceof IGraphicsElement model) {
                if (scene == null) {
                    scene = AbstractGraphicsRenderer.wrap(AbstractPoseStack.unwrap(pose), collector);
                }
                scene.draw(model);
            } else {
                element.render(pose, source);
            }
            pending = true;
        }

        void flush() {
            if (!pending) return;
            source.endBatch();
            // Order indices alone cannot keep translucent UI in front of or behind a later solid phase.
            execute.run();
            NativeGuiClip.resetOrder();
            pending = false;
        }
    }
}
