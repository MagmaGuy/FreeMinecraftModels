package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.customentity.DynamicEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.pets.behavior.PetBehaviorCatalog;
import com.magmaguy.freeminecraftmodels.pets.behavior.PetBehaviorDefaults;
import com.magmaguy.freeminecraftmodels.pets.behavior.PetBehaviorEntry;
import com.magmaguy.freeminecraftmodels.pets.behavior.PetFailureLog;
import com.magmaguy.freeminecraftmodels.pets.behavior.PetPrograms;
import com.magmaguy.freeminecraftmodels.pets.interactions.PetInteractionRuntime;
import com.magmaguy.freeminecraftmodels.pets.interactions.PetInteractions;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.magmacore.ai.MindBodyLocomotion;
import com.magmaguy.magmacore.ai.MindBodyProfile;
import com.magmaguy.magmacore.ai.MindHandle;
import com.magmaguy.magmacore.ai.MindHost;
import com.magmaguy.magmacore.ai.MobBody;
import com.magmaguy.magmacore.scripting.tables.LuaLivingEntityTable;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.HealthBarText;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Owns every pet: the species read from the {@code *.pet.yml} files in the models folder, the bodies alive in the
 * world, and the collections of online players. Bodies are vanilla mobs (an allay by default) carrying a
 * FreeMinecraftModels model and driven by a MagmaCore Mind program, assembled from the pet behavior modules in
 * plugins/FreeMinecraftModels/pet_behaviors/ that the pet file lists (see {@link PetPrograms}); they are never saved
 * with their chunk, so an owned pet is re-created next to its owner, and a wild one waits in the {@link WildPetStore}
 * until its chunk loads again. Everything runs on the server thread.
 */
public final class PetManager {
    private static final double BREED_DISTANCE = 8D;
    private static final int INTERACTION_DEBOUNCE_TICKS = 5;
    // Spawn refusals said in one load, past which more stay quiet.
    private static final int MAX_REFUSALS_SAID = 64;

    // The Mind host belongs to this plugin enable and survives content reloads; NMSManager shuts it down on disable.
    private static MindHost host;
    private static BukkitTask clock;
    // The watchdog's period: owned pets brought back, babies grown, wild pets despawned.
    private static final int WATCH_TICKS = 20;
    private static long ticks;
    private static NamespacedKey bodyKey;
    private static NamespacedKey wildKey;
    private static PetManager instance;
    private static final PetFailureLog FAILURES = new PetFailureLog(Logger::warn);
    // Whether a Lua player table was built since these classes loaded; see warmEntityTables.
    private static boolean entityTablesWarm;

    private final Map<String, PetSpecies> species = new LinkedHashMap<>();
    // This load's behavior modules, the programs built from them and the warnings their c.pet tables share; the
    // modules close once this load's pets are put away.
    private PetBehaviorCatalog behaviors;
    private PetPrograms programs;
    private PetLuaTable.Warnings warnings;
    // Each species and cause a spawn was refused for this load, so the retries stay quiet.
    private final Set<String> refusals = new HashSet<>();
    // The species whose migrants all run migrate, so their night flocks fly.
    private final Set<String> migrating = new HashSet<>();
    private final Map<UUID, PetControl> byBody = new HashMap<>();
    // The wild pets among byBody, so chunk unloads look at those alone, and at none on a server without wild pets.
    private final Set<PetControl> wildLive = new LinkedHashSet<>();
    private final Map<UUID, PetCollection> collections = new HashMap<>();
    private final Map<UUID, Map<String, PetControl>> ownedBodies = new HashMap<>();
    /** Players whose attack on an owner or one of their pets went through, by owner, until the tick they are let go. */
    private final Map<UUID, Map<UUID, Long>> aggressors = new HashMap<>();
    /** Whether each owner with a pet out is on the move, which sets how far their pets range. */
    private final Map<UUID, OwnerPace> paces = new HashMap<>();
    /** How long an owner's pets keep defending them against an attacker after its latest hit: 15 seconds. */
    static final long AGGRESSION_TICKS = 20L * 15L;
    /** The creatures each owner's pets have given up on, since their hits do not go through on them. */
    private final PetTruce truce = new PetTruce();
    /**
     * The wild pets waiting to come back. Each chunk's are also in that chunk's persistent data (wildKey), written
     * whenever they change while it is loaded, as it unloads, and at shutdown, so Minecraft saves them with the chunk.
     * That data also lists the live wild pets in the chunk as of its last write, every world save at the latest, since
     * their bodies are never saved: after a crash they come back from there.
     */
    private final WildPetStore wildStore = new WildPetStore();
    /** The chunk whose persistent data lists each live wild pet, which may have left it or died since. */
    private final Map<PetControl, ChunkAt> liveSaved = new HashMap<>();
    /**
     * What each chunk's persistent data lists, for the chunks that list any pets, from when they are read until they are
     * let go as they unload. For those, memory knows better than their data. The others need not be asked for it.
     */
    private final Map<ChunkAt, String> inChunks = new HashMap<>();
    /** Chunks that were gone before their data had the last changes to their pets. They get them on the next tick. */
    private final Set<ChunkAt> overdue = new LinkedHashSet<>();
    // One Location for bodyTicks, asked for every member of every flock each tick.
    private final Location tickingProbe = new Location(null, 0D, 0D, 0D);
    private final PetRides rides = new PetRides(this);
    /** Where wild pets waited before they moved into chunk data; read once, deleted once they are all moved. */
    private final File legacyWildFile = new File(MetadataHandler.PLUGIN.getDataFolder(), "data/wild_pets.yml");
    final WildSpawner wildSpawner = new WildSpawner(this);

    /*
     * Chunks that loaded again, whose persistent data is read on the next tick. Spigot fires the load event while it is
     * still updating chunk tickets, and reading the chunk's data at that moment asks for the chunk again, which starts
     * a second ticket update inside the first and breaks it with a NullPointerException in DistanceManager.
     */
    private final Set<ChunkAt> toRead = new LinkedHashSet<>();

    private record ChunkAt(UUID world, int cx, int cz) {
    }

    private PetManager() {
    }

    /**
     * The running manager, or null when pets are unavailable on this server (it has no Mind host) and while pets are
     * shut down or reloading. A server with no species installed still has one.
     */
    public static PetManager get() {
        return instance;
    }

    /** The pet clock's tick count, the time base for love and interaction debouncing. */
    public static long ticks() {
        return ticks;
    }

    /** Whether the entity is a pet body, live or left over from before a restart. */
    public static boolean isPetBody(Entity entity) {
        return bodyKey != null && entity.getPersistentDataContainer().has(bodyKey, PersistentDataType.BYTE);
    }

    /** The Mind host the pets run on, which mob behaviors share; null before {@link #start} and when pets are off. */
    public static MindHost mindHost() {
        return host;
    }

    /** Creates the Mind host and the pet clock, then loads the species. Once per plugin enable, after the NMS adapter. */
    public static void start(Plugin plugin) {
        bodyKey = new NamespacedKey(plugin, "pet_body");
        wildKey = new NamespacedKey(plugin, "wild_pets");
        NMSAdapter adapter = NMSManager.getAdapter();
        if (adapter == null) {
            Logger.info("Pets are off: FreeMinecraftModels has no NMS adapter for this server version.");
            return;
        }
        try {
            // Mob behaviors run on this host too, and say their own failures.
            host = adapter.createMindHost(new NamespacedKey(plugin, "pet_mind"), failure -> {
                if (com.magmaguy.freeminecraftmodels.mobbehaviors.MobBehaviors.owns(failure)) {
                    com.magmaguy.freeminecraftmodels.mobbehaviors.MobBehaviors.report(failure);
                } else {
                    FAILURES.report(failure);
                }
            });
        } catch (UnsupportedOperationException | IllegalStateException unavailable) {
            Logger.info("Pets are off: they need Minecraft 1.21.4 or newer (" + unavailable.getMessage() + ").");
            host = null;
            return;
        }
        ticks = 0;
        clock = Bukkit.getScheduler().runTaskTimer(plugin, PetManager::tickAll, 1L, 1L);
        initialize();
        PetInteractionRuntime.start(plugin);
    }

    /** Despawns every pet and lets go of the host; NMSManager's shutdown closes the host itself. */
    public static void stop() {
        PetInteractionRuntime.stop();
        shutdown();
        if (clock != null) clock.cancel();
        clock = null;
        host = null;
    }

    /**
     * (Re)loads the species and the behavior modules, builds every species' programs, and brings back the equipped
     * pets of everyone online. The previous load's pets are put away first, so every pet comes back running the
     * modules as they are now.
     */
    public static void initialize() {
        shutdown();
        if (host == null) return;
        FAILURES.clear();
        PetManager manager = new PetManager();
        manager.loadSpecies();
        manager.loadBehaviors();
        manager.loadWild();
        instance = manager;
        for (Player player : Bukkit.getOnlinePlayers()) manager.playerJoined(player);
    }

    /**
     * Despawns every pet body; collections are already saved on the players, and wild pets go to the store to come
     * back after the restart or reload. Then the behavior modules close, since no pet runs them any more.
     */
    public static void shutdown() {
        PetManager manager = instance;
        instance = null;
        if (manager == null) return;
        for (PetControl control : new ArrayList<>(manager.byBody.values())) {
            if (control.isWild() && control.route() == null) manager.stash(control);
            else manager.despawn(control);
        }
        manager.flushWild();
        manager.collections.clear();
        manager.ownedBodies.clear();
        manager.aggressors.clear();
        manager.paces.clear();
        PetMarches.clear();
        PetHuddles.clear();
        PetColonies.clear();
        if (manager.behaviors != null) manager.behaviors.close();
    }

    private static void tickAll() {
        ticks++;
        if (host != null) host.tick();
        PetManager manager = instance;
        if (manager == null) return;
        if (ticks % WATCH_TICKS == 0) manager.watch();
        if (ticks % OwnerPace.SAMPLE_TICKS == 0) manager.samplePaces();
        if (ticks % WATCH_TICKS == 0) manager.regenerate();
        manager.tickHealthBars();
        manager.rides.tick();
        manager.tickFootsteps();
        PetMarches.tick(ticks);
        PetHuddles.tick(ticks);
        PetColonies.tick(manager, ticks);
        manager.workChunks();
        manager.wildSpawner.process();
    }

