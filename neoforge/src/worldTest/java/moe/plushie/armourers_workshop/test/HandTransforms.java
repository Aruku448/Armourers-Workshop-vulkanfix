package moe.plushie.armourers_workshop.test;

import moe.plushie.armourers_workshop.api.client.IGraphicsContext;
import moe.plushie.armourers_workshop.api.client.IGraphicsElement;
import moe.plushie.armourers_workshop.compat.client.entity.state.AbstractItemStackRenderState;
import moe.plushie.armourers_workshop.core.client.animation.AnimationManager;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkin;
import moe.plushie.armourers_workshop.core.client.bake.BakedSkinPart;
import moe.plushie.armourers_workshop.core.client.bake.SkinBakery;
import moe.plushie.armourers_workshop.core.client.other.EntitySlot;
import moe.plushie.armourers_workshop.core.client.other.SkinItemProperties;
import moe.plushie.armourers_workshop.core.client.other.SkinItemSource;
import moe.plushie.armourers_workshop.core.client.render.EmbeddedItemStackRenderer;
import moe.plushie.armourers_workshop.core.client.render.element.SkinPartElement;
import moe.plushie.armourers_workshop.core.client.render.model.EmbeddedItemModel;
import moe.plushie.armourers_workshop.core.client.render.model.SkinItemModelManager;
import moe.plushie.armourers_workshop.core.client.render.state.SkinRenderState;
import moe.plushie.armourers_workshop.core.data.ticket.TicketManager;
import moe.plushie.armourers_workshop.core.math.OpenMatrix4f;
import moe.plushie.armourers_workshop.core.math.OpenPoseStack;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinType;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.part.SkinPartTransform;
import moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext.FIRST_PERSON_LEFT_HAND;
import static moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
import static moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext.GUI;
import static moe.plushie.armourers_workshop.core.utils.OpenItemDisplayContext.THIRD_PERSON_RIGHT_HAND;

