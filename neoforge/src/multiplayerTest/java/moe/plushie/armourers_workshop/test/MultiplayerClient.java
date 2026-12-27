package moe.plushie.armourers_workshop.test;

import com.mojang.blaze3d.systems.RenderSystem;
import moe.plushie.armourers_workshop.core.capability.SkinWardrobe;
import moe.plushie.armourers_workshop.core.client.other.EntityRenderData;
import moe.plushie.armourers_workshop.core.client.other.EntitySlot;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.init.ModConfig;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/** The client has no source skin files. Only compare what the game received and rendered. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class MultiplayerClient {
    private static final Path SHARED = Path.of("..");
    private static final Map<String, Set<Integer>> poses = new HashMap<>();
    private static final Properties expected = new Properties();
    private static String name, command = "", action;
    private static boolean complete, closing;
    private static int start, next, index, frames;
    private static CompletableFuture<Void> capture;
    private static int[] first;
    private static int motion;

    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Post event) throws IOException {
        if (!Boolean.getBoolean("aw.multiplayerTest") || closing) return;
        var mc = Minecraft.getInstance();
        try {
            if (name == null) {
                name = mc.getUser().getName();
                if (!Set.of("AWWearer", "AWObserver").contains(name)) throw new AssertionError(name);
                if (!"Vulkan".equalsIgnoreCase(RenderSystem.getDevice().getDeviceInfo().backendName()))
                    throw new AssertionError("Requires Vulkan");
                mc.options.pauseOnLostFocus = false;
            }
            if (Files.exists(SHARED.resolve(name + ".exit"))) {
                close(mc);
                return;
            }
            if (mc.player == null || mc.level == null || mc.gui.screen() != null || mc.gui.overlay() != null) return;
            if (mc.level.players().size() != 2) return;
            mc.gui.toastManager().clear();
            if (!Files.exists(Path.of("joined"))) {
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.options.bobView().set(false);
                ModConfig.Client.enableFirstPersonSkinRenderer = 2;
                ModConfig.Client.enableEmbeddedSkinRenderer = 2;
                Files.createDirectories(Path.of("captures"));
                Files.writeString(Path.of("joined"), name);
            }
            if (!Files.exists(SHARED.resolve("applied"))) return;
            var phase = Files.readString(SHARED.resolve("applied")).strip();
            if (!phase.equals(command)) {
                if (phase.endsWith(" both") && Path.of("").toAbsolutePath().endsWith("returning")) return;
                command = phase;
                action = phase.split(" ")[1];
                expected.clear();
                try (var input = Files.newBufferedReader(SHARED.resolve("expected"))) {
                    expected.load(input);
                }
                start = mc.player.tickCount;
                index = next = 0;
                poses.clear();
                first = null;
                motion = 0;
                complete = false;
                if (action.equals("mirror") && name.equals(expected.getProperty("owner"))) {
                    mc.options.mainHand().set(HumanoidArm.LEFT);
                    mc.options.broadcastOptions();
                }
                frames = switch (action) {
                    case "wear", "hand" -> 12;
                    case "both", "mirror", "rejoin" -> 5;
                    default -> 1;
                };
                System.out.println("AW-MULTI " + command + " expected " + expected);
            }
            if (complete) return;
            if (capture != null) {
                if (!capture.isDone()) return;
                capture.join();
                capture = null;
            }
            int tick = mc.player.tickCount;
            for (var player : mc.level.players()) {
                var error = compare(player);
                if (error != null) {
                    next = 0;
                    if (tick - start > 700 || index > 0) throw new AssertionError(command + " " + error);
                    return;
                }
            }
            if (next == 0) next = tick + 16;
            if (tick < next) return;
            if (index == frames) {
                for (String id : expected.getProperty("loops").split(",")) {
                    if (id.isEmpty()) continue;
                    if (name.equals(expected.getProperty("owner"))) {
                        if (id.equals(expected.getProperty("hand")) && (action.equals("hand") || action.equals("mirror"))
                                && motion < 100) {
                            throw new AssertionError("No first-person animation in " + command + ", changed pixels=" + motion);
                        }
                    } else if (poses.getOrDefault(id, Set.of()).size() < 5) {
                        throw new AssertionError("Frozen remote animation " + id + " in " + command);
                    }
                }
                System.out.println("AW-MULTI " + command + " changed pixels=" + motion + " remote poses " + poses.entrySet().stream()
                        .map(e -> e.getKey() + "=" + e.getValue().size()).toList());
                Files.writeString(SHARED.resolve(name + ".done"), command);
                complete = true;
                return;
            }
            next = tick + (frames == 12 ? 9 : 5);
            var file = Path.of("captures", command.replace(' ', '-') + "-" + index++ + ".png");
            var done = new CompletableFuture<Void>();
            capture = done;
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(file);
                    if (name.equals(expected.getProperty("owner")) && !expected.getProperty("hand").isEmpty()) {
                        checkWeapon(image.getPixels(), image.getWidth(), image.getHeight(), action.equals("mirror"));
                    }
                    done.complete(null);
                } catch (Throwable error) {
                    done.completeExceptionally(error);
                }
            });
        } catch (Throwable failure) {
            failure.printStackTrace();
            Files.writeString(SHARED.resolve(name + ".error"), failure.toString());
            close(mc);
        }
    }

    private static String compare(Player player) {
        String target = player.getGameProfile().name();
        boolean owner = target.equals(expected.getProperty("owner"));
        var wardrobe = SkinWardrobe.of(player);
        var data = EntityRenderData.of(player, false);
        if (wardrobe == null || data == null) return target + " missing wardrobe or render data";
        var inventory = wardrobe.inventory();
        var ids = new HashSet<String>();
        for (int i = 0; i < inventory.getContainerSize(); ++i) {
            var descriptor = SkinDescriptor.of(inventory.getItem(i));
            if (!descriptor.isEmpty()) ids.add(descriptor.identifier());
        }
        var wear = owner && !expected.getProperty("wear").isEmpty() ?
                Set.of(expected.getProperty("wear").split(",")) : Set.<String>of();
        var weapon = owner ? expected.getProperty("hand") : "";
        var hand = SkinDescriptor.of(player.getMainHandItem()).identifier();
        var armor = data.armorSkins();
        var held = data.getHeldSkins(player.getMainHandItem());
        var armorIds = identifiers(armor);
        var handIds = identifiers(held);
        if (!wear.equals(ids) || !armorIds.equals(wear) || !weapon.equals(hand)
                || !(weapon.isEmpty() ? held.isEmpty() : handIds.equals(Set.of(weapon)))) {
            return target + " wardrobe=" + ids + " baked=" + armorIds + " hand=" + hand + " held=" + handIds;
        }
        // GUI item rendering can reset local bone transforms after first-person submission.
        // Read the remote player's pose and measure first-person motion directly in the framebuffer.
        if (owner && !name.equals(target)) {
            recordPoses(armor);
            recordPoses(held);
        }
        return null;
    }

    private static Set<String> identifiers(List<EntitySlot> slots) {
        return slots.stream().map(slot -> slot.skin().identifier()).collect(Collectors.toSet());
    }

    private static void recordPoses(List<EntitySlot> slots) {
        for (var slot : slots) {
            var skin = slot.skin();
            int hash = 1;
            for (var animation : skin.animations()) {
                if (!animation.isParallel()) continue;
                for (var bone : animation.affectedTransforms()) {
                    hash = Objects.hash(hash, bone.rotation(), bone.translation(), bone.scale());
                }
            }
            // One combined pose per frame, even for models with several parallel tracks.
            poses.computeIfAbsent(skin.identifier(), k -> new HashSet<>()).add(hash);
        }
    }

    // The animated staff is dark against sandstone. Exclude the other player, chat and hotbar.
    private static void checkWeapon(int[] pixels, int width, int height, boolean left) {
        if (first == null) first = pixels;
        int dark = 0, changed = 0;
        for (int y = height * 2 / 5; y < height * 79 / 100; y++) {
            for (int x = width * 62 / 100; x < width * 97 / 100; x++) {
                int i = y * width + (left ? width - x - 1 : x);
                int green = pixels[i] >> 8 & 255;
                if (green < 120) dark++;
                if (Math.abs(green - (first[i] >> 8 & 255)) > 65) changed++;
            }
        }
        if (dark < 250) throw new AssertionError("First-person item outside the view in " + command);
        motion = Math.max(motion, changed);
    }

    private static void close(Minecraft mc) {
        closing = true;
        mc.schedule(() -> {
            if (mc.level != null) {
                mc.level.disconnect(Component.literal("Finished multiplayer checks"));
                mc.disconnectWithProgressScreen();
            }
            mc.stop();
        });
    }
}
