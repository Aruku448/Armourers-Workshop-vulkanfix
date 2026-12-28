package moe.plushie.armourers_workshop.test;

import com.mojang.blaze3d.systems.RenderSystem;
import moe.plushie.armourers_workshop.core.client.other.EntityRenderData;
import moe.plushie.armourers_workshop.core.client.render.element.BowMeshes;
import moe.plushie.armourers_workshop.init.ModConfig;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.BackupConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Black-box test of wardrobe sync, save/load and the real player cameras. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class WearWorldTest {
    private static final String WORLD = "AW-Wear-26.2";
    private static final ArrayDeque<Step> steps = new ArrayDeque<>();
    private static final WearPixels pixels = new WearPixels();
    private static CompletableFuture<Void> pending;
    private static boolean started;
    private static boolean returning;
    private static boolean transitioning;
    private static BowMeshes bowMeshes;
    private static boolean trackingBow;
    private static int lastTick;

    private record Step(int delay, BooleanSupplier ready, String description, Runnable run) {}

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.gui.overlay() != null || transitioning) return;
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
        int tick = mc.player.tickCount;
        // Capture every rendered frame without waiting for the previous GPU readback.
        if (bowMeshes != null) {
            var frame = bowMeshes.endFrame();
            if (trackingBow) pixels.captureBow(mc, frame);
        }
        if (pending != null) {
            if (!pending.isDone()) return;
            pending.join();
            pending = null;
        }
        if (steps.isEmpty()) {
            System.out.println("AW-WEAR joined, reloaded=" + returning);
            lastTick = tick;
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            if (returning) verifyReload(mc);
            else exercise(mc);
        }
        var next = steps.getFirst();
        if (tick - lastTick < next.delay) return;
        if (!next.ready.getAsBoolean()) {
            if (tick - lastTick > 200) throw new AssertionError("Timed out waiting for " + next.description);
            return;
        }
        lastTick = tick;
        steps.removeFirst().run.run();
    }

    private static void after(int ticks, Runnable task) {
        steps.addLast(new Step(ticks, () -> true, "", task));
    }

    private static void await(String description, BooleanSupplier ready) {
        steps.addLast(new Step(0, ready, description, () -> {}));
    }

    private static boolean holdingSkin(Minecraft mc) {
        var data = EntityRenderData.of(mc.player, false);
        return data != null && !data.getHeldSkins(mc.player.getMainHandItem()).isEmpty();
    }

    private static void server(Consumer<ServerPlayer> action) {
        var mc = Minecraft.getInstance();
        var id = mc.player.getUUID();
        var server = mc.getSingleplayerServer();
        if (server == null || !server.getWorldData().getLevelName().equals(WORLD)) throw new AssertionError("Unexpected world");
        pending = server.submit(() -> action.accept(server.getPlayerList().getPlayer(id)));
    }

    private static void snapshot(int ticks, String name) {
        after(ticks, () -> {
            var done = new CompletableFuture<Void>();
            pending = done;
            Screenshot.takeScreenshot(Minecraft.getInstance().gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    pixels.record(name, image);
                    done.complete(null);
                } catch (Throwable failure) {
                    done.completeExceptionally(failure);
                }
            });
        });
    }

    private static void exercise(Minecraft mc) {
        after(25, () -> {
            AttachmentSubmissions.check();
            mc.options.bobView().set(false);
            mc.player.setXRot(0);
            mc.options.mainHand().set(HumanoidArm.RIGHT);
            mc.options.broadcastOptions();
            server(player -> {
                WearableFixture.remove(player);
                if (!player.getMainHandItem().isEmpty()) {
                    var inventory = player.getInventory();
                    int slot = inventory.getFreeSlot();
                    if (slot < 0) throw new AssertionError("No space for the starting item");
                    inventory.setItem(slot, player.getMainHandItem());
                    player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                }
            });
        });
        snapshot(16, "bare");
        after(1, () -> server(WearableFixture::equip));
        awaitWardrobe(mc);
        after(5, () -> checkEquipped(mc));
        for (int i = 0; i <= 10; i++) snapshot(5, "front-" + i);
        after(1, () -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
        snapshot(10, "back");
        after(1, () -> {
            mc.options.setCameraType(CameraType.FIRST_PERSON);
            ModConfig.Client.enableFirstPersonSkinRenderer = 1;
        });
        snapshot(12, "disabled");
        after(1, () -> ModConfig.Client.enableFirstPersonSkinRenderer = 2);
        snapshot(12, "right");
        after(1, () -> mc.player.swing(InteractionHand.MAIN_HAND));
        // Swing time starts at -1. On tick two the interpolated pose can still be at rest.
        snapshot(3, "swing");
        after(10, () -> {
            mc.options.mainHand().set(HumanoidArm.LEFT);
            mc.options.broadcastOptions();
        });
        snapshot(14, "left");
        after(1, () -> {
            mc.options.mainHand().set(HumanoidArm.RIGHT);
            mc.options.broadcastOptions();
            mc.player.setXRot(50);
            server(player -> player.setItemInHand(InteractionHand.MAIN_HAND,
                    MapItem.create(player.level(), player.getBlockX(), player.getBlockZ(), (byte) 0, false, false)));
        });
        snapshot(16, "map");
        after(1, () -> {
            mc.player.setXRot(0);
            ModConfig.Client.enableEmbeddedSkinRenderer = 2;
            server(player -> player.setItemInHand(InteractionHand.MAIN_HAND, AnimatedWeapon.create(player)));
        });
        await("sword skin", () -> mc.player.getMainHandItem().is(Items.DIAMOND_SWORD) && holdingSkin(mc));
        after(20, () -> System.out.println("AW-WEAR holding " + mc.player.getMainHandItem()));
        for (int i = 0; i <= 10; i++) snapshot(5, "weapon-" + i);
        after(1, () -> {
            mc.options.mainHand().set(HumanoidArm.LEFT);
            mc.options.broadcastOptions();
        });
        snapshot(14, "weapon-left");
        after(1, () -> {
            mc.options.mainHand().set(HumanoidArm.RIGHT);
            mc.options.broadcastOptions();
            server(player -> player.setItemInHand(InteractionHand.MAIN_HAND, AnimatedWeapon.createOversized(player, false)));
        });
        await("oversized item", () -> HandTransforms.ready(mc, false));
        after(1, () -> {
            HandTransforms.checkDefault(mc);
            pending = HandTransforms.setPack(mc, true);
        });
        after(1, () -> {
            HandTransforms.checkPack(mc);
            server(player -> player.setItemInHand(InteractionHand.MAIN_HAND, AnimatedWeapon.createOversized(player, true)));
        });
        await("explicit item transforms", () -> HandTransforms.ready(mc, true));
        after(1, () -> {
            HandTransforms.checkExplicit(mc);
            pending = HandTransforms.setPack(mc, false);
        });
        after(1, () -> {
            bowMeshes = new BowMeshes();
            server(player -> player.setItemInHand(InteractionHand.MAIN_HAND, AnimatedWeapon.createBow(player)));
        });
        await("bow skin", () -> mc.player.getMainHandItem().is(Items.BOW) && holdingSkin(mc));
        after(21, () -> trackingBow = true);
        after(1, () -> mc.options.keyUse.setDown(true));
        await("full bow draw", () -> mc.player.getTicksUsingItem() >= 23);
        after(1, () -> mc.options.keyUse.setDown(false));
        await("bow release", () -> !mc.player.isUsingItem());
        after(3, () -> {
            trackingBow = false;
            bowMeshes.close();
            bowMeshes = null;
            pending = pixels.verifyBow();
        });
        after(1, () -> server(player -> player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY)));
        after(12, () -> leave(mc));
    }

    private static void awaitWardrobe(Minecraft mc) {
        await("two baked wardrobe skins", () -> {
            var data = EntityRenderData.of(mc.player, false);
            return data != null && data.armorSkins().size() >= 2;
        });
    }

    private static void checkEquipped(Minecraft mc) {
        if (!WearableFixture.isEquipped(mc.player) || !WearableFixture.hasHat(mc.player)) {
            throw new AssertionError("Missing client wardrobe after " + (returning ? "reload" : "equip"));
        }
        System.out.println("AW-WEAR wardrobe synchronized");
    }

    private static void verifyReload(Minecraft mc) {
        awaitWardrobe(mc);
        after(16, () -> {
            checkEquipped(mc);
            server(WearableFixture::verifyReload);
        });
        snapshot(5, "rejoined");
        after(1, () -> server(WearableFixture::remove));
        after(18, () -> {
            if (WearableFixture.isEquipped(mc.player) || WearableFixture.hasHat(mc.player))
                throw new AssertionError("Stale client wardrobe");
        });
        snapshot(5, "removed");
        after(1, () -> mc.options.setCameraType(CameraType.FIRST_PERSON));
        snapshot(8, "removed-hand");
        after(1, () -> {
            mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            server(WearableFixture::equip);
        });
        awaitWardrobe(mc);
        snapshot(14, "replaced");
        after(1, () -> leave(mc));
    }

    private static void leave(Minecraft mc) {
        transitioning = true;
        mc.schedule(() -> {
            mc.disconnectFromWorld(Component.literal("Finished wardrobe checks"));
            if (returning) {
                try {
                    pixels.verify();
                    Files.writeString(Path.of("wear-ok"), "Wardrobe checks passed\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } finally {
                    mc.stop();
                }
            } else {
                returning = true;
                started = false;
                transitioning = false;
            }
        });
    }

    private static void enter(Minecraft mc, TitleScreen title) {
        if (!Path.of("").toAbsolutePath().getFileName().toString().equals("wear-run"))
            throw new IllegalStateException("Refusing to run outside wear-run");
        var device = RenderSystem.getDevice().getDeviceInfo();
        if (!"Vulkan".equalsIgnoreCase(device.backendName())) throw new AssertionError("Expected Vulkan, got " + device);
        mc.options.pauseOnLostFocus = false;
        var flows = mc.createWorldOpenFlows();
        if (mc.getLevelSource().levelExists(WORLD)) {
            flows.openWorld(WORLD, () -> { throw new AssertionError("Could not reopen test world"); });
        } else {
            if (returning) throw new AssertionError("World did not save");
            var settings = new LevelSettings(WORLD, GameType.CREATIVE,
                    new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), true, WorldDataConfiguration.DEFAULT);
            flows.createFreshLevel(WORLD, settings, new WorldOptions(262, false, false), WorldPresets::createTestWorldDimensions, title);
        }
    }
}
