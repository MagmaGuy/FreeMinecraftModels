package com.magmaguy.freeminecraftmodels.magic;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Installs FMM's code-matched magic defaults into the normal models pipeline. */
public final class BundledMagicContent {
    public static final String RESOURCE_DIRECTORY = "models/fmm_default_magic";

    private static final AssetSet STAFF = new AssetSet(
            RESOURCE_DIRECTORY, BuiltInMagicWeapons.DEFAULT_STAFF_ID, true, List.of());
    // Dali's wand: its held animation loops the particle effect at the gem.
    private static final AssetSet WAND = new AssetSet(
            RESOURCE_DIRECTORY, BuiltInMagicWeapons.DEFAULT_WAND_ID, true,
            List.of("fmm_default_arcane_wand_particles.particle.json", "fmm_default_arcane_wand_particles.png"));
    private static final List<AssetSet> ASSETS = List.of(STAFF, WAND);

    private BundledMagicContent() {
    }

    /** Copies only missing defaults, preserving any administrator edits already on disk. */
    public static void installDefaults(JavaPlugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        for (AssetSet assets : ASSETS) {
            for (String resource : assets.resources()) {
                File destination = new File(plugin.getDataFolder(), resource);
                if (!destination.isFile()) plugin.saveResource(resource, false);
            }
            ensureWeaponSection(plugin, assets);
        }
    }

    /**
     * Older installations retain the original model YAML after an upgrade. Add the
     * required weapon declaration in place so those installations join the current
     * catalog without overwriting administrator presentation edits.
     */
    private static void ensureWeaponSection(JavaPlugin plugin, AssetSet assets) {
        File item = new File(plugin.getDataFolder(), RESOURCE_DIRECTORY + "/" + assets.modelId() + ".yml");
        YamlConfiguration configuration = new YamlConfiguration();
        try {
            configuration.load(item);
        } catch (java.io.IOException | org.bukkit.configuration.InvalidConfigurationException unreadable) {
            return; // Saving would replace the owner's file. Reading the models folder names it.
        }
        if (configuration.contains("weapon.type")) return;
        configuration.set("weapon.type", assets == STAFF ? "STAFF" : "WAND");
        try {
            configuration.save(item);
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Unable to migrate bundled magic weapon " + item.getName(), failure);
        }
    }

    public static AssetSet staffAssets() {
        return STAFF;
    }

    public static AssetSet wandAssets() {
        return WAND;
    }

    public static List<AssetSet> assetSets() {
        return ASSETS;
    }

    /**
     * @param extraFiles further files of the model folder, such as particle effects and their textures
     */
    public record AssetSet(String resourceDirectory, String modelId, boolean modelAssets, List<String> extraFiles) {
        public AssetSet {
            Objects.requireNonNull(resourceDirectory, "resourceDirectory");
            Objects.requireNonNull(modelId, "modelId");
            extraFiles = List.copyOf(extraFiles);
        }

        public List<String> resources() {
            List<String> paths = new ArrayList<>();
            String prefix = resourceDirectory + "/" + modelId;
            if (modelAssets) {
                paths.add(prefix + ".bbmodel");
                paths.add(prefix + ".json");
            }
            paths.add(prefix + ".yml");
            for (String file : extraFiles) paths.add(resourceDirectory + "/" + file);
            return List.copyOf(paths);
        }
    }
}
