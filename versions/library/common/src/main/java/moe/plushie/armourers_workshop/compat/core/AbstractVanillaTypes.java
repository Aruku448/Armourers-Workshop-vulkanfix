package moe.plushie.armourers_workshop.compat.core;

import net.minecraft.world.entity.EntityType;
//#if MC >= 260200
//# import net.minecraft.world.entity.EntityTypes;
//#endif
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

public final class AbstractVanillaTypes {

    private AbstractVanillaTypes() {
    }

    public static EntityType<ItemEntity> item() {
        //#if MC >= 260200
        //# return EntityTypes.ITEM;
        //#else
        return EntityType.ITEM;
        //#endif
    }

    public static EntityType<Player> player() {
        //#if MC >= 260200
        //# return EntityTypes.PLAYER;
        //#else
        return EntityType.PLAYER;
        //#endif
    }

    public static Block redBed() {
        //#if MC >= 260200
        //# return Blocks.BED.red();
        //#else
        return Blocks.RED_BED;
        //#endif
    }
}
