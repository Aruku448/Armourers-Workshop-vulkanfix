package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.Arrays;

/** Render-thread scratch for stable back-to-front sorting. Only the first centers.size() entries are valid. */
final class SkinFaceSorter {
    private final Vector3f point = new Vector3f();
    private final int[] counts = new int[256];
    private int[] keys = new int[0], order = new int[0], scratch = new int[0];

    int[] sort(CompactVectorArray centers, Matrix4fc pose, VertexSorting sorting) {
        int n = centers.size();
        boolean ortho = sorting == VertexSorting.ORTHOGRAPHIC_Z;
        if (n < 128 || (!ortho && sorting != VertexSorting.DISTANCE_TO_ORIGIN)) {
            var transformed = new CompactVectorArray(n);
            for (int i = 0; i < n; i++) transformed.set(i, pose.transformPosition(centers.get(i, point)));
            return sorting.sort(transformed);
        }
        if (order.length < n) {
            keys = new int[n];
            order = new int[n];
            scratch = new int[n];
        }
        int varying = 0;
        for (int i = 0; i < n; i++) {
            pose.transformPosition(centers.get(i, point));
            float depth = ortho ? -point.z : point.distanceSquared(0, 0, 0);
            // Descending Float.compare order encoded as ascending unsigned bits, including signed zero.
            int bits = Float.floatToIntBits(depth);
            keys[i] = bits ^ (~(bits >> 31) & Integer.MAX_VALUE);
            varying |= keys[i] ^ keys[0];
            order[i] = i;
        }
        // Stable byte passes preserve the original order of coplanar faces.
        for (int shift = 0; shift < 32; shift += 8) {
            // A byte shared by the whole mesh cannot change a stable sort.
            if ((varying & (255 << shift)) == 0) continue;
            Arrays.fill(counts, 0);
            for (int i = 0; i < n; i++) counts[(keys[i] >>> shift) & 255]++;
            int offset = 0;
            for (int i = 0; i < counts.length; i++) {
                int size = counts[i];
                counts[i] = offset;
                offset += size;
            }
            for (int i = 0; i < n; i++) {
                int face = order[i];
                scratch[counts[(keys[face] >>> shift) & 255]++] = face;
            }
            var tmp = order;
            order = scratch;
            scratch = tmp;
        }
        return order;
    }
}
