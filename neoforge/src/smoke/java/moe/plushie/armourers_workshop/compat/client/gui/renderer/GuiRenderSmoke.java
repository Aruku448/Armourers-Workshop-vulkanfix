package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import com.apple.library.coregraphics.CGRect;
import com.apple.library.foundation.NSString;
import com.mojang.blaze3d.systems.RenderSystem;
import moe.plushie.armourers_workshop.compat.client.texture.AbstractImageTextureDownloader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/** Exercises the native PiP and texture readback paths without modifying the visible screen. */
public final class GuiRenderSmoke {

    public static CompletableFuture<Void> draw() {
        var mc = Minecraft.getInstance();
        var gui = new GuiRenderState();
        var graphics = new GuiGraphicsExtractor(mc, gui, 0, 0);
        float[] previewFront = {0, 0, -1, 0};
        AbstractGuiGraphicsRenderer.wrap(graphics, 32, 32, 0, 0, 0, context -> {
            context.fillRect(0, 0, 28, 32, 0xffff0000);
            context.fillRect(28, 0, 32, 32, 0x80ff0000);
            context.addClipPath(new CGRect(4, 3, 12, 10));
            context.fillRect(0, 0, 32, 14, 0xff00ff00);
            context.removeClipPath();
            context.fillRect(18, 12, 24, 20, 0xff0000ff);
            context.drawText(new NSString("A"), 25, 20, 0xffffffff);
            context.draw((pose, buffers) -> {
                // Entity previews turn model -Z toward the viewer. PiP must preserve that direction.
                pose.scale(1, 1, -1);
                pose.last().transformPose(previewFront);
            });
        });

        var image = new CompletableFuture<BufferedImage>();
        var renderer = new AbstractComposeGuiGraphicsRenderer();
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        RenderSystem.backupProjectionMatrix();
        try {
            gui.forEachPictureInPicture(state -> renderer.prepare((AbstractComposeGuiGraphicsState) state, gui,
                    mc.gameRenderer.featureRenderDispatcher(), 2));
            if (!(previewFront[2] > 0)) throw new AssertionError("PiP preview faces away, Z=" + previewFront[2]);
            var blits = new ArrayList<BlitRenderState>();
            gui.forEachElement(element -> {
                if (element instanceof BlitRenderState blit) blits.add(blit);
            }, GuiRenderState.TraverseRange.ALL);
            if (blits.size() != 1) throw new AssertionError("Expected one PiP layer, got " + blits.size());
            var texture = blits.getFirst().textureSetup().texure0().texture();
            new AbstractImageTextureDownloader().downloadTexture(texture, (result, failure) -> {
                if (failure != null) image.completeExceptionally(failure);
                else image.complete(result);
            });
        } catch (Throwable error) {
            image.completeExceptionally(error);
        } finally {
            RenderSystem.outputColorTextureOverride = color;
            RenderSystem.outputDepthTextureOverride = depth;
            RenderSystem.restoreProjectionMatrix();
        }
        return image.whenComplete((value, error) -> renderer.close()).thenAccept(GuiRenderSmoke::check);
    }

    private static void check(BufferedImage image) {
        // Readback retains the texture's native Y origin. Check both the clipped region and
        // its mirror so a wrongly inverted scissor cannot pass by simply drawing a full row.
        int y = image.getRGB(12, 14) == 0xff00ff00 ? 14 : 49;
        pixel(image, 12, y, 0xff00ff00);
        pixel(image, 12, 63 - y, 0xffff0000);
        pixel(image, 2, y, 0xffff0000);
        pixel(image, 40, 32, 0xff0000ff);
        pixel(image, 60, 32, 0x80800000); // PiP stores premultiplied color and retains alpha.
        for (int row = 0; row < 64; row++) {
            for (int col = 48; col < 64; col++) {
                if (image.getRGB(col, row) == 0xffffffff) {
                    System.out.println("PASS: Vulkan GUI PiP, scaled scissor, glyphs and skin texture readback");
                    return;
                }
            }
        }
        throw new AssertionError("Missing GUI glyph");
    }

    private static void pixel(BufferedImage image, int x, int y, int expected) {
        int actual = image.getRGB(x, y);
        if (actual != expected) throw new AssertionError("GUI pixel %d,%d expected %08x, got %08x".formatted(x, y, expected, actual));
    }
}
