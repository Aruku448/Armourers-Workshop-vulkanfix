package moe.plushie.armourers_workshop.compat.forge.mixin.client.other;

import com.mojang.blaze3d.platform.InputConstants;
import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.compat.forge.AbstractForgeKeyMapping;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.settings.KeyMappingLookup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

@Available("[21, )")
@Mixin(KeyMappingLookup.class)
public class ForgeKeyMappingMixin {

    //#if MC >= 260200
    //# @Inject(method = "getAll(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)Ljava/util/List;", at = @At("RETURN"))
    //# private void aw$getAll(InputConstants.Key keyCode, boolean releasing, CallbackInfoReturnable<List<KeyMapping>> cir) {
    //#else
    @Inject(method = "getAll", at = @At("RETURN"))
    private void aw$getAll(InputConstants.Key keyCode, CallbackInfoReturnable<List<KeyMapping>> cir) {
    //#endif
        var mappings = AbstractForgeKeyMapping.findKeysByCode(keyCode);
        //#if MC >= 260200
        //# if (mappings == null) {
            //# return;
        //# }
        //# var matches = cir.getReturnValue();
        //# for (var mapping : mappings) {
            //# if (!matches.contains(mapping)) {
                //# matches.add(mapping);
            //# }
        //# }
        //#else
        if (mappings != null) {
            cir.getReturnValue().addAll(mappings);
        }
        //#endif
    }
}
