package moe.plushie.armourers_workshop.test;

import com.mojang.blaze3d.platform.NativeImage;
import moe.plushie.armourers_workshop.core.client.render.element.BowMeshes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

final class WearPixels {
    private final Map<String, Sample> samples = new HashMap<>();
    private final ArrayList<BowFrame> bows = new ArrayList<>();

    private record BowFrame(int tick, BowMeshes.Frame meshes, CompletableFuture<int[]> counts) {
        int stage() {
            return tick == 0 ? 0 : tick < 13 ? 1 : tick < 18 ? 2 : 3;
        }

        boolean matches(int[] pixels) {
            for (int i = 0; i < pixels.length; i++) {
                if ((pixels[i] >= 100) != (i % 4 == stage())) return false;
            }
            return true;
        }
    }

    private record Sample(int cyan, int magenta, int rightX, int leftX, int hatX, Integer gemHeight) {}

    void record(String name, NativeImage image) throws IOException {
        var path = Files.createDirectories(Path.of("captures"));
        image.writeToFile(path.resolve(name + ".png"));
        int cyan = 0, magenta = 0, gold = 0, orange = 0, blade = 0;
        long cyanX = 0, magentaX = 0, hatX = 0, gemY = 0, bladeY = 0;
        int width = image.getWidth(), height = image.getHeight();
        boolean leftWeapon = name.equals("weapon-left");
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = image.getPixel(x, y);
                int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
                if (r < 40 && g > 205 && b > 205) {
                    cyan++;
                    cyanX += x;
                }
                if (r > 205 && g < 40 && b > 205) {
                    magenta++;
                    magentaX += x;
                }
                // The backup notification contains yellow text above the player.
                if (r > 205 && g > 180 && b < 80 && y > height / 4 && y < height / 2
                        && x > width / 3 && x < width * 2 / 3) {
                    gold++;
                    hatX += x;
                }
                // Ignore the hotbar icon. The orange gem moves relative to the solid blue blade.
                if (y < height * 9 / 10 && (x < width / 2) == leftWeapon) {
                    if (r > 220 && g > 80 && g < 150 && b < 40) {
                        orange++;
                        gemY += y;
                    }
                    if (r < 75 && g > 60 && g < 125 && b > 220) {
                        blade++;
                        bladeY += y;
                    }
                }
            }
        }
        var result = new Sample(cyan, magenta, cyan == 0 ? -1 : (int) (cyanX / cyan),
                magenta == 0 ? -1 : (int) (magentaX / magenta), gold < 30 ? -1 : (int) (hatX / gold),
                orange < 100 || blade < 1000 ? null : (int) (bladeY / blade - gemY / orange));
        samples.put(name, result);
        System.out.println("AW-WEAR " + name + " " + result);
    }

    void captureBow(Minecraft mc, BowMeshes.Frame meshes) {
        int index = bows.size();
        var frame = new BowFrame(mc.player.getTicksUsingItem(), meshes, new CompletableFuture<>());
        boolean transition = index == 0 || bows.getLast().stage() != frame.stage();
        bows.add(frame);
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                int[] counts = countBowPixels(image);
                if (transition || !frame.matches(counts)) {
                    var name = frame.tick == 0 && index > 0 ? "released" : Integer.toString(frame.tick);
                    if (!transition) name += "-error-" + index;
                    image.writeToFile(Path.of("captures", "bow-" + name + ".png"));
                }
                frame.counts.complete(counts);
            } catch (Throwable error) {
                frame.counts.completeExceptionally(error);
            }
        });
    }

    private int[] countBowPixels(NativeImage image) {
        var colors = AnimatedWeapon.BOW_COLORS;
        var counts = new int[colors.size()];
        for (int y = 0; y < image.getHeight() * 9 / 10; ++y) {
            for (int x = 0; x < image.getWidth(); ++x) {
                int pixel = image.getPixel(x, y);
                for (int i = 0; i < counts.length; ++i) {
                    int color = colors.get(i);
                    if (Math.abs((pixel >> 16 & 255) - (color >> 16 & 255)) < 9
                            && Math.abs((pixel >> 8 & 255) - (color >> 8 & 255)) < 9
                            && Math.abs((pixel & 255) - (color & 255)) < 9) counts[i]++;
                }
            }
        }
        return counts;
    }

    CompletableFuture<Void> verifyBow() {
        return CompletableFuture.allOf(bows.stream().map(BowFrame::counts).toArray(CompletableFuture[]::new))
                .thenRun(this::checkBowFrames);
    }

    private void checkBowFrames() {
        var rows = new StringBuilder("frame,use_tick,expected_stage,idle,draw1,draw2,draw3,gem0,gem1,gem2,gem3,requested,ready,upload_mask,uploaded_so_far,vertex_bytes,ok\n");
        var errors = new ArrayList<String>();
        var transitions = new ArrayList<Integer>();
        // The resting pair warmed up before capture. Each new stage must upload exactly its two meshes.
        int expected = 0x11;
        for (int i = 0; i < bows.size(); i++) {
            var frame = bows.get(i);
            int[] counts = frame.counts.join();
            rows.append(i).append(',').append(frame.tick).append(',').append(frame.stage());
            for (int count : counts) rows.append(',').append(count);
            int previous = expected;
            expected |= 0x11 << frame.stage();
            boolean ok = frame.matches(counts) && frame.meshes.matches(previous, expected);
            rows.append(',').append(frame.meshes.csv()).append(',').append(ok).append('\n');
            if (i == 0 || frame.stage() != bows.get(i - 1).stage()) {
                transitions.add(frame.tick);
            }
            if (!ok) errors.add("frame " + i + " tick " + frame.tick + " " + Arrays.toString(counts) + " " + frame.meshes);
        }
        try {
            Files.writeString(Path.of("captures", "bow-frames.csv"), rows);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (!transitions.equals(List.of(0, 1, 13, 18, 0)) || !errors.isEmpty()) {
            throw new AssertionError("Bow transitions " + transitions + ", incorrect frames " + errors);
        }
        System.out.println("PASS: " + bows.size() + " consecutive bow frames including ticks 1, 13, 18 and release");
    }

    void verify() {
        for (var name : new String[]{"bare", "disabled", "removed", "removed-hand"}) {
            var s = samples.get(name);
            if (s.cyan > 40 || s.magenta > 40 || s.hatX >= 0) throw new AssertionError("Unexpected skin in " + name);
        }
        for (var name : new String[]{"front-0", "back", "rejoined", "replaced", "map"}) {
            var s = samples.get(name);
            if (s.cyan < 80 || s.magenta < 80) throw new AssertionError("Missing sleeves in " + name);
            if ((s.rightX > s.leftX) != (name.equals("back") || name.equals("map"))) throw new AssertionError("Swapped sleeves in " + name);
            if (!name.equals("map") && s.hatX < 0) throw new AssertionError("Missing hat in " + name);
        }
        var right = samples.get("right");
        var left = samples.get("left");
        var swing = samples.get("swing");
        if (right.cyan < 100 || right.magenta > 40 || left.magenta < 100 || left.cyan > 40 || right.rightX <= left.leftX)
            throw new AssertionError("First-person hand did not switch");
        if (swing.cyan < 100 || Math.abs(swing.rightX - right.rightX) < 10)
            throw new AssertionError("Sleeve did not follow the swing");
        if (samples.get("weapon-left").gemHeight == null) throw new AssertionError("Missing left-hand weapon");
        int minX = Integer.MAX_VALUE, maxX = -1, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int i = 0; i <= 10; i++) {
            int x = samples.get("front-" + i).hatX;
            var y = samples.get("weapon-" + i).gemHeight;
            if (x < 0) throw new AssertionError("Missing animated hat at " + i);
            if (y == null) throw new AssertionError("Missing blade or gem at " + i);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        if (maxX - minX < 12) throw new AssertionError("Hat did not move");
        if (maxY - minY < 30) throw new AssertionError("Gem did not move relative to the blade");
        System.out.println("PASS: wardrobe, animation, hands, swing, map, weapon, bow, reload and removal");
    }
}
