package moe.plushie.armourers_workshop.test;

import moe.plushie.armourers_workshop.core.crafting.recipe.SkinningRecipes;
import moe.plushie.armourers_workshop.core.data.DataDomain;
import moe.plushie.armourers_workshop.core.math.OpenRectangle3f;
import moe.plushie.armourers_workshop.core.math.OpenTransform3f;
import moe.plushie.armourers_workshop.core.math.OpenVector3f;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.SkinMarker;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimationData;
import moe.plushie.armourers_workshop.core.skin.geometry.SkinGeometryTypes;
import moe.plushie.armourers_workshop.core.skin.geometry.collection.SkinGeometrySetV1;
import moe.plushie.armourers_workshop.core.skin.part.SkinPart;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTypes;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperties;
import moe.plushie.armourers_workshop.core.skin.property.SkinProperty;
import moe.plushie.armourers_workshop.core.skin.property.SkinSettings;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.core.skin.texture.SkinPaintColor;
import moe.plushie.armourers_workshop.core.utils.OpenDirection;
import moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext;
import moe.plushie.armourers_workshop.core.utils.OpenItemTransforms;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Weapon skins with visible motion and distinct bow draw stages. */
public final class AnimatedWeapon {
    public static final String NAME = "Beacon Sword";
    public static final String BONE = "Gem";
    public static final int BLADE = 0xff305cff;
    public static final int GEM = 0xffff7200;
    public static final List<String> BOW_PARTS = List.of("Bow stage 0", "Bow stage 1", "Bow stage 2", "Bow stage 3",
            "Bow gem 0", "Bow gem 1", "Bow gem 2", "Bow gem 3");
    public static final List<Integer> BOW_COLORS = List.of(0xff00ff50, 0xffff3040, 0xffa040ff, 0xff20a0ff,
            0xffff8080, 0xffff9400, 0xff60ffb0, 0xffe030ff);

    private AnimatedWeapon() {
    }

    public static ItemStack create(ServerPlayer player) {
        var gem = new SkinPart.Builder(SkinPartTypes.ADVANCED)
                .name(BONE)
                .geometries(rows(GEM, -10, -3, 2, 4, 4, 2))
                .build();
        var blade = new SkinPart.Builder(SkinPartTypes.ITEM_SWORD)
                .name("Blade")
                .geometries(rows(BLADE, -19, -4,
                        2, 4, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6, 6,
                        10, 10, 2, 2, 2, 2, 2, 2, 4))
                .children(List.of(gem))
                .build();
        var properties = new SkinProperties();
        properties.put(SkinProperty.ALL_CUSTOM_NAME, NAME);
        var skin = new Skin.Builder(SkinTypes.ITEM_SWORD)
                .version(SkinSerializer.Versions.LATEST)
                .properties(properties)
                .parts(List.of(blade))
                .animations(List.of(AnimatedHat.idle(BONE, 0, 3, 0)))
                .build();
        return bind(player, Items.DIAMOND_SWORD, AnimatedHat.roundTrip(skin));
    }

    public static ItemStack createOversized(ServerPlayer player, boolean explicit) {
        var part = new SkinPart.Builder(SkinPartTypes.ITEM)
                .geometries(rows(BLADE, -8, 12, 48, 48, 48, 48))
                .build();
        var settings = new SkinSettings();
        if (explicit) {
            var poses = new OpenItemTransforms();
            poses.put(OpenItemDisplayContext.FIRST_PERSON_RIGHT_HAND, OpenTransform3f.create(
                    new OpenVector3f(4, 3, -12), OpenVector3f.ZERO, new OpenVector3f(.75f, .5f, .25f)));
            poses.put(OpenItemDisplayContext.FIRST_PERSON_LEFT_HAND, OpenTransform3f.createTranslateTransform(2, 5, -16));
            settings.setItemTransforms(poses);
        }
        var skin = new Skin.Builder(SkinTypes.ITEM)
                .version(SkinSerializer.Versions.LATEST)
                .settings(settings)
                .parts(List.of(part))
                .build();
        return bind(player, Items.CROSSBOW, skin);
    }

