package moe.plushie.armourers_workshop.core.client.render.element;

/** Optional render-thread counters. The benchmark attaches one sample for one dispatcher frame. */
final class SkinFrameStats {
    static SkinFrameStats active;

    int requests, misses, pending, draws, vertices, passes;
    long vertexBytes, indexBytes, uniformBytes;
}
