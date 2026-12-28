package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

public class SkinMeshTest {
    public static void main(String[] args) {
        testOrder(PrimitiveTopology.TRIANGLES, new int[]{3,4,5,0,1,2});
        testOrder(PrimitiveTopology.QUADS, new int[]{4,5,6,6,7,4,0,1,2,2,3,0});

        checkScissorChanges();
        compareOrderWithMinecraft();
        checkSharedDepthBytes();
        checkIndexWidth(16_384, IndexType.SHORT);
        checkIndexWidth(16_385, IndexType.INT);
        var pending = new CompletableFuture<MeshData>();
        var entry = new SkinMeshCache.Entry(false, pending);
        check(!entry.ready() && entry.prepare() == null, "pending work must not block the render thread");
        entry.close();
        check(!pending.complete(new MeshData(null, 1, null)) && entry.prepare() == null, "late completion after eviction");
        var empty = new SkinMeshCache.Entry(false, CompletableFuture.completedFuture(null));
        check(empty.prepare() == null && !empty.ready(), "empty geometry stays cached without a GPU allocation");

        var outline = SkinFeatureRenderer.pipeline(RenderPipelines.OUTLINE_CULL, true);
        check(outline.getVertexFormatBinding(0) == DefaultVertexFormat.ENTITY, "outline reuses ENTITY vertices");
        check(outline.getColorTargetState().equals(RenderPipelines.OUTLINE_CULL.getColorTargetState()), "outline color target");
        var format = outline.getVertexFormatBinding(1);
        check(format != null && format.getStepRate() == 1, "one pose per instance");
        check(format.getVertexSize() == SkinFeatureRenderer.Instance.SIZE, "instance stride");
        check(Arrays.equals(format.getElements().stream().mapToInt(element -> element.offset()).toArray(),
                new int[]{0, 16, 32, 48, 64, 76, 88, 100, 116, 132}), "instance attribute offsets");
        var stack = new PoseStack();
        stack.last().normal().m20(0.75f);
        var data = new SkinFeatureRenderer.Instance(stack.last().copy(), 0xd00070, 0xa0006, 0xff0080ff, 0.25f, 2);
        stack.translate(1, 2, 3);
        var buffer = ByteBuffer.allocateDirect(SkinFeatureRenderer.Instance.SIZE).order(ByteOrder.nativeOrder());
        data.write(buffer);
        check(!buffer.hasRemaining() && buffer.getFloat(88) == 0.75f, "normal columns and packed stride");
        check(buffer.getFloat(48) == 0 && buffer.getFloat(64) == 1, "copied pose and normal");
        check(buffer.getInt(100) == 112 && buffer.getInt(104) == 208, "packed light");
        check(buffer.getInt(108) == 6 && buffer.getInt(112) == 10, "packed overlay");
        check(buffer.getFloat(124) == 1 && buffer.getFloat(132) == 0.25f && buffer.getFloat(136) == 2, "outline and animation");
    }

    private static void checkScissorChanges() {
        var off = new ScissorState();
        var first = new ScissorState();
        first.enable(1, 2, 3, 4);
        var other = new ScissorState(first);
        check(!SkinFeatureRenderer.sameClip(null, off), "first binding of a new pass");
        check(SkinFeatureRenderer.sameClip(first, other), "copied clip");
        other.enable(1, 2, 3, 5);
        check(!SkinFeatureRenderer.sameClip(first, other), "clip resized");
        check(!SkinFeatureRenderer.sameClip(first, off), "clip disabled");
        other.disable();
        check(SkinFeatureRenderer.sameClip(other, off), "disabled clips ignore stale dimensions");
    }

    private static void compareOrderWithMinecraft() {
        var random = new Random(262);
        var sorter = new SkinFaceSorter();
        var pose = new Matrix4f().rotateY(0.61f).translate(7, -2, 3);
        var point = new org.joml.Vector3f();
        for (var order : new VertexSorting[]{VertexSorting.ORTHOGRAPHIC_Z, VertexSorting.DISTANCE_TO_ORIGIN,
                VertexSorting.byDistance(8, 1, 2)}) {
            for (int n : new int[]{4097, 128, 7, 1024}) {
                var local = new CompactVectorArray(n);
                var transformed = new CompactVectorArray(n);
                for (int i = 0; i < n; i++) {
                    // Deliberately repeat depths. Equal keys must keep the original face order.
                    local.set(i, random.nextInt(12), random.nextInt(9), random.nextInt(8));
                    transformed.set(i, pose.transformPosition(local.get(i, point)));
                }
                var sorted = sorter.sort(local, pose, order);
                check(Arrays.equals(order.sort(transformed), Arrays.copyOf(sorted, n)), "face order changed");
            }
        }
    }

    private static void checkSharedDepthBytes() {
        var sorter = new SkinFaceSorter();
        var pose = new Matrix4f();
        var sorting = VertexSorting.ORTHOGRAPHIC_Z;
        // Reuse scratch across odd, even and zero passes. Include gaps between varying bytes.
        for (int mask : new int[]{0xff, 0, 0xff00, 0x7f00ff, 0x7fffff, 0x01000000, 0x017fffff}) {
            var centers = new CompactVectorArray(513);
            for (int i = 0; i < centers.size(); i++) {
                int bits = 0x3e000000 | ((i * 0x01030507) & mask);
                centers.set(i, 0, 0, Float.intBitsToFloat(bits));
            }
            var expected = sorting.sort(centers);
            var actual = sorter.sort(centers, pose, sorting);
            check(Arrays.equals(expected, Arrays.copyOf(actual, centers.size())),
                    "unstable depth order for mask " + Integer.toHexString(mask));
        }
    }

    private static void checkIndexWidth(int quads, IndexType expected) {
        var centers = new CompactVectorArray(quads);
        centers.set(quads - 1, 0, 0, -2);
        var mesh = new SkinMesh(null, PrimitiveTopology.QUADS, quads * 6, centers);
        check(mesh.indexType() == expected, "wrong local index width");
        var bytes = ByteBuffer.allocate(mesh.indexCount() * expected.bytes);
        mesh.sort(new SkinFaceSorter(), new Matrix4f(), VertexSorting.ORTHOGRAPHIC_Z, bytes);
        int largest = expected == IndexType.SHORT ? Short.toUnsignedInt(bytes.getShort(8)) : bytes.getInt(16);
        check(largest == quads * 4 - 1, "index truncated");
    }

    private static void testOrder(PrimitiveTopology topology, int[] expected) {
        int size = topology.primitiveLength;
        var vertices = ByteBuffer.allocate(2 * size * 16).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 2 * size; i++) {
            vertices.putFloat(0).putFloat(0).putFloat(i < size ? -1 : -8).putInt(0);
        }
        var centers = SkinMesh.centers(vertices.flip(), 16, size);
        var mesh = new SkinMesh(null, topology, expected.length, centers);
        var indices = ByteBuffer.allocate(expected.length * Short.BYTES);
        mesh.sort(new SkinFaceSorter(), new Matrix4f(), VertexSorting.DISTANCE_TO_ORIGIN, indices);
        for (int i = 0; i < expected.length; i++) {
            check(indices.getShort(2 * i) == expected[i], "far face first for " + topology);
        }
        mesh.sort(new SkinFaceSorter(), new Matrix4f().translate(0, 0, 10), VertexSorting.DISTANCE_TO_ORIGIN, indices.clear());
        check(indices.getShort(0) == 0 && centers.getZ(0) == -1, "sort changes with the pose and preserves local centers");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
