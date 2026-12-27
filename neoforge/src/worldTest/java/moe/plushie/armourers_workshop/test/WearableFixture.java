package moe.plushie.armourers_workshop.test;

import moe.plushie.armourers_workshop.core.capability.SkinWardrobe;
import moe.plushie.armourers_workshop.core.data.DataDomain;
import moe.plushie.armourers_workshop.core.data.DataManager;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.menu.SkinSlotType;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.collection.SkinGeometrySetV1;
import moe.plushie.armourers_workshop.core.skin.geometry.cube.SkinCube;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartType;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintColor;
import moe.plushie.armourers_workshop.core.utils.OpenDirection;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;

/** Test-world items follow the usual armourer save and wardrobe sync paths. */
public final class WearableFixture {
    private static final String MARKER = "armourers_workshop:world_test_skin";
    private static final int MAGENTA = 0xffff00ff;
    private static final int CYAN = 0xff00ffff;

    private WearableFixture() {
    }

    private static Skin sleeves() {
        var properties = new SkinProperties();
        properties.put(SkinProperty.ALL_CUSTOM_NAME, "Neon Sleeves");
        return new Skin.Builder(SkinTypes.ARMOR_CHEST)
                .properties(properties)
                .parts(List.of(sleeve(SkinPartTypes.BIPPED_LEFT_ARM, MAGENTA),
                        sleeve(SkinPartTypes.BIPPED_RIGHT_ARM, CYAN)))
                .build();
    }

    public static void equip(ServerPlayer player) {
        equip(player, SkinSlotType.CHEST, sleeves());
        equip(player, SkinSlotType.HEAD, AnimatedHat.create());
    }

    public static void verifyReload(ServerPlayer player) {
        var wardrobe = serverWardrobe(player);
        if (!isEquipped(player) || !hasHat(player)) throw new AssertionError("Wardrobe did not persist");
        verifySaved(SkinDescriptor.of(wardrobe.getItem(SkinSlotType.CHEST, 0)).identifier(), sleeves());
        verifySaved(SkinDescriptor.of(wardrobe.getItem(SkinSlotType.HEAD, 0)).identifier(), AnimatedHat.create());
    }

    public static boolean isEquipped(Player player) {
        return marked(SkinWardrobe.of(player), SkinSlotType.CHEST);
    }

    public static boolean hasHat(Player player) {
        return marked(SkinWardrobe.of(player), SkinSlotType.HEAD);
    }

    public static void remove(ServerPlayer player) {
        var wardrobe = serverWardrobe(player);
        for (var slot : List.of(SkinSlotType.CHEST, SkinSlotType.HEAD)) {
            if (marked(wardrobe, slot)) {
                wardrobe.setItem(slot, 0, ItemStack.EMPTY);
            }
        }
        wardrobe.broadcast();
    }

    private static SkinWardrobe serverWardrobe(ServerPlayer player) {
        var server = player.level().getServer();
        if (server.isDedicatedServer() || !server.isSameThread()) {
            throw new IllegalStateException("Wearable tests require the integrated server thread");
        }
        var wardrobe = SkinWardrobe.of(player);
        if (wardrobe == null) throw new AssertionError("No player wardrobe");
        return wardrobe;
    }

    private static boolean marked(SkinWardrobe wardrobe, SkinSlotType slot) {
        if (wardrobe == null) return false;
        var stack = wardrobe.getItem(slot, 0);
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null || !data.contains(MARKER)) return false;
        var descriptor = SkinDescriptor.of(stack);
        return descriptor.type() == slot.skinType() && DataDomain.DATABASE.matches(descriptor.identifier())
                && descriptor.identifier().equals(data.copyTag().getStringOr(MARKER, ""));
    }

    private static void equip(ServerPlayer player, SkinSlotType slot, Skin skin) {
        var wardrobe = serverWardrobe(player);
        if (skin.type() != slot.skinType() || wardrobe.getUnlockedSize(slot) < 1) {
            throw new AssertionError("Unavailable wardrobe slot " + slot);
        }
        if (marked(wardrobe, slot)) {
            verifySaved(SkinDescriptor.of(wardrobe.getItem(slot, 0)).identifier(), skin);
        } else {
            if (!wardrobe.getItem(slot, 0).isEmpty()) throw new AssertionError("Occupied wardrobe slot " + slot);
            var id = SkinLoader.getInstance().saveSkin("", skin);
            if (!DataDomain.DATABASE.matches(id)) throw new AssertionError("Failed to save " + skin.customName());
            // Local saves are asynchronous. verifyReload checks the database after the world reopens.
            var stack = new SkinDescriptor(id, skin.type()).asItemStack();
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(MARKER, id));
            wardrobe.setItem(slot, 0, stack);
            if (!marked(wardrobe, slot)) throw new AssertionError("Failed to equip " + skin.customName());
        }
        wardrobe.broadcast();
    }

    // Read the world database directly so a cached SkinLoader entry cannot mask a failed save.
    private static void verifySaved(String id, Skin expected) {
        try {
            var saved = DataManager.getInstance().loadSkin(DataDomain.getPath(id));
            if (saved.type() != expected.type() || !expected.customName().equals(saved.customName())
                    || saved.parts().size() != expected.parts().size()
                    || saved.animations().size() != expected.animations().size()) {
                throw new AssertionError("Skin changed when persisted " + id);
            }
            if (saved.type() == SkinTypes.ARMOR_CHEST) {
                verifySleeve(saved.parts().get(0), SkinPartTypes.BIPPED_LEFT_ARM, MAGENTA);
                verifySleeve(saved.parts().get(1), SkinPartTypes.BIPPED_RIGHT_ARM, CYAN);
            }
        } catch (Exception e) {
            throw new AssertionError("Cannot read saved skin " + id, e);
        }
    }

    private static void verifySleeve(SkinPart part, SkinPartType arm, int color) {
        if (part.type() != arm || part.geometries().size() != 200) throw new AssertionError("Lost sleeve " + arm);
        for (var voxel : part.geometries()) {
            if (!(voxel instanceof SkinCube cube) || cube.type() != SkinGeometryTypes.BLOCK_GLOWING) {
                throw new AssertionError("Non-glowing voxel in " + arm);
            }
            for (var side : OpenDirection.values()) {
                if (cube.getPaintColor(side).argb() != color) throw new AssertionError("Wrong sleeve color " + arm);
            }
        }
    }

    private static SkinPart sleeve(SkinPartType arm, int color) {
        // A one-voxel shell around the 4x4 arm, with two rows left open at the wrist.
        var origin = arm.origin();
        var paint = SkinPaintColor.of(color);
        var cubes = new SkinGeometrySetV1(10 * (6 * 6 - 4 * 4));
        int index = 0;
        for (int y = 0; y < 10; y++) {
            for (int x = -1; x <= 4; x++) {
                for (int z = -1; z <= 4; z++) {
                    if (x >= 0 && x < 4 && z >= 0 && z < 4) continue;
                    var cube = cubes.get(index++);
                    cube.setType(SkinGeometryTypes.BLOCK_GLOWING);
                    cube.setBoundingBox(new OpenRectangle3f(origin.x() + x, origin.y() + y, origin.z() + z, 1, 1, 1));
                    for (var face : OpenDirection.values()) cube.setPaintColor(face, paint);
                }
            }
        }
        return new SkinPart.Builder(arm).geometries(cubes).build();
    }
}
