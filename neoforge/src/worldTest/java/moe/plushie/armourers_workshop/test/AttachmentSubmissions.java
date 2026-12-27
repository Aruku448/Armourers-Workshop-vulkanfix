package moe.plushie.armourers_workshop.test;

import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClip;
import moe.plushie.armourers_workshop.compat.client.renderer.graphics.AbstractGraphicsRenderer;
import moe.plushie.armourers_workshop.core.client.bake.BakedArmature;
import moe.plushie.armourers_workshop.core.client.bake.BakedGeometryQuads;
import moe.plushie.armourers_workshop.core.client.bake.BakedRenderInfo;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderContext;
import moe.plushie.armourers_workshop.core.client.render.state.EntityRenderState;
import moe.plushie.armourers_workshop.core.data.color.ColorDescriptor;
import moe.plushie.armourers_workshop.core.math.OpenVoxelShape;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentManager;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentType;
import moe.plushie.armourers_workshop.core.skin.attachment.SkinAttachmentTypes;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTransform;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinUsedCounter;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.init.ModDebugger;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;

import java.util.ArrayList;
import java.util.List;

final class AttachmentSubmissions {
    private static final class AttachmentState extends EntityRenderState {
        AttachmentState() {
            attachmentManager = new SkinAttachmentManager();
        }
    }

    static void check() {
        var previous = ModDebugger.attachmentOverride;
        try {
            ModDebugger.attachmentOverride = true;
            check("hand_l", SkinAttachmentTypes.LEFT_HAND);
            check(SkinAttachmentTypes.RIDING.registryName().toString(), SkinAttachmentTypes.RIDING);
        } finally {
            ModDebugger.attachmentOverride = previous;
        }
        System.out.println("PASS: attachment and riding arrows draw in the current frame without queued leftovers");
    }

    private static void check(String name, SkinAttachmentType type) {
        var locator = new SkinPart.Builder(SkinPartTypes.ADVANCED_LOCATOR).name(name).build();
        var skin = new Skin.Builder(SkinTypes.ITEM).parts(List.of(locator)).build();
        var colors = new ColorDescriptor();
        var used = new SkinUsedCounter();
        var quads = new BakedGeometryQuads(OpenVoxelShape.empty(), colors, used);
        var part = new BakedSkinPart(locator, new SkinPartTransform(stack -> stack.translate(3, 0, 0)), quads);
        var baked = new BakedSkin(name, skin.type(), new ArrayList<>(List.of(part)), skin,
                SkinPaintScheme.EMPTY, colors, new BakedRenderInfo(), used);
        boolean riding = type == SkinAttachmentTypes.RIDING;
        var armature = BakedArmature.defaultBy(skin.type());
        for (int frame = 0; frame < 100; frame++) {
            var state = new AttachmentState();
            var storage = new SubmitNodeStorage();
            var pose = new PoseStack();
            pose.translate(frame, 0, 0);
            pose.scale(2, 2, 2);
            baked.setupAnim(state, armature, SkinRenderContext.newInstance(AbstractGraphicsRenderer.wrap(pose, storage)));
            if (pose.last().pose().m30() != frame || pose.last().pose().m00() != 2) {
                throw new AssertionError(name + " changed the caller's pose");
            }

            // The rider stores a camera-independent pose even though its arrow uses the frame pose.
            var saved = state.getAttachmentPose(type, -1);
            if (saved == null || saved.pose().m30 != (riding ? 3 : frame + 6) || saved.pose().m00 != (riding ? 16 : 32)) {
                throw new AssertionError(name + " wrong stored attachment pose on frame " + frame);
            }

            // Execute the deferred draw callbacks after the attachment pose has popped.
            var draws = new ArrayList<CustomFeatureRenderer.Submit>();
            storage.drainPhases(phase -> phase.sortInto((node, ordered) -> draws.add((CustomFeatureRenderer.Submit) node)));
            if (draws.size() != 6) throw new AssertionError(name + " expected three lines and three cones, got " + draws.size());
            for (var draw : draws) {
                var matrix = draw.pose().pose();
                if (matrix.m30() != frame + 6 || matrix.m00() != 32) throw new AssertionError(name + " wrong arrow pose " + matrix);
                var output = new NativeGuiClip.Geometry();
                draw.customGeometryRenderer().render(draw.pose(), output);
                if (output.isEmpty()) throw new AssertionError(name + " emitted no arrow geometry");
            }
            storage.drainPhases(phase -> { throw new AssertionError(name + " leftover frame submission"); });
            var fallback = (SubmitNodeStorage) AbstractGraphicsRenderer.getDefaultSubmitNodeCollector();
            fallback.drainPhases(phase -> { throw new AssertionError(name + " leaked to default queue"); });
        }
    }
}
