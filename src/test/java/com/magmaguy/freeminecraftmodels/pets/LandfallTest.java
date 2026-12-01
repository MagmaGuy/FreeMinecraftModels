package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.magmacore.ai.MindActuator;
import com.magmaguy.magmacore.ai.MindContext;
import com.magmaguy.magmacore.ai.MindMemoryView;
import com.magmaguy.magmacore.ai.MindNavigationStatus;
import com.magmaguy.magmacore.ai.MindPerception;
import com.magmaguy.magmacore.ai.MindPosition;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A swimmer's way out from under the ice, on a made-up frozen lake: the lake lies from x 0 to 30 and z -10 to 10, its
 * ice at y 62 with water under it from 58 to 61 and stone below. Where a test cuts a hole the water stands at 62 too.
 * Round the lake the ground's top block is at 62 as well, so a body stands with its feet at 63 on the ice and on the
 * bank alike.
 */
class LandfallTest {
    private static final int ICE = 62, FEET = 63, BED = 57;
    /** A hole three blocks by two, well out on the ice. */
    private static final BiPredicate<Integer, Integer> HOLE = (x, z) -> x >= 20 && x <= 22 && z >= 0 && z <= 1;
    private static final BiPredicate<Integer, Integer> FROZEN_OVER = (x, z) -> false;

    private static boolean lake(int x, int z) {
        return x >= 0 && x <= 30 && z >= -10 && z <= 10;
    }

    /** The block at a place on the lake with this hole. */
    private static Material block(BiPredicate<Integer, Integer> hole, int x, int y, int z) {
        if (y > ICE) return Material.AIR;
        if (!lake(x, z) || y <= BED) return Material.STONE;
        if (y < ICE) return Material.WATER;
        return hole.test(x, z) ? Material.WATER : Material.ICE;
    }

    private static Landfall.Blocks blocks(BiPredicate<Integer, Integer> hole) {
        return new Landfall.Blocks() {
            @Override
            public boolean water(int x, int y, int z) {
                return block(hole, x, y, z) == Material.WATER;
            }

            @Override
            public boolean roof(int x, int y, int z) {
                Material type = block(hole, x, y, z);
                return type == Material.ICE || type == Material.STONE;
            }
        };
    }

    private static ShoreSearch.Terrain terrain(BiPredicate<Integer, Integer> hole) {
        return new ShoreSearch.Terrain() {
            @Override
            public int water(int x, int z, int depth) {
                return lake(x, z) && hole.test(x, z) ? ICE : NO_WATER;
            }

            @Override
            public boolean loaded(int x, int z) {
                return true;
            }

            @Override
            public int standing(int x, int feet, int z) {
                return lake(x, z) && hole.test(x, z) || Math.abs(feet - FEET) > 1 ? NO_FOOTING : FEET;
            }
        };
    }

    private static Vector via(BiPredicate<Integer, Integer> hole, Vector from, Vector to) {
        return Landfall.via(blocks(hole), terrain(hole), from, to);
    }

    @Test
    void underTheIceItMakesForTheBankOfTheHoleOnItsWayToAPointOnTheIce() {
        // Ten blocks from the hole, under the ice, and bound for a spot on the ice near where it is.
        Vector stand = via(HOLE, new Vector(10.5, 60.5, 0.5), new Vector(10.5, FEET, 5.5));
        assertNotNull(stand, "under the ice a search for the point ends under the point");
        assertEquals(FEET, stand.getY(), 1.0E-9, "standing on the ice");
        assertEquals(19.5, stand.getX(), 1.0E-9, "beside the hole, on the side its point lies");
        // Bound for the bank beyond the hole, it lands on the hole's far side.
        assertEquals(23.5, via(HOLE, new Vector(10.5, 60.5, 0.5), new Vector(35.5, FEET, 0.5)).getX(), 1.0E-9);
    }

