package moe.plushie.armourers_workshop.core.crafting.recipe;

//#if MC >= 260200
//# import moe.plushie.armourers_workshop.compat.extensions.net.minecraft.world.item.ItemStack.EquippableAPI;
//#endif
import moe.plushie.armourers_workshop.core.skin.SkinType;
import moe.plushie.armourers_workshop.core.utils.OpenEquipmentSlot;
import net.minecraft.world.item.ItemStack;

public class SkinningArmourRecipe extends SkinningRecipe {

    private OpenEquipmentSlot slotType;

    public SkinningArmourRecipe(SkinType skinType) {
        super(skinType);
        if (skinType instanceof SkinType.Armor armorType) {
            slotType = armorType.slotType();
        }
    }

    @Override
    protected boolean isValidTarget(ItemStack itemStack) {
        if (slotType != null) {
            //#if MC >= 260200
            //# return slotType == EquippableAPI.getEquipmentSlot(itemStack);
            //#else
            return slotType == itemStack.getEquipmentSlot();
            //#endif
        }
        return false;
    }
}
