package moe.plushie.armourers_workshop.compat.extensions.com.mojang.blaze3d.pipeline.RenderPipeline;

import com.mojang.blaze3d.pipeline.RenderPipeline;

import manifold.ext.rt.api.Extension;
import manifold.ext.rt.api.ThisClass;

@Extension
public class BuilderExt {

    public static RenderPipeline.Builder builder(@ThisClass Class<?> clazz, RenderPipeline pipeline) {
        var builder = pipeline.toBuilder();
        // NeoForge 26.2.0.84 copies the targets but leaves the active target count at zero.
        // Reapply each binding so build() preserves blending, masks and unused slots.
        var targets = pipeline.getColorTargetStates();
        for (int i = 0; i < targets.length; ++i) {
            if (targets[i] == null) {
                builder.withUnusedColorTargetState(i);
            } else {
                builder.withColorTargetState(i, targets[i]);
            }
        }
        return builder;
    }
}