/** Capture the matrix submitted for the actual held skin, including the embedded renderer's transforms. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.CLIENT)
public final class HandTransforms implements IGraphicsContext {
    private static final Identifier PACK = Identifier.fromNamespaceAndPath(ModConstants.MOD_ID, "hand_transforms");
    private final OpenPoseStack pose = new OpenPoseStack();
    private OpenMatrix4f submitted;

    @SubscribeEvent
    public static void register(AddPackFindersEvent event) {
        event.addPackFinders(PACK, PackType.CLIENT_RESOURCES, Component.literal("Wear test hand transforms"),
                PackSource.BUILT_IN, false, Pack.Position.TOP);
    }

    static CompletableFuture<Void> setPack(Minecraft mc, boolean enabled) {
        var packs = mc.getResourcePackRepository();
        String id = "mod/" + PACK;
        boolean changed = enabled ? packs.addPack(id) : packs.removePack(id);
        if (!changed) throw new AssertionError("Could not switch " + id + " to " + enabled);
        return mc.reloadResourcePacks().orTimeout(90, TimeUnit.SECONDS);
    }

    static boolean ready(Minecraft mc, boolean explicit) {
        var descriptor = SkinDescriptor.of(mc.player.getMainHandItem());
        if (descriptor.type() != SkinTypes.ITEM) return false;
        var skin = SkinBakery.getInstance().loadSkin(TicketManager.INVENTORY.get(descriptor));
        return skin != null && (skin.skin().itemTransforms() != null) == explicit;
    }

    private static EmbeddedItemModel held(Minecraft mc) {
        var stack = mc.player.getMainHandItem();
        var model = mc.getModelManager().getItemModel(stack.get(DataComponents.ITEM_MODEL));
        var state = AbstractItemStackRenderState.wrap(stack, mc.getItemModelResolver(), mc.level, mc.player, model);
        return EmbeddedItemStackRenderer.extract(stack, state, mc.player);
    }

    static void checkDefault(Minecraft mc) {
        var item = held(mc);
        checkFirstAnimatedFrame(item);
        checkUsePose(mc, Items.SHIELD, SkinTypes.ITEM_SHIELD, "skin/shield_blocking");
        checkUsePose(mc, Items.TRIDENT, SkinTypes.ITEM_TRIDENT, "skin/trident_throwing");
        // The 48-voxel skin should span 24 voxels and end at Z = 2 in either hand.
        check(item, FIRST_PERSON_RIGHT_HAND, 0, 1, -4.5f, .5f, .5f, .5f);
        check(item, FIRST_PERSON_LEFT_HAND, 0, 1, -4.5f, -.5f, .5f, .5f);
        check(item, THIRD_PERSON_RIGHT_HAND, 0, 2, 2, 1, 1, 1);

        var resolver = item.renderState().itemModelResolver();
        var model = SkinItemModelManager.getInstance().getModel(SkinTypes.ITEM);
        var skinStack = item.skin().asItemStack();
        var selected = resolver.resolve(model, skinStack, 0, FIRST_PERSON_RIGHT_HAND);
        if (!ModConstants.key("skin/unknown_item").equals(selected.name()) || resolver.resolve(model, skinStack, 0, GUI) != model) {
            throw new AssertionError("is_skin did not select the hand-only skin model");
        }
    }

    private static void checkUsePose(Minecraft mc, Item item, SkinType type, String expected) {
        var player = mc.player;
        var previous = player.getOffhandItem();
        var stack = new ItemStack(item);
        var model = SkinItemModelManager.getInstance().getModel(type);
        try {
            player.setItemInHand(InteractionHand.OFF_HAND, stack);
            if (model.resolve(stack, player, mc.level, 0, FIRST_PERSON_LEFT_HAND) != model) {
                throw new AssertionError("Unexpected idle model for " + item);
            }
            player.startUsingItem(InteractionHand.OFF_HAND);
            var active = model.resolve(stack, player, mc.level, 0, FIRST_PERSON_LEFT_HAND);
            if (!ModConstants.key(expected).equals(active.name()) ||
                    model.resolve(stack.copy(), player, mc.level, 0, FIRST_PERSON_RIGHT_HAND) != model) {
                throw new AssertionError("Wrong active hand for " + expected);
            }
        } finally {
            player.stopUsingItem();
            player.setItemInHand(InteractionHand.OFF_HAND, previous);
        }
    }

    private static void checkFirstAnimatedFrame(EmbeddedItemModel item) {
        // Reuse the held item's geometry with fresh transforms and an empty bounds cache.
        var original = SkinBakery.getInstance().loadSkin(TicketManager.INVENTORY.get(item.skin()));
        var root = original.parts().getFirst();
        var part = new BakedSkinPart(root.part(), new SkinPartTransform(root.part(), null), root.quads());
        var bone = root.name().isEmpty() ? root.type().name() : root.name();
        var skin = new Skin.Builder(SkinTypes.ITEM).parts(List.of(root.part())).properties(original.properties().copy())
                .animations(List.of(AnimatedHat.idle(bone, 4, 0, 0))).build();
        var animated = new BakedSkin(original.identifier(), skin.type(), new ArrayList<>(List.of(part)), skin,
                original.paintScheme(), root.colorInfo(), original.renderInfo(), original.usedCounter());

        var manager = new AnimationManager(null);
        var active = Map.of(item.skin(), animated);
        manager.load(active);
        manager.active(active);
        manager.tick(null, 0);
        var source = SkinItemSource.create(item.renderState().itemStack());
        source.setDisplayContext(FIRST_PERSON_RIGHT_HAND);
        source.setItemModelResolver(item.renderState().itemModelResolver());
        var state = new SkinRenderState();
        state.prepare(List.of(new EntitySlot(animated, animated.paintScheme(), source.itemStack(), item.skin())));
        state.setItemSource(source);
        state.setAnimationManager(manager);
        state.setAnimationTick(0);

        // At t=0 the idle pose offsets X by -4 voxels, or -2 after the default hand fit.
        var cold = new HandTransforms();
        var warm = new HandTransforms();
        state.render(null, null, 0, 0, cold);
        state.render(null, null, 0, 0, warm);
        if (cold.submitted == null || warm.submitted == null || cold.submitted.m30 != -2 || warm.submitted.m30 != -2) {
            throw new AssertionError("Expected animated X = -2 on both draws, got " + cold.submitted + " and " + warm.submitted);
        }
        System.out.println("PASS: first-person ITEM animation with cold and warm bounds");
    }

    static void checkPack(Minecraft mc) {
        var item = held(mc);
        // The held crossbow must select the pack's override through the real item resolver.
        check(item, FIRST_PERSON_RIGHT_HAND, 5, 6, -19, .25f, .75f, .5f);
        check(item, FIRST_PERSON_LEFT_HAND, -4, 5, -17, -.75f, .5f, .25f);

        var properties = new SkinItemProperties();
        properties.setAllowOverrides(false);
        item.setProperties(properties);
        // The pack defines the right hand and inherits the left hand from its parent model.
        check(item, FIRST_PERSON_RIGHT_HAND, -2, 3, -14, .5f, .75f, .25f);
        check(item, FIRST_PERSON_LEFT_HAND, 3, 4, -13, -.25f, .5f, .75f);
    }

    static void checkExplicit(Minecraft mc) {
        var item = held(mc);
        check(item, FIRST_PERSON_RIGHT_HAND, 4, 3, -12, .75f, .5f, .25f);
        check(item, FIRST_PERSON_LEFT_HAND, -2, 5, -16, 1, 1, 1);
        System.out.println("PASS: oversized generic item, both hands, is_skin, is_crossbow, resource pack reload and skin poses");
    }

    private static void check(EmbeddedItemModel item, OpenItemDisplayContext hand, float x, float y, float z,
                              float sx, float sy, float sz) {
        var capture = new HandTransforms();
        capture.pose.scale(-16, -16, 16); // Compare in model voxels.
        EmbeddedItemStackRenderer.render(item, 0, 0, hand, capture);
        var m = capture.submitted;
        if (m == null || m.m30 != x || m.m31 != y || m.m32 != z || m.m00 != sx || m.m11 != sy || m.m22 != sz) {
            throw new AssertionError(hand + " expected translation " + x + "," + y + "," + z
                    + " scale " + sx + "," + sy + "," + sz + " but got " + m);
        }
    }

    @Override
    public void draw(IGraphicsElement element) {
        if (element instanceof SkinPartElement) submitted = new OpenMatrix4f(pose.last().pose());
    }

    @Override
    public OpenPoseStack ctm() {
        return pose;
    }
}
