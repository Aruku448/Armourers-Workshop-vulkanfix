package moe.plushie.armourers_workshop.compat.client.texture;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.api.core.IResultHandler;
import moe.plushie.armourers_workshop.core.client.texture.PlayerSkinDecoder;
import moe.plushie.armourers_workshop.core.utils.OpenResourceKey;
import moe.plushie.armourers_workshop.utils.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;

import java.awt.image.BufferedImage;
import java.util.Optional;

@OnlyIn(Dist.CLIENT)
public class AbstractImageTextureDownloader {

    public void download(OpenResourceKey key, IResultHandler<BufferedImage> handler) {
        RenderSystem.recordRenderCall(() -> {
            try {
                var texture = Minecraft.getInstance().getTextureManager().getTexture(key.get());
                downloadTexture(texture.getTexture(), (image, error) -> RenderSystem.recordRenderCall(() -> handler.apply(image, error)));
            } catch (Exception failure) {
                handler.abort(failure);
            }
        });
    }

    /** Reads a borrowed skin texture on the render thread, including offscreen targets. */
    public void downloadTexture(GpuTexture source, IResultHandler<BufferedImage> handler) {
        RenderSystem.assertOnRenderThread();
        int width = source.getWidth(0);
        int height = source.getHeight(0);
        if ((source.usage() & GpuTexture.USAGE_COPY_SRC) != 0 && source.getFormat() == GpuFormat.RGBA8_UNORM) {
            readPixels(source, width, height, handler);
            return;
        }

        // Use the native non-blending screen blit so the downloaded alpha is unchanged.
        var device = RenderSystem.getDevice();
        var target = device.createTexture(() -> "AW skin readback", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT,
                GpuFormat.RGBA8_UNORM, width, height, 1, 1);
        try {
            try (var destination = device.createTextureView(target);
                 var input = device.createTextureView(source);
                 var pass = device.createCommandEncoder().createRenderPass(() -> "Copy AW skin", destination, Optional.empty())) {
                pass.setPipeline(RenderPipelines.TRACY_BLIT);
                RenderSystem.bindDefaultUniforms(pass);
                pass.bindTexture("InSampler", input, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                pass.draw(3, 1, 0, 0);
            }
            readPixels(target, width, height, (image, error) -> {
                target.close();
                handler.apply(image, error);
            });
        } catch (RuntimeException | Error failure) {
            target.close();
            throw failure;
        }
    }

    private void readPixels(GpuTexture source, int width, int height, IResultHandler<BufferedImage> handler) {
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        var pixels = device.createBuffer(() -> "AW skin pixels", GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, 4L * width * height);
        try {
            encoder.copyTextureToBuffer(source, pixels, 0, () -> {
                BufferedImage image;
                try (pixels; var view = pixels.map(true, false)) {
                    image = PlayerSkinDecoder.getInstance().decode(width, height, view.data());
                } catch (Exception failure) {
                    handler.abort(failure);
                    return;
                }
                handler.accept(image);
            }, 0);
        } catch (RuntimeException | Error failure) {
            pixels.close();
            throw failure;
        }
    }
}
