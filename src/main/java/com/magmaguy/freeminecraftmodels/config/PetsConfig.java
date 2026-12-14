package com.magmaguy.freeminecraftmodels.config;

import com.magmaguy.freeminecraftmodels.pets.migration.PetMigrations;
import com.magmaguy.magmacore.config.ConfigurationEngine;
import com.magmaguy.magmacore.config.ConfigurationFile;

import java.util.List;
import java.util.Locale;

/**
 * Server-wide pet settings ({@code pets.yml}): whether pet species also live wild in the world, how many pets a
 * player may have out, how wild spawning paces itself, and the messages players see. Each species' own values live
 * in its {@code <species>.pet.yml} beside its model.
 */
public class PetsConfig extends ConfigurationFile {
    public enum Mode {
        /** "More creatures": pet species also spawn wild and are tamed by feeding them. */
        CREATURES,
        /** "Cosmetic pets": only pets players own exist in the world. */
        COSMETIC
    }

    private static final Mode DEFAULT_MODE = Mode.CREATURES;
    public static Mode mode = DEFAULT_MODE;
    public static int maxEquippedPets;
    public static int maxOwnedPets;
    public static boolean babiesGrowUp;
    public static boolean showHealthBar;
    public static int healthBarSeconds;
    public static String healthBarSeparator;
    public static int regenSeconds;
    public static double feedingHeals;
    public static boolean petsInvulnerableToPlayers;
    public static boolean petsDiePermanently;
    public static double wildAbundance;
    public static int wildSpawnIntervalTicks;
    public static double wildSpawnChunkChance;
    public static int wildPetCapPerPlayer;
    public static String tamedMessage;
    public static String tameFailedMessage;
    public static String stayMessage;
    public static String followMessage;
    public static String menuTitle;
    public static String noPetsMessage;
    public static String equippedMessage;
    public static String unequippedMessage;
    public static String maxEquippedMessage;
    public static String maxOwnedMessage;
    public static String releaseConfirmMessage;
    public static String releasedMessage;
    public static String breedingCooldownMessage;
    public static String bornMessage;
    public static String diedMessage;
    public static String givenMessage;
    public static String nameTagBlankMessage;
    public static String nameTagWildMessage;
    public static String saddledMessage;
    public static String unsaddledMessage;
    public static String saddleTooYoungMessage;
    private static PetsConfig instance;

    public PetsConfig() {
        super("pets.yml");
        instance = this;
    }

    /** Switches the mode and writes it to pets.yml, so the setup menu and the admin command survive restarts. */
    public static void setModeAndSave(Mode newMode) {
        if (instance == null || ConfigurationEngine.writeValue(newMode.name(), instance.file, instance.fileConfiguration, "mode"))
            mode = newMode;
    }

