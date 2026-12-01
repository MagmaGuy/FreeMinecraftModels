package com.magmaguy.freeminecraftmodels.pets;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A huddle's spots on made-up ground: flat, a body standing at 64, with water (no footing) where a test puts it. The
 * bodies are a penguin's, 0.75 wide, unless a test says otherwise.
 */
class HuddleTest {
    private static final int FEET = 64;
    private static final double WIDTH = 0.75D;
    private static final Vector MIDDLE = new Vector(10.5, FEET, 10.5);
    private static final MarchRoute.Ground FLAT = (x, feet, z) -> Math.abs(feet - FEET) <= 1 ? FEET : MarchRoute.Ground.NO_FOOTING;

    private static MarchRoute.Ground water(BiPredicate<Integer, Integer> wet) {
        return (x, feet, z) -> wet.test(x, z) ? MarchRoute.Ground.NO_FOOTING : FLAT.standing(x, feet, z);
    }

    private static Huddle huddle() {
        return new Huddle(MIDDLE, FEET, 1D);
    }

    /** Somewhere within 8 blocks of the middle, as a colony stands about before it huddles. */
    private static Vector about(Random random) {
        return new Vector(MIDDLE.getX() + random.nextDouble() * 16D - 8D, FEET, MIDDLE.getZ() + random.nextDouble() * 16D - 8D);
    }

    @Test
    void everyPetGetsASpotOfItsOwnThatClearsItsNeighbours() {
        Random random = new Random(7);
        // The pet file's 0.7: nearer than the bodies have room for, so the huddle spaces them itself.
        Huddle huddle = new Huddle(MIDDLE, FEET, 0.7D);
        List<Vector> spots = new ArrayList<>();
        for (int pet = 0; pet < Huddle.SPOTS; pet++) {
            Vector spot = huddle.spot(UUID.randomUUID(), about(random), WIDTH, 0L, FLAT);
            assertNotNull(spot, "pet " + pet + " has a spot");
            assertEquals(FEET, spot.getY(), 1.0E-9);
            spots.add(spot);
        }
        assertEquals(WIDTH * Huddle.ROOM, huddle.spacing(), 1.0E-9, "the bodies' room, not the 0.7 asked for");
        // Minecraft's boxes are squares that do not turn: two a width wide overlap when their middles are less than
        // a width apart both across and along. On one ring of 0.7 they did, from the fourth pet on.
        for (int one = 0; one < spots.size(); one++)
            for (int other = one + 1; other < spots.size(); other++) {
                double dx = Math.abs(spots.get(one).getX() - spots.get(other).getX());
                double dz = Math.abs(spots.get(one).getZ() - spots.get(other).getZ());
                assertTrue(Math.max(dx, dz) >= WIDTH, "spots " + one + " and " + other + " overlap: " + dx + ", " + dz);
            }
        assertNull(huddle.spot(UUID.randomUUID(), about(random), WIDTH, 0L, FLAT), "a full huddle has no spot left");
        assertEquals(Huddle.SPOTS, huddle.size(), "and whoever asked is no member");
    }

    @Test
    void itFillsFromTheMiddleOutAndEachTakesTheFreeSpotNearestIt() {
        Huddle huddle = huddle();
        Vector far = new Vector(MIDDLE.getX() + 7, FEET, MIDDLE.getZ());
        Vector first = huddle.spot(UUID.randomUUID(), far, WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX(), first.getX(), 1.0E-9, "the first takes the middle, wherever it comes from");
        assertEquals(MIDDLE.getZ(), first.getZ(), 1.0E-9);
        // From the east: the ring's east spot. From the west: its west one.
        Vector east = huddle.spot(UUID.randomUUID(), far, WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX() + 1, east.getX(), 1.0E-9);
        assertEquals(MIDDLE.getZ(), east.getZ(), 1.0E-9);
        Vector west = huddle.spot(UUID.randomUUID(), new Vector(MIDDLE.getX() - 7, FEET, MIDDLE.getZ()), WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX() - 1, west.getX(), 1.0E-9);
        // The first ring holds 6: the eighth pet stands in the second, two spacings out on its own side.
        for (int pet = 0; pet < 4; pet++) huddle.spot(UUID.randomUUID(), far, WIDTH, 0L, FLAT);
        Vector eighth = huddle.spot(UUID.randomUUID(), far, WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX() + 2, eighth.getX(), 1.0E-9);
        assertEquals(MIDDLE.getZ(), eighth.getZ(), 1.0E-9);
    }

    @Test
    void aMemberKeepsItsSpotWhereverItStandsWhenItAsksAgain() {
        Huddle huddle = huddle();
        Random random = new Random(3);
        List<UUID> pets = new ArrayList<>();
        List<Vector> spots = new ArrayList<>();
        for (int pet = 0; pet < 12; pet++) {
            pets.add(UUID.randomUUID());
            spots.add(huddle.spot(pets.get(pet), about(random), WIDTH, 0L, FLAT));
        }
        // Every 2 seconds for a minute, from wherever each has been pushed to.
        for (long now = 40; now <= 1200; now += 40)
            for (int pet = 0; pet < pets.size(); pet++)
                assertEquals(spots.get(pet), huddle.spot(pets.get(pet), about(random), WIDTH, now, FLAT),
                        "pet " + pet + " at tick " + now);
    }

