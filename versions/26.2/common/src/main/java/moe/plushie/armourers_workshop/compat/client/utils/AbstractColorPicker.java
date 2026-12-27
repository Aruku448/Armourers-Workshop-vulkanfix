package moe.plushie.armourers_workshop.compat.client.utils;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

import java.util.function.IntConsumer;

public class AbstractColorPicker {

    /** Returns an opaque ARGB sample, or zero if the window has no current color target. */
    public static void pick(float x, float y, IntConsumer consumer) {
        var minecraft = Minecraft.getInstance();
        var texture = minecraft.gameRenderer.mainRenderTarget().getColorTexture();
        if (texture == null || texture.isClosed()) {
            consumer.accept(0);
            return;
        }
        var window = minecraft.getWindow();
        int width = texture.getWidth(0);
        int height = texture.getHeight(0);
        // Match the bottom-up RGBA layout used by Minecraft's screenshot reader.
        int px = Math.clamp((int) (x * width / window.getGuiScaledWidth()), 0, width - 1);
        int py = height - 1 - Math.clamp((int) (y * height / window.getGuiScaledHeight()), 0, height - 1);
        var device = RenderSystem.getDevice();
        var buffer = device.createBuffer(() -> "AW color sample", GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, texture.getFormat().blockSize());
        try {
            device.createCommandEncoder().copyTextureToBuffer(texture, buffer, 0, () -> {
                int color;
                try (buffer; var read = buffer.map(true, false)) {
                    var rgba = read.data();
                    color = 0xff000000 | (rgba.get(0) & 255) << 16 | (rgba.get(1) & 255) << 8 | (rgba.get(2) & 255);
                }
                minecraft.execute(() -> consumer.accept(color));
            }, 0, px, py, 1, 1);
        } catch (RuntimeException | Error exception) {
            if (!buffer.isClosed()) {
                buffer.close();
            }
            throw exception;
        }
    }
}
