package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.magmacore.ai.MindBodyLocomotion;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A species file's {@code wildSpawn} section, shaped like a vanilla biome spawn entry. Loading a whole species needs a
 * server's registries, so this reads the section the way the loader does.
 */
class PetSpeciesWildSpawnTest {
    private static PetSpecies.WildSpawn read(String yaml, MindBodyLocomotion locomotion) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        ConfigurationSection section = config.getConfigurationSection("wildSpawn");
        return PetSpecies.readWildSpawn(section == null ? config.createSection("wildSpawn") : section, locomotion, "jellyfish.pet.yml");
    }

    @Test
    void placementFollowsHowTheSpeciesMoves() throws InvalidConfigurationException {
        assertEquals(PetSpecies.Placement.AIR, read("", MindBodyLocomotion.FLYING).placement());
        assertEquals(PetSpecies.Placement.WATER, read("", MindBodyLocomotion.AQUATIC).placement());
        assertEquals(PetSpecies.Placement.GROUND, read("", MindBodyLocomotion.GROUNDED).placement());
        assertEquals(PetSpecies.Placement.GROUND, read("", MindBodyLocomotion.AMPHIBIOUS).placement());
    }

    @Test
    void anEmptySectionSpawnsSinglesEverywhere() throws InvalidConfigurationException {
        PetSpecies.WildSpawn wild = read("", MindBodyLocomotion.FLYING);
        assertEquals(true, wild.enabled());
        assertEquals(10, wild.weight());
        assertEquals(1, wild.minGroup());
        assertEquals(1, wild.maxGroup());
        assertEquals(0, wild.minLight());
        assertEquals(15, wild.maxLight());
        assertEquals(4, wild.cap());
        assertEquals(List.of(), wild.worlds());
        assertEquals(List.of(), wild.environments());
        assertEquals(Set.of(), wild.biomes());
    }

    @Test
    void theSectionSetsEveryValue() throws InvalidConfigurationException {
        PetSpecies.WildSpawn wild = read("""
                wildSpawn:
                  enabled: false
                  weight: 25
                  minGroup: 2
                  maxGroup: 4
                  placement: water_surface
                  minLight: 3
                  maxLight: 12
                  cap: 6
                  worlds: [world]
                  environments: [NORMAL, the_end]
                  time: night
                  minY: 40
                  maxY: 90
                """, MindBodyLocomotion.FLYING);
        assertEquals(new PetSpecies.WildSpawn(false, 25, 2, 4, PetSpecies.Placement.WATER_SURFACE, 3, 12, 6, List.of("world"),
                List.of(World.Environment.NORMAL, World.Environment.THE_END), Set.of(), PetSpecies.TimeOfDay.NIGHT, 40, 90,
                PetSpecies.Cluster.NONE, PetSpecies.WildSpawn.VANILLA_BABY_CHANCE), wild);
    }

    @Test
    void aSpeciesWithoutAClusterSectionNeverClusters() throws InvalidConfigurationException {
        assertEquals(PetSpecies.Cluster.NONE, read("wildSpawn:\n  weight: 8\n", MindBodyLocomotion.GROUNDED).cluster());
        assertEquals(0D, PetSpecies.Cluster.NONE.chance());
    }

    @Test
    void anEmptyClusterSectionClustersOnceInTenGroups() throws InvalidConfigurationException {
        assertEquals(new PetSpecies.Cluster(0.1D, 8, 14, 0.1D),
                read("wildSpawn:\n  cluster: {}\n", MindBodyLocomotion.GROUNDED).cluster());
    }

    @Test
    void theClusterSectionSetsEveryValueInRange() throws InvalidConfigurationException {
        assertEquals(new PetSpecies.Cluster(0.25D, 5, 9, 0.5D), read("""
                wildSpawn:
                  cluster:
                    chance: 0.25
                    minSize: 5
                    maxSize: 9
                    rareColourChance: 0.5
                """, MindBodyLocomotion.GROUNDED).cluster());
        assertEquals(new PetSpecies.Cluster(1D, 1, 1, 0D), read("""
                wildSpawn:
                  cluster:
                    chance: 3
                    minSize: -2
                    maxSize: 0
                    rareColourChance: -1
                """, MindBodyLocomotion.GROUNDED).cluster(), "the largest cluster is never smaller than the smallest");
    }

    @Test
    void babiesComeAsOftenAsVanillaFarmAnimalsUnlessTheFileSaysOtherwise() throws InvalidConfigurationException {
        assertEquals(0.05D, read("", MindBodyLocomotion.GROUNDED).babyChance());
        assertEquals(0.2D, read("wildSpawn:\n  babyChance: 0.2\n", MindBodyLocomotion.GROUNDED).babyChance());
        assertEquals(0D, read("wildSpawn:\n  babyChance: 0\n", MindBodyLocomotion.GROUNDED).babyChance());
        assertEquals(1D, read("wildSpawn:\n  babyChance: 4\n", MindBodyLocomotion.GROUNDED).babyChance());
        assertEquals(0D, read("wildSpawn:\n  babyChance: -1\n", MindBodyLocomotion.GROUNDED).babyChance());
    }

    @Test
    void aFileFromBeforeWeightsKeepsItsChanceAsAWeightOutOfTen() throws InvalidConfigurationException {
        assertEquals(5, read("wildSpawn:\n  chance: 0.5\n", MindBodyLocomotion.FLYING).weight());
        assertEquals(10, read("wildSpawn:\n  chance: 3\n", MindBodyLocomotion.FLYING).weight());
        assertEquals(7, read("wildSpawn:\n  chance: 0.5\n  weight: 7\n", MindBodyLocomotion.FLYING).weight(),
                "a weight wins over an old chance");
    }

    @Test
    void groupsAndLightStayInRange() throws InvalidConfigurationException {
        PetSpecies.WildSpawn wild = read("""
                wildSpawn:
                  weight: -4
                  minGroup: 0
                  maxGroup: -2
                  minLight: -3
                  maxLight: 40
                  cap: -1
                """, MindBodyLocomotion.FLYING);
        assertEquals(0, wild.weight());
        assertEquals(1, wild.minGroup());
        assertEquals(1, wild.maxGroup(), "the largest group is never smaller than the smallest");
        assertEquals(0, wild.minLight());
        assertEquals(15, wild.maxLight());
        assertEquals(0, wild.cap());
        assertEquals(9, read("wildSpawn:\n  minLight: 9\n  maxLight: 4\n", MindBodyLocomotion.FLYING).maxLight());
    }

    @Test
    void lightIsReadAsVanillaAnimalsReadItWhateverTheTimeOfDay() throws InvalidConfigurationException {
        PetSpecies.WildSpawn penguin = read("wildSpawn:\n  minLight: 9\n", MindBodyLocomotion.AMPHIBIOUS);
        // Midnight on open snow: Bukkit's getLightLevel reads 4 there, while the sky light itself stays 15.
        assertTrue(penguin.allows(spot(15, 0, 4)));
        // A torch-lit cave counts its torch; a dark cave stays closed, as for vanilla's animals.
        assertTrue(penguin.allows(spot(0, 14, 14)));
        assertFalse(penguin.allows(spot(0, 7, 7)));
    }

    @Test
    void aListOfOnlyUnknownPlacesSpawnsNowhereRatherThanEverywhere() throws Exception {
        java.lang.reflect.Field server = org.bukkit.Bukkit.class.getDeclaredField("server");
        server.setAccessible(true);
        Object previous = server.get(null);
        List<String> said = new java.util.ArrayList<>();
        java.util.logging.Logger logger = new java.util.logging.Logger("wild-spawn-test", null) {
            @Override public void log(java.util.logging.LogRecord record) { said.add(record.getMessage()); }
        };
        server.set(null, Proxy.newProxyInstance(org.bukkit.Server.class.getClassLoader(), new Class<?>[]{org.bukkit.Server.class},
                (proxy, method, args) -> method.getName().equals("getLogger") ? logger : null));
        try {
            assertFalse(read("wildSpawn:\n  environments: [MOON]\n", MindBodyLocomotion.GROUNDED).enabled());
            assertTrue(read("wildSpawn:\n  environments: [MOON, NORMAL]\n", MindBodyLocomotion.GROUNDED).enabled());
            // No key at all: a real name needs the server's biome registry to be found unknown.
            assertFalse(read("wildSpawn:\n  biomes: ['Not A Key!']\n", MindBodyLocomotion.GROUNDED).enabled());
            assertTrue(read("wildSpawn:\n  biomes: ['terralith:volcanic_peaks']\n", MindBodyLocomotion.GROUNDED).enabled());
            assertTrue(read("wildSpawn:\n  biomes: []\n", MindBodyLocomotion.GROUNDED).enabled());
            assertEquals(2, said.stream().filter(line -> line.contains("does not spawn in the wild")).count());
        } finally {
            server.set(null, previous);
        }
    }

    /** A spot at y 64 whose block reports this sky light, block light and Bukkit light level. */
    private static Location spot(int sky, int blocks, int level) {
        Block block = (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLightFromSky" -> (byte) sky;
                    case "getLightFromBlocks" -> (byte) blocks;
                    case "getLightLevel" -> (byte) level;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockAt" -> block;
                    case "getName" -> "world";
                    case "getEnvironment" -> World.Environment.NORMAL;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return new Location(world, 0.5D, 64D, 0.5D);
    }
}
