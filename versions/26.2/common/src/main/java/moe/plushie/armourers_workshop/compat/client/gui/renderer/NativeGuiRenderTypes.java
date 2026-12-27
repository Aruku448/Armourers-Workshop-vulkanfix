package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import moe.plushie.armourers_workshop.compat.extensions.com.mojang.blaze3d.pipeline.RenderPipeline.BuilderExt;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.WeakHashMap;

/** Splitting a strip or fan at a rounded boundary must not reconnect the resulting pieces. */
final class NativeGuiRenderTypes {
    private static final Map<RenderType, RenderType> INDEPENDENT = new WeakHashMap<>();

    private NativeGuiRenderTypes() {
    }

    static RenderType independent(RenderType original) {
        var topology = switch (original.primitiveTopology()) {
            case TRIANGLE_FAN, TRIANGLE_STRIP -> PrimitiveTopology.TRIANGLES;
            case DEBUG_LINE_STRIP -> PrimitiveTopology.DEBUG_LINES;
            default -> null;
        };
        if (topology == null) {
            return original;
        }
        return INDEPENDENT.computeIfAbsent(original, type -> copy(type, topology));
    }

    private static RenderType copy(RenderType type, PrimitiveTopology topology) {
        var source = type.pipeline().getLocation();
        var location = Identifier.fromNamespaceAndPath("armourers_workshop", "pipeline/clipped/" + source.getNamespace() + "/" + source.getPath());
        var pipeline = BuilderExt.builder(RenderPipeline.class, type.pipeline()).withLocation(location).withPrimitiveTopology(topology).build();
        var state = type.state;
        var builder = RenderSetup.builder(pipeline)
                .setOutputTarget(type.outputTarget())
                .setTextureTransform(state.textureTransform)
                .setLayeringTransform(state.layeringTransform)
                .setOutline(state.outlineProperty);
        state.textures.forEach((name, texture) -> builder.withTexture(name, texture.location(), texture.sampler()));
        if (state.useLightmap) builder.useLightmap();
        if (state.useOverlay) builder.useOverlay();
        if (type.affectsCrumbling()) builder.affectsCrumbling();
        if (type.sortOnUpload()) builder.sortOnUpload();
        return RenderType.create("aw_clipped/" + source, builder.createRenderSetup());
    }
}
