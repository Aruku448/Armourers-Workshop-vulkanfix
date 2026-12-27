package moe.plushie.armourers_workshop.compat.client.renderer.rendertype;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.platform.PolygonMode;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import moe.plushie.armourers_workshop.api.core.IResourceKey;
import moe.plushie.armourers_workshop.compat.client.renderer.vertex.AbstractVertexFormat;
import moe.plushie.armourers_workshop.compat.extensions.com.mojang.blaze3d.pipeline.RenderPipeline.BuilderExt;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderType;
import moe.plushie.armourers_workshop.core.client.other.SkinVertexFormat;
import moe.plushie.armourers_workshop.core.data.DataContainer;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class AbstractRenderTypeBuilder extends SkinRenderType.Builder {

    // Textures belong to RenderSetup. All textures with the same GPU state can share one pipeline.
    private static final Map<PipelineState, RenderPipeline> PIPELINES = new ConcurrentHashMap<>();

    private final RenderPipeline parent;
    private final PrimitiveTopology topology;
    private Optional<BlendFunction> blend;
    private int writeMask;
    private CompareOp depthTest;
    private boolean writeDepth;
    private float depthBiasScale;
    private float depthBiasConstant;
    private PolygonMode polygonMode = PolygonMode.FILL;
    private boolean cull;
    private boolean emissive;
    private boolean useLightmap;
    private boolean useOverlay;
    private boolean affectsOutline;
    private boolean affectsCrumbling;
    private boolean sortOnUpload;
    private Identifier texture;
    private boolean blur;
    private boolean mipmap;
    private OutputTarget outputTarget = OutputTarget.MAIN_TARGET;

    private AbstractRenderTypeBuilder(RenderPipeline parent, PrimitiveTopology topology) {
        this.parent = parent;
        this.topology = topology;
        var color = parent.getColorTargetState();
        blend = color.blendFunction();
        writeMask = color.writeMask();
        var depth = parent.getDepthStencilState();
        if (depth != null) {
            depthTest = depth.depthTest();
            writeDepth = depth.writeDepth();
            depthBiasScale = depth.depthBiasScaleFactor();
            depthBiasConstant = depth.depthBiasConstant();
        }
    }

    public static SkinRenderType create(RenderType type) {
        return DataContainer.of(type, it -> new Wrapper(it, it.pipeline().getLocation().toString()));
    }

    public static SkinRenderType.Builder create(SkinVertexFormat format) {
        return switch (format) {
            // World-space guide lines test the scene depth. Highlighted lines opt out explicitly.
            case LINE -> new AbstractRenderTypeBuilder(RenderPipelines.DEBUG_QUADS, PrimitiveTopology.DEBUG_LINES);
            case LINE_STRIP -> new AbstractRenderTypeBuilder(RenderPipelines.DEBUG_QUADS, PrimitiveTopology.DEBUG_LINE_STRIP);
            case BLIT_MASK -> new AbstractRenderTypeBuilder(RenderPipelines.GUI, PrimitiveTopology.TRIANGLES);
            case GUI_COLOR -> new AbstractRenderTypeBuilder(RenderPipelines.GUI, PrimitiveTopology.QUADS);
            case BLIT_TEXTURED, GUI_TEXTURED -> new AbstractRenderTypeBuilder(RenderPipelines.GUI_TEXTURED, PrimitiveTopology.QUADS);
            case ENTITY_ALPHA -> new AbstractRenderTypeBuilder(RenderPipelines.ENTITY_SHADOW, PrimitiveTopology.QUADS);
            case BLOCK, SKIN_BLOCK_FACE_SOLID -> entity(RenderPipelines.ENTITY_SOLID, PrimitiveTopology.QUADS);
            case SKIN_BLOCK_FACE_EMISSIVE -> entity(RenderPipelines.ENTITY_SOLID, PrimitiveTopology.QUADS).emissive();
            case BLOCK_CUTOUT, ENTITY_CUTOUT, ENTITY_CUTOUT_NO_CULL, SKIN_CUBE_FACE_SOLID, SKIN_PARTICLE_CUTOUT ->
                    entity(RenderPipelines.ENTITY_CUTOUT, PrimitiveTopology.QUADS);
            case SKIN_CUBE_FACE_EMISSIVE, SKIN_PARTICLE_CUTOUT_EMISSIVE -> entity(RenderPipelines.ENTITY_CUTOUT, PrimitiveTopology.QUADS).emissive();
            case ENTITY_TRANSLUCENT, SKIN_BLOCK_FACE_TRANSLUCENT, SKIN_CUBE_FACE_TRANSLUCENT ->
                    entity(RenderPipelines.ENTITY_TRANSLUCENT, PrimitiveTopology.QUADS);
            case SKIN_BLOCK_FACE_TRANSLUCENT_EMISSIVE, SKIN_CUBE_FACE_TRANSLUCENT_EMISSIVE ->
                    entity(RenderPipelines.ENTITY_TRANSLUCENT, PrimitiveTopology.QUADS).emissive();
            case SKIN_MESH_FACE_SOLID -> entity(RenderPipelines.ENTITY_CUTOUT, PrimitiveTopology.TRIANGLES);
            case SKIN_MESH_FACE_EMISSIVE -> entity(RenderPipelines.ENTITY_CUTOUT, PrimitiveTopology.TRIANGLES).emissive();
            case SKIN_MESH_FACE_TRANSLUCENT -> entity(RenderPipelines.ENTITY_TRANSLUCENT, PrimitiveTopology.TRIANGLES);
            case SKIN_MESH_FACE_TRANSLUCENT_EMISSIVE -> entity(RenderPipelines.ENTITY_TRANSLUCENT, PrimitiveTopology.TRIANGLES).emissive();
        };
    }

    private static SkinRenderType.Builder entity(RenderPipeline pipeline, PrimitiveTopology topology) {
        return new AbstractRenderTypeBuilder(pipeline, topology).overlay().lightmap();
    }

    @Override
    public SkinRenderType.Builder texture(IResourceKey texture, boolean blur, boolean mipmap) {
        this.texture = texture.get();
        this.blur = blur;
        this.mipmap = mipmap;
        return super.texture(texture, blur, mipmap);
    }

    @Override
    public SkinRenderType.Builder target(SkinRenderType.Target target) {
        outputTarget = switch (target) {
            case MAIN, TRANSLUCENT -> OutputTarget.MAIN_TARGET;
            case OUTLINE -> OutputTarget.OUTLINE_TARGET;
            case CLOUDS, WEATHER -> OutputTarget.WEATHER_TARGET;
            case PARTICLES, ITEM_ENTITY -> OutputTarget.ITEM_ENTITY_TARGET;
        };
        return this;
    }

    @Override
    public SkinRenderType.Builder blend(SkinRenderType.BlendMode mode) {
        blend = switch (mode) {
            case NONE, NORMAL -> Optional.empty();
            case LIGHTNING -> Optional.of(BlendFunction.LIGHTNING);
            case GLINT -> Optional.of(BlendFunction.GLINT);
            case OVERLAY -> Optional.of(BlendFunction.OVERLAY);
            case TRANSLUCENT -> Optional.of(BlendFunction.TRANSLUCENT);
            case TRANSLUCENT_PREMULTIPLIED_ALPHA -> Optional.of(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA);
            case ADDITIVE -> Optional.of(BlendFunction.ADDITIVE);
            case INVERT -> Optional.of(BlendFunction.INVERT);
        };
        return super.blend(mode);
    }

    @Override
    public SkinRenderType.Builder colorWrite(boolean color, boolean alpha) {
        writeMask = (color ? ColorTargetState.WRITE_COLOR : 0) | (alpha ? ColorTargetState.WRITE_ALPHA : 0);
        return this;
    }

    @Override
    public SkinRenderType.Builder depthWrite(boolean flag) {
        writeDepth = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder depthTest(SkinRenderType.DepthTestMode mode) {
        // 26.2 clears depth to zero, so closer fragments have a larger depth.
        depthTest = switch (mode) {
            case NO_DEPTH_TEST -> CompareOp.ALWAYS_PASS;
            case EQUAL_DEPTH_TEST -> CompareOp.EQUAL;
            case LEQUAL_DEPTH_TEST -> CompareOp.GREATER_THAN_OR_EQUAL;
            case LESS_DEPTH_TEST -> CompareOp.GREATER_THAN;
            case GREATER_DEPTH_TEST -> CompareOp.LESS_THAN;
        };
        return this;
    }

    @Override
    public SkinRenderType.Builder polygonMode(SkinRenderType.PolygonMode mode) {
        polygonMode = mode == SkinRenderType.PolygonMode.WIREFRAME ? PolygonMode.WIREFRAME : PolygonMode.FILL;
        return this;
    }

    @Override
    public SkinRenderType.Builder polygonOffset(float factor, float units) {
        depthBiasScale = -factor;
        depthBiasConstant = -units;
        return this;
    }

    @Override
    public SkinRenderType.Builder stroke(float width) {
        polygonMode = PolygonMode.WIREFRAME;
        return this;
    }

    @Override
    public SkinRenderType.Builder cull(boolean flag) {
        cull = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder lightmap(boolean flag) {
        useLightmap = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder emissive(boolean flag) {
        emissive = flag;
        return super.emissive(flag);
    }

    @Override
    public SkinRenderType.Builder overlay(boolean flag) {
        useOverlay = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder outline(boolean flag) {
        affectsOutline = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder crumbling(boolean flag) {
        affectsCrumbling = flag;
        return this;
    }

    @Override
    public SkinRenderType.Builder sortOnUpload(boolean flag) {
        sortOnUpload = flag;
        return this;
    }

    @Override
    protected SkinRenderType create(String registryName) {
        var pipeline = createPipeline(registryName);
        var setup = RenderSetup.builder(pipeline).setOutputTarget(outputTarget);
        if (texture != null) {
            if (blur || mipmap) {
                var filter = blur ? FilterMode.LINEAR : FilterMode.NEAREST;
                boolean useMipmaps = mipmap;
                setup.withTexture("Sampler0", texture, () -> RenderSystem.getSamplerCache().getRepeat(filter, useMipmaps));
            } else {
                setup.withTexture("Sampler0", texture);
            }
        }
        if (useLightmap && !emissive && parent != RenderPipelines.ENTITY_SHADOW) {
            setup.useLightmap();
        }
        if (useOverlay && parent != RenderPipelines.ENTITY_SHADOW) {
            setup.useOverlay();
        }
        if (affectsOutline) {
            setup.setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE);
        }
        if (affectsCrumbling) {
            setup.affectsCrumbling();
        }
        if (sortOnUpload && topology == PrimitiveTopology.QUADS) {
            setup.sortOnUpload();
        }
        var type = RenderType.create(registryName, setup.createRenderSetup());
        var wrapper = DataContainer.of(type, it -> new Wrapper(it, registryName));
        if (affectsOutline && texture != null && topology == PrimitiveTopology.TRIANGLES) {
            wrapper.useMeshOutline(texture, cull);
        }
        return wrapper;
    }

    RenderPipeline createPipeline(String registryName) {
        DepthStencilState depth = null;
        if (depthTest != null || writeDepth) {
            var compare = depthTest == null ? CompareOp.ALWAYS_PASS : depthTest;
            depth = new DepthStencilState(compare, writeDepth, depthBiasScale, depthBiasConstant);
        }
        var color = new ColorTargetState(blend, parent.getColorTargetState().format(), writeMask);
        var state = new PipelineState(parent, topology, color, depth, polygonMode, cull, emissive);
        return PIPELINES.computeIfAbsent(state, key -> key.build(registryName));
    }

    private record PipelineState(RenderPipeline parent, PrimitiveTopology topology, ColorTargetState color, DepthStencilState depth,
                                 PolygonMode polygonMode, boolean cull, boolean emissive) {

        RenderPipeline build(String name) {
            RenderPipeline.Builder builder;
            if (emissive) {
                // PER_FACE_LIGHTING would override NO_CARDINAL_LIGHTING in the vanilla entity shader.
                builder = RenderPipeline.builder(RenderPipelines.ENTITY_EMISSIVE_SNIPPET)
                        .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
                        .withShaderDefine("NO_CARDINAL_LIGHTING");
                if (parent != RenderPipelines.ENTITY_SOLID) {
                    builder.withShaderDefine("ALPHA_CUTOUT", 0.1f);
                }
            } else {
                builder = BuilderExt.builder(RenderPipeline.class, parent);
            }
            return builder.withLocation(Identifier.parse(name.replace(":rendertype/", ":pipeline/")))
                    .withPrimitiveTopology(topology)
                    .withCull(cull)
                    .withPolygonMode(polygonMode)
                    .withColorTargetState(color)
                    .withDepthStencilState(Optional.ofNullable(depth))
                    .build();
        }
    }

    private static class Wrapper extends SkinRenderType {

        private final RenderType impl;

        private Wrapper(RenderType type, String name) {
            impl = type;
            format = AbstractVertexFormat.create(type.format(), type.primitiveTopology());
            outline = type.outline().map(AbstractRenderType::wrap);
            isOutline = type.isOutline();
            this.name = name;
            bufferSize = RenderType.TRANSIENT_BUFFER_SIZE;
        }

        private void useMeshOutline(Identifier texture, boolean cull) {
            // Vanilla outlines use quads. Indexed mesh faces must keep their triangle topology.
            var parent = cull ? RenderPipelines.OUTLINE_CULL : RenderPipelines.OUTLINE_NO_CULL;
            var state = new PipelineState(parent, PrimitiveTopology.TRIANGLES, parent.getColorTargetState(),
                    parent.getDepthStencilState(), parent.getPolygonMode(), cull, false);
            var pipeline = PIPELINES.computeIfAbsent(state, key -> key.build("armourers_workshop:rendertype/mesh_outline" + (cull ? "_cull" : "")));
            var setup = RenderSetup.builder(pipeline)
                    .withTexture("Sampler0", texture)
                    .setOutputTarget(OutputTarget.OUTLINE_TARGET)
                    .setOutline(RenderSetup.OutlineProperty.IS_OUTLINE)
                    .createRenderSetup();
            outline = Optional.of(AbstractRenderType.wrap(RenderType.create("aw_mesh_outline", setup)));
        }

        @Override
        public RenderType get() {
            return impl;
        }
    }
}
