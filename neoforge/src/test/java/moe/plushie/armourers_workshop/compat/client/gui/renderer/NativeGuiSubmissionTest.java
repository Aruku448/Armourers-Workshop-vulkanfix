package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexFormat;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Optional;

import static moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClipTest.check;

public class NativeGuiSubmissionTest {

    record TestType(String name, RenderType get, boolean isTranslucent) implements IRenderType {
        public int ordinal() { return 0; }
        public boolean isEmissive() { return false; }
        public boolean isOutline() { return false; }
        public IVertexFormat format() { throw new UnsupportedOperationException(); }
        public Optional<IRenderType> outline() { return Optional.empty(); }
    }

    static IRenderType type(String name, boolean blend) {
        var pipeline = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("armourers_workshop", name))
                .withVertexShader("core/gui").withFragmentShader("core/gui")
                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR).withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withColorTargetState(new ColorTargetState(blend ? Optional.of(BlendFunction.TRANSLUCENT) : Optional.empty(), GpuFormat.RGBA8_UNORM, 15))
                .build();
        return new TestType(name, RenderType.create(name, RenderSetup.builder(pipeline).createRenderSetup()), blend);
    }

    public static void main(String[] args) {
        var callbacks = new ArrayList<SubmitNodeCollector.CustomGeometryRenderer>();
        var collector = new SubmitNodeStorage() {
            @Override
            public SubmitNodeCollection order(int index) {
                return new SubmitNodeCollection() {
                    @Override
                    public void submitCustomGeometry(PoseStack pose, RenderType type, CustomGeometryRenderer draw) {
                        callbacks.add(draw);
                    }
                };
            }
        };
        try (var scope = NativeGuiClip.begin(new Matrix4f())) {
            NativeGuiClip.push(2, 2, 6, 6, 0);
            var source = AbstractBufferSource.wrap(collector);
            var out = source.getBuffer(type("test/gui", true));
            for (float[] xy : new float[][]{{0, 0}, {10, 0}, {10, 10}, {0, 10}}) {
                out.vertex(xy[0], xy[1], 0).color(100, 150, 200, 128).endVertex();
            }
            source.endBatch();
            NativeGuiClip.pop();
        }
        var output = new NativeGuiClipTest.Output();
        check(callbacks.size() == 1, "one callback for one native draw");
        callbacks.getFirst().render(new PoseStack().last(), output);
        check(!output.vertices.isEmpty(), "background survives deferred batch");
        for (float[] v : output.vertices) {
            check(v[5] == 128, "background alpha remains 128");
            check(v[0] >= 1.999 && v[0] <= 8.001 && v[1] >= 1.999 && v[1] <= 8.001, "batch retains mask after pop");
        }
        System.out.println("PASS: buffer batch preserves background alpha and deferred mask");
    }
}
