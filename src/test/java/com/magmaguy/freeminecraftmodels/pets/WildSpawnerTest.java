package com.magmaguy.freeminecraftmodels.pets;

import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.SpawnCategory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Natural spawn sources, counts, and the separate manual cluster command. */
class WildSpawnerTest {
    /** A forest floor: stone up to y 63 with air above it, and at x 1 the top of a tree, spruce leaves at y 63. */
    private static Block forestBlock(World world, int x, int y, int z) {
        Material type = y > 63 ? Material.AIR : x == 1 && y == 63 ? Material.SPRUCE_LEAVES : Material.STONE;
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getType" -> type;
                    case "isPassable" -> type == Material.AIR;
                    case "isLiquid" -> false;
                    case "getRelative" -> forestBlock(world, x + (Integer) args[0], y + (Integer) args[1], z + (Integer) args[2]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> type.name();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static World forest() {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockAt" -> forestBlock((World) proxy, (Integer) args[0], (Integer) args[1], (Integer) args[2]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "forest";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aGroundMemberIsPutUnderTheTreesAndNeverOnTheirLeaves() {
        assertEquals(HeightMap.MOTION_BLOCKING_NO_LEAVES, WildSpawner.surface(PetSpecies.Placement.GROUND),
                "a walker's column is read under the leaves");
        for (PetSpecies.Placement other : PetSpecies.Placement.values())
            if (other != PetSpecies.Placement.GROUND)
                assertEquals(HeightMap.MOTION_BLOCKING, WildSpawner.surface(other), other + " takes the top of what is there");
        // Open air over spruce leaves: feet and head fit, and the leaves are solid, yet it is a treetop.
        assertNull(WildSpawner.standingSpot(forest(), 1, 64, 0, PetSpecies.Placement.GROUND), "a treetop is no spot");
    }

    @Test
    void naturalSpawnsUseAnimalCategoriesAndKeepLandAndWaterSeparate() {
        for (SpawnCategory category : List.of(SpawnCategory.ANIMAL, SpawnCategory.WATER_ANIMAL,
                SpawnCategory.WATER_AMBIENT, SpawnCategory.WATER_UNDERGROUND_CREATURE, SpawnCategory.AXOLOTL))
            assertTrue(WildSpawner.animal(category));
        for (SpawnCategory category : List.of(SpawnCategory.MONSTER, SpawnCategory.AMBIENT, SpawnCategory.MISC))
            assertFalse(WildSpawner.animal(category));
        for (PetSpecies.Placement placement : PetSpecies.Placement.values()) {
            boolean water = placement == PetSpecies.Placement.WATER || placement == PetSpecies.Placement.WATER_SURFACE;
            assertTrue(WildSpawner.matches(water, placement));
            assertFalse(WildSpawner.matches(!water, placement));
        }
    }

    @Test
    void weightedPicksFollowTheirShareOfTheTotal() {
        Random random = new Random(11);
        Map<String, Integer> weights = Map.of("jellyfish", 10, "moth", 30, "ghost", 0);
        List<String> entries = List.of("jellyfish", "moth", "ghost");
        Map<String, Long> picks = IntStream.range(0, 40_000).mapToObj(ignored -> WildSpawner.pickWeighted(entries, weights::get, random))
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        assertEquals(10_000D, picks.get("jellyfish"), 500D);
        assertEquals(30_000D, picks.get("moth"), 500D);
        assertFalse(picks.containsKey("ghost"), "a species of weight 0 never spawns");
    }

    @Test
    void nothingIsPickedWhenNothingWeighsAnything() {
        assertNull(WildSpawner.pickWeighted(List.<String>of(), ignored -> 10, new Random(1)));
        assertNull(WildSpawner.pickWeighted(List.of("ghost"), ignored -> 0, new Random(1)));
    }

    @Test
    void theSpawnAreaIsTheChunksWithinEightOfThePlayers() {
        // A player at x 0 stands in chunk 0; chunk 8 ends at x 143 and chunk 9 starts at 144.
        assertTrue(WildSpawner.inSpawnArea(0, 0, 143, 0));
        assertFalse(WildSpawner.inSpawnArea(0, 0, 144, 0));
        assertTrue(WildSpawner.inSpawnArea(15, 0, -128, 0), "chunk -8 is eight chunks from chunk 0");
        assertFalse(WildSpawner.inSpawnArea(15, 0, -129, 0));
        assertTrue(WildSpawner.inSpawnArea(-1, -1, -129, -129), "chunk -9 is eight chunks from chunk -1");
        assertFalse(WildSpawner.inSpawnArea(0, 0, 100, 200));
    }

    @Test
    void chunkKeysKeepNegativeCoordinates() {
        for (int[] chunk : new int[][]{{0, 0}, {-1, 5}, {7, -3}, {-30_000, -30_000}, {Integer.MAX_VALUE, Integer.MIN_VALUE}}) {
            long key = WildSpawner.chunkKey(chunk[0], chunk[1]);
            assertEquals(chunk[0], (int) (key >> 32));
            assertEquals(chunk[1], (int) key);
        }
    }

    @Test
    void manualClusterStepsStayInTheChunkAndNearTheGroup() {
        Random random = new Random(3);
        int minX = -32, minZ = 48, startX = -31, startZ = 62;
        int x = startX, z = startZ;
        for (int i = 0; i < 5_000; i++) {
            int[] next = WildSpawner.generationStep(startX, startZ, x, z, minX, minZ, random);
            assertTrue(next[0] >= minX && next[0] < minX + 16 && next[1] >= minZ && next[1] < minZ + 16,
                    "step " + i + " left the chunk: " + next[0] + "," + next[1]);
            boolean fromLast = Math.abs(next[0] - x) <= 4 && Math.abs(next[1] - z) <= 4;
            boolean fromStart = Math.abs(next[0] - startX) <= 4 && Math.abs(next[1] - startZ) <= 4;
            assertTrue(fromLast || fromStart, "a step moves at most 4 blocks, from the last spot or the group's first");
            x = next[0];
            z = next[1];
        }
    }

    @Test
    void weightsDoNotOverflowWhenSeveralSpeciesHaveVeryHighWeight() {
        assertTrue(List.of("a", "b").contains(WildSpawner.pickWeighted(List.of("a", "b"),
                ignored -> Integer.MAX_VALUE, new Random(2))));
    }

    @Test
    void manualClustersRollBabiesAfterTheirFirstMember() {
        Random random = new Random(7L);
        for (int i = 0; i < 1000; i++) assertFalse(WildSpawner.bornBaby(0, 1D, random), "the first is never a baby");
        for (int i = 0; i < 1000; i++) assertTrue(WildSpawner.bornBaby(1 + i % 13, 1D, random));
        for (int i = 0; i < 1000; i++) assertFalse(WildSpawner.bornBaby(1 + i % 13, 0D, random));
        long babies = IntStream.range(0, 100_000).filter(i -> WildSpawner.bornBaby(3, 0.05D, random)).count();
        assertTrue(babies > 4_500 && babies < 5_500, "about 1 in 20 at vanilla's 0.05, was " + babies);
    }
}
