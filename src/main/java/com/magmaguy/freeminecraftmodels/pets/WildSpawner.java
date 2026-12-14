package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.customentity.DynamicEntity;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.TraderLlama;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToIntFunction;

/** Each real vanilla animal gets at most one chance to become a wild pet. Only the admin command makes groups. */
final class WildSpawner {
    static final int SPAWN_DISTANCE_CHUNKS = 8;
    private final PetManager manager;
    private final Map<UUID, LivingEntity> natural = new HashMap<>();
    // World generation usually bypasses CreatureSpawnEvent. Track only a new chunk's first entity load.
    // The set excludes every animal added separately during that load, including eggs and plugin spawns.
    private final Map<ChunkAt, Set<UUID>> generating = new HashMap<>();
    private final Set<ChunkAt> ready = new HashSet<>();

    private record ChunkAt(UUID world, int x, int z) {
        ChunkAt(Chunk chunk) {
            this(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        }
    }

    WildSpawner(PetManager manager) {
        this.manager = manager;
    }

    private boolean enabled() {
        return PetsConfig.mode == PetsConfig.Mode.CREATURES && PetsConfig.wildSpawnChance > 0D
                && !manager.species().isEmpty();
    }

    void generated(Chunk chunk) {
        if (!enabled()) return;
        ChunkAt key = new ChunkAt(chunk);
        generating.put(key, new HashSet<>());
        ready.add(key); // EntitiesLoadEvent may already have fired on Spigot.
    }

    void entitiesLoaded(Chunk chunk) {
        if (generating.isEmpty()) return;
        ChunkAt key = new ChunkAt(chunk);
        if (generating.containsKey(key)) ready.add(key);
    }

    void unloading(Chunk chunk) {
        if (generating.isEmpty()) return;
        ChunkAt key = new ChunkAt(chunk);
        generating.remove(key);
        ready.remove(key);
    }

    void spawned(LivingEntity source, SpawnReason reason) {
        if (reason != SpawnReason.NATURAL && generating.isEmpty()) return;
        if (!animal(source.getSpawnCategory())) return;
        if (!generating.isEmpty()) {
            Location at = source.getLocation();
            Set<UUID> live = generating.get(new ChunkAt(source.getWorld().getUID(), at.getBlockX() >> 4, at.getBlockZ() >> 4));
            if (live != null) live.add(source.getUniqueId());
        }
        if (reason == SpawnReason.NATURAL && enabled() && roll())
            natural.put(source.getUniqueId(), source);
    }

    static boolean animal(SpawnCategory category) {
        return switch (category) {
            case ANIMAL, WATER_ANIMAL, WATER_AMBIENT, WATER_UNDERGROUND_CREATURE, AXOLOTL -> true;
            default -> false;
        };
    }

    private static boolean roll() {
        return ThreadLocalRandom.current().nextDouble() < PetsConfig.wildSpawnChance;
    }

    /** Outside chunk ticket updates and spawn callbacks. Never force-load a chunk or wait for its entity data. */
    void process() {
        if (natural.isEmpty() && ready.isEmpty()) return;
        if (!enabled()) {
            natural.clear();
            ready.clear();
            generating.clear();
            return;
        }
        // Creating a body can fire more events. Leave new requests for the next tick.
        if (!natural.isEmpty()) {
            var pending = new ArrayList<>(natural.values());
            natural.clear();
            for (LivingEntity source : pending) replace(source, false);
        }
        if (ready.isEmpty()) return;
        var checks = new ArrayList<>(ready);
        ready.clear();
        for (ChunkAt key : checks) {
            Set<UUID> live = generating.get(key);
            if (live == null) continue;
            World world = Bukkit.getWorld(key.world());
            if (world == null || !world.isChunkLoaded(key.x(), key.z())) {
                generating.remove(key);
                continue;
            }
            Chunk chunk = world.getChunkAt(key.x(), key.z());
            if (!chunk.isEntitiesLoaded()) continue; // EntitiesLoadEvent will wake this chunk.
            generating.remove(key);
            for (Entity entity : chunk.getEntities()) {
                if (entity instanceof LivingEntity source && animal(source.getSpawnCategory())
                        && !live.contains(source.getUniqueId()) && roll()) replace(source, true);
            }
        }
    }

    /** Protect entities already managed, claimed or changed since their spawn. */
    private static boolean available(LivingEntity source) {
        return source.isValid() && !source.isDead() && source.isPersistent() && source.hasAI() && !source.isInvulnerable()
                && source.getCustomName() == null && !source.hasMetadata("NPC")
                && source.getScoreboardTags().isEmpty() && source.getPersistentDataContainer().isEmpty()
                && !source.isLeashed() && !source.isInsideVehicle() && source.isEmpty()
                && !(source instanceof TraderLlama) && !(source instanceof Tameable tameable && tameable.isTamed())
                && !DynamicEntity.isDynamicEntity(source) && PetManager.mindHost().canBorrow(source);
    }

