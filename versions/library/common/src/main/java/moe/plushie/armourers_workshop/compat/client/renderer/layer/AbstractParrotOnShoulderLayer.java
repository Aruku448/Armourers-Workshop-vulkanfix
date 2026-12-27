package moe.plushie.armourers_workshop.compat.client.renderer.layer;

import com.mojang.blaze3d.vertex.PoseStack;
import moe.plushie.armourers_workshop.api.annotation.Available;
import moe.plushie.armourers_workshop.api.annotation.Dist;
import moe.plushie.armourers_workshop.api.annotation.OnlyIn;
import moe.plushie.armourers_workshop.init.client.ClientAttachmentHandler;
//#if MC >= 260200
//# import net.minecraft.client.renderer.SubmitNodeCollector;
//#else
import net.minecraft.client.renderer.MultiBufferSource;
//#endif
import net.minecraft.world.entity.player.Player;

@Available("[16, )")
@OnlyIn(Dist.CLIENT)
public class AbstractParrotOnShoulderLayer {

    private static Player PLAYER;
    //#if MC >= 260200
    //# private static SubmitNodeCollector BUFFER_SOURCE;
    //#else
    private static MultiBufferSource BUFFER_SOURCE;
    //#endif
    private static boolean IS_LEFT;

    //#if MC >= 260200
    //# public static void push(PoseStack poseStackIn, SubmitNodeCollector bufferSourceIn, int i, Player player, boolean bl) {
    //#else
    public static void push(PoseStack poseStackIn, MultiBufferSource bufferSourceIn, int i, Player player, boolean bl) {
    //#endif
        PLAYER = player;
        BUFFER_SOURCE = bufferSourceIn;
        IS_LEFT = bl;
    }

    public static void apply(PoseStack poseStackIn) {
        if (PLAYER != null && BUFFER_SOURCE != null) {
            ClientAttachmentHandler.onRenderParrot(PLAYER, IS_LEFT, poseStackIn, BUFFER_SOURCE);
        }
    }

    public static void pop() {
        PLAYER = null;
        BUFFER_SOURCE = null;
    }
}

