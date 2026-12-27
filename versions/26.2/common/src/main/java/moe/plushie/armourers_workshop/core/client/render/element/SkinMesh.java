package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.VertexSorting;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import org.joml.Matrix4fc;

import java.nio.ByteBuffer;

/** A material's vertex buffer survives changes of pose, lighting, animation and outline. */
record SkinMesh(GpuBuffer vertices, PrimitiveTopology topology, int indexCount, CompactVectorArray centers) implements AutoCloseable {

    static SkinMesh upload(MeshData data, boolean translucent) {
        var topology = switch (data.format().mode()) {
            case QUADS -> PrimitiveTopology.QUADS;
            case TRIANGLES -> PrimitiveTopology.TRIANGLES;
            default -> throw new IllegalArgumentException("Unsupported skin topology " + data.format().mode());
        };
        var count = topology.indexCount(data.vertexCount());
        var centers = translucent && data.vertexCount() > topology.primitiveLength
                ? centers(data.bytes(), data.format().byteSize(), topology.primitiveLength) : null;
        var vertices = RenderSystem.getDevice().createBuffer(() -> "AW skin vertices", GpuBuffer.USAGE_VERTEX, data.bytes());
        if (SkinFrameStats.active != null) SkinFrameStats.active.vertexBytes += vertices.size();
        return new SkinMesh(vertices, topology, count, centers);
    }

    // DefaultVertexFormat.ENTITY starts with float3 Position. Read it once, before upload.
    static CompactVectorArray centers(ByteBuffer bytes, int stride, int size) {
        var result = new CompactVectorArray(bytes.remaining() / stride / size);
        var offset = bytes.position();
        for (int i = 0; i < result.size(); i++) {
            float x = 0, y = 0, z = 0;
            for (int v = 0; v < size; v++, offset += stride) {
                x += bytes.getFloat(offset);
                y += bytes.getFloat(offset + 4);
                z += bytes.getFloat(offset + 8);
            }
            result.set(i, x / size, y / size, z / size);
        }
        return result;
    }

    IndexType indexType() {
        // Each draw binds its own vertex buffer, so only the highest local index matters.
        return IndexType.least(centers.size() * topology.primitiveLength - 1);
    }

    void sort(SkinFaceSorter sorter, Matrix4fc pose, VertexSorting sorting, ByteBuffer indices) {
        var order = sorter.sort(centers, pose, sorting);
        boolean compact = indexType() == IndexType.SHORT;
        for (int i = 0; i < centers.size(); i++) {
            int first = order[i] * topology.primitiveLength;
            if (compact) {
                indices.putShort((short) first).putShort((short) (first + 1)).putShort((short) (first + 2));
                if (topology == PrimitiveTopology.QUADS) {
                    indices.putShort((short) (first + 2)).putShort((short) (first + 3)).putShort((short) first);
                }
            } else {
                indices.putInt(first).putInt(first + 1).putInt(first + 2);
                if (topology == PrimitiveTopology.QUADS) {
                    indices.putInt(first + 2).putInt(first + 3).putInt(first);
                }
            }
        }
    }

    @Override
    public void close() {
        vertices.close();
    }
}