    private void replace(LivingEntity source, boolean generated) {
        if (PetManager.get() != manager || !available(source)) return;
        Location at = source.getLocation();
        if (!PetMotion.loaded(at)) return;
        boolean water = source.getSpawnCategory() != SpawnCategory.ANIMAL;
        if (water ? at.getBlock().getType() != Material.WATER : at.getBlock().isLiquid()) return;
        List<PetSpecies> candidates = new ArrayList<>();
        Location surface = null;
        for (PetSpecies pet : manager.species()) {
            PetSpecies.WildSpawn wild = pet.wildSpawn();
            if (!wild.enabled() || wild.weight() <= 0 || !wild.allowsWorld(at.getWorld()) || !wild.allowsTime(at.getWorld()))
                continue;
            if (!matches(water, wild.placement())) continue;
            Location spot = at;
            if (wild.placement() == PetSpecies.Placement.WATER_SURFACE) {
                if (surface == null) surface = standingSpot(at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ(), wild.placement());
                if (surface == null) continue;
                spot = surface;
            } else if (wild.placement() == PetSpecies.Placement.AIR && !at.getBlock().getRelative(0, 1, 0).isPassable()) {
                continue;
            }
            if (!pet.mayStandWild(spot) || (!generated && !roomNear(spot, pet))) continue;
            candidates.add(pet);
        }
        Random random = ThreadLocalRandom.current();
        PetSpecies pet = pickWeighted(candidates, candidate -> candidate.wildSpawn().weight(), random);
        if (pet == null) return;
        Location spot = pet.wildSpawn().placement() == PetSpecies.Placement.WATER_SURFACE ? surface : at;
        if (random.nextDouble() >= pet.wildOdds(spot)) return;
        boolean baby = source instanceof Ageable ageable && !ageable.isAdult();
        // Keep the species' own carrier, navigation, model and storage. A failed spawn costs no vanilla animal.
        PetControl replacement = manager.spawnWild(pet, spot, baby);
        if (replacement == null) return;
        if (PetManager.get() != manager || !replacement.body().isValid() || !available(source)) {
            manager.despawn(replacement);
            return;
        }
        source.remove();
    }

    static boolean matches(boolean water, PetSpecies.Placement placement) {
        return water == (placement == PetSpecies.Placement.WATER || placement == PetSpecies.Placement.WATER_SURFACE);
    }

    // Some servers don't count custom carriers toward vanilla caps. Bound persistent pets from repeat spawns.
    private boolean roomNear(Location at, PetSpecies pet) {
        for (Player player : at.getWorld().getPlayers())
            if (player.getGameMode() != GameMode.SPECTATOR && inSpawnArea(player, at)
                    && manager.wildInSpawnArea(player, null) < PetsConfig.wildPetCapPerPlayer
                    && manager.wildInSpawnArea(player, pet) < pet.wildSpawn().cap()) return true;
        return false;
    }

    // Manual /fmm petadmin cluster only. Natural spawns never search for extra spots.
    private static final int GENERATION_TRIES = 4, GENERATION_STEP = 5;

    private record Gathering(int size, String colour) {
    }

    /**
     * An admin's test cluster at this spot: the species' cluster size, all in {@code colour}, or without one in a rare
     * colour as often as its clusters wear one and otherwise in one colour by the usual weights, placed on any open
     * surface in the spot's chunk. Returns how many stand.
     */
    static int testCluster(PetManager manager, PetSpecies pet, Location at, String colour, Random random) {
        PetSpecies.Cluster cluster = pet.wildSpawn().cluster();
        if (colour == null && random.nextDouble() < cluster.rareColourChance()) colour = pet.pickRareVariant(random);
        if (colour == null) colour = pet.pickVariant(random);
        Gathering gathering = new Gathering(between(cluster.minSize(), cluster.maxSize(), random), colour);
        return place(manager, pet, at.getWorld(), at.getBlockX(), at.getBlockZ(), gathering, random);
    }

    private static int place(PetManager manager, PetSpecies pet, World world, int x, int z, Gathering gathering,
                             Random random) {
        int minX = (x >> 4) << 4, minZ = (z >> 4) << 4, startX = x, startZ = z, standing = 0;
        for (int member = 0; member < gathering.size(); member++) {
            boolean placed = false;
            for (int attempt = 0; !placed && attempt < GENERATION_TRIES; attempt++) {
                Location at = openSpot(pet, world, x, z);
                if (at != null) {
                    String colour = gathering.colour() != null ? gathering.colour()
                            : pet.pickVariant(random);
                    boolean baby = bornBaby(standing, pet.wildSpawn().babyChance(), random);
                    placed = manager.spawnWild(pet, at, colour, baby) != null;
                }
                int[] next = generationStep(startX, startZ, x, z, minX, minZ, random);
                x = next[0];
                z = next[1];
            }
            if (placed) standing++;
        }
        return standing;
    }

