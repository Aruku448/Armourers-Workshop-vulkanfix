package moe.plushie.armourers_workshop.compat.client.renderer.rendertype;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractBufferBuilder;
import moe.plushie.armourers_workshop.compat.extensions.com.mojang.blaze3d.pipeline.RenderPipeline.BuilderExt;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderType;
import moe.plushie.armourers_workshop.core.client.other.SkinVertexFormat;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

import java.util.Objects;

public final class NativeGuiDepthTest {

    public static void main(String[] args) {
        var gui = pipeline(SkinVertexFormat.GUI_COLOR);
        check(Objects.equals(gui.getDepthStencilState(), RenderPipelines.GUI.getDepthStencilState()), "GUI depth state");
        var entity = pipeline(SkinVertexFormat.ENTITY_CUTOUT);
        check(entity.getDepthStencilState().depthTest() == CompareOp.GREATER_THAN_OR_EQUAL, "reversed depth");
        check(entity.getDepthStencilState().writeDepth(), "entity depth write");

        var lines = pipeline(SkinVertexFormat.LINE);
        check(lines.getPrimitiveTopology() == PrimitiveTopology.DEBUG_LINES, "guide line topology");
        check(lines.getDepthStencilState().depthTest() == CompareOp.GREATER_THAN_OR_EQUAL, "guide lines respect scene depth");
        check(!lines.getDepthStencilState().writeDepth(), "guide lines preserve scene depth");
        var highlighted = builder(SkinVertexFormat.LINE);
        highlighted.depthTest(SkinRenderType.DepthTestMode.NO_DEPTH_TEST);
        var highlight = highlighted.createPipeline("armourers_workshop:rendertype/test_highlight");
        check(highlight.getDepthStencilState().depthTest() == CompareOp.ALWAYS_PASS, "highlight visibility");

        var biased = builder(SkinVertexFormat.BLOCK);
        biased.depthTest(SkinRenderType.DepthTestMode.LESS_DEPTH_TEST).polygonOffset(-1, -10);
        var depth = biased.createPipeline("armourers_workshop:rendertype/test_bias").getDepthStencilState();
        check(depth.depthTest() == CompareOp.GREATER_THAN, "reversed comparison");
        check(depth.depthBiasScaleFactor() == 1 && depth.depthBiasConstant() == 10, "reversed depth bias");

        var mask = builder(SkinVertexFormat.BLIT_MASK);
        mask.colorWrite(false);
        var masked = mask.createPipeline("armourers_workshop:rendertype/test_mask");
        var cloned = BuilderExt.builder(RenderPipeline.class, masked).build();
        check(cloned.getColorTargetState().writeMask() == ColorTargetState.WRITE_NONE, "clipped pipeline lost write mask");
        check(cloned.getBindGroupLayouts().equals(masked.getBindGroupLayouts()), "clipped pipeline lost bindings");

        var mesh = pipeline(SkinVertexFormat.SKIN_MESH_FACE_TRANSLUCENT_EMISSIVE);
        check(mesh.getPrimitiveTopology() == PrimitiveTopology.TRIANGLES, "mesh topology");
        check(mesh.getVertexFormatBinding(0) == DefaultVertexFormat.ENTITY, "mesh layout");
        check(mesh.getColorTargetState().blendFunction().orElseThrow().equals(BlendFunction.TRANSLUCENT), "mesh blending");
        var flags = mesh.getShaderDefines().flags();
        check(flags.contains("EMISSIVE") && flags.contains("NO_CARDINAL_LIGHTING") && !flags.contains("PER_FACE_LIGHTING"), "emissive lighting");
        check(mesh.getShaderDefines().values().containsKey("ALPHA_CUTOUT"), "mesh cutout");
        check(pipeline(SkinVertexFormat.SKIN_MESH_FACE_TRANSLUCENT_EMISSIVE) == mesh, "pipeline reuse");
        checkMeshLifetime(mesh);
        System.out.println("PASS: native AW depth, clipping state, emissive pipelines and mesh lifetime");
    }

    private static void checkMeshLifetime(RenderPipeline pipeline) {
        var type = RenderType.create("mesh_test", RenderSetup.builder(pipeline).createRenderSetup());
        var material = new SkinRenderType() {
            @Override
            public RenderType get() {
                return type;
            }
        };
        MeshData mesh;
        try (var builder = new AbstractBufferBuilder(256)) {
            builder.begin(material);
            check(builder.endOrNull() == null, "empty mesh");
            builder.begin(material);
            for (int i = 0; i < 3; ++i) {
                builder.vertex(1.5f, i, 0, -1, 0, 0, 0, 0, 0, 0, 1);
            }
            mesh = builder.end();
        }
        check(mesh.vertexCount() == 3, "mesh vertex count");
        check(mesh.bytes().isDirect(), "upload needs a direct buffer");
        check(mesh.bytes().remaining() == 3 * DefaultVertexFormat.ENTITY.getVertexSize(), "mesh byte count");
        check(mesh.bytes().getFloat(0) == 1.5f, "vertex memory after builder close");
    }

    private static AbstractRenderTypeBuilder builder(SkinVertexFormat format) {
        return (AbstractRenderTypeBuilder) AbstractRenderTypeBuilder.create(format);
    }

    private static RenderPipeline pipeline(SkinVertexFormat format) {
        return builder(format).createPipeline("armourers_workshop:rendertype/test_" + format.ordinal());
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
