package moe.plushie.armourers_workshop.core.client.render.element;

import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;

/** Optional render-thread counters for the benchmark and in-world checks. */
class SkinFrameStats {
    static SkinFrameStats active;

    int requests, misses, pending, draws, vertices, passes;
    long vertexBytes, indexBytes, uniformBytes;

    void requested(BakedSkinPart part, SkinMeshCache.Entry entry) {
        requests++;
        if (!entry.ready()) pending++;
    }

    void uploaded(SkinMeshCache.Entry entry, long bytes) {
        vertexBytes += bytes;
    }
}
