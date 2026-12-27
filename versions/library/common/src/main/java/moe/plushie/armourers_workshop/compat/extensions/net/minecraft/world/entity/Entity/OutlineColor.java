package moe.plushie.armourers_workshop.compat.extensions.net.minecraft.world.entity.Entity;

import moe.plushie.armourers_workshop.api.annotation.Available;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

import manifold.ext.rt.api.Extension;
import manifold.ext.rt.api.This;

@Available("[16, )")
@Extension
public class OutlineColor {

    public static int getOutlineColor(@This Entity entity) {
        var minecraft = Minecraft.getInstance();
        //#if MC >= 260200
        //# if (minecraft.gameRenderer.gameRenderState().levelRenderState.shouldShowEntityOutlines && minecraft.shouldEntityAppearGlowing(entity)) {
        //#else
        if (minecraft.levelRenderer.shouldShowEntityOutlines() && minecraft.shouldEntityAppearGlowing(entity)) {
        //#endif
            return entity.getTeamColor() | 0xff000000;
        }
        return 0;
    }
}
