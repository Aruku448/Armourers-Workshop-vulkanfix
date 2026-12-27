package moe.plushie.armourers_workshop.compat.client.renderer.vertex;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import moe.plushie.armourers_workshop.api.client.IBufferBuilder;
import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.core.client.buffer.MeshData;
import org.jetbrains.annotations.Nullable;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class AbstractBufferBuilder extends AbstractVertexConsumer implements IBufferBuilder, AutoCloseable {

    private final int initialCapacity;
    private ByteBufferBuilder storage;
    private BufferBuilder builder;

    public AbstractBufferBuilder(int size) {
        super(null);
        initialCapacity = Math.max(size, 256);
    }

    @Override
    public void begin(IRenderType renderType) {
        if (storage != null) {
            throw new IllegalStateException("A vertex batch is already open");
        }
        var type = renderType.get();
        storage = new ByteBufferBuilder(initialCapacity);
        try {
            builder = new BufferBuilder(storage, type.primitiveTopology(), type.format());
            parent = builder;
        } catch (RuntimeException | Error exception) {
            close();
            throw exception;
        }
    }

    @Override
    public MeshData end() {
        var mesh = endOrNull();
        if (mesh == null) {
            throw new IllegalStateException("No vertices in batch");
        }
        return mesh;
    }

    @Nullable
    public MeshData endOrNull() {
        try (var mesh = bufferBuilder().build()) {
            if (mesh == null) {
                return null;
            }
            var draw = mesh.drawState();
            var format = AbstractVertexFormat.create(draw.format(), draw.primitiveTopology());
            // The renderer can upload the completed batch after its worker has released the native builder.
            var source = mesh.vertexBuffer();
            var owned = ByteBuffer.allocateDirect(source.remaining()).order(ByteOrder.nativeOrder());
            owned.put(source).flip();
            return new MeshData(owned, draw.vertexCount(), format);
        } finally {
            close();
        }
    }

    public BufferBuilder bufferBuilder() {
        if (builder == null) {
            throw new IllegalStateException("No vertex batch is open");
        }
        return builder;
    }

    @Override
    public void close() {
        if (storage != null) {
            parent = null;
            builder = null;
            storage.close();
            storage = null;
        }
    }
}
