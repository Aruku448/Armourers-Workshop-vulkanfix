package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.apple.library.coregraphics.CGGraphicsElement;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.compat.client.math.AbstractPoseStack;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractBufferSource;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

import static moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClipTest.check;
import static moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiSubmissionTest.type;

public class NativeGuiOrderTest {
    public static void main(String[] args) {
        var storage = new SubmitNodeStorage();
        var draws = new ArrayList<String>();
        Runnable execute = () -> {
            var order = storage.order(0);
            check(storage.getSubmitsPerOrder().size() == 1, "order must reset after a pass");
            // Observe native phase selection without a GPU or a running loader.
            check(order.solid.isEmpty() != order.translucentCustomGeometry.isEmpty(), "exactly one phase expected");
            draws.add(order.solid.isEmpty() ? "translucent" : "solid");
            order.solid.clear();
            order.translucentCustomGeometry.clear();
        };
        var pose = new AbstractPoseStack(new PoseStack());
        var dispatcher = new AbstractComposeGuiGraphicsRenderer.OffscreenDispatcherImpl(pose, AbstractBufferSource.wrap(storage), storage, execute);
        try (var scope = NativeGuiClip.begin(new Matrix4f())) {
            dispatcher.submit(quad("background", true));
            dispatcher.flush();
            check(draws.equals(List.of("translucent")), "background must have executed before the preview");
            dispatcher.submit(quad("solid-skin", false));
            dispatcher.flush();
            dispatcher.submit(quad("translucent-skin", true));
            dispatcher.flush();
            dispatcher.submit(quad("foreground", true));
            dispatcher.flush();
            dispatcher.flush();
        }
        check(draws.equals(List.of("translucent", "solid", "translucent", "translucent")), "native phase order and empty flush");
        check(storage.getSubmitsPerOrder().values().stream().allMatch(c -> c.allPhases().stream().allMatch(FeatureRenderPhase::isEmpty)),
                "PiP parent must not draw segments again");
        testNativeBatch();
        System.out.println("PASS: native phase boundaries preserve background, solid, translucent and foreground draws");
    }

    private static void testNativeBatch() {
        var storage = new SubmitNodeStorage();
        var source = AbstractBufferSource.wrap(storage);
        try (var scope = NativeGuiClip.beginTarget(new Matrix4f(), 100, 100)) {
            quad("background", true).render(null, source);
            quad("opaque-widget", false).render(null, source);
            quad("foreground", true).render(null, source);
            source.endBatch();
            check(storage.getSubmitsPerOrder().size() == 3, "distinct widgets must retain three ordered submits");
            for (int i = 0; i < 3; i++) {
                var order = storage.order(i);
                check(order.solid.isEmpty() && !order.translucentCustomGeometry.isEmpty(), "2D draws share the same native phase");
            }
        }
    }

    private static CGGraphicsElement quad(String name, boolean blended) {
        return (pose, source) -> {
            var out = source.getBuffer(type(name, blended));
            for (float[] xy : new float[][]{{0, 0}, {10, 0}, {10, 10}, {0, 10}}) {
                out.vertex(xy[0], xy[1], 0).color(255, 255, 255, 239).endVertex();
            }
        };
    }
}
