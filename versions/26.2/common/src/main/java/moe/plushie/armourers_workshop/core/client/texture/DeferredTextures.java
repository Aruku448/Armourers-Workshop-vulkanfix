package moe.plushie.armourers_workshop.core.client.texture;

import moe.plushie.armourers_workshop.api.client.IRenderType;
import moe.plushie.armourers_workshop.api.data.IAssociatedContainer;
import moe.plushie.armourers_workshop.compat.client.texture.AbstractSimpleTexture;
import moe.plushie.armourers_workshop.core.utils.CacheQueue;
import moe.plushie.armourers_workshop.core.utils.OpenResourceKey;
import net.minecraft.client.renderer.texture.TextureManager;

import java.time.Duration;

final class DeferredTextures {

    // Submitted geometry can outlive its callback. Keep one reference per texture
    // until the frame-end cache drain sees that it has fallen out of use.
    private final CacheQueue<SmartTexture, SmartTexture> submitted = new CacheQueue<>(Duration.ofSeconds(5), SmartTexture::release);

    void pin(IRenderType renderType) {
        if (!(renderType instanceof IAssociatedContainer)) {
            return;
        }
        var texture = SmartTexture.of(renderType);
        if (texture == null || submitted.get(texture) != null) {
            return;
        }
        try {
            texture.retain();
            submitted.put(texture, texture);
        } catch (RuntimeException | Error failure) {
            texture.release();
            throw failure;
        }
    }

    void clear() {
        submitted.clearAll();
    }

    static void register(TextureManager manager, OpenResourceKey key) {
        var resource = AbstractSimpleTexture.create(key);
        try {
            manager.registerAndLoad(key.get(), resource);
        } catch (RuntimeException | Error failure) {
            // TextureManager takes ownership only after applying the image and sampler.
            resource.close();
            throw failure;
        }
    }
}