    @Test
    void inOpenWaterItStillLandsFirstWhenItsPointStandsOnIceOverWater() {
        Vector inTheHole = new Vector(21.5, 62.2, 0.5);
        Vector stand = via(HOLE, inTheHole, new Vector(8.5, FEET, 0.5));
        assertNotNull(stand, "the water under the ice is the nearest a search gets to a point on the ice");
        assertEquals(19.5, stand.getX(), 1.0E-9);
        assertNull(via(HOLE, inTheHole, new Vector(35.5, FEET, 0.5)),
                "a point on the bank, with no water under it, it goes straight for");
    }

    @Test
    void itGoesStraightThereWhenItNeedsNoLanding() {
        Vector underIce = new Vector(10.5, 60.5, 0.5);
        assertNull(via(HOLE, underIce, new Vector(15.5, 59.5, 3.5)), "a point in the water");
        assertNull(via(HOLE, new Vector(10.5, FEET, 0.5), new Vector(12.5, FEET, 5.5)), "a body out of the water");
        assertNull(via(FROZEN_OVER, underIce, new Vector(10.5, FEET, 5.5)), "a lake frozen right over has no landing");
    }

    @Test
    void aSwimmersSurfaceIsTheTopOfTheWaterOverIt() {
        Landfall.Blocks blocks = blocks(HOLE);
        assertEquals(61, Landfall.surface(blocks, 10, 58, 0), "under the ice: the water under it");
        assertEquals(62, Landfall.surface(blocks, 21, 59, 0), "in the hole: the hole's own top");
        assertTrue(Landfall.overWater(blocks, 10, FEET, 0), "on the ice");
        assertFalse(Landfall.overWater(blocks, 35, FEET, 0), "on the bank");
        assertFalse(Landfall.overWater(blocks, 21, FEET, 0), "over the hole");
    }

    @Test
    void theLandingMakesTheShortestWayOfTheSwimAndTheWalk() {
        // Two holes: one beside the swimmer, one beside its point, twelve blocks on.
        BiPredicate<Integer, Integer> two = (x, z) -> z == 0 && (x == 6 || x == 20);
        ShoreSearch.Terrain terrain = terrain(two);
        ShoreSearch.Shore near = ShoreSearch.landing(terrain, new Vector(8.5, 60.5, 0.5), 61, new Vector(9.5, FEET, 4.5), 24);
        assertEquals(6.5, near.water().getX(), 1.0E-9, "the hole beside it, for a point near it");
        ShoreSearch.Shore far = ShoreSearch.landing(terrain, new Vector(8.5, 60.5, 0.5), 61, new Vector(24.5, FEET, 0.5), 24);
        assertEquals(20.5, far.water().getX(), 1.0E-9, "the hole beside its point, when the point is far off");
        assertEquals(21.5, far.stand().getX(), 1.0E-9, "on the side its point lies");
        assertNull(ShoreSearch.landing(terrain, new Vector(8.5, 60.5, 0.5), 61, new Vector(24.5, FEET, 0.5), 1),
                "out of reach");
        assertNull(ShoreSearch.landing(terrain, new Vector(8.5, 50.5, 0.5), 51, new Vector(24.5, FEET, 0.5), 24),
                "water whose top stands well over the swimmer's own is another water");
    }

    @Test
    void aBankTooHighToClimbOutOntoIsNoLanding() {
        // The same hole, with every standing spot a block over the water's edge.
        ShoreSearch.Terrain walled = new ShoreSearch.Terrain() {
            @Override
            public int water(int x, int z, int depth) {
                return HOLE.test(x, z) ? ICE : NO_WATER;
            }

            @Override
            public boolean loaded(int x, int z) {
                return true;
            }

            @Override
            public int standing(int x, int feet, int z) {
                return HOLE.test(x, z) || Math.abs(feet - (FEET + 1)) > 1 ? NO_FOOTING : FEET + 1;
            }
        };
        assertNull(ShoreSearch.landing(walled, new Vector(10.5, 60.5, 0.5), 61, new Vector(10.5, FEET + 1, 5.5), 24));
    }