    public static ItemStack createBow(ServerPlayer player) {
        var types = List.of(SkinPartTypes.ITEM_BOW0, SkinPartTypes.ITEM_BOW1, SkinPartTypes.ITEM_BOW2, SkinPartTypes.ITEM_BOW3);
        var frames = new ArrayList<SkinPart>();
        var animators = new ArrayList<SkinAnimationData.Animator>();
        for (int i = 0; i < types.size(); i++) {
            // Separate the stages vertically so a second visible frame cannot hide behind the first.
            int y = -14 + 4 * i;
            var marker = new SkinMarker((byte) 0, (byte) (y + 1), (byte) -10, (byte) (OpenDirection.NORTH.get3DDataValue() + 1));
            String bone = BOW_PARTS.get(4 + i);
            animators.add(AnimatedHat.motion(bone, 1, 0, 0));
            var gem = new SkinPart.Builder(SkinPartTypes.ADVANCED)
                    .name(bone)
                    .geometries(rowsAt(6, BOW_COLORS.get(4 + i), y, -10, 2, 2))
                    .build();
            frames.add(new SkinPart.Builder(types.get(i))
                    .name(BOW_PARTS.get(i))
                    .children(List.of(gem))
                    .markers(List.of(marker))
                    .geometries(rows(BOW_COLORS.get(i), y, -10, 4, 6, 4))
                    .build());
        }
        var properties = new SkinProperties();
        properties.put(SkinProperty.ALL_CUSTOM_NAME, "Signal Bow");
        var skin = new Skin.Builder(SkinTypes.ITEM_BOW)
                .version(SkinSerializer.Versions.LATEST)
                .properties(properties)
                .parts(frames)
                .animations(List.of(new SkinAnimationData("idle", 2, SkinAnimationData.Loop.LOOP, animators)))
                .build();
        return bind(player, Items.BOW, AnimatedHat.roundTrip(skin));
    }

    private static ItemStack bind(ServerPlayer player, Item item, Skin skin) {
        var server = player.level().getServer();
        if (server.isDedicatedServer() || !server.isSameThread()) {
            throw new IllegalStateException("Weapon test requires the integrated server thread");
        }
        var id = SkinLoader.getInstance().saveSkin("", skin);
        if (!DataDomain.DATABASE.matches(id)) throw new AssertionError("Failed to save " + skin.customName());

        var descriptor = new SkinDescriptor(id, skin.type());
        var inputs = new SimpleContainer(ItemStack.EMPTY, new ItemStack(item), descriptor.asItemStack());
        var options = new SkinDescriptor.Options();
        options.setEmbeddedItemRenderer(2);
        var weapon = SkinningRecipes.getRecipeOutput(inputs, options);
        var applied = SkinDescriptor.of(weapon);
        if (!weapon.is(item) || applied.type() != skin.type() || !id.equals(applied.identifier())) {
            throw new AssertionError("Skinning recipe did not bind " + id + " to " + item);
        }
        return weapon;
    }

    private static SkinGeometrySetV1 rows(int color, int y, int z, int... widths) {
        return rowsAt(0, color, y, z, widths);
    }

    private static SkinGeometrySetV1 rowsAt(int offsetX, int color, int y, int z, int... widths) {
        var cubes = new SkinGeometrySetV1(Arrays.stream(widths).sum());
        var paint = SkinPaintColor.of(color);
        int index = 0;
        for (int width : widths) {
            for (int x = 0; x < width; ++x) {
                var cube = cubes.get(index++);
                cube.setType(SkinGeometryTypes.BLOCK_GLOWING);
                cube.setBoundingBox(new OpenRectangle3f(offsetX + x - width / 2, y, z, 1, 1, 1));
                for (var face : OpenDirection.values()) cube.setPaintColor(face, paint);
            }
            ++y;
        }
        return cubes;
    }
}
