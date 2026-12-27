package moe.plushie.armourers_workshop.compat.forge.mixin.client.renderer;

import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.core.client.other.SkinRenderMode;
import net.neoforged.neoforge.client.ClientHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Available("[21, )")
@Mixin(ClientHooks.class)
public class ForgeClientScreenRenderMixin {

    //#if MC >= 260200
    //# @Inject(method = "extractScreen", at = @At(value = "HEAD"), remap = false)
    //# private static void aw2$extractScreenPre(CallbackInfo ci) {
    //#else
    @Inject(method = "drawScreen", at = @At(value = "HEAD"), remap = false)
    private static void aw2$drawScreenPre(CallbackInfo ci) {
    //#endif
        SkinRenderMode.push(SkinRenderMode.GUI);
    }

    //#if MC >= 260200
    //# @Inject(method = "extractScreen", at = @At(value = "RETURN"), remap = false)
    //# private static void aw2$extractScreenPost(CallbackInfo ci) {
    //#else
    @Inject(method = "drawScreen", at = @At(value = "RETURN"), remap = false)
    private static void aw2$drawScreenPost(CallbackInfo ci) {
    //#endif
        SkinRenderMode.pop();
    }
}