    @Override
    public void initializeValues() {
        // Bukkit only writes comments on existing keys. Include the new default in the first save
        // so switching back to COSMETIC can never recreate a retired pets.yml.
        if (!fileConfiguration.isSet("mode")) fileConfiguration.set("mode", DEFAULT_MODE.name());
        String modeName = ConfigurationEngine.setString(
                List.of("Which kind of pet server this is. Also switchable from /fmm setup and /fmm petadmin mode.",
                        "CREATURES (default): pet species also spawn wild in the world and are tamed by feeding them.",
                        "COSMETIC (cosmetic pets): only pets players own exist in the world; no wild spawns."),
                fileConfiguration, "mode", DEFAULT_MODE.name());
        try {
            mode = Mode.valueOf(modeName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            mode = DEFAULT_MODE;
        }
        maxEquippedPets = ConfigurationEngine.setInt(
                List.of("How many pets a player may have out at once. 0 means no limit."),
                fileConfiguration, "maxEquippedPets", 0);
        maxOwnedPets = ConfigurationEngine.setInt(
                List.of("How many pets a player may own in all, home or out. Taming and breeding stop at it until they",
                        "set one free from /fmm pets. 0 means no limit."),
                fileConfiguration, "maxOwnedPets", 0);
        babiesGrowUp = ConfigurationEngine.setBoolean(
                List.of("Whether babies, owned ones and ones set free, grow into adults after their species'",
                        "babyGrowthMinutes. When false they stay babies."),
                fileConfiguration, "babiesGrowUp", true);
        showHealthBar = ConfigurationEngine.setBoolean(
                List.of("Whether a pet whose health changes shows EliteMobs' overhead health display: its health in",
                        "numbers over a bar, sturdier pets getting more bars."),
                fileConfiguration, "showHealthBar", true);
        healthBarSeconds = ConfigurationEngine.setInt(
                List.of("How many seconds the health display stays up after a pet's health last changed."),
                fileConfiguration, "healthBarSeconds", 30);
        healthBarSeparator = ConfigurationEngine.setString(fileConfiguration, "healthBarSeparator", " &7/ ");
        regenSeconds = ConfigurationEngine.setInt(
                List.of("A hurt pet regains 1 health every this many seconds on its own; 0 turns that off. Its body's",
                        "own faster healing (an allay's 2 health a second) never applies."),
                fileConfiguration, "regenSeconds", 5);
        feedingHeals = ConfigurationEngine.setDouble(
                List.of("Health a hurt owned pet regains from one of its food, as a tamed wolf heals from meat. At full",
                        "health its breeding food puts it in love instead."),
                fileConfiguration, "feedingHeals", 4D);
        petsInvulnerableToPlayers = ConfigurationEngine.setBoolean(
                List.of("Whether owned pets ignore damage from players, their owner included. When false they are mortal,",
                        "like tamed wolves. Pets are always invulnerable in COSMETIC mode."),
                fileConfiguration, "petsInvulnerableToPlayers", false);
        petsDiePermanently = ConfigurationEngine.setBoolean(
                List.of("Whether a pet that dies leaves its owner's collection for good, as a tamed wolf does. When false it",
                        "goes home until re-equipped. Owned pets can only die in CREATURES mode: in COSMETIC mode nothing hurts them."),
                fileConfiguration, "petsDiePermanently", true);
        // wildGenerationChance shared one roll between every species, at a tenth of vanilla's; wildAbundance replaced
        // it, so the retired key is taken out of the file instead of advertising a setting that does nothing.
        fileConfiguration.set("wildGenerationChance", null);
        wildAbundance = ConfigurationEngine.setDouble(
                List.of("CREATURES mode: wild pets live like vanilla's farm animals. They come with the world, stay where",
                        "they are, wait while their chunk is unloaded and never despawn. At 1, each species stocks new",
                        "chunks of its biomes as often as a vanilla animal of the same wildSpawn weight stocks a plains",
                        "chunk, so weight 8 in groups of 4 is as common as cows (about 8 per 100 chunks). 2 doubles every",
                        "species, 0.5 halves it, 0 stops new chunks getting wild pets."),
                fileConfiguration, "wildAbundance", 1D);
        wildSpawnIntervalTicks = ConfigurationEngine.setInt(
                List.of("CREATURES mode: ticks between top-up passes, which add wild pets around players where there are",
                        "fewer than the cap, never closer than 24 blocks to a player. 400 is vanilla's pace for animals."),
                fileConfiguration, "wildSpawnIntervalTicks", 400);
        wildSpawnChunkChance = ConfigurationEngine.setDouble(
                List.of("CREATURES mode: chance that a top-up pass tries a given chunk within 8 chunks of a player, 0 to 1.",
                        "Vanilla tries every chunk (1); lower values refill an emptied area more slowly."),
                fileConfiguration, "wildSpawnChunkChance", 0.01D);
        wildPetCapPerPlayer = ConfigurationEngine.setInt(
                List.of("CREATURES mode: top-ups stop once this many wild pets of all species are within 8 chunks of a",
                        "player, like a vanilla mob cap. Each species' wildSpawn.cap limits that species further. New",
                        "chunks are stocked regardless."),
                fileConfiguration, "wildPetCapPerPlayer", 6);
        tamedMessage = ConfigurationEngine.setString(fileConfiguration, "tamedMessage",
                "&aYou tamed a $pet&a! It follows you now. &f/fmm pets &amanages your pets.");
        tameFailedMessage = ConfigurationEngine.setString(fileConfiguration, "tameFailedMessage",
                "&7The $pet &7eats it, but is not tamed yet.");
        stayMessage = ConfigurationEngine.setString(fileConfiguration, "stayMessage", "&7Your $pet &7stays here.");
        followMessage = ConfigurationEngine.setString(fileConfiguration, "followMessage", "&7Your $pet &7follows you again.");
        menuTitle = ConfigurationEngine.setString(fileConfiguration, "menuTitle", "&2Your pets");
        noPetsMessage = ConfigurationEngine.setString(fileConfiguration, "noPetsMessage",
                "&7You have no pets yet. Tame a wild creature by feeding it its favorite food.");
        equippedMessage = ConfigurationEngine.setString(fileConfiguration, "equippedMessage", "&a$pet &ais with you.");
        unequippedMessage = ConfigurationEngine.setString(fileConfiguration, "unequippedMessage", "&7$pet &7went home.");
        maxEquippedMessage = ConfigurationEngine.setString(fileConfiguration, "maxEquippedMessage",
                "&cYou can only have $amount pets with you at once.");
        maxOwnedMessage = ConfigurationEngine.setString(fileConfiguration, "maxOwnedMessage",
                "&cYou can only keep $amount pets. Set one free from &f/fmm pets &cfirst.");
        releaseConfirmMessage = ConfigurationEngine.setString(fileConfiguration, "releaseConfirmMessage",
                "&7Shift-right-click $pet &7again within 5 seconds to set it free for good.");
        releasedMessage = ConfigurationEngine.setString(fileConfiguration, "releasedMessage", "&7You set $pet &7free.");
        breedingCooldownMessage = ConfigurationEngine.setString(fileConfiguration, "breedingCooldownMessage",
                "&7Your $pet &7is not ready to breed again yet.");
        bornMessage = ConfigurationEngine.setString(fileConfiguration, "bornMessage", "&aA $pet &awas born!");
        diedMessage = ConfigurationEngine.setString(fileConfiguration, "diedMessage", "&cYour $pet &cdied.");
        givenMessage = ConfigurationEngine.setString(fileConfiguration, "givenMessage",
                "&aYou got a $pet&a! &f/fmm pets &amanages your pets.");
        nameTagBlankMessage = ConfigurationEngine.setString(fileConfiguration, "nameTagBlankMessage",
                "&7Rename the name tag in an anvil first, then use it on your pet.");
        nameTagWildMessage = ConfigurationEngine.setString(fileConfiguration, "nameTagWildMessage",
                "&7Tame the $pet &7first, then name it.");
        saddledMessage = ConfigurationEngine.setString(fileConfiguration, "saddledMessage",
                "&7Your $pet &7wears a saddle. Right-click it with an empty hand to ride it; shears take it off.");
        unsaddledMessage = ConfigurationEngine.setString(fileConfiguration, "unsaddledMessage",
                "&7You took the saddle off your $pet&7.");
        saddleTooYoungMessage = ConfigurationEngine.setString(fileConfiguration, "saddleTooYoungMessage",
                "&7Your $pet &7is too young for a saddle.");
        PetMigrations.loadSettings(fileConfiguration);
    }
}
