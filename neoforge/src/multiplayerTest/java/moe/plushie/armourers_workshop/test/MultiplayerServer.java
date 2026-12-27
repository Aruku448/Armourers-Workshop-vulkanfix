package moe.plushie.armourers_workshop.test;

import moe.plushie.armourers_workshop.core.capability.SkinWardrobe;
import moe.plushie.armourers_workshop.core.crafting.recipe.SkinningRecipes;
import moe.plushie.armourers_workshop.core.data.DataDomain;
import moe.plushie.armourers_workshop.core.data.SimpleContainer;
import moe.plushie.armourers_workshop.core.menu.SkinSlotType;
import moe.plushie.armourers_workshop.core.skin.Skin;
import moe.plushie.armourers_workshop.core.skin.SkinDescriptor;
import moe.plushie.armourers_workshop.core.skin.SkinLoader;
import moe.plushie.armourers_workshop.core.skin.SkinTypes;
import moe.plushie.armourers_workshop.core.skin.animation.SkinAnimationData;
import moe.plushie.armourers_workshop.core.skin.serializer.SkinSerializer;
import moe.plushie.armourers_workshop.init.ModConstants;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** Dedicated loopback fixture. The driver publishes one numbered command at a time. */
@EventBusSubscriber(modid = ModConstants.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class MultiplayerServer {
    private static final Path ROOT = Path.of("").toAbsolutePath().normalize();
    private static final Path SHARED = ROOT.getParent();
    private static final EnumMap<SkinSlotType, SkinDescriptor> WEAR = new EnumMap<>(SkinSlotType.class);
    private static final Set<String> LOOPS = new HashSet<>();
    private static ItemStack hand;
    private static String lastCommand = "";
    private static boolean ready;
    private static boolean failed;

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (failed || !Boolean.getBoolean("aw.multiplayerTest") || !(event.getServer() instanceof DedicatedServer server)) return;
        if (!ROOT.endsWith("server")) throw new IllegalStateException("Expected isolated server directory");
        if (server.getTickCount() % 4 != 0) return;
        try {
            if (!"127.0.0.1".equals(server.getProperties().serverIp) || !"127.0.0.1".equals(server.getLocalIp())) {
                throw new IllegalStateException("Multiplayer test requires server-ip=127.0.0.1");
            }
            var players = server.getPlayerList();
            var wearer = players.getPlayerByName("AWWearer");
            var observer = players.getPlayerByName("AWObserver");
            if (wearer == null || observer == null || wearer.tickCount < 10 || observer.tickCount < 10) {
                if (ready) Files.deleteIfExists(SHARED.resolve("ready"));
                ready = false;
                return;
            }
            if (players.getPlayers().size() != 2 || !wearer.getGameProfile().name().equals("AWWearer")
                    || !observer.getGameProfile().name().equals("AWObserver")) {
                throw new IllegalStateException("Unexpected test players");
            }
            if (hand == null) {
                prepare(server);
                position(wearer, false);
                position(observer, true);
            }
            if (!ready) {
                publish("ready", "AWWearer AWObserver\n");
                ready = true;
            }
            var path = SHARED.resolve("command");
            if (!Files.isRegularFile(path)) return;
            var command = Files.readString(path).strip();
            if (command.isEmpty() || command.equals(lastCommand)) return;
            var parts = command.split("\\s+", 2);
            if (parts.length != 2) throw new IllegalArgumentException("Expected <sequence> <action>");
            apply(parts[1], wearer, observer);
            publish("applied", command);
            lastCommand = command;
        } catch (Exception e) {
            failed = true;
            e.printStackTrace();
            publish("error", e.toString());
        }
    }

    private static void prepare(DedicatedServer server) throws IOException {
        server.setDifficulty(Difficulty.PEACEFUL, true);
        for (var rule : Set.of(GameRules.ADVANCE_TIME, GameRules.ADVANCE_WEATHER, GameRules.SPAWN_MOBS)) {
            server.getGameRules().set(rule, false, server);
        }
        server.clockManager().setTotalTicks(server.overworld().dimensionType().defaultClock().orElseThrow(), 6000);
        server.setWeatherParameters(6000, 0, false, false);
        try (var files = Files.list(ROOT.resolve("skins"))) {
            for (var file : files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)
                    && f.getFileName().toString().endsWith(".armour")).sorted().toList()) {
                Skin skin;
                try (var input = Files.newInputStream(file)) {
                    skin = SkinSerializer.readFromStream(null, input);
                }
                var id = SkinLoader.getInstance().saveSkin("", skin);
                if (!DataDomain.DATABASE.matches(id)) throw new IOException("Failed to import " + file);
                var descriptor = new SkinDescriptor(id, skin.type());
                if (skin.animations().stream().anyMatch(a -> a.name().startsWith("parallel")
                        && a.loop() == SkinAnimationData.Loop.LOOP)) LOOPS.add(id);
                if (skin.type() == SkinTypes.ITEM) {
                    if (hand != null) throw new IOException("Duplicate handheld skin " + file);
                    hand = craft(descriptor);
                } else {
                    var slot = SkinSlotType.byType(skin.type());
                    if (slot == null || slot == SkinSlotType.ANY || WEAR.putIfAbsent(slot, descriptor) != null) {
                        throw new IOException("Unsupported or duplicate skin " + file);
                    }
                }
                System.out.println("AW-MULTI imported " + file.getFileName() + " as " + descriptor);
            }
        }
        if (WEAR.isEmpty() || hand == null) throw new IOException("Expected wearable and item skins");
    }

    private static ItemStack craft(SkinDescriptor skin) {
        var inputs = new SimpleContainer(3);
        inputs.setItem(1, new ItemStack(Items.STICK));
        inputs.setItem(2, skin.asItemStack());
        var result = SkinningRecipes.getRecipeOutput(inputs, SkinDescriptor.Options.DEFAULT);
        SkinningRecipes.onCraft(inputs, SkinDescriptor.Options.DEFAULT);
        if (!inputs.isEmpty() || !result.is(Items.STICK) || !skin.equals(SkinDescriptor.of(result))) {
            throw new IllegalStateException("Skinning table recipe failed for " + skin);
        }
        return result;
    }

    private static void position(ServerPlayer player, boolean observer) {
        var level = player.level().getServer().overworld();
        int z = observer ? 3 : 0;
        int y = level.getChunk(0, 0).getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, z) + 1;
        float yaw = observer ? 180 : 0;
        if (!player.teleportTo(level, 0.5, y, z + 0.5, Set.of(), yaw, 12, true)) {
            throw new IllegalStateException("Could not position " + player.getGameProfile().name());
        }
        player.setYBodyRot(yaw);
    }

    private static void apply(String action, ServerPlayer wearer, ServerPlayer observer) throws IOException {
        boolean mirror = action.equals("mirror");
        boolean rejoin = action.equals("rejoin");
        boolean both = mirror || rejoin || action.equals("both");
        boolean wear = both || action.equals("wear");
        boolean hold = both || action.equals("hand");
        if (!wear && !hold && !action.equals("bare")) throw new IllegalArgumentException("Unknown action " + action);
        var owner = mirror ? observer : wearer;
        var other = mirror ? wearer : observer;
        // On rejoin, rely on the normal tracking packets. Never resend equipment to make the test pass.
        if (rejoin) position(observer, true);
        equipment(other, false, false, rejoin);
        equipment(owner, wear, hold, rejoin);
        var ids = wear ? WEAR.values().stream().map(SkinDescriptor::identifier).collect(Collectors.joining(",")) : "";
        var held = hold ? SkinDescriptor.of(hand).identifier() : "";
        var active = new HashSet<>(Set.of(ids.split(",")));
        active.add(held);
        active.retainAll(LOOPS);
        publish("expected", "owner=" + owner.getGameProfile().name() + "\nwear=" + ids
                + "\nhand=" + held + "\nloops=" + String.join(",", active) + "\n");
    }

    private static void equipment(ServerPlayer player, boolean wear, boolean hold, boolean verifyOnly) {
        var wardrobe = SkinWardrobe.of(player);
        if (wardrobe == null) throw new IllegalStateException("Missing wardrobe for " + player.getGameProfile().name());
        WEAR.forEach((slot, skin) -> {
            var expected = wear ? skin.sharedItemStack() : ItemStack.EMPTY;
            if (!verifyOnly) wardrobe.setItem(slot, 0, expected.copy());
            if (!ItemStack.matches(expected, wardrobe.getItem(slot, 0))) {
                throw new IllegalStateException("Unexpected wardrobe slot " + slot);
            }
        });
        var held = hold ? hand : ItemStack.EMPTY;
        if (!verifyOnly) {
            player.setItemInHand(InteractionHand.MAIN_HAND, held.copy());
            player.inventoryMenu.broadcastChanges();
            wardrobe.broadcast();
        }
        if (!ItemStack.matches(held, player.getMainHandItem())) {
            throw new IllegalStateException("Unexpected held item");
        }
    }

    private static void publish(String key, String value) throws IOException {
        var tmp = SHARED.resolve(key + ".tmp");
        Files.writeString(tmp, value);
        Files.move(tmp, SHARED.resolve(key), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
