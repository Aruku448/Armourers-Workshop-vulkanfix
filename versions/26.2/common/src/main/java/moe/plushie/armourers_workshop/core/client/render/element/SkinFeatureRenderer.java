package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.TranslucentSubmit;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterFeatureRenderersEvent;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class SkinFeatureRenderer implements FeatureRenderer<SkinFeatureRenderer.Draw> {

    private static final FeatureRendererType<Draw> TYPE = FeatureRendererType.create("armourers_workshop:skin");
    // Six ENTITY attributes plus ten per-instance attributes. Matrices occupy one slot per column.
    private static final VertexFormat INSTANCE = VertexFormat.builder(1)
            .addAttribute("SkinPose", GpuFormat.RGBA32_FLOAT, 4)
            .addAttribute("SkinNormal", GpuFormat.RGB32_FLOAT, 3)
            .addAttribute("SkinUV", GpuFormat.RGBA32_SINT)
            .addAttribute("SkinOutline", GpuFormat.RGBA32_FLOAT)
            .addAttribute("SkinParams", GpuFormat.RG32_FLOAT)
            .build();

    private final Map<RenderPipeline, RenderPipeline> pipelines = new IdentityHashMap<>();
    private final List<List<Batch>> groups = new ArrayList<>();
    private final SkinFaceSorter sorter = new SkinFaceSorter();
    private final ByteBufferBuilder indices = new ByteBufferBuilder(4096);
    private final ByteBufferBuilder instances = new ByteBufferBuilder(4096);
    private GpuBuffer sortedIndices, instanceBuffer;
    private Instance lastInstance;
    private int indexBytes, instanceCount;

    @SubscribeEvent
    public static void register(RegisterFeatureRenderersEvent event) {
        event.register(TYPE, new SkinFeatureRenderer());
    }

    @SubscribeEvent
    public static void registerReload(AddClientReloadListenersEvent event) {
        event.addListener(Identifier.fromNamespaceAndPath(ModConstants.MOD_ID, "skin_meshes"),
                (ResourceManagerReloadListener) resources -> SkinPartElement.clearCache());
    }

    record Draw(SkinMeshCache.Entry entry, RenderType type, Instance instance, float distanceToCameraSq) implements TranslucentSubmit {
        @Override
        public FeatureRendererType<Draw> featureType() {
            return TYPE;
        }
    }

    // Packed vertex data in the same order as INSTANCE and shaders/core/skin.vsh.
    record Instance(PoseStack.Pose pose, int light, int overlay, int outline, float offset, float priority) {
        static final int SIZE = INSTANCE.getVertexSize();

        void write(ByteBuffer buffer) {
            pose.pose().get(buffer);
            buffer.position(buffer.position() + 16 * Float.BYTES);
            pose.normal().get(buffer);
            buffer.position(buffer.position() + 9 * Float.BYTES);
            buffer.putInt(light & 65535).putInt(light >>> 16).putInt(overlay & 65535).putInt(overlay >>> 16);
            buffer.putFloat((outline >> 16 & 255) / 255f).putFloat((outline >> 8 & 255) / 255f)
                    .putFloat((outline & 255) / 255f).putFloat((outline >>> 24) / 255f);
            buffer.putFloat(offset).putFloat(priority);
        }
    }

    static RenderPipeline pipeline(RenderPipeline parent, boolean outline) {
        var builder = parent.toBuilder()
                .withLocation(parent.getLocation().withPrefix("aw_skin/"))
                .withColorTargetState(parent.getColorTargetState())
                .withVertexShader(Identifier.fromNamespaceAndPath(ModConstants.MOD_ID, "core/skin"))
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withVertexBinding(1, INSTANCE);
        if (outline) builder.withShaderDefine("AW_OUTLINE");
        return builder.build();
    }

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Draw> submits, boolean strictlyOrdered) {
        var group = new ArrayList<Batch>();
        groups.add(group);
        // The model-view and clip are fixed within this group. Animation lives in each instance.
        // Reuse material preparation without moving draws across intervening parts.
        var materials = new IdentityHashMap<RenderType, PreparedRenderType>(8);
        for (var draw : submits) {
            var mesh = draw.entry.prepare();
            if (mesh == null) continue;

            var type = draw.type;
            // Only join consecutive materials. The dispatcher may have interleaved
            // translucent models with other features in camera-distance order.
            if (group.isEmpty() || group.getLast().type != type) {
                var state = materials.computeIfAbsent(type, RenderType::prepare);
                var pipeline = pipelines.computeIfAbsent(state.pipeline(), parent -> pipeline(parent, type.isOutline()));
                group.add(new Batch(type, pipeline, state, new ArrayList<>()));
            }
            int first = -1;
            if (mesh.centers() != null && !type.isOutline()) {
                // One index upload per dispatcher frame. The same mesh can have several different poses.
                int width = mesh.indexType().bytes;
                first = indexBytes / width;
                int bytes = mesh.indexCount() * width;
                // Pad odd triangle counts so the next draw can switch to 32-bit indices.
                int aligned = (bytes + 3) & ~3;
                var buffer = MemoryUtil.memByteBuffer(indices.reserve(aligned), aligned);
                mesh.sort(sorter, draw.instance.pose.pose(), RenderSystem.getProjectionType().vertexSorting(), buffer);
                if (bytes < aligned) buffer.putShort((short) 0);
                indexBytes += aligned;
            }
            if (!draw.instance.equals(lastInstance)) {
                draw.instance.write(MemoryUtil.memByteBuffer(instances.reserve(Instance.SIZE), Instance.SIZE));
                lastInstance = draw.instance;
                instanceCount++;
            }
            group.getLast().parts.add(new Part(mesh, instanceCount - 1, first));
        }
        if (SkinFrameStats.active != null) {
            SkinFrameStats.active.batches += group.size();
            SkinFrameStats.active.materials += materials.size();
        }
    }

    @Override
    public void finishPrepare(FeatureFrameContext context) {
        if (instanceCount != 0) {
            try (var data = instances.build()) {
                if (SkinFrameStats.active != null) SkinFrameStats.active.instanceBytes += data.byteBuffer().remaining();
                instanceBuffer = RenderSystem.getDevice().createBuffer(() -> "AW skin instances", GpuBuffer.USAGE_VERTEX, data.byteBuffer());
            }
        }
        if (indexBytes != 0) {
            try (var data = indices.build()) {
                if (SkinFrameStats.active != null) SkinFrameStats.active.indexBytes += data.byteBuffer().remaining();
                sortedIndices = RenderSystem.getDevice().createBuffer(() -> "AW translucent indices", GpuBuffer.USAGE_INDEX, data.byteBuffer());
            }
        }
    }

    @Override
    public void executeGroup(FeatureFrameContext context, int groupIndex, List<Draw> submits, boolean strictlyOrdered) {
        var group = groups.get(groupIndex);
        // Never reorder materials or cross a dispatcher group. A pipeline change by itself
        // does not require ending the pass and storing/reloading its attachments.
        for (int from = 0; from < group.size();) {
            var output = group.get(from).state.outputTarget();
            int end = from;
            while (end < group.size() && group.get(end).state.outputTarget() == output) {
                group.get(end++).reserveIndices();
            }
            // Resolve attachment overrides after the dispatcher has selected its target.
            var target = output.getRenderTarget();
            var color = RenderSystem.outputColorTextureOverride;
            var depth = RenderSystem.outputDepthTextureOverride;
            if (color == null) color = target.getColorTextureView();
            if (depth == null && target.useDepth) depth = target.getDepthTextureView();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            try (var pass = encoder.createRenderPass(() -> "AW skin", color, Optional.empty(), target.useDepth ? depth : null, OptionalDouble.empty())) {
                if (SkinFrameStats.active != null) SkinFrameStats.active.passes++;
                var bindings = new Bindings(pass, instanceBuffer);
                for (int i = from; i < end; i++) bindings.draw(group.get(i), sortedIndices, strictlyOrdered);
            }
            from = end;
        }
    }

    private record Part(SkinMesh mesh, int instance, int first) {}

    private record Batch(RenderType type, RenderPipeline pipeline, PreparedRenderType state, List<Part> parts) {
        void reserveIndices() {
            // Growing a sequential buffer can issue copy commands, which must be outside the pass.
            int maxCount = 0;
            for (var part : parts) {
                if (part.first < 0) maxCount = Math.max(maxCount, part.mesh.indexCount());
            }
            if (maxCount > 0) RenderSystem.getSequentialBuffer(type.primitiveTopology()).getBuffer(maxCount);
        }
    }

    // Bindings belong to a single pass. Changing a pipeline preserves named bindings on both backends.
    private static final class Bindings {
        private final RenderPass pass;
        private final GpuBuffer instances;
        private final boolean baseInstance;
        private final SkinFrameStats stats = SkinFrameStats.active;
        private final Map<String, PreparedRenderType.Texture> textures = new HashMap<>(4);
        private RenderPipeline pipeline;
        private ScissorState clip;
        private GpuBufferSlice transforms;
        private GpuBuffer vertices, indices;
        private IndexType indexType;

        Bindings(RenderPass pass, GpuBuffer instances) {
            this.pass = pass;
            this.instances = instances;
            baseInstance = RenderSystem.getDevice().getDeviceInfo().features().nonZeroFirstInstance();
            if (baseInstance) pass.setVertexBuffer(1, instances.slice());
            RenderSystem.bindDefaultUniforms(pass);
        }

        void draw(Batch batch, GpuBuffer sorted, boolean strictlyOrdered) {
            if (pipeline != batch.pipeline) {
                pipeline = batch.pipeline;
                pass.setPipeline(pipeline);
                if (stats != null) stats.pipelineBinds++;
            }
            bindMaterial(batch.state);
            var sequential = RenderSystem.getSequentialBuffer(batch.type.primitiveTopology());
            var parts = batch.parts;
            for (int i = 0; i < parts.size();) {
                var part = parts.get(i++);
                var mesh = part.mesh;
                if (mesh.vertices().isClosed()) continue;

                // Only adjacent instances can share a draw. Sorted faces have pose-specific indices.
                int count = 1;
                if (!strictlyOrdered && part.first < 0) {
                    while (i < parts.size() && parts.get(i).mesh == mesh && parts.get(i).instance == part.instance + count) {
                        count++;
                        i++;
                    }
                }
                if (!baseInstance) {
                    // Devices without base-instance support select the records by byte offset.
                    pass.setVertexBuffer(1, instances.slice((long) part.instance * Instance.SIZE, (long) count * Instance.SIZE));
                }
                if (vertices != mesh.vertices()) {
                    vertices = mesh.vertices();
                    pass.setVertexBuffer(0, vertices.slice());
                    if (stats != null) stats.meshBinds++;
                }
                var buffer = part.first < 0 ? sequential.getBuffer(mesh.indexCount()) : sorted;
                var type = part.first < 0 ? sequential.type() : mesh.indexType();
                if (indices != buffer || indexType != type) {
                    indices = buffer;
                    indexType = type;
                    pass.setIndexBuffer(buffer, type);
                    if (stats != null) stats.indexBinds++;
                }
                pass.drawIndexed(mesh.indexCount(), count, Math.max(part.first, 0), 0, baseInstance ? part.instance : 0);
                if (stats != null) {
                    stats.draws += count;
                    stats.drawCalls++;
                    stats.vertices += count * (int) (vertices.size() / DefaultVertexFormat.ENTITY.getVertexSize());
                }
            }
        }

        private void bindMaterial(PreparedRenderType state) {
            if (!sameClip(clip, state.scissorState())) {
                clip = state.scissorState();
                if (clip.enabled()) pass.enableScissor(clip.x(), clip.y(), clip.width(), clip.height());
                else pass.disableScissor();
                if (stats != null) stats.clipBinds++;
            }
            if (!state.dynamicTransforms().equals(transforms)) {
                transforms = state.dynamicTransforms();
                pass.setUniform("DynamicTransforms", transforms);
                if (stats != null) stats.transformBinds++;
            }
            for (var texture : state.textures()) {
                if (!texture.equals(textures.put(texture.name(), texture))) {
                    pass.bindTexture(texture.name(), texture.textureView(), texture.sampler());
                    if (stats != null) stats.textureBinds++;
                }
            }
        }
    }

    static boolean sameClip(ScissorState current, ScissorState next) {
        if (current == null || current.enabled() != next.enabled()) return false;
        return !next.enabled() || current.x() == next.x() && current.y() == next.y()
                && current.width() == next.width() && current.height() == next.height();
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
        releaseBuffers();
    }

    private void releaseBuffers() {
        if (instanceBuffer != null) instanceBuffer.close();
        if (sortedIndices != null) sortedIndices.close();
        instanceBuffer = sortedIndices = null;
        lastInstance = null;
        instanceCount = indexBytes = 0;
        groups.clear();
    }

    @Override
    public void close() {
        releaseBuffers();
        instances.close();
        indices.close();
        SkinMeshCache.clear();
    }
}