    // ---- the walk itself, on the same lake as a world ----------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static Object plain(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            case "toString" -> "stub";
            default -> {
                Class<?> type = method.getReturnType();
                if (type == boolean.class) yield false;
                if (type == double.class) yield 0D;
                if (type == int.class) yield 0;
                if (type == long.class) yield 0L;
                if (type == Optional.class) yield Optional.empty();
                yield null;
            }
        };
    }

    private static World lakeWorld() {
        return stub(World.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "lake";
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "isChunkLoaded" -> true;
            case "getBlockAt" -> blockAt((Integer) args[0], (Integer) args[1], (Integer) args[2]);
            case "getHighestBlockAt" -> blockAt((Integer) args[0], ICE, (Integer) args[1]);
            default -> plain(proxy, method, args);
        });
    }

    private static Block blockAt(int x, int y, int z) {
        Material type = block(HOLE, x, y, z);
        return stub(Block.class, (block, call, ignored) -> switch (call.getName()) {
            case "getType" -> type;
            case "getY" -> y;
            case "isPassable" -> type == Material.AIR || type == Material.WATER;
            case "isLiquid" -> type == Material.WATER;
            default -> plain(block, call, ignored);
        });
    }

    /** A body on the lake whose navigation remembers its last request until it arrives. */
    private static final class Swimmer {
        final World world = lakeWorld();
        final List<Location> requests = new ArrayList<>();
        Location at;
        boolean inWater;
        MindPosition destination;
        long tick;
        final MindActuator actuator = stub(MindActuator.class, (proxy, method, args) -> {
            if (!method.getName().equals("moveTo")) return plain(proxy, method, args);
            requests.add((Location) args[0]);
            destination = MindPosition.from((Location) args[0]);
            return true;
        });
        final MindPerception perception = stub(MindPerception.class, (proxy, method, args) ->
                !method.getName().equals("navigation") ? plain(proxy, method, args)
                        : destination == null ? MindNavigationStatus.idle()
                        : new MindNavigationStatus(Optional.of(destination), true, Optional.empty(), 0));
        final LivingEntity body = stub(LivingEntity.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLocation" -> at.clone();
            case "getWorld" -> world;
            case "isInWater" -> inWater;
            default -> plain(proxy, method, args);
        });

        MindContext context() {
            return new MindContext(body, tick, 1L, stub(MindMemoryView.class, LandfallTest::plain), perception, actuator);
        }
    }

    @Test
    void aPenguinUnderTheIceIsAskedToItsLandingAndFromThereToItsPoint() {
        Swimmer swimmer = new Swimmer();
        swimmer.at = new Location(swimmer.world, 10.5, 60.5, 0.5);
        swimmer.inWater = true;
        Location point = new Location(swimmer.world, 10.5, FEET, 5.5);
        PetLuaTable.WalkPath path = new PetLuaTable.WalkPath();
        path.comesAshore(true);

        assertTrue(path.steer(swimmer.context(), point, 0.15D));
        assertEquals(1, swimmer.requests.size());
        assertEquals(19.5, swimmer.requests.get(0).getX(), 1.0E-9, "the bank of the hole, not the point over its head");
        assertEquals(FEET, swimmer.requests.get(0).getY(), 1.0E-9);
        // Steered at the same point tick after tick, it keeps that request as any walk keeps its own.
        for (swimmer.tick = 1; swimmer.tick < 10; swimmer.tick++) path.steer(swimmer.context(), point, 0.15D);
        assertEquals(1, swimmer.requests.size(), "the request it made is the one it is on");

        // Out on the ice beside the hole, its navigation done: the next request is for the point itself.
        swimmer.at = new Location(swimmer.world, 19.5, FEET, 1.5);
        swimmer.inWater = false;
        swimmer.destination = null;
        path.steer(swimmer.context(), point, 0.15D);
        assertEquals(2, swimmer.requests.size());
        assertEquals(point, swimmer.requests.get(1), "from the ice it walks to its point");
    }

    @Test
    void aBodyThatOnlyWalksOrOnlySwimsIsSentToNoLanding() {
        Swimmer swimmer = new Swimmer();
        swimmer.at = new Location(swimmer.world, 10.5, 60.5, 0.5);
        swimmer.inWater = true;
        Location point = new Location(swimmer.world, 10.5, FEET, 5.5);
        new PetLuaTable.WalkPath().steer(swimmer.context(), point, 0.15D);
        assertEquals(List.of(point), swimmer.requests);
    }
}