    @Test
    void noSpotLiesOverWaterOrOffTheHuddlesLevel() {
        // Open water from the block east of the middle's on, and a cliff two blocks up to the south.
        MarchRoute.Ground shore = (x, feet, z) -> {
            if (x > MIDDLE.getBlockX()) return MarchRoute.Ground.NO_FOOTING;
            int ground = z > MIDDLE.getBlockZ() + 1 ? FEET + 2 : FEET;
            return Math.abs(feet - ground) <= 1 ? ground : MarchRoute.Ground.NO_FOOTING;
        };
        Huddle huddle = huddle();
        Random random = new Random(11);
        for (int pet = 0; pet < 20; pet++) {
            Vector spot = huddle.spot(UUID.randomUUID(), about(random), WIDTH, 0L, shore);
            assertNotNull(spot, "pet " + pet);
            assertTrue(spot.getBlockX() <= MIDDLE.getBlockX(), "in the water: " + spot);
            assertTrue(spot.getBlockZ() <= MIDDLE.getBlockZ() + 1, "up the cliff: " + spot);
            assertEquals(FEET, spot.getY(), 1.0E-9);
        }
        assertNull(new Huddle(MIDDLE, FEET, 1D).spot(UUID.randomUUID(), MIDDLE, WIDTH, 0L, water((x, z) -> true)),
                "nowhere to stand is no spot");
    }

    @Test
    void theHuddleClosesUpWhenAMemberLeaves() {
        Huddle huddle = huddle();
        UUID middle = UUID.randomUUID(), outer = UUID.randomUUID();
        Vector east = new Vector(MIDDLE.getX() + 7, FEET, MIDDLE.getZ());
        huddle.spot(middle, east, WIDTH, 0L, FLAT);
        List<UUID> ring = new ArrayList<>();
        for (int pet = 0; pet < 6; pet++) {
            ring.add(UUID.randomUUID());
            huddle.spot(ring.get(pet), east, WIDTH, 0L, FLAT);
        }
        Vector second = huddle.spot(outer, east, WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX() + 2, second.getX(), 1.0E-9, "the eighth stands in the second ring");
        // The one in the middle stops asking. The others ask on, and it has left once AWAY_TICKS have passed.
        long now = 0L;
        for (; now <= Huddle.AWAY_TICKS; now += 40L) {
            for (UUID pet : ring) huddle.spot(pet, east, WIDTH, now, FLAT);
            assertEquals(second, huddle.spot(outer, east, WIDTH, now, FLAT), "nobody moves while its spot is kept");
        }
        assertTrue(huddle.includes(middle));
        // The first of the ring to ask moves onto the middle, and the one behind it into the ring.
        Vector moved = huddle.spot(ring.getFirst(), east, WIDTH, now, FLAT);
        assertFalse(huddle.includes(middle), "it has left");
        assertEquals(MIDDLE.getX(), moved.getX(), 1.0E-9);
        assertEquals(MIDDLE.getZ(), moved.getZ(), 1.0E-9);
        Vector closed = huddle.spot(outer, east, WIDTH, now, FLAT);
        assertEquals(1D, Math.hypot(closed.getX() - MIDDLE.getX(), closed.getZ() - MIDDLE.getZ()), 1.0E-9,
                "the outer one stands in the first ring now");
        // And there it stays: nothing is free inside its ring.
        for (long later = now + 40L; later <= now + 400L; later += 40L) {
            for (UUID pet : ring) huddle.spot(pet, east, WIDTH, later, FLAT);
            assertEquals(closed, huddle.spot(outer, east, WIDTH, later, FLAT));
        }
    }

    @Test
    void aWiderBodyMovesTheSpotsApart() {
        Huddle huddle = huddle();
        UUID middle = UUID.randomUUID(), neighbour = UUID.randomUUID();
        Vector east = new Vector(MIDDLE.getX() + 7, FEET, MIDDLE.getZ());
        huddle.spot(middle, east, WIDTH, 0L, FLAT);
        assertEquals(MIDDLE.getX() + 1, huddle.spot(neighbour, east, WIDTH, 0L, FLAT).getX(), 1.0E-9);
        // A penguin bred to one and a half times the size, 1.125 wide.
        huddle.spot(UUID.randomUUID(), east, 1.125D, 0L, FLAT);
        assertEquals(1.125D * Huddle.ROOM, huddle.spacing(), 1.0E-9);
        assertEquals(MIDDLE.getX() + 1.125D * Huddle.ROOM, huddle.spot(neighbour, east, WIDTH, 0L, FLAT).getX(), 1.0E-9);
        assertEquals(MIDDLE.getX(), huddle.spot(middle, east, WIDTH, 0L, FLAT).getX(), 1.0E-9, "the middle stays");
    }
}