    /**
     * Whether a group member is born a baby, as vanilla's AgeableMob group data decides: the group's first member
     * ({@code before} 0 already standing) is always grown, each later one is a baby at {@code chance}.
     */
    static boolean bornBaby(int before, double chance, Random random) {
        return before > 0 && chance > 0D && random.nextDouble() < chance;
    }

    /** A number from min to max, both included. */
    static int between(int min, int max, Random random) {
        return min + random.nextInt(max - min + 1);
    }

    /**
     * Vanilla's step between a chunk's stocking spots: up to 4 blocks on each axis, and when that leaves the chunk, a
     * fresh step from the group's first column until one stays in.
     */
    static int[] generationStep(int startX, int startZ, int x, int z, int minX, int minZ, Random random) {
        x += random.nextInt(GENERATION_STEP) - random.nextInt(GENERATION_STEP);
        z += random.nextInt(GENERATION_STEP) - random.nextInt(GENERATION_STEP);
        while (x < minX || x >= minX + 16 || z < minZ || z >= minZ + 16) {
            x = startX + random.nextInt(GENERATION_STEP) - random.nextInt(GENERATION_STEP);
            z = startZ + random.nextInt(GENERATION_STEP) - random.nextInt(GENERATION_STEP);
        }
        return new int[]{x, z};
    }

    private static Location openSpot(PetSpecies pet, World world, int x, int z) {
        PetSpecies.Placement placement = pet.wildSpawn().placement();
        int surface = world.getHighestBlockYAt(x, z, surface(placement));
        int y = placement == PetSpecies.Placement.WATER ? surface : surface + 1;
        return standingSpot(world, x, y, z, placement);
    }

    static HeightMap surface(PetSpecies.Placement placement) {
        return placement == PetSpecies.Placement.GROUND ? HeightMap.MOTION_BLOCKING_NO_LEAVES : HeightMap.MOTION_BLOCKING;
    }

    /** One entry, each as likely as its share of the total weight; null when nothing weighs anything. */
    static <T> T pickWeighted(List<T> entries, ToIntFunction<T> weight, Random random) {
        long total = 0;
        for (T entry : entries) total += Math.max(0, weight.applyAsInt(entry));
        if (total <= 0) return null;
        long roll = random.nextLong(total);
        for (T entry : entries) {
            roll -= Math.max(0, weight.applyAsInt(entry));
            if (roll < 0) return entry;
        }
        return null;
    }

    /** A placement for manual clusters, also used to find open water over a real aquatic spawn. */
    static Location standingSpot(World world, int x, int y, int z, PetSpecies.Placement placement) {
        switch (placement) {
            case AIR, WATER_SURFACE -> {
                Block top = world.getHighestBlockAt(x, z);
                boolean water = top.getType() == Material.WATER;
                if (placement == PetSpecies.Placement.WATER_SURFACE ? !water : (top.isLiquid() || !top.getType().isSolid()))
                    return null;
                Block above = top.getRelative(0, 1, 0);
                if (!above.isPassable() || !above.getRelative(0, 1, 0).isPassable()) return null;
                return new Location(world, x + 0.5D, top.getY() + 1D, z + 0.5D);
            }
            case GROUND -> {
                Block feet = world.getBlockAt(x, y, z);
                if (!feet.isPassable() || feet.isLiquid() || !feet.getRelative(0, 1, 0).isPassable()) return null;
                Material under = feet.getRelative(0, -1, 0).getType();
                if (PetMotion.isLeaves(under) || !under.isSolid()) return null;
                return new Location(world, x + 0.5D, y, z + 0.5D);
            }
            case WATER -> {
                if (world.getBlockAt(x, y, z).getType() != Material.WATER) return null;
                return new Location(world, x + 0.5D, y, z + 0.5D);
            }
        }
        return null;
    }

    /** Whether the spot is in the player's spawn area: the chunks within 8 of theirs, in the same world. */
    static boolean inSpawnArea(Player player, Location at) {
        return player.getWorld() == at.getWorld() && inSpawnArea(player.getLocation().getBlockX(), player.getLocation().getBlockZ(),
                at.getBlockX(), at.getBlockZ());
    }

    static boolean inSpawnArea(int playerX, int playerZ, int x, int z) {
        return Math.abs((playerX >> 4) - (x >> 4)) <= SPAWN_DISTANCE_CHUNKS && Math.abs((playerZ >> 4) - (z >> 4)) <= SPAWN_DISTANCE_CHUNKS;
    }

    static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }
}
