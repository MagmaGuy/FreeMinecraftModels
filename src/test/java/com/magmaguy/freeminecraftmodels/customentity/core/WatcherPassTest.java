package com.magmaguy.freeminecraftmodels.customentity.core;

import com.google.gson.Gson;
import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import com.magmaguy.easyminecraftgoals.internal.*;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.customentity.core.components.PlayerPositions;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.RayTraceResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which players one pass over the watchers keeps, turns away and lets in, and which of them it traces sight rays for. */
class WatcherPassTest {
    @TempDir
    Path directory;
    private final List<Player> players = new ArrayList<>();
    // The new viewers the pass set out to show the model to. None is valid, so it stops there.
    private final List<Player> letIn = new ArrayList<>();
    private int rays;
    private boolean wall;
    private double tracked = 160;
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getPlayers" -> new ArrayList<>(players);
        case "getUID" -> new UUID(1, 2);
        case "getViewDistance" -> 10;
        case "rayTraceBlocks" -> {
            rays++;
            yield wall ? new RayTraceResult(((Location) args[0]).toVector()) : null;
        }
        case "equals" -> proxy == args[0];
        case "hashCode" -> 1;
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private Plugin previousPlugin;
    private Field serverField, adapterField;
    private Object previousServer, previousAdapter;
    private int previousDistance, previousOverride;
    private Entity body;
    private ModeledEntity model;

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> {
            if (method.getName().equals("getName")) return "FreeMinecraftModels";
            throw new UnsupportedOperationException(method.getName());
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> true;
            case "getLogger" -> Logger.getLogger("test");
            case "getWorld" -> world;
            case "getPlayer" -> null;
            default -> throw new UnsupportedOperationException(method.getName());
        }));
        adapterField = NMSManager.class.getDeclaredField("adapter");
        adapterField.setAccessible(true);
        previousAdapter = adapterField.get(null);
        adapterField.set(null, new TrackingAdapter());
        previousDistance = DefaultConfig.maxModelViewDistance;
        previousOverride = DefaultConfig.maxModelsForProximityOverride;
        DefaultConfig.maxModelViewDistance = 60;
        DefaultConfig.maxModelsForProximityOverride = 25;
        Path source = directory.resolve("watched_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "4.5", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())))));
        String modelId = new FileModelConverter(source.toFile()).getID();
        model = new ModeledEntity(modelId, new Location(world, 0, 64, 0)) {
            @Override
            public Entity getRiddenBody() {
                return body;
            }
        };
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        FilmicMode.setFromCommand(false);
        FileModelConverter.shutdown();
        SkeletonWatchers.clearHiddenPlayers();
        DefaultConfig.maxModelViewDistance = previousDistance;
        DefaultConfig.maxModelsForProximityOverride = previousOverride;
        adapterField.set(null, previousAdapter);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    private Player player(double x) {
        UUID id = UUID.randomUUID();
        Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getLocation" -> new Location(world, x, 64, 0);
            case "getEyeLocation" -> new Location(world, x, 65.6, 0);
            case "getClientViewDistance" -> 10;
            case "isValid" -> {
                letIn.add((Player) proxy);
                yield false;
            }
            case "equals" -> proxy == args[0];
            case "hashCode" -> id.hashCode();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        players.add(player);
        return player;
    }

    private Player viewer(double x) throws Exception {
        Player player = player(x);
        viewers().add(player.getUniqueId());
        return player;
    }

    @SuppressWarnings("unchecked")
    private Set<UUID> viewers() throws Exception {
        Field viewers = SkeletonWatchers.class.getDeclaredField("viewers");
        viewers.setAccessible(true);
        return (Set<UUID>) viewers.get(model.getSkeleton().getSkeletonWatchers());
    }

    private void pass() throws Exception {
        rays = 0;
        letIn.clear();
        Method update = SkeletonWatchers.class.getDeclaredMethod("updateWatcherList", PlayerPositions.class);
        update.setAccessible(true);
        update.invoke(model.getSkeleton().getSkeletonWatchers(), new PlayerPositions());
    }

    private void ride() {
        body = proxy(LivingEntity.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLocation" -> new Location(world, 0, 64, 0);
            case "isValid" -> true;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    @Test
    void theKeepMarginIsForViewersOnly() throws Exception {
        Player newInside = player(59.9), kept = viewer(63.9);
        player(60);
        viewer(64);
        pass();
        assertEquals(List.of(newInside), letIn);
        assertEquals(Set.of(kept.getUniqueId()), viewers());
    }

    @Test
    void newViewersAreLetInInTheWorldsOrder() throws Exception {
        List<Player> near = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            player(500 + i);
            near.add(player(50 - i));
        }
        pass();
        assertEquals(near, letIn);
    }

    @Test
    void aHiddenPlayerIsDroppedAndLeftOut() throws Exception {
        Player watching = viewer(20), other = viewer(21), fresh = player(22);
        model.getSkeleton().getSkeletonWatchers().hideFromPlayer(fresh);
        Field own = SkeletonWatchers.class.getDeclaredField("ownHiddenFrom");
        own.setAccessible(true);
        ((Set<UUID>) own.get(model.getSkeleton().getSkeletonWatchers())).add(watching.getUniqueId());
        pass();
        assertEquals(List.of(), letIn);
        assertEquals(Set.of(other.getUniqueId()), viewers());
        model.getSkeleton().getSkeletonWatchers().showToPlayer(fresh);
        pass();
        assertEquals(List.of(fresh), letIn);
    }

    @Test
    void aWallHidesTheModelUnlessThePlayerStandsNextToIt() throws Exception {
        wall = true;
        Player beside = viewer(5);
        viewer(30);
        pass();
        assertEquals(Set.of(beside.getUniqueId()), viewers());
        assertTrue(rays > 0);
        DefaultConfig.maxModelsForProximityOverride = 0;
        pass();
        assertEquals(Set.of(), viewers(), "In a crowded world the wall counts up close too");
        wall = false;
        pass();
        assertEquals(players, letIn, "The wall is gone");
    }

    @Test
    void aPlayerWhoseClientDoesNotTrackTheBodyIsTurnedAwayWithoutARay() throws Exception {
        ride();
        tracked = 32;
        Player inside = viewer(30.9), newInside = player(28.9);
        viewer(31.1);
        player(29.1);
        // One ray each for the two whose clients track the body.
        pass();
        assertEquals(Set.of(inside.getUniqueId()), viewers());
        assertEquals(List.of(newInside), letIn);
        assertEquals(2, rays);
    }

    @Test
    void theTrackingCheckAlsoTurnsAwayAPlayerNextToTheModel() throws Exception {
        ride();
        tracked = 6;
        viewer(5.5);
        pass();
        assertEquals(Set.of(), viewers());
        assertEquals(0, rays);
    }

    @Test
    void aViewDistanceBelowZeroReachesAsFarAsItsSquareAlwaysDid() throws Exception {
        DefaultConfig.maxModelsForProximityOverride = 0;
        DefaultConfig.maxModelViewDistance = -20;
        Player inside = player(19.9), kept = viewer(15.9);
        player(20.1);
        viewer(16.1);
        pass();
        assertEquals(List.of(inside), letIn);
        assertEquals(Set.of(kept.getUniqueId()), viewers());
    }

    @Test
    void filmicModeShowsTheModelInEverySentChunk() throws Exception {
        wall = true;
        Player far = player(170), kept = viewer(100);
        player(400);
        FilmicMode.setFromCommand(true);
        pass();
        assertEquals(List.of(far), letIn);
        assertEquals(Set.of(kept.getUniqueId()), viewers());
        assertEquals(0, rays);
        FilmicMode.setFromCommand(false);
        pass();
        assertEquals(Set.of(), viewers());
    }

    @Test
    void aWorldWithoutPlayersDropsEveryViewer() throws Exception {
        viewers().add(UUID.randomUUID());
        pass();
        assertEquals(Set.of(), viewers());
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    /** Tells how far the server tracks the body for a player. Nothing else native may run. */
    private final class TrackingAdapter extends NMSAdapter {
        @Override public double getTrackingDistance(Entity entity, Player viewer) { return tracked; }
        @Override public int getTrackingRange(Entity entity) { return 1000; }
        @Override public float getBodyRotation(Entity entity) { throw new AssertionError(); }
        @Override public void damageWithoutCooldown(LivingEntity target, double amount, Entity source) { throw new AssertionError(); }
        @Override public boolean move(LivingEntity entity, double speed, Location target) { throw new AssertionError(); }
        @Override public AbstractWanderBackToPoint wanderBackToPoint(LivingEntity entity, Location target, double distance,
                int ticks, OverridableWanderPriority priority) { throw new AssertionError(); }
        @Override public boolean setCustomHitbox(Entity entity, float width, float height, boolean fixed) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketArmorStandEntity(Location location) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketDisplayEntity(Location location) { throw new AssertionError(); }
        @Override public void doNotMove(LivingEntity entity) { throw new AssertionError(); }
        @Override public void setBlockInNativeDataPalette(World world, int x, int y, int z, BlockData data, boolean physics) { throw new AssertionError(); }
        @Override public AbstractPacketBundle createPacketBundle() { throw new AssertionError(); }
        @Override public FakeText createFakeText(Location location, FakeTextSettings settings) { throw new AssertionError(); }
    }
}
