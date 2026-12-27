package moe.plushie.armourers_workshop.core.client.bake;

import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.api.core.math.IPoseStack;
import moe.plushie.armourers_workshop.compat.client.entity.AbstractVehicleUpdater;
import moe.plushie.armourers_workshop.core.client.other.SceneGraphicsContext;
import moe.plushie.armourers_workshop.core.client.render.element.ShapeElement;
import moe.plushie.armourers_workshop.core.client.render.state.EntityRenderState;
import moe.plushie.armourers_workshop.core.client.render.state.MannequinRenderState;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentPose;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentType;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentTypes;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.init.ModDebugger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Stack;

public class BakedAttachmentPartTransform {

    protected final int index;

    protected final SkinAttachmentType type;
    protected final Collection<BakedSkinPart> children;

    protected BakedAttachmentPartTransform(SkinAttachmentType type, int index, Collection<BakedSkinPart> children) {
        this.type = type;
        this.index = index;
        this.children = children;
    }

    public static Collection<BakedAttachmentPartTransform> create(Collection<BakedSkinPart> parts) {
        var results = new ArrayList<BakedAttachmentPartTransform>();
        for (var part : parts) {
            collect(part, new Stack<>(), results);
        }
        // we need optimize it?
        return results;
    }

    private static void collect(BakedSkinPart part, Stack<BakedSkinPart> parent, ArrayList<BakedAttachmentPartTransform> results) {
        parent.push(part);
        // this object is a locator?
        if (part.type() == SkinPartTypes.ADVANCED_LOCATOR) {
            results.add(create(part.name(), new ArrayList<>(parent)));
        }
        // check the child tree.
        for (var child : part.children()) {
            collect(child, parent, results);
        }
        parent.pop();
    }

    protected static BakedAttachmentPartTransform create(String name, Collection<BakedSkinPart> children) {
        var pair = SkinAttachmentTypes.parse(name);
        var index = pair.getValue();
        var type = pair.getKey();
        if (type == SkinAttachmentTypes.RIDING) {
            return new Ridding(type, index, children);
        }
        return new BakedAttachmentPartTransform(type, index, children);
    }

    public void setup(EntityRenderState renderState, BakedArmature armature, float partialTick, IPoseStack poseStack) {
        setup(renderState, armature, partialTick, poseStack, null);
    }

    void setup(EntityRenderState renderState, BakedArmature armature, float partialTick, IPoseStack poseStack, @Nullable IGraphicsContext context) {
        poseStack.pushPose();
        try {
            apply(renderState, armature, partialTick, poseStack);
            var debug = debugContext(renderState, poseStack, context);
            if (debug != null) {
                debug.draw(ShapeElement.arrow());
            }
        } finally {
            poseStack.popPose();
        }
    }

    @Nullable
    private static IGraphicsContext debugContext(EntityRenderState renderState, IPoseStack poseStack, @Nullable IGraphicsContext context) {
        if (!ModDebugger.attachmentOverride || renderState == MannequinRenderState.getPlaceholder()) {
            return null;
        }
        //#if MC >= 260200
        // Only the caller's frame collector is dispatched. Pose-only calls have no draw target.
        //# return context;
        //#else
        var tesselator = SceneGraphicsContext.tesselator();
        tesselator.ctm().last().set(poseStack.last());
        return tesselator;
        //#endif
    }

    protected void apply(EntityRenderState renderState, BakedArmature armature, float partialTick, IPoseStack poseStack) {
        for (var child : children) {
            var jointTransform = armature.transformByPart(child);
            if (jointTransform != null) {
                jointTransform.apply(poseStack);
            }
            child.transform().apply(poseStack);
        }

        poseStack.scale(16, 16, 16);

        renderState.setAttachmentPose(type, index, new SkinAttachmentPose(poseStack.last()));
    }

    private static class Ridding extends BakedAttachmentPartTransform {

        protected Ridding(SkinAttachmentType type, int index, Collection<BakedSkinPart> children) {
            super(type, index, children);
        }

        @Override
        void setup(EntityRenderState renderState, BakedArmature armature, float partialTick, IPoseStack poseStack, @Nullable IGraphicsContext context) {
            // theory we still need to compute in gui, but currently it not display in the gui.
            // and it will affect the update in the next frame start.
            if (renderState.shouldRenderInGUI()) {
                return;
            }

            // we need to use a separate pose stack, because the current pose stack is affected by the camera.
            var poseStack1 = new OpenPoseStack();
            apply(renderState, armature, partialTick, poseStack1);

            // submit vehicle changes into the updater and defer updates.
            AbstractVehicleUpdater.getInstance().submit(renderState);

            var debug = debugContext(renderState, poseStack, context);
            if (debug != null) {
                debug.saveGraphicsState();
                try {
                    debug.concatenateCTM(poseStack1.last());
                    debug.draw(ShapeElement.arrow());
                } finally {
                    debug.restoreGraphicsState();
                }
            }
        }
    }
}