    private void loadSpecies() {
        species.clear();
        Path root = ModelsFolder.resolveModelsFolder().toPath();
        if (!Files.isDirectory(root)) return;
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(PetSpecies.FILE_SUFFIX))
                    .sorted().toList();
        } catch (IOException failure) {
            Logger.warn("Could not look for pet files in " + root + ": " + failure.getMessage());
            return;
        }
        List<PetSpecies.Colours> colours = new ArrayList<>();
        for (Path path : files) {
            PetSpecies.Colours added = PetSpecies.loadColours(path.toFile());
            if (added != null) {
                colours.add(added);
                continue;
            }
            PetSpecies pet = PetSpecies.load(path.toFile());
            if (pet == null) continue;
            if (FileModelConverter.getModel(pet.model()) == null)
                Logger.warn("Pet " + pet.id() + " (" + path.getFileName() + ") names model " + pet.model() + ", which is not loaded.");
            PetSpecies previous = species.putIfAbsent(pet.id(), pet);
            if (previous != null)
                Logger.warn("Pet species " + pet.id() + " is defined by both " + previous.file().getName() + " and "
                        + path.getFileName() + "; keeping the first.");
        }
        // Colours join their species before any program is built, so they get a program and checks like its own.
        for (PetSpecies.Colours added : colours) {
            PetSpecies pet = species.get(added.species());
            if (pet == null) {
                Logger.warn(added.file().getName() + " adds colours to pet species " + added.species()
                        + ", which no pet file defines; install the content pack with that species' own pet file.");
                continue;
            }
            pet.addColours(added);
            Logger.info("Pet species " + pet.id() + " has " + pet.variants().size() + " colours with those from "
                    + added.file().getName() + ".");
        }
        if (!species.isEmpty()) Logger.info("Loaded " + species.size() + " pet species; pet mode is " + PetsConfig.mode + ".");
    }

    /**
     * Loads the behavior modules from plugins/FreeMinecraftModels/pet_behaviors/, writing each missing shipped default
     * there first, then builds the programs of every species for its own model, each variant and its migration look,
     * wild and owned.
     * Building them all now puts every warning about a pet file's list in the load's log, and keeps the building out
     * of Lua callbacks, as PetPrograms requires.
     */
    private void loadBehaviors() {
        Path folder = new File(MetadataHandler.PLUGIN.getDataFolder(), "pet_behaviors").toPath();
        PetBehaviorDefaults.removeLeftovers(folder, System.currentTimeMillis());
        behaviors = PetBehaviorCatalog.load(folder, PetBehaviorCatalog.DEFAULTS,
                name -> PetBehaviorDefaults.write(folder, name, MetadataHandler.PLUGIN::getResource), Logger::warn,
                name -> PetBehaviorDefaults.text(name, MetadataHandler.PLUGIN::getResource));
        programs = new PetPrograms(behaviors, Logger::warn);
        warnings = new PetLuaTable.Warnings();
        for (PetSpecies pet : species.values()) {
            for (PetPrograms.Ownership ownership : PetPrograms.Ownership.values()) {
                program(pet, pet.model(), ownership);
                for (PetSpecies.Variant variant : pet.variants()) program(pet, variant.model(), ownership);
            }
            checkMigrants(pet);
            PetSpecies.babyModelProblems(pet.file().getName(), pet.variants(), pet.babyModel(), PetManager::loaded)
                    .forEach(Logger::warn);
        }
        if (!species.isEmpty()) Logger.info("Loaded " + behaviors.names().size() + " pet behaviors.");
    }

    /**
     * Builds the program of every model a migrant of the species may wear, and notes the species as one whose flocks
     * fly when it flies and each of those programs runs migrate. Any other flock would hover, or fall, where it
     * spawned, so it is never picked; a species whose migration section has a weight is warned about.
     */
    private void checkMigrants(PetSpecies pet) {
        PetInteractions.Migration look = pet.interactions().migration();
        Set<String> models = migrantModels(pet.model(), pet.variants(), look == null ? null : look.model(),
                PetManager::loaded);
        List<String> grounded = new ArrayList<>();
        // A migrant is a wild body, so it is the wild program that has to run migrate.
        for (String model : models)
            if (!program(pet, model, PetPrograms.Ownership.WILD).runs("migrate")) grounded.add(model);
        String problem = migrationProblem(pet.file().getName(), pet.locomotion(), pet.variants(), models, grounded);
        if (problem == null) migrating.add(pet.id());
        else if (look != null && look.weight() > 0D) Logger.warn(problem);
    }

    /**
     * The models a migrant of the species may wear, as spawning settles them: the migration look's own model, or else
     * each variant with a share of the picks, or the species' model when none has one. A model {@code loaded} says is
     * not loaded settles to the species' model.
     */
    static Set<String> migrantModels(String speciesModel, List<PetSpecies.Variant> variants, String lookModel,
                                     Predicate<String> loaded) {
        Set<String> models = new LinkedHashSet<>();
        if (lookModel != null) models.add(wornVariant(speciesModel, lookModel, loaded));
        else for (PetSpecies.Variant variant : variants)
            if (variant.weight() > 0D) models.add(wornVariant(speciesModel, variant.model(), loaded));
        if (models.isEmpty()) models.add(speciesModel);
        return models;
    }

    /** The variant a pet asked to wear this model runs as: the model when it is loaded, else the species' model. */
    static String wornVariant(String speciesModel, String model, Predicate<String> loaded) {
        return model == null || !loaded.test(model) ? speciesModel : model;
    }

    private static boolean loaded(String model) {
        return FileModelConverter.getModel(model) != null;
    }

    /**
     * Why a night flock of the species would not fly its route, worded as the warning about its pet file, or null
     * when it flies. Only a flying species can, and only when the program of every model its migrants may wear runs
     * migrate; {@code grounded} holds those whose program does not. A model that is one of the variants is named as
     * one; the species' model a missing variant settled to is named as a model.
     */
    static String migrationProblem(String fileName, MindBodyLocomotion locomotion, List<PetSpecies.Variant> variants,
                                   Set<String> models, List<String> grounded) {
        String start = fileName + ": has a migration section, but ";
        String end = ", so its night flocks are not launched; ";
        if (locomotion != MindBodyLocomotion.FLYING)
            return start + "a " + locomotion.name() + " species cannot fly a migration route" + end
                    + "remove the migration section.";
        if (grounded.isEmpty()) return null;
        String whose;
        if (grounded.size() == models.size()) whose = "its behaviors don't";
        else {
            List<String> named = new ArrayList<>();
            for (String model : grounded) {
                boolean variant = variants.stream().anyMatch(listed -> listed.model().equals(model));
                named.add((variant ? "variant " : "model ") + model);
            }
            whose = "the behaviors of " + String.join(", ", named) + " don't";
        }
        return start + whose + " run migrate" + end + "list migrate under behaviors: to launch them.";
    }

    /**
     * Whether a night flock of the species flies its route: the species flies, and every model its migrants may wear
     * runs the migrate module. Known for this load's species only.
     */
    public boolean canMigrate(PetSpecies pet) {
        return migrating.contains(pet.id());
    }

    /**
     * The program a pet of the species wearing this variant runs, wild or owned; the first call for a variant and
     * ownership builds it.
     */
    private PetPrograms.Program program(PetSpecies pet, String variant, PetPrograms.Ownership ownership) {
        List<PetBehaviorEntry> entries = pet.behaviors(variant);
        return programs.program(pet.id(), variant, ownership, entries, where(pet.file().getName(), pet.listsBehaviors(),
                pet.locomotion(), variant, !entries.equals(pet.behaviors(null))));
    }

    /**
     * How warnings about a species' program name it: its pet file, and when that file lists no behaviors, that the
     * list is its locomotion's defaults, for example {@code jellyfish.pet.yml (default behaviors for FLYING)}, with
     * the variant's own list when {@code variantAdds}: {@code jellyfish.pet.yml (default behaviors for FLYING, plus
     * variant em_pet_jellyfish_gold's list)}.
     */
    static String where(String fileName, boolean listsBehaviors, MindBodyLocomotion locomotion, String variant,
                        boolean variantAdds) {
        if (listsBehaviors) return fileName;
        return fileName + " (default behaviors for " + locomotion.name()
                + (variantAdds ? ", plus variant " + variant + "'s list" : "") + ")";
    }

    public Collection<PetSpecies> species() {
        return Collections.unmodifiableCollection(species.values());
    }

    public PetSpecies species(String id) {
        return id == null ? null : species.get(id.toLowerCase(Locale.ROOT));
    }

    /** The pet behind a body, or null when the entity is not a live pet. */
    public PetControl pet(Entity entity) {
        return entity == null ? null : byBody.get(entity.getUniqueId());
    }

    /**
     * Asks this wild pet to call a march as soon as it is free, for filming: its march module skips its dice and its
     * time of day, though it still needs enough of its kind within reach and room to set off. False when the pet has
     * no body. Nobody is told what comes of it.
     */
    public boolean requestMarch(PetControl pet) {
        return requestMarch(pet, null);
    }

    /**
     * {@link #requestMarch(PetControl)} for an admin, who is told once what came of it: that the march started, or,
     * when the request runs out, why there was none (see {@link MarchRequests}).
     */
    public boolean requestMarch(PetControl pet, Player sender) {
        LivingEntity body = pet == null ? null : pet.body();
        if (body == null || !body.isValid()) return false;
        PetMarches.request(pet, body, sender == null ? null : sender.getUniqueId(), ticks);
        return true;
    }

    /**
     * The settings this pet's march module runs with, the module's own with its pet file's on top, or null when its
     * program runs no march: its behaviors do not list it, or switch it off for wild or for owned pets.
     */
    public Map<String, Object> marchSettings(PetControl pet) {
        return program(pet.species(), pet.model(),
                pet.isWild() ? PetPrograms.Ownership.WILD : PetPrograms.Ownership.OWNED)
                .settings().get(PetBehaviorCatalog.ID_PREFIX + "march");
    }

    /**
     * How the wild colony nearest this spot stands, one with a pet within {@code blocks}: its pets, where it is and is
     * going, and its water (see {@link PetColonies}). With {@code hurry} it first forgets its failed marches and looks
     * for its water again, so it sets off where the time of day wants it on its next check, within a second. Null when
     * no colony is that near.
     */
    public String colony(Location at, double blocks, boolean hurry) {
        PetColonies.Colony colony = PetColonies.nearest(at, blocks);
        if (colony == null) return null;
        if (hurry) PetColonies.hurry(colony);
        return PetColonies.describe(colony) + (hurry ? " &aIt sets off within a second." : "");
    }

    /** The live wild pets, for the colonies; read only. */
    Collection<PetControl> wildPets() {
        return Collections.unmodifiableCollection(wildLive);
    }

    public Collection<PetControl> pets() {
        return Collections.unmodifiableCollection(byBody.values());
    }

    /** The owners riding their pets. */
    PetRides rides() {
        return rides;
    }

    public PetCollection collection(Player player) {
        return collections.computeIfAbsent(player.getUniqueId(), ignored -> PetCollection.load(player));
    }

    // ---- spawning --------------------------------------------------------------------------------------------

    /** A wild adult of a variant that lives in the location's biome. */
    public PetControl spawnWild(PetSpecies pet, Location location) {
        return spawnWild(pet, location, false);
    }

    /** A wild one of a variant that lives in the location's biome, born a baby when {@code baby} is true. */
    PetControl spawnWild(PetSpecies pet, Location location, boolean baby) {
        String model = pet.pickWildVariant(ThreadLocalRandom.current(), location);
        if (model == null) return refuse(pet, "none of its variants lives in the biome it was spawned in");
        // A real animal already supplied a valid height. Never lift a walker into the ceiling or
        // move a fish towards the seabed. Only hovering species need an offset from the spawn point.
        return switch (pet.wildSpawn().placement()) {
            case GROUND, WATER -> spawnWildAt(pet, location, model, baby, location);
            case AIR, WATER_SURFACE -> spawnWild(pet, location, model, baby);
        };
    }

    /** A wild adult wearing this variant, wherever it is. */
    public PetControl spawnWild(PetSpecies pet, Location location, String model) {
        return spawnWild(pet, location, model, false);
    }

    /**
     * A wild one wearing this variant, wherever it is. A baby is born now, so it grows up after the species'
     * babyGrowthMinutes, as a wild baby set free does.
     */
    PetControl spawnWild(PetSpecies pet, Location location, String model, boolean baby) {
        Location at = PetMotion.hoverPoint(new PetControl(pet, null, null, null, baby, location), location, 0D);
        return spawnWildAt(pet, location, model, baby, at);
    }

    private PetControl spawnWildAt(PetSpecies pet, Location location, String model, boolean baby, Location at) {
        PetControl spawned = spawn(pet, null, null, model, baby, at, location);
        if (spawned != null && baby) spawned.setWildBornAt(System.currentTimeMillis());
        return spawned;
    }

    /**
     * An admin's manual cluster, ignoring biome and light. All wear {@code colour} when given.
     * Returns how many stand.
     */
    public int spawnCluster(PetSpecies pet, Location at, String colour) {
        return WildSpawner.testCluster(this, pet, at, colour, ThreadLocalRandom.current());
    }

    /**
     * Puts an equipped pet from the collection into the world: beside its owner, or where it was told to stay, as a
     * sitting wolf keeps its spot. A staying pet whose spot is not loaded waits for it (null); one whose world is gone
     * follows its owner again.
     */
    public PetControl spawnOwned(Player owner, PetRecord record) {
        PetSpecies pet = species(record.species);
        if (pet == null) return null;
        unspawnOwned(owner.getUniqueId(), record);
        if (record.stay != null) {
            Location spot = stayLocation(record.stay);
            if (spot != null) {
                if (!PetMotion.loaded(spot)) return null;
                PetControl staying = spawn(pet, owner.getUniqueId(), record, record.model, record.baby, spot, null);
                if (staying != null) staying.setStay(true, spot);
                return staying;
            }
            record.stay = null;
            collection(owner).save();
        }
        Location at = PetMotion.hoverPoint(new PetControl(pet, owner.getUniqueId(), record, record.model, record.baby, null),
                owner.getLocation(), 2D);
        return spawn(pet, owner.getUniqueId(), record, record.model, record.baby, at, null);
    }

    /**
     * Puts a wild pet on a migration route: an ordinary wild pet of the species, wearing its full model, flying the
     * route at the top of its Mind program. It is sizeMultiplier times the species' size, seen from viewDistance blocks
     * and, with fullBright, lit fully bright. A player who reaches it can tame it like any wild pet.
     */
    public PetControl spawnMigrant(PetSpecies pet, Location at, String model, double sizeMultiplier, int viewDistance,
                                   boolean fullBright, MigrationRoute route) {
        PetControl control = spawn(pet, null, null, model != null ? model : pet.pickVariant(ThreadLocalRandom.current()), false,
                at, at, sizeMultiplier, null);
        if (control == null) return null;
        control.setRoute(route);
        control.modeled().setViewDistanceOverride(viewDistance);
        if (fullBright) control.modeled().setBrightnessOverride(15, 15);
        return control;
    }

    private PetControl spawn(PetSpecies pet, UUID owner, PetRecord record, String model, boolean baby, Location at, Location home) {
        return spawn(pet, owner, record, model, baby, at, home, 1D, null);
    }

    /**
     * Puts a pet's body and model in the world. An owned pet's stats are on its record (rolled now for a record from
     * before stats); a wild one brings wildStats, or rolls a wild pet's when null. Its stats set its max health and,
     * with sizeMultiplier, its size.
     */
    private PetControl spawn(PetSpecies pet, UUID owner, PetRecord record, String model, boolean baby, Location at, Location home,
                             double sizeMultiplier, PetStats wildStats) {
        if (host == null || at.getWorld() == null) return null;
        String variant = wornVariant(pet.model(), model, PetManager::loaded);
        // A baby's look comes from the variant it was born as, even when that adult model is missing here.
        String babyLook = baby ? PetSpecies.babyLook(model, pet.variants(), pet.babyModel(), PetManager::loaded) : null;
        String modelId = babyLook != null ? babyLook : variant;
        if (FileModelConverter.getModel(modelId) == null) return refuse(pet, "model " + modelId + " is not loaded");
        PetControl control = new PetControl(pet, owner, record, variant, baby, home);
        PetStats stats;
        if (record != null) {
            if (record.stats == null) record.stats = PetStats.wild(ThreadLocalRandom.current());
            stats = record.stats;
        } else {
            stats = wildStats != null ? wildStats : PetStats.wild(ThreadLocalRandom.current());
            control.setWildStats(stats);
        }
        MindHandle mind;
        try {
            PetPrograms.Program program = program(pet, variant,
                    owner == null ? PetPrograms.Ownership.WILD : PetPrograms.Ownership.OWNED);
            control.setReadsContacts(program.readsContacts());
            // One context per body: its c.pet table holds this pet's glow and sting cooldowns.
            PetLuaContext lua = new PetLuaContext(control, program, warnings);
            com.magmaguy.magmacore.ai.MindProgram instance = program.instantiate(lua,
                    extra -> control.attacker(ticks, PetLuaTable.ATTACKER_TICKS + extra) != null);
            lua.steerGap(PetPrograms.longestTickInterval(instance));
            mind = host.open(UUID.randomUUID(), instance);
        } catch (RuntimeException failure) {
            return refuse(pet, "its behaviors could not start (" + reason(failure) + ")");
        }
        double scale = pet.scale() * (baby ? pet.babyScale() : 1D) * sizeMultiplier * PetStats.size(stats, pet.statCap());
        double maxHealth = Math.max(1D, pet.health() * stats.health * control.babyShare());
        MindBodyProfile profile = profile(pet, scale, pet.body().getKey().toString());
        MobBody body;
        try {
            body = host.spawnBody(at, profile, prepared -> {
                mind.attachBody(prepared);
                prepare(prepared.entity(), maxHealth);
            });
        } catch (RuntimeException failure) {
            mind.close();
            return refuse(pet, "its body could not spawn (" + reason(failure) + ")");
        }
        LivingEntity entity = body.entity();
        if (record != null) restoreHealth(entity, record.health);
        DynamicEntity modeled = DynamicEntity.create(modelId, entity);
        if (modeled == null) {
            mind.close();
            entity.remove();
            return refuse(pet, "model " + modelId + " could not be put on its body");
        }
        control.attach(entity, modeled, mind);
        dress(control, entity, modeled);
        byBody.put(entity.getUniqueId(), control);
        if (control.isWild()) wildLive.add(control);
        if (owner != null && record != null) {
            Map<String, PetControl> owned = ownedBodies.computeIfAbsent(owner, ignored -> new HashMap<>());
            List<Integer> taken = new ArrayList<>();
            for (Map.Entry<String, PetControl> other : owned.entrySet()) if (!other.getKey().equals(record.id)) taken.add(other.getValue().slot());
            control.setSlot(freeSlot(taken));
            owned.put(record.id, control);
        }
        return control;
    }

    /**
     * The body a pet of the species gets on this vanilla carrier: its locomotion, size, breathing and swim. Collidable,
     * as vanilla mobs are: bodies push each other apart instead of stacking, and players brush them aside. The model
     * sizes its body to its hitbox bone when it attaches. A pet that walks and swims paths over land as readily as
     * through water: vanilla's amphibious animals count a block of land as seven of water, which took a penguin
     * crossing the ice beside open water under the ice instead (see MindBodyProfile's prefersWater).
     */
    static MindBodyProfile profile(PetSpecies pet, double scale, String carrier) {
        MindBodyProfile profile = new MindBodyProfile(pet.locomotion(), scale, true, carrier)
                .withBreathesUnderwater(pet.breathesUnderwater()).withPrefersWater(false);
        PetSwimming swimming = pet.swimming();
        return swimming == null ? profile : profile.withSwimWave(swimming.wave()).withSwimSpeed(swimming.speed());
    }

    /**
     * Sets a pet's model up on its body: clicks, touches, leaning, swim animations, centring, nameplate and riding.
     */
    private void dress(PetControl control, LivingEntity entity, DynamicEntity modeled) {
        PetSpecies pet = control.species();
        // Clicks land on the model players see, not on the small body hidden inside it.
        modeled.setClickSurface(true);
        // No pet deals the model's contact attack (PetSting cancels it), so a pet whose program never reads touches
        // needs no contact check at all: without a contact callback its model skips the player scan every two ticks
        // and keeps its hitbox current on the model clock instead.
        if (!control.readsContacts()) modeled.setHitboxContactCallback(null);
        modeled.setTravelOrientation(pet.orientation());
        PetSwimming swimming = pet.swimming();
        if (swimming != null) {
            modeled.setSwimOrientation(swimming.orientation());
            modeled.getAnimationComponent().setSwimAnimation(swimming.animation());
            modeled.getAnimationComponent().setIdleSwimAnimation(swimming.idleAnimation());
        }
        modeled.setCenteredOnBody(pet.centerOnBody());
        modeled.setDisplayName(nameplate(control));
        // A new model has a new nameplate; whoever rides the pet through a change of body never sees it.
        hideNameplateFromRider(control, modeled);
        // Before riding, which shows or hides the saddle itself.
        for (String bone : pet.hiddenBones()) modeled.setBoneHidden(bone, true);
        PetRides.prepare(control, entity, modeled);
    }

    /** Where a pet's new body goes, once it has the size it will have. */
    @FunctionalInterface
    interface Placement {
        /**
         * Where {@code next} stands, given the body it replaces and its own model; null when it fits nowhere near,
         * and then the pet keeps the body it has.
         */
        Location place(LivingEntity old, LivingEntity next, DynamicEntity modeled);
    }

    /**
     * Moves a pet onto a new body of another vanilla carrier where its body stands: a ridden penguin that dives swims
     * as a nautilus its rider's client steers. Its Mind (still released if it was), health and look come along; the
     * old body and its model go. The new body faces {@code facing}'s yaw and pitch, or the old body's way when it is
     * null, before anyone sees it. Returns the new body, or null with the pet left as it was when the new one cannot
     * spawn.
     * <p>
     * {@code ready}, when given, runs once the new body and its model exist and before the pet moves to them: what must leave the old body first, such as its rider, leaves only when there is
     * a body to go to. It does not run when the new body could not spawn.
     * <p>
     * The new body spawns where the old one stands, and bodies differ in size: a horse body is wider and taller than
     * the nautilus a diving pet swims as. {@code placement} says where the new body goes once it is dressed, which
     * sizes it; with none it stays where it spawned. A placement that finds no room ends the change like a body that
     * could not spawn: null, the pet as it was, and {@code ready} not run.
     */
    LivingEntity rebody(PetControl control, String carrier, Location facing, Runnable ready, Placement placement) {
        LivingEntity old = control.body();
        DynamicEntity oldModel = control.modeled();
        MindHandle mind = control.mind();
        if (host == null || old == null || !old.isValid() || oldModel == null || mind == null) return null;
        PetSpecies pet = control.species();
        AttributeInstance oldMax = old.getAttribute(Attribute.MAX_HEALTH);
        double maxHealth = oldMax != null ? oldMax.getBaseValue()
                : Math.max(1D, pet.health() * control.stats().health * control.babyShare());
        double health = old.getHealth();
        double scale = pet.scale() * (control.isBaby() ? pet.babyScale() : 1D) * PetStats.size(control.stats(), pet.statCap());
        MobBody next;
        try {
            // Turned to its facing before it is added to the world: the server notes the yaw and head yaw it tells
            // clients a new entity has when it starts tracking it, which is then. A horse turns its new rider to its
            // head's yaw on their client too, so one turned only afterwards reached the client facing south, and the
            // rider's view went there two ticks after they surfaced.
            next = host.spawnBody(old.getLocation(), profile(pet, scale, carrier), prepared -> {
                prepare(prepared.entity(), maxHealth);
                if (facing != null) NMSManager.getAdapter().snapRotation(prepared.entity(), facing.getYaw(), facing.getPitch());
            });
        } catch (RuntimeException failure) {
            refuse(pet, "its " + carrier + " body could not spawn (" + reason(failure) + ")");
            return null;
        }
        LivingEntity entity = next.entity();
        DynamicEntity modeled = DynamicEntity.create(oldModel.getEntityID(), entity);
        if (modeled == null) {
            entity.remove();
            return null;
        }
        // Dressed before it is placed: its saddle lift and its model's hitbox bone give it its size.
        dress(control, entity, modeled);
        if (placement != null) {
            Location spot = placement.place(old, entity, modeled);
            if (spot == null) {
                modeled.remove();
                entity.remove();
                return null;
            }
            moveBody(entity, spot.getX(), spot.getY(), spot.getZ());
        }
        if (ready != null) ready.run();
        try {
            mind.detachBody();
            mind.attachBody(next);
        } catch (RuntimeException failure) {
            // The Mind may have no body now; the pet goes, and an owned one comes back beside its owner within a second.
            modeled.remove();
            refuse(pet, "its Mind could not move to its " + carrier + " body (" + reason(failure) + ")");
            despawn(control);
            return null;
        }
        restoreHealth(entity, health);
        byBody.remove(old.getUniqueId(), control);
        byBody.put(entity.getUniqueId(), control);
        if (control.isWild()) wildLive.add(control);
        control.attach(entity, modeled, mind);
        // Before anyone sees the new model: its nameplate starts as the name alone.
        redrawHealthDisplay(control);
        // Its first frame carries on from the old model's, so the switch of bodies does not show in its animation.
        modeled.getAnimationComponent().continueFrom(oldModel.getAnimationComponent());
        // Again now that its Mind and model are on it. A horse turns its new rider to its view, on the server and on
        // their client, and the view it uses is its head's from the tick before. Bukkit's setRotation leaves that
        // one at 0 on a body spawned this tick, which turned the rider to face south as they surfaced.
        if (facing != null && !NMSManager.getAdapter().snapRotation(entity, facing.getYaw(), facing.getPitch()))
            entity.setRotation(facing.getYaw(), facing.getPitch());
        // Shown now, in the tick the old model goes, rather than at the next viewer refresh up to 4 ticks later: the pet
        // never vanishes, and its rider's client gets the new body to steer at once.
        modeled.getSkeleton().getSkeletonWatchers().tickPrimaryThread();
        // The old body leaves no pet behind: no map holds it now, so its removal events find nothing.
        oldModel.remove();
        if (old.isValid()) old.remove();
        return entity;
    }

    /**
     * Moves a body nobody rides to these coordinates, facing as it does. Not Bukkit's teleport where the server can
     * do without: that is an event another plugin may cancel, and this move is a few hundredths of a block, to take
     * the body's box out of a wall.
     */
    static void moveBody(LivingEntity body, double x, double y, double z) {
        Location at = body.getLocation();
        if (at.getX() == x && at.getY() == y && at.getZ() == z) return;
        if (NMSManager.getAdapter().moveSteeredVehicle(body, x, y, z, false)) return;
        at.setX(x);
        at.setY(y);
        at.setZ(z);
        body.teleport(at);
    }

    /**
     * Says why a pet of the species was not spawned, once per species and cause for this load: the watchdog tries
     * again every second and chunk stocking a few times over, so each retry would say it again. Returns null, as
     * spawning does then.
     */
    private PetControl refuse(PetSpecies pet, String cause) {
        if (refusals.size() < MAX_REFUSALS_SAID && refusals.add(pet.id() + "\n" + cause))
            Logger.warn("Could not spawn pet " + pet.id() + ": " + cause + ". This is logged once per species and cause"
                    + " until the next reload.");
        return null;
    }

    /** A failure's message, or its type when it has none. */
    private static String reason(RuntimeException failure) {
        return failure.getMessage() != null ? failure.getMessage() : failure.getClass().getSimpleName();
    }

    private static void prepare(LivingEntity entity, double health) {
        entity.getPersistentDataContainer().set(bodyKey, PersistentDataType.BYTE, (byte) 1);
        // Never saved with its chunk: the manager re-creates owned pets beside their owner, and wild ones are transient.
        entity.setPersistent(false);
        entity.setSilent(true);
        entity.setCanPickupItems(false);
        AttributeInstance maxHealth = entity.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.setBaseValue(health);
            entity.setHealth(health);
        }
    }

    /** Gives a body the health it had when last seen, up to its maximum; 0 or less means full. */
    private static void restoreHealth(LivingEntity body, double health) {
        if (health <= 0D) return;
        AttributeInstance max = body.getAttribute(Attribute.MAX_HEALTH);
        body.setHealth(Math.min(health, max == null ? body.getHealth() : max.getValue()));
    }

    /**
     * Keeps an owned pet's current health on its record; whether that changed it. A body its chunk already unloaded
     * reads as dead but still has its last health; only a body at 0 health is skipped, as one that died.
     */
    private static boolean rememberHealth(PetControl control) {
        PetRecord record = control.record();
        LivingEntity body = control.body();
        if (record == null || body == null || body.getHealth() <= 0D || body.getHealth() == record.health) return false;
        record.health = body.getHealth();
        return true;
    }

    /** A body's max health, or its health when it has no such attribute. */
    static double maxHealth(LivingEntity body) {
        AttributeInstance max = body.getAttribute(Attribute.MAX_HEALTH);
        return max == null ? body.getHealth() : max.getValue();
    }

    /**
     * Whether a body is below its max health. Health is kept as a float, so a pet whose stats give it a max like 17.92
     * reads back a hair under it at full health; that hair is not a wound.
     */
    static boolean wounded(LivingEntity body) {
        return body.getHealth() < maxHealth(body) - 0.001D;
    }

    /**
     * Shows the pet's health display, as EliteMobs shows its elites', for the next healthBarSeconds; while it shows, it
     * follows the pet's health.
     */
    public void showHealth(PetControl control) {
        if (!PetsConfig.showHealthBar) return;
        control.setHealthBarUntil(ticks + Math.max(1, PetsConfig.healthBarSeconds) * 20L);
        control.setShownHealth(-1D);
    }

    /** A pet was hurt: its health display shows, and its own healing waits a full regenSeconds before it resumes. */
    public void hurt(PetControl control) {
        control.setNextRegenTick(ticks + Math.max(0, PetsConfig.regenSeconds) * 20L);
        showHealth(control);
    }

    /**
     * Plays each walking pet's footsteps (see {@link PetSteps}), ridden or not: a ridden one's with the sounds its
     * species names for the block it is on. After the rides have ticked, so a pet that just changed body is counted
     * on the body it has now; on its diving body it is in water and makes none.
     */
    private void tickFootsteps() {
        for (PetControl control : byBody.values()) {
            if (!control.species().footsteps()) continue;
            LivingEntity body = control.body();
            if (body == null || !body.isValid()) continue;
            PetRiding riding = control.species().riding();
            PetSteps.tick(control.walk(), body, riding != null && rides.isRidden(control) ? riding.stepSounds() : null);
        }
    }

    /** Keeps every shown health display in step with its pet's health, and takes it down once its time is up. */
    private void tickHealthBars() {
        for (PetControl control : byBody.values()) refreshHealthDisplay(control);
    }

    /**
     * Puts one pet's nameplate in step with its health display: the display's lines while it is up, written again
     * when the pet's health changes, and the name alone once its time is up. Every pet gets this each tick. Whatever
     * replaces a pet's nameplate while its display is up, a new model or a new name, forgets the health it showed
     * with {@link #redrawHealthDisplay}, which draws it again at once.
     * <p>
     * Whoever rides the pet sees none of it (see {@link #hideNameplateFromRider}); everyone else sees the display.
     */
    void refreshHealthDisplay(PetControl control) {
        if (control.healthBarUntil() == 0L) return;
        DynamicEntity modeled = control.modeled();
        LivingEntity body = control.body();
        if (modeled == null || modeled.isRemoved() || body == null || !body.isValid()) return;
        if (ticks >= control.healthBarUntil() || !PetsConfig.showHealthBar) {
            control.setHealthBarUntil(0L);
            modeled.setDisplayName(nameplate(control));
            return;
        }
        double health = body.getHealth();
        if (health == control.shownHealth()) return;
        control.setShownHealth(health);
        modeled.setDisplayNameLines(healthLines(nameplate(control), health, maxHealth(body),
                control.stats().health * control.babyShare()));
    }

    /**
     * Draws a pet's health display again, if it is up, on a nameplate that was just replaced: the lines are written
     * only when the health they show changes, so without this a pet that changed body or was renamed with its display
     * up lost it until it was next hurt or healed.
     */
    private void redrawHealthDisplay(PetControl control) {
        control.setShownHealth(-1D);
        refreshHealthDisplay(control);
    }

    /**
     * The nameplate while the health display shows: the pet's name, if a name tag gave it one, over EliteMobs' numeric
     * row and bars, which grow with its health stat as an elite's grow with its health multiplier.
     */
    static List<String> healthLines(String name, double health, double maxHealth, double healthMultiplier) {
        List<String> lines = new ArrayList<>();
        if (name != null) lines.add(name);
        lines.add(HealthBarText.numericLine(health, maxHealth, PetsConfig.healthBarSeparator));
        lines.addAll(HealthBarText.barLines(health, maxHealth, healthMultiplier, false));
        return lines;
    }

    /**
     * Keeps a pet's nameplate, its name and its health display, from whoever rides it, as vanilla hides a ridden
     * mob's name from its rider. The nameplate is drawn over the pet, which is where its rider's head is: its bottom
     * row sits about a quarter of a block under their eyes and the health display's rows stack up through them, so
     * looking down they saw the name fill the top of the screen and the bars cover the rest. The rider is shown no
     * line from the moment they get on, through a dive and a surfacing, until they get off, when they see what
     * everyone else does again. Everyone else is unaffected. {@link PetRides} calls this as a rider gets on and
     * off, and a pet's new model calls it as it is dressed, so no nameplate is ever shown to its rider first.
     */
    void hideNameplateFromRider(PetControl control) {
        DynamicEntity modeled = control.modeled();
        if (modeled != null && !modeled.isRemoved()) hideNameplateFromRider(control, modeled);
    }

    private void hideNameplateFromRider(PetControl control, DynamicEntity modeled) {
        UUID rider = rides.rider(control), spared = control.nameplateSpared();
        // The lines a viewer is given stay theirs while the name and the display change, until they are taken back.
        if (spared != null && !spared.equals(rider)) modeled.setDisplayNameLinesFor(spared, null);
        if (rider != null) modeled.setDisplayNameLinesFor(rider, List.of());
        control.setNameplateSpared(rider);
    }

    /**
     * Every second: a hurt pet regains a point of health each regenSeconds. Its body's own healing is held back
     * (PetListeners), so this is all it gets besides food.
     */
    private void regenerate() {
        if (PetsConfig.regenSeconds <= 0) return;
        long every = PetsConfig.regenSeconds * 20L;
        for (PetControl control : byBody.values()) {
            LivingEntity body = control.body();
            if (body == null || !body.isValid() || body.isDead()) continue;
            double max = maxHealth(body);
            if (!wounded(body)) {
                control.setNextRegenTick(ticks + every);
                continue;
            }
            if (ticks < control.nextRegenTick()) continue;
            body.setHealth(Math.min(max, body.getHealth() + 1D));
            control.setNextRegenTick(ticks + every);
            showHealth(control);
        }
    }

    /** Removes a pet body from the world and from every map; an owned pet's health stays on its record. */
    public void despawn(PetControl control) {
        rides.getOff(control);
        if (rememberHealth(control)) {
            PetCollection collection = collections.get(control.ownerId());
            if (collection != null) collection.save();
        }
        forget(control);
        MindHandle mind = control.mind();
        if (mind != null) {
            try {
                mind.close();
            } catch (RuntimeException ignored) {
                // The body goes either way.
            }
        }
        DynamicEntity modeled = control.modeled();
        if (modeled != null && !modeled.isRemoved()) modeled.remove();
        LivingEntity body = control.body();
        // A body whose chunk is on its way out may no longer be valid but still be there; it goes too.
        if (body != null && !body.isDead()) body.remove();
    }

    /**
     * Whether the server ticks entities where this pet's body is: the test its Mind makes before every tick of the
     * body. A body past the chunks players keep ticking stays loaded and valid, but neither it nor its Mind runs, so
     * it stands, or hangs, where it stopped. True for a pet without a body.
     */
    public boolean bodyTicks(PetControl control) {
        LivingEntity body = control.body();
        NMSAdapter adapter = NMSManager.getAdapter();
        if (body == null || adapter == null) return true;
        return adapter.isPositionEntityTicking(body.getLocation(tickingProbe));
    }

    private void forget(PetControl control) {
        LivingEntity body = control.body();
        if (body != null) byBody.remove(body.getUniqueId(), control);
        wildLive.remove(control);
        if (control.ownerId() != null && control.record() != null) {
            Map<String, PetControl> owned = ownedBodies.get(control.ownerId());
            if (owned != null) owned.remove(control.record().id, control);
        }
    }

    /** The pet follows its owner again, without the message the stay gesture sends. */
    void follow(Player owner, PetControl control) {
        setStay(owner, control, false, null);
    }

    /** Tells an owned pet to stay where it is, or to follow again. The order is kept on its record, so it lasts. */
    private void setStay(Player owner, PetControl control, boolean stay, Location at) {
        control.setStay(stay, at);
        PetRecord record = control.record();
        if (record == null) return;
        record.stay = stay && at != null && at.getWorld() != null
                ? new PetRecord.StaySpot(at.getWorld().getUID().toString(), at.getX(), at.getY(), at.getZ(), at.getYaw()) : null;
        collection(owner).save();
    }

    /** Where a stay spot is, or null when its world is not loaded. */
    private static Location stayLocation(PetRecord.StaySpot spot) {
        World world = null;
        try {
            if (spot.world != null) world = Bukkit.getWorld(UUID.fromString(spot.world));
        } catch (IllegalArgumentException malformed) {
            // Not a world id: the spot is gone.
        }
        return world == null ? null : new Location(world, spot.x, spot.y, spot.z, spot.yaw, 0F);
    }

    private void unspawnOwned(UUID owner, PetRecord record) {
        Map<String, PetControl> owned = ownedBodies.get(owner);
        PetControl live = owned == null ? null : owned.get(record.id);
        if (live != null) despawn(live);
    }

    public PetControl liveBody(UUID owner, PetRecord record) {
        Map<String, PetControl> owned = ownedBodies.get(owner);
        return owned == null ? null : owned.get(record.id);
    }

    // ---- players ---------------------------------------------------------------------------------------------

    public void playerJoined(Player player) {
        warmEntityTables(player);
        PetCollection collection = PetCollection.load(player);
        collections.put(player.getUniqueId(), collection);
        boolean rolled = false;
        for (PetRecord record : collection.pets())
            if (record.stats == null) {
                record.stats = PetStats.wild(ThreadLocalRandom.current());
                rolled = true;
            }
        if (rolled) collection.save();
        for (PetRecord record : collection.equipped()) spawnOwned(player, record);
    }

    /**
     * Builds the Lua table c.perception:nearest_player gives a module for this player, and drops it, once per class
     * load (a reload keeps the classes linked; a new jar starts cold). The first build links MagmaCore's entity table
     * classes, which on a cold server can take longer than the 20 ms runaway limit of the callback that first finds a
     * player, idle_look's can_start, and fail it. Here it runs on the server thread outside any Lua limit, when a
     * player first joins or is online at load, before any pet can look for them.
     */
    private static void warmEntityTables(Player player) {
        if (entityTablesWarm) return;
        entityTablesWarm = true;
        try {
            LuaLivingEntityTable.build(player);
        } catch (RuntimeException | LinkageError failure) {
            Logger.warn("Could not prepare the Lua player table pet behaviors use: " + failure);
        }
    }

    public void playerLeft(Player player) {
        Map<String, PetControl> owned = ownedBodies.remove(player.getUniqueId());
        if (owned != null) for (PetControl control : new ArrayList<>(owned.values())) despawn(control);
        collections.remove(player.getUniqueId());
        aggressors.remove(player.getUniqueId());
        truce.forget(player.getUniqueId());
        paces.remove(player.getUniqueId());
    }

    /** Where each owner with a pet out is now; owners whose pets are all away are forgotten. */
    private void samplePaces() {
        paces.keySet().retainAll(ownedBodies.keySet());
        for (UUID owner : ownedBodies.keySet()) {
            Player player = Bukkit.getPlayer(owner);
            if (player == null) continue;
            Location at = player.getLocation();
            paces.computeIfAbsent(owner, ignored -> new OwnerPace())
                    .sample(ticks, at.getWorld() == null ? null : at.getWorld().getName(), at.getX(), at.getY(), at.getZ());
        }
    }

    /** Whether the owner went {@link OwnerPace#MOVING_BLOCKS} or more within the last three seconds. */
    public boolean ownerMoving(UUID owner) {
        OwnerPace pace = owner == null ? null : paces.get(owner);
        return pace != null && pace.moving();
    }

    /**
     * Someone's attack on an owner, or on one of the owner's pets, went through (for a player, PvP is on where it
     * happened): for {@link #AGGRESSION_TICKS} after it, the owner's pets defend them against that attacker, a player
     * with their pets, a mob or a wild pet. Only owners with a pet out are tracked, and nobody is their own aggressor.
     */
    public void attacked(UUID owner, UUID attacker) {
        if (owner == null || attacker == null || owner.equals(attacker) || !ownedBodies.containsKey(owner)) return;
        aggressors.computeIfAbsent(owner, ignored -> new HashMap<>()).put(attacker, ticks + AGGRESSION_TICKS);
    }

    /**
     * A hit of one of this owner's pets did not go through on the creature: for {@link #AGGRESSION_TICKS}, as long
     * as an attacker is kept in mind, their pets neither go after it nor sting it, and then try again.
     */
    void spare(UUID owner, UUID creature) {
        truce.spare(owner, creature, ticks + AGGRESSION_TICKS);
    }

    /** Whether this owner's pets leave the creature alone right now (see {@link #spare}). */
    boolean spares(UUID owner, UUID creature) {
        return truce.spares(owner, creature, ticks);
    }

    /** The players this owner's pets defend against right now. */
    public Set<UUID> aggressors(UUID owner) {
        Map<UUID, Long> attackers = owner == null ? null : aggressors.get(owner);
        if (attackers == null) return Set.of();
        attackers.values().removeIf(until -> until <= ticks);
        if (attackers.isEmpty()) {
            aggressors.remove(owner);
            return Set.of();
        }
        return Set.copyOf(attackers.keySet());
    }

    public boolean equip(Player player, PetRecord record) {
        PetCollection collection = collection(player);
        int limit = PetsConfig.maxEquippedPets;
        if (limit > 0 && !record.equipped && collection.equipped().size() >= limit) {
            player.sendMessage(ChatColorConverter.convert(PetsConfig.maxEquippedMessage.replace("$amount", String.valueOf(limit))));
            return false;
        }
        record.equipped = true;
        collection.save();
        spawnOwned(player, record);
        player.sendMessage(ChatColorConverter.convert(PetsConfig.equippedMessage.replace("$pet", displayName(record))));
        return true;
    }

    public void unequip(Player player, PetRecord record) {
        // Sent home, it comes back beside its owner next time, wherever it was told to stay.
        record.stay = null;
        record.equipped = false;
        collection(player).save();
        unspawnOwned(player.getUniqueId(), record);
        player.sendMessage(ChatColorConverter.convert(PetsConfig.unequippedMessage.replace("$pet", displayName(record))));
    }

    /** The lowest follow slot none of these takes, so a pet brought out fills the gap a pet sent home left. */
    static int freeSlot(Collection<Integer> taken) {
        int slot = 0;
        while (taken.contains(slot)) slot++;
        return slot;
    }

    /** Whether the player owns as many pets as pets.yml's maxOwnedPets allows; never when it is 0. */
    public boolean atOwnedCap(Player player) {
        return atCap(PetsConfig.maxOwnedPets, collection(player).pets().size());
    }

    static boolean atCap(int limit, int owned) {
        return limit > 0 && owned >= limit;
    }

    private void sayOwnedCap(Player player) {
        player.sendMessage(ChatColorConverter.convert(PetsConfig.maxOwnedMessage.replace("$amount", String.valueOf(PetsConfig.maxOwnedPets))));
    }

    /**
     * Sets a pet free for good: it leaves the player's collection and the world. In CREATURES mode one that was out
     * stays where it was as a wild pet of the same colour and age, for anyone to tame again.
     */
    public void release(Player player, PetRecord record) {
        PetSpecies pet = species(record.species);
        PetControl live = liveBody(player.getUniqueId(), record);
        LivingEntity body = live == null ? null : live.body();
        Location at = body == null || !body.isValid() ? null : body.getLocation();
        double health = body == null ? 0D : body.getHealth();
        if (live != null) despawn(live);
        PetRides.dropSaddle(record, at != null ? at : player.getLocation());
        collection(player).remove(record);
        if (pet != null && at != null && PetsConfig.mode == PetsConfig.Mode.CREATURES) {
            PetControl wild = spawn(pet, null, null, record.model, record.baby, at, at, 1D, record.stats);
            if (wild != null) {
                restoreHealth(wild.body(), health);
                if (record.baby) wild.setWildBornAt(record.bornAt);
            }
        }
        player.sendMessage(ChatColorConverter.convert(PetsConfig.releasedMessage.replace("$pet", displayName(record))));
    }

    /** Adds a new adult of the species wearing this variant to the player's collection and brings it out. */
    public PetRecord give(Player player, PetSpecies pet, String model) {
        PetRecord record = new PetRecord(pet.id(), model, false, System.currentTimeMillis());
        record.stats = PetStats.wild(ThreadLocalRandom.current());
        record.origin = PetRecord.GIVEN;
        int limit = PetsConfig.maxEquippedPets;
        PetCollection collection = collection(player);
        if (limit > 0 && collection.equipped().size() >= limit) record.equipped = false;
        collection.add(record);
        if (record.equipped) spawnOwned(player, record);
        return record;
    }

    public String displayName(PetRecord record) {
        if (record.name != null && !record.name.isBlank()) return ChatColorConverter.convert(record.name);
        PetSpecies pet = species(record.species);
        String name = pet == null ? record.species : ChatColorConverter.convert(pet.name(record.model));
        return record.baby ? ChatColorConverter.convert("&7Baby ") + name : name;
    }

    private String displayName(PetControl control) {
        if (control.record() != null) return displayName(control.record());
        return ChatColorConverter.convert(control.species().name(control.model()));
    }

    /** What floats above the pet: like any mob, only the name a name tag gave it; none until then. */
    private static String nameplate(PetControl control) {
        PetRecord record = control.record();
        return record == null || record.name == null || record.name.isBlank() ? null : ChatColorConverter.convert(record.name);
    }

    // ---- interactions ----------------------------------------------------------------------------------------

    /**
     * A player right-clicked a pet. Wild adults are tamed with their species' food; owned pets are fed their breeding
     * food, or told to stay and to follow again by any other click, as a dog is. Returns whether the click was
     * consumed; a lead passes through to the vanilla leash.
     */
    public boolean interact(Player player, PetControl control) {
        // A click can reach us from the model and from the body in the same moment; one interaction per few ticks.
        if (control.lastInteractionTick() + INTERACTION_DEBOUNCE_TICKS > ticks) return true;
        control.setLastInteractionTick(ticks);
        PetSpecies pet = control.species();
        ItemStack held = player.getInventory().getItemInMainHand();
        if (control.isWild()) {
            if (held.getType() == Material.NAME_TAG) {
                player.sendMessage(ChatColorConverter.convert(PetsConfig.nameTagWildMessage.replace("$pet", displayName(control))));
                return true;
            }
            if (PetsConfig.mode != PetsConfig.Mode.CREATURES || control.isBaby() || !pet.isTamingFood(held)) return held.getType() != Material.LEAD;
            if (atOwnedCap(player)) {
                sayOwnedCap(player);
                return true;
            }
            consume(player, held);
            if (ThreadLocalRandom.current().nextDouble() < pet.tameChance()) {
                tame(player, control);
            } else {
                particles(control, Particle.SMOKE, 8);
                player.sendMessage(ChatColorConverter.convert(PetsConfig.tameFailedMessage.replace("$pet", displayName(control))));
            }
            return true;
        }
        if (!control.isOwnedBy(player)) return true;
        // Sneaking, a click opens its passport, unless the click is a name tag, its food or a lead, which keep their use.
        if (player.isSneaking() && held.getType() != Material.NAME_TAG && held.getType() != Material.LEAD
                && !pet.isBreedingFood(held)) {
            PetPassport.open(this, player, control.record());
            return true;
        }
        // A named name tag names it, as it names any mob; it is used up outside creative. A blank one does nothing.
        if (held.getType() == Material.NAME_TAG) {
            ItemMeta tag = held.getItemMeta();
            if (tag != null && tag.hasDisplayName() && !tag.getDisplayName().isBlank()) {
                control.record().name = tag.getDisplayName();
                collection(player).save();
                DynamicEntity modeled = control.modeled();
                if (modeled != null && !modeled.isRemoved()) {
                    modeled.setDisplayName(nameplate(control));
                    redrawHealthDisplay(control);
                }
                if (player.getGameMode() != GameMode.CREATIVE) held.setAmount(held.getAmount() - 1);
                particles(control, Particle.HEART, 3);
            } else player.sendMessage(ChatColorConverter.convert(PetsConfig.nameTagBlankMessage));
            return true;
        }
        // A hurt pet eats to heal, as a tamed wolf does; at full health its breeding food is for love.
        LivingEntity fed = control.body();
        if ((pet.isBreedingFood(held) || pet.isTamingFood(held)) && PetsConfig.feedingHeals > 0D && fed != null
                && fed.isValid() && wounded(fed)) {
            consume(player, held);
            fed.setHealth(Math.min(maxHealth(fed), fed.getHealth() + PetsConfig.feedingHeals));
            particles(control, Particle.HEART, 3);
            showHealth(control);
            return true;
        }
        if (!control.isBaby() && pet.isBreedingFood(held)) {
            if (!control.canBreed()) {
                player.sendMessage(ChatColorConverter.convert(PetsConfig.breedingCooldownMessage.replace("$pet", displayName(control.record()))));
                return true;
            }
            if (atOwnedCap(player)) {
                sayOwnedCap(player);
                return true;
            }
            consume(player, held);
            control.setLoveUntil(ticks + pet.loveTicks());
            particles(control, Particle.HEART, 7);
            tryBreed(control);
            return true;
        }
        if (rides.click(player, control, held)) return true;
        if (held.getType() == Material.LEAD) return false;
        // Anything else is the dog gesture: a click tells it to stay, the next one to follow again.
        if (pet.canStay()) {
            boolean stay = !control.isStaying();
            LivingEntity body = control.body();
            setStay(player, control, stay, body == null ? player.getLocation() : body.getLocation());
            player.sendMessage(ChatColorConverter.convert((stay ? PetsConfig.stayMessage : PetsConfig.followMessage)
                    .replace("$pet", displayName(control.record()))));
        }
        particles(control, Particle.HEART, 2);
        return true;
    }

    private void tame(Player player, PetControl wild) {
        PetSpecies pet = wild.species();
        LivingEntity body = wild.body();
        Location at = body == null ? player.getLocation() : body.getLocation();
        PetRecord record = new PetRecord(pet.id(), wild.model(), false, System.currentTimeMillis());
        record.stats = wild.stats().copy();
        record.origin = PetRecord.TAMED;
        PetCollection collection = collection(player);
        int limit = PetsConfig.maxEquippedPets;
        if (limit > 0 && collection.equipped().size() >= limit) record.equipped = false;
        collection.add(record);
        particles(wild, Particle.HEART, 12);
        despawn(wild);
        if (record.equipped) {
            PetControl owned = spawn(pet, player.getUniqueId(), record, record.model, false, at, null);
            if (owned != null) playInteract(owned);
        }
        player.sendMessage(ChatColorConverter.convert(PetsConfig.tamedMessage.replace("$pet", displayName(record))));
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6F, 1.4F);
    }

    private void tryBreed(PetControl first) {
        if (!first.isInLove(ticks)) return;
        Map<String, PetControl> owned = ownedBodies.get(first.ownerId());
        LivingEntity body = first.body();
        if (owned == null || body == null) return;
        for (PetControl second : owned.values()) {
            if (second == first || second.species() != first.species() || !second.isInLove(ticks) || second.isBaby()) continue;
            LivingEntity other = second.body();
            if (other == null || other.getWorld() != body.getWorld() || other.getLocation().distance(body.getLocation()) > BREED_DISTANCE) continue;
            breed(first, second);
            return;
        }
    }

    private void breed(PetControl mother, PetControl father) {
        PetSpecies pet = mother.species();
        Player owner = mother.owner().orElse(null);
        if (owner == null) return;
        mother.endLove();
        father.endLove();
        long cooldownUntil = System.currentTimeMillis() + pet.breedingCooldownMillis();
        mother.record().breedCooldownUntil = cooldownUntil;
        father.record().breedCooldownUntil = cooldownUntil;
        // From the parents' records, not the models they wear: a parent whose variant model is missing here wears the
        // species' model, and its baby would keep that for good.
        String model = pet.inherit(mother.record().model, father.record().model, ThreadLocalRandom.current());
        PetRecord mum = mother.record(), dad = father.record();
        PetRecord baby = new PetRecord(pet.id(), model, true, System.currentTimeMillis());
        baby.parents = List.of(displayName(mum), displayName(dad));
        baby.generation = PetRecord.childGeneration(mum, dad);
        baby.stats = PetStats.inherit(mum.stats, dad.stats, pet.statCap(), ThreadLocalRandom.current());
        baby.origin = model.equals(mum.model) || model.equals(dad.model) ? PetRecord.BRED : PetRecord.MUTATED;
        baby.family = List.of(asParent(mum), asParent(dad));
        PetRecord.Relative born = new PetRecord.Relative(baby.id, null, baby.model, null);
        mum.addBaby(born);
        dad.addBaby(born);
        PetCollection collection = collection(owner);
        int limit = PetsConfig.maxEquippedPets;
        if (limit > 0 && collection.equipped().size() >= limit) baby.equipped = false;
        collection.add(baby);
        particles(mother, Particle.HEART, 10);
        particles(father, Particle.HEART, 10);
        // The interact animation marks a success (a tame, a birth), not every feeding, which made it spam.
        playInteract(mother);
        playInteract(father);
        if (baby.equipped) {
            LivingEntity body = mother.body();
            spawn(pet, owner.getUniqueId(), baby, model, true, body == null ? owner.getLocation() : body.getLocation(), null);
        }
        owner.sendMessage(ChatColorConverter.convert(PetsConfig.bornMessage.replace("$pet", displayName(baby))));
    }

    /** A parent as its baby's family keeps it: its id, name and colour, with its own parents but not theirs. */
    static PetRecord.Relative asParent(PetRecord parent) {
        List<PetRecord.Relative> grandparents = new ArrayList<>();
        if (parent.family != null)
            for (PetRecord.Relative grandparent : parent.family)
                grandparents.add(new PetRecord.Relative(grandparent.id, grandparent.name, grandparent.model, null));
        return new PetRecord.Relative(parent.id, parent.name, parent.model, grandparents);
    }

    private static void consume(Player player, ItemStack held) {
        player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EAT, 1F, 1F);
        if (player.getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        held.setAmount(held.getAmount() - 1);
    }

    private static void playInteract(PetControl control) {
        DynamicEntity modeled = control.modeled();
        if (modeled != null && !modeled.isRemoved()) modeled.playAnimation("interact", true, false);
    }

    private static void particles(PetControl control, Particle particle, int count) {
        LivingEntity body = control.body();
        if (body == null || !body.isValid()) return;
        Location at = body.getLocation().add(0D, body.getHeight() * 0.5D, 0D);
        body.getWorld().spawnParticle(particle, at, count, 0.5D, 0.5D, 0.5D, 0D);
    }

    /** A pet body died: drop it from the maps, and send an owned pet home or out of the collection. */
    public void bodyDied(PetControl control) {
        rides.getOff(control);
        forget(control);
        MindHandle mind = control.mind();
        if (mind != null) {
            try {
                mind.close();
            } catch (RuntimeException ignored) {
                // Its body is already gone.
            }
        }
        DynamicEntity modeled = control.modeled();
        if (modeled != null && !modeled.isRemoved()) modeled.remove();
        Player owner = control.owner().orElse(null);
        if (owner == null || control.record() == null) return;
        LivingEntity body = control.body();
        PetRides.dropSaddle(control.record(), body == null ? null : body.getLocation());
        owner.sendMessage(ChatColorConverter.convert(PetsConfig.diedMessage.replace("$pet", displayName(control.record()))));
        PetCollection collection = collection(owner);
        if (PetsConfig.petsDiePermanently) collection.remove(control.record());
        else {
            // It goes home and recovers there.
            control.record().equipped = false;
            control.record().stay = null;
            control.record().health = 0D;
            collection.save();
        }
    }

    // ---- watchdog ---------------------------------------------------------------------------------------------

    private void watch() {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            PetCollection collection = collections.get(player.getUniqueId());
            if (collection == null) continue;
            boolean healthChanged = false;
            for (PetRecord record : collection.equipped()) {
                PetSpecies pet = species(record.species);
                if (pet == null) continue;
                if (record.baby && PetsConfig.babiesGrowUp && now >= record.bornAt + pet.babyGrowthMillis()) {
                    record.baby = false;
                    collection.save();
                    spawnOwned(player, record);
                    continue;
                }
                PetControl live = liveBody(player.getUniqueId(), record);
                LivingEntity body = live == null ? null : live.body();
                if (live != null && body != null && body.isValid()) healthChanged |= rememberHealth(live);
                if (record.stay != null) {
                    // Told to stay: it keeps its spot in its own world, as a sitting wolf does. While that chunk is
                    // unloaded it waits, and it comes back once the chunk loads.
                    if (body == null || !body.isValid()) {
                        if (live != null) despawn(live);
                        spawnOwned(player, record);
                    }
                    continue;
                }
                // Lost to a chunk unload, a world change or a teleport too far: bring the pet back beside its owner.
                // Not beside a spectator (see PetControl#companion): it waits without a body, and comes back when
                // they play again.
                if (body == null || !body.isValid() || body.getWorld() != player.getWorld()) {
                    if (live != null) despawn(live);
                    if (PetControl.keepsCompany(player.getGameMode())) spawnOwned(player, record);
                    continue;
                }
                catchUp(player, record, live, body);
            }
            if (healthChanged) collection.save();
        }
        for (PetControl control : new ArrayList<>(byBody.values())) {
            if (!control.isWild()) continue;
            LivingEntity body = control.body();
            // A wild baby (one set free) grows up as an owned one does, where it is, keeping its health.
            if (control.isBaby() && control.route() == null && body != null && body.isValid() && PetsConfig.babiesGrowUp
                    && now >= control.bornAt() + control.species().babyGrowthMillis()) {
                Location at = body.getLocation();
                double health = body.getHealth();
                despawn(control);
                PetControl grown = spawn(control.species(), null, null, control.model(), false, at, control.home(), 1D,
                        control.stats());
                if (grown != null) restoreHealth(grown.body(), health);
                continue;
            }
            // A migrant's flock decides when it leaves, whatever the mode; a lost migrant just goes.
            if (control.route() != null) {
                if (body == null || !body.isValid()) despawn(control);
                continue;
            }
            // Its chunk unloaded or stopped ticking (the model has let go of it by then), or the server turned
            // cosmetic: it waits in the store and never despawns. A real death went through bodyDied instead.
            if (body == null || !body.isValid() || PetsConfig.mode != PetsConfig.Mode.CREATURES) stash(control);
        }
        restoreNearPlayers();
    }

    /**
     * Brings a pet that fell behind to its owner (see {@link PetCatchUp}): up behind them, as its own follow_owner
     * would. With no spot for it there, a wall of water or a ledge too narrow, it gets a new body beside them, as a
     * pet lost to a chunk unload does, once there is ground or water under them for it to come down on; an owner in
     * the air is waited for. A pet told to stay never gets here, and one its owner rides is with them.
     */
    private void catchUp(Player owner, PetRecord record, PetControl live, LivingEntity body) {
        int age = body.getTicksLived();
        boolean frozen = age == live.watchedAge();
        live.setWatchedAge(age);
        boolean withOwner = live.companion().isPresent();
        double distance = withOwner ? owner.getLocation().distance(body.getLocation()) : 0D;
        PetCatchUp.Verdict verdict = PetCatchUp.verdict(withOwner, distance, live.species().teleportDistance(),
                rides.isRidden(live), frozen, live.farSince(), ticks);
        if (verdict == PetCatchUp.Verdict.NEAR) {
            live.setFarSince(PetCatchUp.NEVER);
            return;
        }
        if (live.farSince() == PetCatchUp.NEVER) live.setFarSince(ticks);
        if (verdict == PetCatchUp.Verdict.WAIT) return;
        if (PetMotion.teleportNearOwner(live, body, PetCatchUp.RADIUS)) {
            live.setFarSince(PetCatchUp.NEVER);
            live.moved();
            return;
        }
        if (!PetMotion.landsBeside(live, owner.getLocation())) return;
        despawn(live);
        spawnOwned(owner, record);
    }

    // ---- wild pets that stay -----------------------------------------------------------------------------------

    /**
     * A plugin removed a wild pet's body. FreeMinecraftModels itself removes the body of a model whose chunk stopped
     * ticking or is unloading; that body is no longer valid, and the pet waits in the store. A live body that another
     * plugin removes is gone, as if it had died.
     */
    public void bodyRemovedByPlugin(Entity entity) {
        PetControl control = pet(entity);
        if (control == null || !control.isWild() || control.route() != null) return;
        if (!entity.isValid()) store(control);
        bodyDied(control);
    }

    /** {@link #saveWild(World)} for every world. */
    public void saveWild() {
        saveWild(null);
    }

    /**
     * Brings each loaded chunk's persistent data up to date with its waiting and its live wild pets; called with every
     * save of a world, for that world, or for all of them when it is null.
     */
    void saveWild(World saved) {
        UUID only = saved == null ? null : saved.getUID();
        // One walk over the live pets for all chunks: writeChunk(Chunk) would walk them again for each.
        Map<ChunkAt, List<PetControl>> live = new LinkedHashMap<>();
        for (PetControl control : wildLive) {
            ChunkAt at = liveChunk(control);
            if (at != null) live.computeIfAbsent(at, ignored -> new ArrayList<>()).add(control);
        }
        Set<ChunkAt> due = new LinkedHashSet<>(liveSaved.values());
        due.addAll(live.keySet());
        for (UUID worldId : wildStore.worlds())
            for (long chunk : wildStore.chunks(worldId)) due.add(new ChunkAt(worldId, (int) (chunk >> 32), (int) chunk));
        for (ChunkAt at : due) {
            if (only != null && !only.equals(at.world())) continue;
            World world = Bukkit.getWorld(at.world());
            if (world != null && world.isChunkLoaded(at.cx(), at.cz()))
                writeChunk(world.getChunkAt(at.cx(), at.cz()), at, live.getOrDefault(at, List.of()));
        }
    }

    private void syncChunks(Collection<ChunkAt> chunks) {
        for (ChunkAt at : chunks) {
            World world = Bukkit.getWorld(at.world());
            if (world != null) syncChunk(world, at.cx(), at.cz());
        }
    }

    /** The chunk a live wild pet is in, or null for a migrant, which is never kept, and a pet without a live body. */
    private static ChunkAt liveChunk(PetControl control) {
        LivingEntity body = control.body();
        if (control.route() != null || body == null || !body.isValid()) return null;
        Location at = body.getLocation();
        return new ChunkAt(body.getWorld().getUID(), at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    /**
     * At shutdown: every waiting wild pet goes into its chunk's persistent data, loading a chunk that is not loaded (one
     * whose pet was lost after it unloaded). Once all are there, the old wild_pets.yml goes.
     */
    private void flushWild() {
        // Every pet waits by now: the data of a chunk a pet has left since the last world save must not list it too.
        Set<ChunkAt> due = new LinkedHashSet<>(inChunks.keySet());
        due.addAll(overdue);
        for (UUID worldId : wildStore.worlds())
            for (long chunk : wildStore.chunks(worldId)) due.add(new ChunkAt(worldId, (int) (chunk >> 32), (int) chunk));
        boolean all = true;
        for (ChunkAt at : due) {
            World world = Bukkit.getWorld(at.world());
            if (world == null) {
                all &= !wildStore.has(at.world(), at.cx(), at.cz());
                continue;
            }
            if (world.isChunkLoaded(at.cx(), at.cz()) || changed(at)) writeChunk(world.getChunkAt(at.cx(), at.cz()));
            wildStore.take(at.world(), at.cx(), at.cz());
        }
        if (all && legacyWildFile.isFile() && !legacyWildFile.delete())
            Logger.warn("Could not delete " + legacyWildFile + "; its wild pets are in chunk data now, so delete it by hand.");
    }

    /**
     * Writes a loaded chunk's waiting and live wild pets into its persistent data, or clears it when it has none. It
     * touches the data only when the stored value changes: the server counts a chunk as unsaved after any set or remove, even
     * one that changes nothing or removes a key the chunk never had, and then writes that chunk to disk as it unloads
     * and on autosaves.
     */
    private void writeChunk(Chunk chunk) {
        ChunkAt at = new ChunkAt(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        List<PetControl> live = new ArrayList<>();
        for (PetControl control : wildLive) if (at.equals(liveChunk(control))) live.add(control);
        writeChunk(chunk, at, live);
    }

    private void writeChunk(Chunk chunk, ChunkAt at, List<PetControl> live) {
        // A chunk whose data is still unread is read first, so its saved wild pets are kept rather than overwritten.
        if (toRead.remove(at) || !inChunks.containsKey(at) && !LongText.all(chunk.getPersistentDataContainer(), wildKey).isEmpty())
            readChunk(chunk);
        liveSaved.values().removeIf(at::equals);
        List<WildPetStore.Entry> entries = new ArrayList<>(wildStore.peek(at.world(), at.cx(), at.cz()));
        Set<ChunkAt> left = new LinkedHashSet<>();
        for (PetControl control : live) {
            ChunkAt before = liveSaved.put(control, at);
            if (before != null) left.add(before);
            entries.add(entry(control));
        }
        writeChunk(chunk.getPersistentDataContainer(), wildKey, entries);
        if (entries.isEmpty()) inChunks.remove(at);
        else inChunks.put(at, WildPetStore.encodeAll(entries));
        // A pet that came from another chunk is still listed there, and nothing else remembers that it is.
        syncChunks(left);
    }

    /** {@link #writeChunk(Chunk)}'s rule for one chunk's data, key and waiting pets. */
    static void writeChunk(PersistentDataContainer data, NamespacedKey key, List<WildPetStore.Entry> entries) {
        if (entries.isEmpty()) {
            if (LongText.has(data, key)) LongText.remove(data, key);
            return;
        }
        String encoded = WildPetStore.encodeAll(entries);
        if (!LongText.all(data, key).equals(List.of(encoded))) LongText.write(data, key, encoded);
    }

    /** Whether a chunk's persistent data does not list what waits there, as far as is known without asking for it. */
    private boolean changed(ChunkAt at) {
        return !WildPetStore.encodeAll(wildStore.peek(at.world(), at.cx(), at.cz())).equals(inChunks.getOrDefault(at, ""));
    }

    /** Loads the chunks that are {@link #overdue}, in one world or in all, and writes them. */
    private void writeOverdue(World only) {
        if (overdue.isEmpty()) return;
        for (ChunkAt at : List.copyOf(overdue)) {
            World world = Bukkit.getWorld(at.world());
            if (world == null || only != null && only != world) continue;
            overdue.remove(at);
            writeChunk(world.getChunkAt(at.cx(), at.cz()));
        }
    }

    /** Keeps a chunk's persistent data in step after its waiting pets changed; an unloaded one's on the next tick. */
    private void syncChunk(World world, int cx, int cz) {
        if (world.isChunkLoaded(cx, cz)) writeChunk(world.getChunkAt(cx, cz));
        else overdue.add(new ChunkAt(world.getUID(), cx, cz));
    }

    /** A chunk loaded again; its persistent data is read on the next tick (see {@link #toRead}). */
    public void chunkLoaded(Chunk chunk) {
        toRead.add(new ChunkAt(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
    }

    /**
     * Reads a loaded chunk: the wild pets its persistent data keeps join any that were lost there while it was
     * unloaded, and wait in the store for a player to come near. Wild pets from the old wild_pets.yml join their chunk
     * the same way.
     */
    private void readChunk(Chunk chunk) {
        UUID worldId = chunk.getWorld().getUID();
        ChunkAt here = new ChunkAt(worldId, chunk.getX(), chunk.getZ());
        LongText.rescue(chunk.getPersistentDataContainer(), wildKey);
        List<String> stored = LongText.all(chunk.getPersistentDataContainer(), wildKey);
        List<WildPetStore.Entry> saved = new ArrayList<>();
        // One that is back before it was let go has what was true at its last write. Its pets may have moved since.
        boolean known = inChunks.containsKey(here);
        if (!known) for (String text : stored) saved.addAll(WildPetStore.decodeAll(text));
        if (!stored.isEmpty()) inChunks.put(here, String.join("\n", stored));
        List<WildPetStore.Entry> pending = wildStore.take(worldId, chunk.getX(), chunk.getZ());
        if (!known && saved.isEmpty() && pending.isEmpty()) return;
        // A world that unloads can take its chunks along without a word, which leaves the pets waiting in them in memory
        // as well as in the chunks' data. Such a pet is the same one, not a second.
        Set<String> kept = new HashSet<>();
        for (WildPetStore.Entry entry : saved) {
            wildStore.put(worldId, entry);
            kept.add(entry.encode());
        }
        for (WildPetStore.Entry entry : pending) if (!kept.contains(entry.encode())) wildStore.put(worldId, entry);
        writeChunk(chunk);
    }

    /**
     * A chunk is unloading: its live wild pets join the store, and its waiting pets go into its persistent data, saved
     * with it; they leave memory until it loads again.
     * <p>
     * Spigot sometimes tells of it late, when the chunk is gone already. Asking for its data then loads it again in the
     * middle of the server's walk over its unloading chunks, and that breaks the walk and stops the server. So a chunk
     * without pets is never asked, and one that is gone gets its pets on the next tick.
     */
    public void chunkUnloading(Chunk chunk) {
        wildSpawner.unloading(chunk);
        World world = chunk.getWorld();
        List<PetControl> leaving = null;
        // One Location for the walk: every live wild pet is asked where it is on each chunk unload.
        Location at = null;
        for (PetControl control : wildLive) {
            LivingEntity body = control.body();
            if (control.route() != null || body == null || body.getWorld() != world) continue;
            at = at == null ? body.getLocation() : body.getLocation(at);
            if (at.getBlockX() >> 4 == chunk.getX() && at.getBlockZ() >> 4 == chunk.getZ()) {
                if (leaving == null) leaving = new ArrayList<>();
                leaving.add(control);
            }
        }
        // Stored and despawned after the walk, which despawning would otherwise disturb.
        if (leaving != null) for (PetControl control : leaving) {
            store(control);
            despawn(control);
        }
        // The walk above left no live pet here.
        ChunkAt here = new ChunkAt(world.getUID(), chunk.getX(), chunk.getZ());
        if (!inChunks.containsKey(here) && !wildStore.has(here.world(), here.cx(), here.cz())) return;
        if (world.isChunkLoaded(here.cx(), here.cz())) writeChunk(chunk, here, List.of());
        else if (changed(here)) {
            overdue.add(here);
            return;
        }
        overdue.remove(here);
        liveSaved.values().removeIf(here::equals);
        inChunks.remove(here);
        wildStore.take(here.world(), here.cx(), here.cz());
        // Told late, it may be back by now. Then its pets are read again.
        toRead.add(here);
    }

    /** A world loads, perhaps again: what its chunks list is read from them anew. */
    public void worldLoaded(World world) {
        inChunks.keySet().removeIf(at -> at.world().equals(world.getUID()));
    }

    /** At load: the old file's pets and those in the chunks already loaded (a reload keeps them) join the store. */
    private void loadWild() {
        for (Map.Entry<UUID, List<WildPetStore.Entry>> world : WildPetStore.readLegacy(legacyWildFile).entrySet())
            for (WildPetStore.Entry entry : world.getValue()) wildStore.put(world.getKey(), entry);
        for (World world : Bukkit.getWorlds()) for (Chunk chunk : world.getLoadedChunks()) readChunk(chunk);
    }

    private void workChunks() {
        if (!toRead.isEmpty()) {
            List<ChunkAt> due = new ArrayList<>(toRead);
            toRead.clear();
            for (ChunkAt at : due) {
                World world = Bukkit.getWorld(at.world());
                // A chunk that unloaded unread still has its data on disk; it is read when it loads again.
                if (world != null && world.isChunkLoaded(at.cx(), at.cz())) readChunk(world.getChunkAt(at.cx(), at.cz()));
            }
        }
        writeOverdue(null);
    }

    /**
     * Brings back the pets waiting in the loaded chunks within 8 chunks of a player. Checking every watchdog pass,
     * rather than on chunk loads, also catches a chunk that stopped ticking and came back without unloading, a pet
     * that left with an unload the chunk has already recovered from, and a switch back from cosmetic mode.
     */
    private void restoreNearPlayers() {
        if (PetsConfig.mode != PetsConfig.Mode.CREATURES) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            World world = player.getWorld();
            UUID worldId = world.getUID();
            Location at = player.getLocation();
            for (long chunk : wildStore.chunksNear(worldId, at.getBlockX() >> 4, at.getBlockZ() >> 4,
                    WildSpawner.SPAWN_DISTANCE_CHUNKS)) {
                int cx = (int) (chunk >> 32), cz = (int) chunk;
                if (wildStore.has(worldId, cx, cz) && world.isChunkLoaded(cx, cz)) restore(world, cx, cz);
            }
        }
    }

    /** Puts a wild pet in the store at the place its body was last seen, then clears it from the world. */
    private void stash(PetControl control) {
        store(control);
        despawn(control);
    }

    private void store(PetControl control) {
        LivingEntity body = control.body();
        if (body == null) return;
        // It waits now, so no chunk's data may list it as a live pet as well.
        wildLive.remove(control);
        ChunkAt listed = liveSaved.get(control);
        if (listed != null) {
            // Its world was unloaded around it: the chunk on disk keeps the pet, and a second one must not wait here.
            if (Bukkit.getWorld(body.getWorld().getUID()) != body.getWorld()) {
                liveSaved.remove(control);
                inChunks.remove(listed);
                return;
            }
            syncChunks(List.of(listed));
        }
        wildStore.put(body.getWorld().getUID(), entry(control));
        Location at = body.getLocation();
        syncChunk(body.getWorld(), at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    private static WildPetStore.Entry entry(PetControl control) {
        LivingEntity body = control.body();
        Location at = body.getLocation(), home = control.home() == null ? at : control.home();
        return new WildPetStore.Entry(control.species().id(), control.model(), control.isBaby(),
                // A body its chunk already unloaded reads as dead, but keeps its last health.
                at.getX(), at.getY(), at.getZ(), home.getX(), home.getY(), home.getZ(), Math.max(0D, body.getHealth()),
                control.isBaby() ? control.bornAt() : 0L, control.stats());
    }

    /** Brings back the pets waiting in a loaded chunk; pets of a species that is not installed keep waiting. */
    private void restore(World world, int cx, int cz) {
        for (WildPetStore.Entry entry : wildStore.take(world.getUID(), cx, cz)) {
            PetSpecies pet = species(entry.species());
            PetControl back = pet == null ? null
                    : spawn(pet, null, null, entry.model(), entry.baby(), entry.at(world), entry.home(world), 1D, entry.stats());
            if (back == null) {
                wildStore.put(world.getUID(), entry);
                continue;
            }
            restoreHealth(back.body(), entry.health());
            // A baby from before births were kept starts growing now.
            if (entry.baby()) back.setWildBornAt(entry.bornAt() > 0L ? entry.bornAt() : System.currentTimeMillis());
        }
        writeChunk(world.getChunkAt(cx, cz));
    }

    // ---- wild spawning ----------------------------------------------------------------------------------------

    /**
     * Wild pets of all species, or of one, in the player's spawn area: the chunks within 8 of theirs. Migrants pass
     * through and do not fill the caps.
     */
    int wildInSpawnArea(Player player, PetSpecies only) {
        Location standing = player.getLocation();
        World world = standing.getWorld();
        int x = standing.getBlockX(), z = standing.getBlockZ();
        // Reuse a single location when checking the cap for a natural spawn.
        Location at = new Location(world, 0D, 0D, 0D);
        int count = 0;
        for (PetControl control : wildLive) {
            if (control.route() != null || (only != null && control.species() != only)) continue;
            LivingEntity body = control.body();
            if (body == null || !body.isValid() || body.getWorld() != world) continue;
            body.getLocation(at);
            if (WildSpawner.inSpawnArea(x, z, at.getBlockX(), at.getBlockZ())) count++;
        }
        return count;
    }
}
