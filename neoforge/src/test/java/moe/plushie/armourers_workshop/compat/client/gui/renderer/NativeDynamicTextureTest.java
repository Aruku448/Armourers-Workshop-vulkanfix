package moe.plushie.armourers_workshop.compat.client.gui.renderer;

import io.netty.buffer.Unpooled;
import moe.plushie.armourers_workshop.compat.client.texture.AbstractSimpleTexture;
import moe.plushie.armourers_workshop.core.client.other.SmartResourceManager;
import moe.plushie.armourers_workshop.core.utils.OpenResourceKey;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static moe.plushie.armourers_workshop.compat.client.gui.renderer.NativeGuiClipTest.check;

public class NativeDynamicTextureTest {
    public static void main(String[] args) throws Exception {
        var key = OpenResourceKey.create("armourers_workshop", "textures/dynamic/regression.png");
        var manager = SmartResourceManager.getInstance();
        var png = Unpooled.wrappedBuffer(Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLbtAAAAABJRU5ErkJggg=="));
        var metaKey = key.withPath(key.path() + ".mcmeta");
        var meta = Unpooled.copiedBuffer("{\"texture\":{\"blur\":true,\"clamp\":true}}", StandardCharsets.UTF_8);
        try {
            manager.register(key, png);
            manager.register(metaKey, meta);
            try (var texture = AbstractSimpleTexture.create(key);
                 var contents = texture.loadContents(ResourceManager.Empty.INSTANCE)) {
                check(contents.image().getWidth() == 1, "in-memory PNG decoded");
                check(contents.blur() && contents.clamp(), "dynamic filter and clamp metadata retained");
            }
        } finally {
            manager.unregister(key);
            manager.unregister(metaKey);
            check(png.release() && meta.release(), "dynamic data released");
        }
        System.out.println("PASS: dynamic PNG and metadata load from registered memory bytes");
    }
}
