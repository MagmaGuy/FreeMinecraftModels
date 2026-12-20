package com.magmaguy.freeminecraftmodels.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

/** Detached owner settings. Validate these before a reload clears live models. */
public record PlayerContent(int cooldownSeconds, Set<String> disabledWorlds,
                            Map<String, ConfigurationSection> mounts,
                            Map<String, ConfigurationSection> furniture,
                            ConfigurationSection bench) {
    public static PlayerContent prepare(JavaPlugin plugin) {
        var mounts = load(plugin, "mounts.yml");
        var overrides = load(plugin, "workbench_overrides.yml");
        var bench = load(plugin, "workbench.yml");
        int cooldown = mounts.getInt("cooldownSeconds", 5);
        if (!mounts.isInt("cooldownSeconds") || cooldown < 0 || cooldown > 86400)
            throw new IllegalArgumentException("mounts.yml cooldownSeconds must be an integer from 0 to 86400");
        if (!mounts.isList("disabledWorlds") || mounts.getList("disabledWorlds").stream()
                .anyMatch(value -> !(value instanceof String world) || world.isBlank()))
            throw new IllegalArgumentException("mounts.yml disabledWorlds must contain world names");
        return new PlayerContent(cooldown, Set.copyOf(mounts.getStringList("disabledWorlds")),
                overrides(mounts, "mounts"), overrides(overrides, "models"), bench);
    }

    private static YamlConfiguration load(JavaPlugin plugin, String name) {
        File file = new File(plugin.getDataFolder(), name);
        if (!file.exists()) plugin.saveResource(name, false);
        var yaml = new YamlConfiguration();
        try { yaml.load(file); }
        catch (Exception failure) { throw new IllegalArgumentException("Cannot read " + file, failure); }
        return yaml;
    }

    private static Map<String, ConfigurationSection> overrides(ConfigurationSection file, String key) {
        Map<String, ConfigurationSection> entries = new LinkedHashMap<>();
        List<?> list = file.getList(key);
        if (list == null) throw new IllegalArgumentException(key + " must be a list");
        for (Object raw : list) {
            if (!(raw instanceof Map<?, ?> map) || !(map.get("model") instanceof String id) || id.isBlank())
                throw new IllegalArgumentException("Missing model in " + key + " overrides");
            var section = new YamlConfiguration().createSection("entry", map);
            if (entries.putIfAbsent(com.magmaguy.freeminecraftmodels.utils.StringToResourcePackFilename.convert(id), section) != null)
                throw new IllegalArgumentException("Duplicate " + key + " override for " + id);
        }
        return Map.copyOf(entries);
    }

    public static boolean flag(ConfigurationSection section, String key, boolean fallback) {
        if (section == null || !section.contains(key)) return fallback;
        if (!section.isBoolean(key)) throw new IllegalArgumentException(key + " must be true or false");
        return section.getBoolean(key);
    }
}
