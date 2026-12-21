package com.magmaguy.freeminecraftmodels.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.*;

/** Detached owner settings. Validate these before a reload clears live models. */
public record PlayerContent(int cooldownSeconds, Set<String> disabledWorlds,
                            Map<String, ConfigurationSection> mounts,
                            Map<String, ConfigurationSection> furniture,
                            ConfigurationSection bench, String overrideText) {
    public static final String OVERRIDES = "workbench_overrides.yml";
    public static PlayerContent prepare(JavaPlugin plugin) {
        var mounts = load(plugin, "mounts.yml");
        var file = plugin.getDataFolder().toPath().resolve(OVERRIDES);
        if (!Files.exists(file)) plugin.saveResource(OVERRIDES, false);
        String source;
        try { source = Files.readString(file); }
        catch (IOException e) { throw new IllegalArgumentException("Cannot read " + file, e); }
        var overrides = parseOverrides(source);
        var bench = load(plugin, "workbench.yml");
        int cooldown = mounts.getInt("cooldownSeconds", 5);
        if (!mounts.isInt("cooldownSeconds") || cooldown < 0 || cooldown > 86400)
            throw new IllegalArgumentException("mounts.yml cooldownSeconds must be an integer from 0 to 86400");
        if (!mounts.isList("disabledWorlds") || mounts.getList("disabledWorlds").stream()
                .anyMatch(value -> !(value instanceof String world) || world.isBlank()))
            throw new IllegalArgumentException("mounts.yml disabledWorlds must contain world names");
        return new PlayerContent(cooldown, Set.copyOf(mounts.getStringList("disabledWorlds")),
                overrides(mounts, "mounts"), overrides(overrides, "models"), bench, source);
    }

    private static YamlConfiguration parseOverrides(String source) {
        var yaml = new YamlConfiguration();
        try { yaml.loadFromString(source); }
        catch (Exception failure) { throw new IllegalArgumentException("Cannot read " + OVERRIDES, failure); }
        return yaml;
    }

    /** Edit the original list, retaining other entries, order and non-recipe settings. */
    public PlayerContent edit(String id, Consumer<Map<String, Object>> change) {
        var yaml = parseOverrides(overrideText);
        var list = new ArrayList<>(yaml.getMapList("models"));
        var entry = new LinkedHashMap<String, Object>();
        int index = 0;
        for (; index < list.size(); index++) {
            var row = list.get(index);
            if (!com.magmaguy.freeminecraftmodels.utils.StringToResourcePackFilename.convert((String) row.get("model")).equals(id)) continue;
            row.forEach((key, value) -> entry.put((String) key, value));
            list.remove(index);
            break;
        }
        entry.putIfAbsent("model", id);
        change.accept(entry);
        if (entry.size() > 1) list.add(index, entry);
        yaml.set("models", list);
        String source = yaml.saveToString();
        return new PlayerContent(cooldownSeconds, disabledWorlds, mounts,
                overrides(parseOverrides(source), "models"), bench, source);
    }

    public void replaceOverrides(Path file, PlayerContent next) throws IOException {
        Path tmp = Files.createTempFile(file.getParent(), "fmm-overrides-", ".tmp");
        try {
            Files.writeString(tmp, next.overrideText);
            if (!Files.readString(file).equals(overrideText))
                throw new ConcurrentModificationException(OVERRIDES + " changed on disk");
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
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
