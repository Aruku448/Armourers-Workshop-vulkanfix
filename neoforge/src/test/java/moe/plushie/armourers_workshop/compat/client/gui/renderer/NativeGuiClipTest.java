package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

import java.util.ArrayList;

public class NativeGuiClipTest {
    static class Output implements VertexConsumer {
        ArrayList<float[]> vertices = new ArrayList<>();
        float[] current;
        public VertexConsumer addVertex(float x, float y, float z) {
            current = new float[] {x, y, z, 0, 0, 0};
            vertices.add(current);
            return this;
        }
        public VertexConsumer setColor(int r, int g, int b, int a) {
            current[5] = a;
            return this;
        }
        public VertexConsumer setColor(int argb) {
            return setColor(0, 0, 0, argb >>> 24);
        }
        public VertexConsumer setUv(float u, float v) {
            current[3] = u;
            current[4] = v;
            return this;
        }
        public VertexConsumer setUv1(int x, int y) {
            return this;
        }
        public VertexConsumer setUv2(int x, int y) {
            return this;
        }
        public VertexConsumer setNormal(float x, float y, float z) {
            return this;
        }
        public VertexConsumer setLineWidth(float w) {
            return this;
        }
    }
    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
    static void quad(VertexConsumer c, float offset) {
        c.addVertex(offset, 0, 0).setUv(0, 0).setColor(255, 255, 255, 0);
        c.addVertex(offset + 10, 0, 0).setUv(1, 0).setColor(255, 255, 255, 200);
        c.addVertex(offset + 10, 10, 0).setUv(1, 1).setColor(255, 255, 255, 200);
        c.addVertex(offset, 10, 0).setUv(0, 1).setColor(255, 255, 255, 0);
    }
    public static void main(String[] args) {
        NativeGuiClip.Snapshot saved;
        var state = RenderSystem.getScissorStateForRenderTypeDraws();
        state.enable(7, 5, 9, 3);
        try (var scope = NativeGuiClip.beginTarget(new Matrix4f().scaling(2, 2, -2), 200, 100)) {
            check(!state.enabled(), "PiP starts with independent scissor state");
            NativeGuiClip.push(4, 5, 8, 6, 0);
            NativeGuiClip.applyScissor();
            check(state.enabled() && state.x() == 8 && state.y() == 78 && state.width() == 16 && state.height() == 12,
                    "native hardware scissor receives scaled PiP bounds");
        }
        check(state.enabled() && state.x() == 7 && state.y() == 5 && state.width() == 9 && state.height() == 3,
                "PiP restores previous scissor");
        state.disable();
        try (var scope = NativeGuiClip.begin(new Matrix4f())) {
            NativeGuiClip.push(-4, 5, 20, 30, 0);
            NativeGuiClip.push(2, 2, 30, 10, 3);
            var clip = NativeGuiClip.scissor(NativeGuiClip.snapshot().shapes(), 2, 2, 200, 100);
            check(clip.enabled() && clip.x() == 4 && clip.y() == 76, "scaled PiP scissor origin");
            check(clip.width() == 28 && clip.height() == 14, "nested scissor bounds");
            NativeGuiClip.push(120, 70, 5, 5, 0);
            clip = NativeGuiClip.scissor(NativeGuiClip.snapshot().shapes(), 2, 2, 200, 100);
            check(clip.enabled() && clip.width() == 0 && clip.height() == 0, "empty scissor remains enabled");
        }
        try (var scope = NativeGuiClip.begin(new Matrix4f().translate(100, 0, 0))) {
            NativeGuiClip.push(2, 2, 6, 6, 0);
            saved = NativeGuiClip.snapshot();
            NativeGuiClip.pop();
        }
        Output o = new Output();
        var c = saved.wrap(o, PrimitiveTopology.QUADS);
        quad(c, 100);
        c.finish();
        check(!o.vertices.isEmpty(), "deferred snapshot retained");
        for (float[] v : o.vertices) {
            check(v[0] >= 102 - 0.001 && v[0] <= 108.001 && v[1] >= 1.999 && v[1] <= 8.001, "PiP rectangle bounds");
            check(Math.abs(v[3] - (v[0] - 100) / 10) < 0.001, "UV interpolation");
            check(Math.abs(v[5] - v[3] * 200) <= 1, "alpha interpolation");
        }
        try (var scope = NativeGuiClip.begin(new Matrix4f())) {
            NativeGuiClip.push(0, 0, 10, 10, 3);
            NativeGuiClip.push(0, 0, 5, 10, 0);
            o = new Output();
            c = NativeGuiClip.snapshot().wrap(o, PrimitiveTopology.QUADS);
            quad(c, 0);
            c.finish();
            check(!o.vertices.isEmpty(), "rounded mask draws");
            for (float[] v : o.vertices) {
                check(v[0] <= 5.001, "nested mask");
                if (v[0] < 3 && v[1] < 3) check(Math.hypot(v[0] - 3, v[1] - 3) <= 3.001, "round corner");
            }
            NativeGuiClip.pop();
            NativeGuiClip.pop();
            NativeGuiClip.push(0, 0, 0, 10, 0);
            o = new Output();
            c = NativeGuiClip.snapshot().wrap(o, PrimitiveTopology.QUADS);
            quad(c, 0);
            c.finish();
            check(o.vertices.isEmpty(), "empty mask");
        }
        {
            var pipeline =
                    RenderPipeline.builder()
                            .withLocation(Identifier.fromNamespaceAndPath("armourers_workshop", "test/strip"))
                            .withVertexShader("core/gui")
                            .withFragmentShader("core/gui")
                            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                            .withPrimitiveTopology(PrimitiveTopology.TRIANGLE_STRIP)
                            .withColorTargetState(
                                    new ColorTargetState(BlendFunction.TRANSLUCENT))
                            .build();
            var original = RenderType.create(
                    "clip-test", RenderSetup.builder(pipeline).createRenderSetup());
            var split = NativeGuiRenderTypes.independent(original);
            check(split.primitiveTopology() == PrimitiveTopology.TRIANGLES, "connected topology converted");
            check(split.pipeline().getColorTargetState().equals(pipeline.getColorTargetState()), "alpha blend state retained");
            check(split.format() == original.format(), "vertex format retained");
        }
        try (var scope = NativeGuiClip.begin(new Matrix4f())) {
            NativeGuiClip.push(0, 0, 10, 10, 0);
            var lines = new Output();
            var strip = NativeGuiClip.snapshot().wrap(lines, PrimitiveTopology.DEBUG_LINE_STRIP);
            strip.addVertex(-1, 3, 0).setUv(0, 0);
            strip.addVertex(11, 3, 0).setUv(1, 0);
            strip.addVertex(11, 7, 0).setUv(1, 1);
            strip.addVertex(-1, 7, 0).setUv(0, 1);
            strip.finish();
            check(lines.vertices.size() == 4, "clipped line strip excludes disconnected side");
            check(lines.vertices.get(0)[0] == 0 && lines.vertices.get(1)[0] == 10, "first clipped segment");
            check(lines.vertices.get(2)[0] == 10 && lines.vertices.get(3)[0] == 0, "reversed clipped segment");
        }
        System.out.println("PASS: native scissor, deferred masks, line strips, UV and alpha interpolation");
    }
}
