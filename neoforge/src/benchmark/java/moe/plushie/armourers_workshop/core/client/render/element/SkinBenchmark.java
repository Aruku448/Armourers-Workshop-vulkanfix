package moe.plushie.armourers_workshop.core.client.render.element;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.GpuQueryPool;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.compat.client.renderer.graphics.AbstractGraphicsRenderer;
import moe.plushie.armourers_workshop.core.client.bake.BakedArmature;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.SkinBakery;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderContext;
import moe.plushie.armourers_workshop.core.client.skinrender.SkinRenderer;
import moe.plushie.armourers_workshop.core.data.ticket.TicketManager;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.joml.Quaternionf;
import org.joml.Vector4f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Render real files with the production baker, joint transforms, mesh cache and feature dispatcher. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class SkinBenchmark {
    private static final String WORLD = "AW-Benchmark-26.2";
    private static boolean started;
    private static final int WIDTH = 1280, HEIGHT = 720;
    private static final int WARMUP = Integer.parseInt(System.getProperty("aw.warmup", "90"));
    private static final int TARGET = Integer.parseInt(System.getProperty("aw.target", "0"));
    private static final int FRAMES = Integer.parseInt(System.getProperty("aw.frames", "300"));
    private static final int[] TARGETS = {100_000, 250_000, 500_000, 1_000_000};
    private static final List<CompletableFuture<Model>> models = new ArrayList<>();
    private static final ArrayDeque<Scene> scenes = new ArrayDeque<>();
    private static final ArrayDeque<Sample> pending = new ArrayDeque<>();
    private static final StringBuilder rows = new StringBuilder(
            "scene,target,phase,instances,vertices,draws,passes,requests,misses,pending,vertex_bytes,index_bytes,instance_bytes,cpu_ns,gpu_ns,frame_ns,interval_ns,vram,gtt,evicted," +
            "frame_start_ns,thread_cpu_ns,submit_ns,prepare_ns,execute_ns," +
            "batches,materials,draw_calls,pipeline_binds,texture_binds,mesh_binds,index_binds,clip_binds,transform_binds\n");
    private static final ScheduledExecutorService sampler =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    private static volatile DrmMemory memory = new DrmMemory(-1, -1, -1);
    private static TextureTarget target;
    private static ProjectionMatrixBuffer projection;
    private static GpuQueryPool queries;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static long start;
    private static Timing previous;
    private static int sequence, calibration, stage, cold;
    private static Scene scene;
    private static boolean finished;

    private static final class Model {
        final BakedSkin skin;
        final String name;
        final BakedArmature armature;
        final float x, y, z, size;
        int vertices;

        Model(BakedSkin skin, String name) {
            this.skin = skin;
            this.name = name;
            armature = BakedArmature.defaultBy(skin.type());
            var bounds = SkinRenderer.getShape(skin, armature, new OpenPoseStack()).bounds();
            x = bounds.midX();
            y = bounds.midY();
            z = bounds.midZ();
            size = Math.max(1, Math.max(bounds.width(), Math.max(bounds.height(), bounds.depth())));
        }

        void submit(SubmitNodeStorage storage, int i, int columns, int rowCount) {
            var pose = new PoseStack();
            float width = (float) WIDTH / columns;
            float height = (float) HEIGHT / rowCount;
            pose.translate((i % columns + .5f) * width, (i / columns + .5f) * height, -800);
            float scale = .8f * Math.min(width, height) / size;
            pose.scale(-scale, scale, -scale);
            pose.mulPose(new Quaternionf().rotateY(.35f * (float) Math.sin(.024 * stage + i)));
            pose.translate(-x, -y, -z);
            var context = SkinRenderContext.newInstance(AbstractGraphicsRenderer.wrap(pose, storage));
            context.setLightmap(0xf000f0);
            SkinRenderer.render(skin, skin.paintScheme(), armature, context);
        }
    }

    private record Scene(String name, int budget, List<Model> items, int vertices) {}
    private record Sample(Scene scene, int slot, String phase, SkinFrameStats stats, Timing timing, DrmMemory memory) {}

    private static final class Timing {
        final long frameStart = start;
        long begin, submitted, prepared, end, interval, threadCpu;
    }

    @SubscribeEvent
    public static void begin(RenderFrameEvent.Pre event) {
        long now = System.nanoTime();
        // This interval belongs to the frame that just finished, including its presentation.
        if (previous != null) {
            previous.interval = now - previous.frameStart;
            previous = null;
        }
        start = now;
    }

    @SubscribeEvent
    public static void benchmark(RenderFrameEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        if (finished || mc.gui.overlay() != null) return;
        if (!started && mc.gui.screen() instanceof TitleScreen title) {
            started = true;
            mc.schedule(() -> enter(mc, title));
            return;
        }
        if (started && mc.gui.screen() instanceof BackupConfirmScreen backup && mc.level == null
                && backup.getTitle().equals(Component.translatable("selectWorld.backupQuestion.experimental"))) {
            // NeoForge can request a backup the first time a newly created flat world is reopened.
            backup.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> b.getMessage().equals(BackupConfirmScreen.BACKUP_AND_JOIN))
                    .findFirst().ifPresent(b -> mc.schedule(() -> b.onPress(new KeyEvent(257, 0, 0))));
            return;
        }
        if (!started || mc.gui.screen() != null || mc.player == null || mc.level == null) return;
        if (mc.player.tickCount < 60) return;
        if (target == null) {
            setup(mc);
            return;
        }
        if (calibration == 0 && models.stream().anyMatch(f -> !f.isDone())) {
            if (mc.player.tickCount > 1200) throw new AssertionError("Baking timed out");
            return;
        }
        collect();
        if (calibration < models.size()) {
            var item = models.get(calibration).join();
            var stats = render(mc, List.of(item), -1, new Timing());
            if (++cold > 600) throw new AssertionError("Mesh did not load " + item.name);
            if (stats.pending == 0 && stats.vertices > 0 && stats.vertexBytes == 0) {
                item.vertices = stats.vertices;
                System.out.println("AW-BENCH " + item.name + " vertices=" + stats.vertices + " draws=" + stats.draws);
                cold = 0;
                if (++calibration == models.size()) schedule();
            }
            return;
        }
        if (scene == null) {
            if (scenes.isEmpty()) {
                if (pending.isEmpty()) finish(mc);
                return;
            }
            scene = scenes.removeFirst();
            stage = cold = 0;
            SkinMeshCache.clear();
            System.out.println("AW-BENCH " + scene.name + " target=" + scene.budget + " actual=" + scene.vertices + " instances=" + scene.items.size());
        }
        if (pending.size() == queries.size() / 2) throw new AssertionError("GPU query backlog");
        int slot = (sequence++ * 2) % queries.size();
        var timing = new Timing();
        long cpuStart = THREADS.isCurrentThreadCpuTimeSupported() ? THREADS.getCurrentThreadCpuTime() : -1;
        timing.begin = System.nanoTime();
        var stats = render(mc, scene.items, slot, timing);
        timing.end = System.nanoTime();
        timing.threadCpu = cpuStart < 0 ? -1 : THREADS.getCurrentThreadCpuTime() - cpuStart;
        previous = timing;
        boolean complete = stats.pending == 0 && stats.vertices == scene.vertices && stats.vertexBytes == 0 && stats.misses == 0;
        if (!complete && (stage > 0 || ++cold > 300)) {
            throw new AssertionError("Mesh cache not stable: " + scene.name + " vertices=" + stats.vertices);
        }
        String phase = !complete ? "cold" : stage < WARMUP ? "warm" : "measure";
        pending.add(new Sample(scene, slot, phase, stats, timing, memory));
        if (complete && ++stage == 10 && !scene.items.isEmpty()) {
            var path = Path.of(scene.name + "-" + scene.budget + ".png");
            Screenshot.takeScreenshot(target, image -> {
                try (image) {
                    image.writeToFile(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        if (stage == WARMUP + FRAMES) scene = null;
    }

    private static void setup(Minecraft mc) throws IOException {
        var device = RenderSystem.getDevice();
        var info = device.getDeviceInfo();
        if (!info.backendName().equalsIgnoreCase("Vulkan") || FRAMES <= 0) throw new IllegalStateException("Requires Vulkan and frames > 0");
        if (WARMUP < 10) throw new IllegalArgumentException("benchWarmup must include the screenshot at frame 10");
        if (TARGET != 0 && Arrays.stream(TARGETS).noneMatch(value -> value == TARGET)) {
            throw new IllegalArgumentException("Unknown benchTarget " + TARGET);
        }
        mc.options.enableVsync().set(false);
        mc.options.framerateLimit().set(260);
        target = new TextureTarget("AW benchmark", WIDTH, HEIGHT, true, GpuFormat.RGBA8_UNORM);
        projection = new ProjectionMatrixBuffer("AW benchmark");
        queries = device.createTimestampQueryPool(128);
        System.out.println("AW-BENCH device=" + info.name() + " driver=" + info.driverInfo() + " period=" + info.timestampPeriod());
        sampler.scheduleWithFixedDelay(() -> memory = DrmMemory.sample(), 0, 100, TimeUnit.MILLISECONDS);
        System.out.println("AW-BENCH present=" + mc.windowSurface().currentConfiguration().map(c -> c.presentMode().name()) + " throttle=" + mc.getFramerateLimitTracker().getThrottleReason());
        var root = Path.of(System.getProperty("aw.skinBenchmark"));
        try (var paths = Files.walk(root, 2)) {
            for (var file : paths.filter(f -> f.toString().endsWith(".armour") && Files.isRegularFile(f)).sorted().toList()) {
                var id = "bench:" + models.size();
                try (var in = Files.newInputStream(file)) {
                    SkinLoader.getInstance().addSkin(id, SkinSerializer.readFromStream(null, in));
                }
                var loaded = new CompletableFuture<BakedSkin>();
                SkinBakery.getInstance().loadSkin(TicketManager.TEST.get(id), (skin, error) -> {
                    if (error == null) loaded.complete(skin);
                    else loaded.completeExceptionally(error);
                });
                models.add(loaded.thenApplyAsync(skin -> new Model(skin, root.relativize(file).toString()), mc::schedule));
            }
        }
        if (models.isEmpty()) throw new IllegalArgumentException("Expected .armour samples in " + root);
    }

    private static void schedule() {
        scenes.add(new Scene("empty", 0, List.of(), 0));
        var groups = new LinkedHashMap<String, List<Model>>();
        for (var model : models) {
            var item = model.join();
            var parent = Path.of(item.name).getParent();
            String group = parent == null ? "default" : parent.toString();
            if (group.equals("empty") || !group.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException(group);
            groups.computeIfAbsent(group, k -> new ArrayList<>()).add(item);
        }
        groups.forEach((name, files) -> {
            for (int budget : TARGETS) {
                if (TARGET != 0 && budget != TARGET) continue;
                int count = 0;
                var items = new ArrayList<Model>();
                while (count < budget) {
                    var item = files.get(items.size() % files.size());
                    items.add(item);
                    count += item.vertices;
                }
                scenes.add(new Scene(name, budget, items, count));
            }
        });
    }

    private static SkinFrameStats render(Minecraft mc, List<Model> items, int slot, Timing timing) {
        var stats = new SkinFrameStats();
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        var lights = RenderSystem.getShaderLights();
        RenderSystem.backupProjectionMatrix();
        try {
            encoder.clearColorAndDepthTextures(target.getColorTexture(), new Vector4f(.22f, .30f, .40f, 1), target.getDepthTexture(), 0);
            var ortho = new Projection();
            ortho.setupOrtho(1, 2000, WIDTH, HEIGHT, true);
            RenderSystem.setProjectionMatrix(projection.getBuffer(ortho), ProjectionType.ORTHOGRAPHIC);
            RenderSystem.outputColorTextureOverride = target.getColorTextureView();
            RenderSystem.outputDepthTextureOverride = target.getDepthTextureView();
            mc.gameRenderer.lighting().setupFor(Lighting.Entry.ENTITY_IN_UI);
            SkinFrameStats.active = stats;
            var storage = new SubmitNodeStorage();
            int columns = Math.max(1, (int) Math.ceil(Math.sqrt(items.size() * (double) WIDTH / HEIGHT)));
            int rowCount = Math.ceilDiv(items.size(), columns);
            for (int i = 0; i < items.size(); i++) items.get(i).submit(storage, i, columns, rowCount);
            timing.submitted = System.nanoTime();
            if (slot >= 0) encoder.writeTimestamp(queries, slot);
            try (var prepared = mc.gameRenderer.featureRenderDispatcher().prepareFrame(storage)) {
                timing.prepared = System.nanoTime();
                prepared.executeSolid();
                prepared.executeTranslucent();
            }
            if (slot >= 0) encoder.writeTimestamp(queries, slot + 1);
            return stats;
        } finally {
            SkinFrameStats.active = null;
            RenderSystem.outputColorTextureOverride = color;
            RenderSystem.outputDepthTextureOverride = depth;
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.setShaderLights(lights);
        }
    }

    private static void collect() {
        while (!pending.isEmpty()) {
            var sample = pending.getFirst();
            var values = queries.getValues(sample.slot, 2);
            if (values[0].isEmpty() || values[1].isEmpty()) break;
            pending.removeFirst();
            long gpu = Math.round((values[1].getAsLong() - values[0].getAsLong()) *
                    (double) RenderSystem.getDevice().getDeviceInfo().timestampPeriod());
            var test = sample.scene;
            var s = sample.stats;
            var m = sample.memory;
            var t = sample.timing;
            if (t.interval < t.end - t.frameStart) throw new AssertionError("Frame interval ended before render");
            rows.append(test.name).append(',').append(test.budget).append(',').append(sample.phase)
                    .append(',').append(test.items.size()).append(',').append(s.vertices).append(',').append(s.draws)
                    .append(',').append(s.passes).append(',').append(s.requests).append(',').append(s.misses)
                    .append(',').append(s.pending).append(',').append(s.vertexBytes).append(',').append(s.indexBytes)
                    .append(',').append(s.instanceBytes).append(',').append(t.end - t.begin).append(',').append(gpu)
                    .append(',').append(t.end - t.frameStart).append(',').append(t.interval).append(',').append(m.vram())
                    .append(',').append(m.gtt()).append(',').append(m.evicted())
                    .append(',').append(t.frameStart).append(',').append(t.threadCpu)
                    .append(',').append(t.submitted - t.begin).append(',').append(t.prepared - t.submitted)
                    .append(',').append(t.end - t.prepared)
                    .append(',').append(s.batches).append(',').append(s.materials).append(',').append(s.drawCalls)
                    .append(',').append(s.pipelineBinds).append(',').append(s.textureBinds).append(',').append(s.meshBinds)
                    .append(',').append(s.indexBinds).append(',').append(s.clipBinds).append(',').append(s.transformBinds).append('\n');
        }
    }

    private static void finish(Minecraft mc) throws IOException {
        finished = true;
        sampler.shutdownNow();
        queries.close();
        projection.close();
        target.destroyBuffers();

        Files.writeString(Path.of("frames.csv"), rows);
        Files.writeString(Path.of("benchmark-ok"), "Vulkan benchmark complete\n");
        System.out.println("PASS: Vulkan benchmark " + FRAMES + " samples per scene");
        mc.schedule(() -> {
            mc.disconnectFromWorld(Component.literal("Benchmark complete"));
            mc.stop();
        });
    }

    private static void enter(Minecraft mc, TitleScreen title) {
        if (!Path.of("").toAbsolutePath().getFileName().toString().equals("benchmark-run"))
            throw new IllegalStateException("Refusing to run outside benchmark-run");
        mc.options.pauseOnLostFocus = false;
        var flows = mc.createWorldOpenFlows();
        if (mc.getLevelSource().levelExists(WORLD)) {
            flows.openWorld(WORLD, () -> { throw new AssertionError("Could not reopen test world"); });
        } else {
            var settings = new LevelSettings(WORLD, GameType.CREATIVE,
                    new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
            flows.createFreshLevel(WORLD, settings, new WorldOptions(262, false, false), WorldPresets::createTestWorldDimensions, title);
        }
    }
}
