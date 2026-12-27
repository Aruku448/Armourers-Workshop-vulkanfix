package moe.plushie.armourers_workshop.core.client.render.element;

import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.test.AnimatedWeapon;

import java.util.IdentityHashMap;

/** Observe only the bow, excluding the wardrobe, hotbar neighbors and other scene geometry. */
public final class BowMeshes extends SkinFrameStats implements AutoCloseable {
    private final IdentityHashMap<SkinMeshCache.Entry, Integer> meshes = new IdentityHashMap<>();
    private int requested, ready, uploaded, seen;

    public BowMeshes() {
        // An interrupted earlier run can leave the same bow in another hotbar slot.
        SkinMeshCache.clear();
        active = this;
    }

    @Override
    void requested(BakedSkinPart part, SkinMeshCache.Entry entry) {
        int index = AnimatedWeapon.BOW_PARTS.indexOf(part.name());
        if (index < 0) return;
        int bit = 1 << index;
        meshes.put(entry, bit);
        requested |= bit;
        if (entry.ready()) ready |= bit;
    }

    @Override
    void uploaded(SkinMeshCache.Entry entry, long bytes) {
        Integer bit = meshes.get(entry);
        if (bit == null) return;
        if ((seen & bit) != 0) throw new AssertionError("Bow mesh uploaded twice: " + bit);
        seen |= bit;
        uploaded |= bit;
        vertexBytes += bytes;
    }

    public Frame endFrame() {
        var frame = new Frame(requested, ready, uploaded, seen, vertexBytes);
        if (uploaded != 0) System.out.println("AW-WEAR bow upload " + frame);
        requested = ready = uploaded = 0;
        vertexBytes = 0;
        return frame;
    }

    @Override
    public void close() {
        active = null;
    }

    // Low four bits are the bow stages, high four bits are their independently animated gems.
    public record Frame(int requested, int ready, int uploaded, int seen, long bytes) {
        public boolean matches(int previous, int expected) {
            int firstUse = expected & ~previous;
            return requested == 0xff && ready == 0xff && uploaded == firstUse && seen == expected
                    && (firstUse == 0 ? bytes == 0 : bytes > 0);
        }

        public String csv() {
            return requested + "," + ready + "," + uploaded + "," + seen + "," + bytes;
        }
    }
}
