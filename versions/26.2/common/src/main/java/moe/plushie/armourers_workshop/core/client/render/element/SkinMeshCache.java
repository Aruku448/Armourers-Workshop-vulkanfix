package moe.plushie.armourers_workshop.core.client.render.element;

import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.core.client.bake.BakedGeometryFace;
import moe.plushie.armourers_workshop.core.client.bake.BakedGeometryQuads.CompressedList;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.buffer.BufferBuilder;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import moe.plushie.armourers_workshop.core.client.texture.LightmapTexture;
import moe.plushie.armourers_workshop.core.client.texture.OverlayTexture;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintScheme;
import moe.plushie.armourers_workshop.core.utils.CacheQueue;
import moe.plushie.armourers_workshop.core.utils.Executors;
import moe.plushie.armourers_workshop.init.ModConfig;
import moe.plushie.armourers_workshop.init.ModLog;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

/** Only the render thread owns entries. Workers return local-space vertices and never enqueue GPU work. */
final class SkinMeshCache {

    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(ModConfig.Client.vertexCompileThreadCount, "AW-SKIN-VB");
    private static final CacheQueue<Key, Entry> MESHES = new CacheQueue<>(Duration.ofSeconds(30), Entry::close);

    private record Key(BakedSkinPart part, IRenderType type, Object requirements) {}

    static Entry request(BakedSkinPart part, IRenderType type, Object requirements, SkinPaintScheme scheme,
                         CompressedList<BakedGeometryFace> quads) {
        var stats = SkinFrameStats.active;
        var entry = MESHES.computeIfAbsent(new Key(part, type, requirements), key -> {
            if (stats != null) stats.misses++;
            var paint = scheme.snapshot();
            return new Entry(type.isTranslucent(), CompletableFuture.supplyAsync(() -> compile(key, paint, quads), WORKERS));
        });
        if (stats != null) stats.requested(part, entry);
        return entry;
    }

    static void clear() {
        MESHES.clearAll();
    }

    private static MeshData compile(Key key, SkinPaintScheme scheme, CompressedList<BakedGeometryFace> quads) {
        try (var builder = new BufferBuilder(key.type(), quads.size())) {
            var stack = new OpenPoseStack();
            quads.forEach((transform, faces) -> {
                stack.pushPose();
                transform.apply(stack);
                faces.forEach(face -> face.render(key.part(), scheme, LightmapTexture.DEFAULT, OverlayTexture.NO_OVERLAY, stack, builder));
                stack.popPose();
            });
            return builder.endOrNull();
        }
    }

    static final class Entry implements AutoCloseable {
        private CompletableFuture<MeshData> pending;
        private SkinMesh uploaded;
        private final boolean translucent;

        Entry(boolean translucent, CompletableFuture<MeshData> pending) {
            this.translucent = translucent;
            this.pending = pending;
        }

        boolean ready() {
            return uploaded != null || (pending != null && pending.isDone());
        }

        SkinMesh prepare() {
            if (pending != null && pending.isDone()) {
                try {
                    var data = pending.join();
                    if (data != null) {
                        uploaded = SkinMesh.upload(data, translucent);
                        var stats = SkinFrameStats.active;
                        if (stats != null) stats.uploaded(this, uploaded.vertices().size());
                    }
                } catch (CompletionException exception) {
                    ModLog.error("Failed to compile skin geometry", exception.getCause());
                } finally {
                    pending = null;
                }
            }
            return uploaded;
        }

        @Override
        public void close() {
            if (pending != null) {
                pending.cancel(false);
                pending = null;
            }
            if (uploaded != null) {
                uploaded.close();
                uploaded = null;
            }
        }
    }
}
