package com.magmaguy.freeminecraftmodels.customentity.core.components;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The hitbox pass reads each world's players once, and measures from where they stood then. */
class PlayerPositionsTest {
    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object plain(Object proxy, java.lang.reflect.Method method, Object[] args) {
        return switch (method.getName()) {
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> null;
        };
    }

    /** A world whose player list can change, counting how often it is read. */
    private static final class Players {
        final List<Player> list = new ArrayList<>();
        int reads;
        final World world = stub(World.class, (proxy, method, args) -> {
            if (!method.getName().equals("getPlayers")) return plain(proxy, method, args);
            reads++;
            return new ArrayList<>(list);
        });

        /** A player whose place the returned array holds, so a test can move them. */
        double[] add(double x, double y, double z) {
            double[] at = {x, y, z};
            list.add(stub(Player.class, (proxy, method, args) -> method.getName().equals("getLocation")
                    ? new Location(world, at[0], at[1], at[2]) : plain(proxy, method, args)));
            return at;
        }
    }

    @Test
    void aWorldsPlayersAreReadOnceForThePass() {
        Players overworld = new Players(), nether = new Players();
        double[] first = overworld.add(1, 64, 2);
        overworld.add(-5, 70, 9);
        PlayerPositions pass = new PlayerPositions();
        assertEquals(0, overworld.reads + nether.reads, "a world no model asks about is never read");
        PlayerPositions.InWorld seen = pass.of(overworld.world);
        assertEquals(2, seen.size());
        assertSame(overworld.list.get(0), seen.player(0));
        assertSame(overworld.list.get(1), seen.player(1));
        assertEquals(new Location(overworld.world, 1, 64, 2).distanceSquared(new Location(overworld.world, 4, 60, 2)),
                seen.distanceSquared(0, 4, 60, 2), 1.0E-9, "the distance Location.distanceSquared gives");
        assertEquals(36 + 36 + 81, seen.distanceSquared(1, 1, 64, 0), 1.0E-9);
        // Every later model of the pass gets the same snapshot: a player who moved or joined since is as first seen.
        first[0] = 100;
        overworld.add(0, 0, 0);
        assertSame(seen, pass.of(overworld.world));
        assertEquals(1, overworld.reads);
        assertEquals(2, seen.size());
        assertEquals(0, seen.distanceSquared(0, 1, 64, 2), 1.0E-9, "where they stood when the pass first looked");
        // A world without players gives none to check, and each world is its own.
        assertEquals(0, pass.of(nether.world).size());
        assertEquals(1, nether.reads);
        // The next pass reads afresh.
        PlayerPositions.InWorld next = new PlayerPositions().of(overworld.world);
        assertEquals(3, next.size());
        assertEquals(0, next.distanceSquared(0, 100, 64, 2), 1.0E-9);
        assertEquals(2, overworld.reads);
    }

    /** What a look at every player gives, which a search must match, order included. */
    private static List<Integer> lookAtEach(PlayerPositions.InWorld seen, double x, double y, double z, double reachSquared) {
        List<Integer> near = new ArrayList<>();
        for (int i = 0; i < seen.size(); i++) if (seen.distanceSquared(i, x, y, z) < reachSquared) near.add(i);
        return near;
    }

    private static List<Integer> search(PlayerPositions.InWorld seen, double x, double y, double z, double reachSquared) {
        int count = seen.search(x, y, z, reachSquared);
        List<Integer> near = new ArrayList<>();
        for (int place = 0; place < count; place++) near.add(seen.found(place));
        return near;
    }

    @Test
    void aSearchFindsThePlayersInReachInTheWorldsOrder() {
        Random random = new Random(5);
        int found = 0;
        // From nobody to a crowd, packed together and spread out, for more models than it takes to sort the players.
        for (int population : new int[]{0, 1, 5, 23, 24, 60, 300})
            for (double size : new double[]{20, 400, 6000}) {
                Players world = new Players();
                for (int i = 0; i < population; i++)
                    world.add((random.nextDouble() - 0.5) * size, 64 + random.nextInt(40), (random.nextDouble() - 0.5) * size);
                PlayerPositions.InWorld seen = new PlayerPositions().of(world.world);
                for (int model = 0; model < 200; model++) {
                    double x = (random.nextDouble() - 0.5) * size, z = (random.nextDouble() - 0.5) * size;
                    double reach = random.nextInt(4) == 0 ? 0 : random.nextInt(130);
                    List<Integer> expected = lookAtEach(seen, x, 64, z, reach * reach);
                    assertEquals(expected, search(seen, x, 64, z, reach * reach), population + " players over " + size);
                    found += expected.size();
                }
            }
        assertTrue(found > 1000, "the searches had something to find");
    }

    @Test
    void aSearchHoldsAtTheEdgeAndForOddPositions() {
        Players world = new Players();
        double[] odd = {0D, -0D, 1E-300, -1E-300, 60, -60, Math.nextDown(60D), Math.nextUp(60D), 2.9999999E7, -2.9999999E7,
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (double x : odd) for (double z : odd) world.add(x, 64, z);
        PlayerPositions.InWorld seen = new PlayerPositions().of(world.world);
        for (int round = 0; round < 3; round++)
            for (double x : odd) for (double z : new double[]{0, 60, Double.NaN}) for (double reach : new double[]{0, 60, 64, 1E9})
                assertEquals(lookAtEach(seen, x, 64, z, reach * reach), search(seen, x, 64, z, reach * reach),
                        "from " + x + ", " + z + " within " + reach);
    }

    @Test
    void playersInOnePlaceKeepTheWorldsOrder() {
        Players world = new Players();
        for (int i = 0; i < 40; i++) world.add(i % 2 == 0 ? 3000 : 5, 64, 5);
        for (int i = 0; i < 400; i++) world.add(-9000 - i, 64, 5);
        PlayerPositions.InWorld seen = new PlayerPositions().of(world.world);
        for (int model = 0; model < 80; model++) {
            assertEquals(lookAtEach(seen, 5, 64, 5, 100), search(seen, 5, 64, 5, 100));
            assertEquals(20, seen.search(3000, 64, 5, 1));
            assertEquals(38, seen.found(19));
        }
    }
}
