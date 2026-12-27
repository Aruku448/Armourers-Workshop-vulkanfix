package moe.plushie.armourers_workshop.compat.client.renderer.vertex;

import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.api.client.IBufferSource;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.client.IVertexConsumer;
import moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClip;
import moe.plushie.armourers_workshop.core.client.texture.SmartTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;

/** Bridges immediate AW drawing to the deferred collector. Vertices already contain the GUI pose. */
public class AbstractBufferSource implements IBufferSource {
    private static final ThreadLocal<SubmitNodeCollector> ACTIVE_COLLECTOR = new ThreadLocal<>();
    private static final SubmitNodeStorage DEFAULT_SUBMITS = new SubmitNodeStorage();
    private static final AbstractBufferSource DEFAULT = create(DEFAULT_SUBMITS);
    private static final AbstractBufferSource OUTLINE = create(DEFAULT_SUBMITS);
    private static final AbstractBufferSource TESSELATOR = create(DEFAULT_SUBMITS);

    private final SubmitNodeCollector target;
    private final PoseStack identity = new PoseStack();
    private final ArrayList<Batch> pending = new ArrayList<>();

    private AbstractBufferSource(SubmitNodeCollector target) {
        this.target = target;
    }

    public static AbstractBufferSource shared() {
        return DEFAULT;
    }

    public static AbstractBufferSource outline() {
        return OUTLINE;
    }

    public static AbstractBufferSource tesselator() {
        return TESSELATOR;
    }

    public static AbstractBufferSource create(int size) {
        return create(DEFAULT_SUBMITS);
    }

    public static AbstractBufferSource create(SubmitNodeCollector collector) {
        return new AbstractBufferSource(collector);
    }

    public static AbstractBufferSource wrap(SubmitNodeCollector collector) {
        return create(collector);
    }

    public static SubmitNodeCollector setActiveCollector(SubmitNodeCollector collector) {
        var previous = ACTIVE_COLLECTOR.get();
        if (collector == null) {
            ACTIVE_COLLECTOR.remove();
        } else {
            ACTIVE_COLLECTOR.set(collector);
        }
        return previous;
    }

    public SubmitNodeCollector collector() {
        var active = ACTIVE_COLLECTOR.get();
        return target == DEFAULT_SUBMITS && active != null ? active : target;
    }

    @Override
    public IVertexConsumer getBuffer(IRenderType type) {
        SmartTextureManager.getInstance().pin(type);
        return batch(type.get()).consumer;
    }

    private Batch batch(RenderType type) {
        if (!pending.isEmpty() && pending.getLast().type == type && type.canConsolidateConsecutiveGeometry()) {
            return pending.getLast();
        }
        var batch = new Batch(type);
        pending.add(batch);
        return batch;
    }

    public void submitText(Font font, PoseStack pose, Iterable<FormattedCharSequence> lines, float x, float y, int color, boolean shadow) {
        // Capture glyph vertices now, while the text pose and font resources still belong to this element.
        var transform = pose.last().pose();
        var visitor = new Font.GlyphVisitor() {
            @Override
            public void acceptRenderable(TextRenderable glyph) {
                var type = glyph.renderType(Font.DisplayMode.NORMAL);
                glyph.render(transform, batch(type).geometry, 0xf000f0, false);
            }
        };
        for (var line : lines) {
            font.prepareText(line, x, y, color, shadow, false, 0).visit(visitor);
            y += font.lineHeight;
        }
    }

    @Override
    public void endBatch() {
        if (pending.isEmpty()) return;
        var collector = collector();
        try {
            for (var batch : pending) {
                if (!batch.geometry.isEmpty()) {
                    NativeGuiClip.submit(collector, identity, batch.type, batch.geometry);
                }
            }
        } finally {
            pending.clear();
        }
        if (collector == DEFAULT_SUBMITS) {
            Minecraft.getInstance().gameRenderer.featureRenderDispatcher().renderAllFeatures(DEFAULT_SUBMITS);
        }
    }

    private static class Batch {
        final RenderType type;
        final NativeGuiClip.Geometry geometry = new NativeGuiClip.Geometry();
        final IVertexConsumer consumer = AbstractVertexConsumer.wrap(geometry);

        Batch(RenderType type) {
            this.type = type;
        }
    }
}
