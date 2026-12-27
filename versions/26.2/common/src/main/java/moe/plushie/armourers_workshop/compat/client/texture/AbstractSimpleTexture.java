package moe.plushie.armourers_workshop.compat.client.texture;

import com.mojang.blaze3d.platform.NativeImage;
import moe.plushie.armourers_workshop.core.client.other.SmartResourceManager;
import moe.plushie.armourers_workshop.core.utils.OpenResourceKey;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceMetadata;

import java.io.IOException;

public class AbstractSimpleTexture {
    public static SimpleTexture create(OpenResourceKey key) {
        return new SimpleTexture(key.get()) {
            @Override
            public TextureContents loadContents(ResourceManager manager) throws IOException {
                var resources = SmartResourceManager.getInstance();
                var pixels = resources.getResource(PackType.CLIENT_RESOURCES, key);
                if (pixels == null) {
                    return super.loadContents(manager);
                }

                // A texture may be registered after the pack index was built. Read both
                // resources from the dynamic pack, including Minecraft's sampler metadata.
                var meta = resources.getResource(PackType.CLIENT_RESOURCES, key.withPath(key.path() + ".mcmeta"));
                var metadata = meta == null ? ResourceMetadata.EMPTY : ResourceMetadata.fromJsonStream(meta.get());
                var settings = metadata.getSection(TextureMetadataSection.TYPE).orElse(null);
                try (var stream = pixels.get()) {
                    return new TextureContents(NativeImage.read(stream), settings);
                }
            }
        };
    }
}
