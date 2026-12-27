package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.renderer.DynamicUniformStorage;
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
import net.neoforged.neoforge.client.event.FlipFrameEvent;
import net.neoforged.neoforge.client.event.RegisterFeatureRenderersEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Consumer;

@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class SkinFeatureRenderer implements FeatureRenderer<SkinFeatureRenderer.Draw> {

    private static final FeatureRendererType<Draw> TYPE = FeatureRendererType.create("armourers_workshop:skin");
    private static final BindGroupLayout INSTANCE = BindGroupLayout.builder().withUniform("SkinInstance", UniformType.UNIFORM_BUFFER).build();

    private final Map<RenderPipeline, RenderPipeline> pipelines = new IdentityHashMap<>();
    private final List<List<Batch>> groups = new ArrayList<>();
    private final SkinFaceSorter sorter = new SkinFaceSorter();
    private final ByteBufferBuilder indices = new ByteBufferBuilder(4096);
    private final Consumer<FlipFrameEvent> flipFrame = this::onFlipFrame;
    private DynamicUniformStorage<Instance> uniforms;
    private GpuBuffer sortedIndices;
    private int indexBytes;

    @SubscribeEvent
    public static void register(RegisterFeatureRenderersEvent event) {
        var renderer = new SkinFeatureRenderer();
        event.register(TYPE, renderer);
        NeoForge.EVENT_BUS.addListener(FlipFrameEvent.class, renderer.flipFrame);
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

    // Must match the std140 layout in shaders/core/skin.vsh.
    record Instance(PoseStack.Pose pose, int light, int overlay, int outline, float offset, float priority)
            implements DynamicUniformStorage.DynamicUniform {
        static final int SIZE = 2 * 64 + 3 * 16;

        @Override
        public void write(ByteBuffer buffer) {
            if (SkinFrameStats.active != null) SkinFrameStats.active.uniformBytes += SIZE;
            Std140Builder.intoBuffer(buffer)
                    .putMat4f(pose.pose()).putMat4f(new Matrix4f(pose.normal()))
                    .putIVec4(light & 65535, light >>> 16, overlay & 65535, overlay >>> 16)
                    .putVec4((outline >> 16 & 255) / 255f, (outline >> 8 & 255) / 255f, (outline & 255) / 255f, (outline >>> 24) / 255f)
                    .putVec4(offset, priority, 0, 0);
        }
    }

    static RenderPipeline pipeline(RenderPipeline parent, boolean outline) {
        var builder = parent.toBuilder()
                .withLocation(parent.getLocation().withPrefix("aw_skin/"))
                .withColorTargetState(parent.getColorTargetState())
                .withVertexShader(Identifier.fromNamespaceAndPath(ModConstants.MOD_ID, "core/skin"))
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withBindGroupLayout(INSTANCE);
        if (outline) builder.withShaderDefine("AW_OUTLINE");
        return builder.build();
    }

    @Override
    public void prepareGroup(FeatureFrameContext context, List<Draw> submits, boolean strictlyOrdered) {
        var group = new ArrayList<Batch>();
        groups.add(group);
        for (var draw : submits) {
            var mesh = draw.entry.prepare();
            if (mesh == null) continue;

            if (uniforms == null) uniforms = new DynamicUniformStorage<>("AW skin instances", Instance.SIZE, 64);
            var type = draw.type;
            // Only join consecutive materials. The dispatcher may have interleaved
            // translucent models with other features in camera-distance order.
            if (group.isEmpty() || group.getLast().type != type) {
                var state = type.prepare();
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
            group.getLast().parts.add(new Part(mesh, uniforms.writeUniform(draw.instance), first));
        }
    }

    @Override
    public void finishPrepare(FeatureFrameContext context) {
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
                for (int i = from; i < end; i++) group.get(i).execute(pass, sortedIndices);
            }
            from = end;
        }
    }

    private record Part(SkinMesh mesh, GpuBufferSlice instance, int first) {}

    private record Batch(RenderType type, RenderPipeline pipeline, PreparedRenderType state, List<Part> parts) {
        void reserveIndices() {
            // Growing a sequential buffer can issue copy commands, which must be outside the pass.
            int maxCount = 0;
            for (var part : parts) {
                if (part.first < 0) maxCount = Math.max(maxCount, part.mesh.indexCount());
            }
            if (maxCount > 0) RenderSystem.getSequentialBuffer(type.primitiveTopology()).getBuffer(maxCount);
        }

        void execute(RenderPass pass, GpuBuffer sorted) {
            var sequential = RenderSystem.getSequentialBuffer(type.primitiveTopology());
            pass.setPipeline(pipeline);
            var clip = state.scissorState();
            if (clip.enabled()) pass.enableScissor(clip.x(), clip.y(), clip.width(), clip.height());
            else pass.disableScissor();
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", state.dynamicTransforms());
            for (var texture : state.textures()) {
                pass.bindTexture(texture.name(), texture.textureView(), texture.sampler());
            }
            for (var part : parts) {
                var mesh = part.mesh;
                if (mesh.vertices().isClosed()) continue;
                var stats = SkinFrameStats.active;
                if (stats != null) {
                    stats.draws++;
                    stats.vertices += (int) (mesh.vertices().size() / DefaultVertexFormat.ENTITY.getVertexSize());
                }
                pass.setUniform("SkinInstance", part.instance);
                pass.setVertexBuffer(0, mesh.vertices().slice());
                if (part.first < 0) pass.setIndexBuffer(sequential.getBuffer(mesh.indexCount()), sequential.type());
                else pass.setIndexBuffer(sorted, mesh.indexType());
                pass.drawIndexed(mesh.indexCount(), 1, Math.max(part.first, 0), 0, 0);
            }
        }
    }

    @Override
    public void finishExecute(FeatureFrameContext context) {
        if (groups.isEmpty()) return;
        if (sortedIndices != null) sortedIndices.close();
        sortedIndices = null;
        indexBytes = 0;
        groups.clear();
    }

    private void onFlipFrame(FlipFrameEvent event) {
        // Hands, the world and many GUI slots can dispatch before one GPU submit.
        // Rotating per dispatch could wrap the ring and wait for our own unsent fence.
        if (uniforms != null) uniforms.endFrame();
    }

    @Override
    public void close() {
        NeoForge.EVENT_BUS.unregister(flipFrame);
        if (uniforms != null) uniforms.close();
        if (sortedIndices != null) sortedIndices.close();
        indices.close();
        SkinMeshCache.clear();
    }
}
