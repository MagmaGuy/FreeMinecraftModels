package com.magmaguy.freeminecraftmodels.config.recipes;

import com.magmaguy.freeminecraftmodels.FreeMinecraftModels;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft;
import com.magmaguy.freeminecraftmodels.workbench.WorkbenchRecipe;
import com.magmaguy.magmacore.config.ConfigurationEngine;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Recipe;

import java.io.File;
import java.io.IOException;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class PropRecipeManager {

    private static final Map<String, PropRecipeConfig> loadedRecipes = new HashMap<>();

    private static boolean active;
    private static PlayerContent content;
    private static List<PlayerModel> models = List.of();
    private static Map<String, PropRecipeConfig> definitions = Map.of();

    public static boolean active() { return active; }

    /** Minecraft trims empty outer rows. Keep the configured top margin in the workbench guide. */
    public static int workbenchTopMargin(String[] registered) {
        if (content == null) return 0;
        List<String> shape = content.bench().getStringList("recipe.shape");
        if (shape.size() <= registered.length || shape.getFirst().length() != registered[0].length()) return 0;
        int top = 0;
        while (top + registered.length < shape.size() && shape.get(top).isBlank()) top++;
        return top;
    }

    public static void suspend() {
        active = false;
        FurnitureCatalog.publish(Map.of());
        loadedRecipes.clear();
    }

    public static void configure(PlayerContent settings, List<PlayerModel> installed) {
        content = settings;
        models = installed;
    }

    public static Map<String, PropRecipeConfig> prepareCatalog() { return prepareCatalog(false); }
    public static Map<String, PropRecipeConfig> prepareStartupCatalog() { return prepareCatalog(true); }

    private static Map<String, PropRecipeConfig> prepareCatalog(boolean startup) {
        Map<String, PropRecipeConfig> candidate = new java.util.LinkedHashMap<>();
        File folder = getRecipesFolder();
        java.nio.file.Path current = folder.toPath();
        try {
            java.nio.file.Files.createDirectories(folder.toPath());
            try (var paths = java.nio.file.Files.walk(folder.toPath())) {
                for (var path : paths.filter(java.nio.file.Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(".yml")).sorted().toList()) {
                    current = path;
                    PropRecipeConfig config = new PropRecipeConfig(path.getFileName().toString(), true);
                    YamlConfiguration yaml = new YamlConfiguration();
                    try {
                        yaml.load(path.toFile());
                        config.setFileConfiguration(yaml);
                        config.setFile(path.toFile());
                        config.processConfigFields();
                        if (config.getModelId().isEmpty()) throw new IllegalArgumentException("Missing model_id");
                        PropRecipeConfig previous = candidate.putIfAbsent(config.getModelId(), config);
                        if (previous != null) {
                            if (startup) previous.disable();
                            throw new IllegalArgumentException("Duplicate recipe model "
                                    + config.getModelId() + " in " + previous.getFile() + " and " + path);
                        }
                    } catch (Exception invalid) {
                        if (!startup) throw invalid;
                        Logger.warn("Skipping invalid recipe " + path + ": " + invalid.getMessage());
                    }
                }
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot prepare prop recipes from " + current + ": " + failure.getMessage(), failure);
        }
        return java.util.Collections.unmodifiableMap(candidate);
    }

    /** Logs a rejected recipe catalog; {@code outcome} says which catalog stays active. */
    public static void logRejectedCatalog(RuntimeException failure, String outcome) {
        MetadataHandler.PLUGIN.getLogger().severe("Prop recipe catalog rejected: " + failure.getMessage() + " " + outcome);
    }

    public static void activateCatalog(Map<String, PropRecipeConfig> prepared) {
        Map<String, PropRecipeConfig> candidate = new java.util.LinkedHashMap<>();
        for (PropRecipeConfig config : prepared.values()) {
            // Model aliases belong to the newly published registry, not the old catalog
            // that was still live while YAML was prepared on the worker.
            config.resolveModelId();
            PropRecipeConfig previous = candidate.putIfAbsent(config.getModelId(), config);
            if (previous != null) throw new IllegalArgumentException("Duplicate recipe model "
                    + config.getModelId() + " in " + previous.getFile() + " and " + config.getFile());
        }
        var catalog = FurnitureCatalog.prepare(models, content, candidate);
        Map<NamespacedKey, Recipe> desired = new LinkedHashMap<>();
        try {
            var bench = WorkbenchRecipe.build(content.bench());
            if (bench != null) desired.put(WorkbenchRecipe.KEY, bench);
        } catch (IllegalArgumentException ex) {
            Logger.warn("Workbench recipe disabled. Check workbench.yml: " + ex.getMessage());
        }
        if (DefaultConfig.upgradingRecipes && !candidate.isEmpty() && DefaultConfig.registerCraftingRecipes)
            Logger.info("Furniture now uses the workbench. Set registerShapedFurnitureRecipes: true in config.yml to also register legacy shapes.");
        if (shapesEnabled()) for (var entry : catalog.values()) {
            PropRecipeConfig config = candidate.get(entry.id());
            if (config == null || !config.isEnabled() || entry.cost() == null) continue;
            if (entry.legacyShape()) desired.put(config.recipeKey(), config.shapeRecipe());
            else if (entry.craftPrice() > 0) Logger.info("Paid recipe " + entry.id() + " requires a furniture workbench.");
            else Logger.warn("No vanilla recipe for " + entry.id() + ": restricted access, invalid shape or replacement cost.");
        }
        replaceRecipes(desired, candidate);
        definitions = Map.copyOf(candidate);
        loadedRecipes.clear();
        candidate.forEach((id, config) -> {
            if (config.isEnabled() && catalog.containsKey(id)) loadedRecipes.put(id, config);
        });
        FurnitureCatalog.publish(catalog);
        active = true;
        Logger.info("Loaded " + catalog.size() + " furniture entries and " + desired.size() + " crafting recipes.");
    }

    private static void replaceRecipes(Map<NamespacedKey, Recipe> desired, Map<String, PropRecipeConfig> next) {
        // Spigot 26.3 cannot convert every vanilla brewing recipe through recipeIterator().
        // Include removed definitions as well as newly installed files and known legacy keys.
        var keys = new java.util.LinkedHashSet<>(desired.keySet());
        keys.add(WorkbenchRecipe.KEY);
        for (var recipes : List.of(definitions, next)) {
            for (String id : recipes.keySet()) {
                var key = NamespacedKey.fromString("prop_recipe_" + id, MetadataHandler.PLUGIN);
                if (key != null && WorkbenchRecipe.owned(key)) keys.add(key);
            }
        }
        replaceKeys(keys, desired);
    }

    private static void replaceKeys(java.util.Set<NamespacedKey> keys, Map<NamespacedKey, Recipe> desired) {
        Map<NamespacedKey, Recipe> previous = new LinkedHashMap<>();
        for (NamespacedKey key : keys) {
            var registered = Bukkit.getRecipe(key);
            if (registered != null) previous.put(key, registered);
        }
        try {
            for (NamespacedKey key : previous.keySet())
                if (!Bukkit.removeRecipe(key)) throw new IllegalStateException("Cannot remove recipe " + key);
            desired.forEach((key, recipe) -> {
                if (!Bukkit.addRecipe(recipe)) throw new IllegalStateException("Cannot add recipe " + key);
            });
        } catch (RuntimeException failure) {
            for (NamespacedKey key : desired.keySet())
                try { Bukkit.removeRecipe(key); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            previous.forEach((key, recipe) -> {
                try {
                    if (Bukkit.getRecipe(key) == null && !Bukkit.addRecipe(recipe))
                        throw new IllegalStateException("Cannot restore recipe " + key);
                } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            });
            throw failure;
        }
    }

    public static boolean canEdit() {
        return active && content != null && !((FreeMinecraftModels) MetadataHandler.PLUGIN).contentReloading();
    }

    public static List<PlayerModel> editableModels() {
        return models.stream().filter(model -> !MountRegistry.declared(model.id())).toList();
    }

    /** Keep disabled recipes discoverable without filling the default picker with unrelated props. */
    public static boolean listed(PlayerModel model) {
        return content.furniture().containsKey(model.id()) || definitions.containsKey(model.id())
                || model.pack() != null && model.pack().isWorkbench()
                || model.settings() != null && model.settings().getFileConfiguration().contains("workbench");
    }

    public static RecipeDraft draft(String id) {
        if (!canEdit()) throw new IllegalStateException("Catalog unavailable");
        var model = editableModels().stream().filter(m -> m.id().equals(id)).findFirst().orElseThrow();
        return new RecipeDraft(model, content, definitions.get(id));
    }

    /** Publish only this entry on the server thread. Other players' quotes stay valid. */
    public static void save(RecipeDraft draft) throws IOException {
        if (!Bukkit.isPrimaryThread() || !canEdit() || !draft.currentFor(content))
            throw new ConcurrentModificationException("Catalog changed");
        if (!draft.dirty()) return;
        String id = draft.model().id();
        var legacy = definitions.get(id);
        var next = draft.prepare();
        var entry = FurnitureCatalog.resolveOne(draft.model(), next, legacy);
        draft.verify(entry);
        var catalog = new HashMap<String, FurnitureCatalog.Entry>();
        for (var existing : FurnitureCatalog.entries()) catalog.put(existing.id(), existing);
        if (entry == null) catalog.remove(id);
        else catalog.put(id, entry);
        var path = MetadataHandler.PLUGIN.getDataFolder().toPath().resolve(PlayerContent.OVERRIDES);
        content.replaceOverrides(path, next);
        try {
            if (shapesEnabled() && legacy != null) {
                var key = legacy.recipeKey();
                replaceKeys(java.util.Set.of(key), entry != null && entry.legacyShape()
                        ? Map.of(key, legacy.shapeRecipe()) : Map.of());
            }
        } catch (RuntimeException failure) {
            try { next.replaceOverrides(path, content); }
            catch (Exception rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
        if (legacy != null && legacy.isEnabled() && entry != null) loadedRecipes.put(id, legacy);
        else loadedRecipes.remove(id);
        content = next;
        FurnitureCatalog.publish(catalog);
    }

    public static boolean shapesEnabled() {
        return DefaultConfig.registerCraftingRecipes && DefaultConfig.registerShapedFurnitureRecipes;
    }

    public static void shutdown() {
        suspend();
        if (content != null) {
            try { replaceRecipes(Map.of(), Map.of()); }
            catch (RuntimeException failure) { Logger.warn("Could not remove FMM recipes: " + failure.getMessage()); }
        }
        content = null;
        models = List.of();
        definitions = Map.of();
    }

    public static boolean addRecipe(PropRecipeConfig config) {
        if (!active || !shapesEnabled() || content == null) return false;
        config.resolveModelId();
        String id = config.getModelId();
        PropRecipeConfig old = definitions.get(id);
        if (old != null && (!old.isEnabled() || !old.getFile().equals(config.getFile()))) return false;
        Map<String, PropRecipeConfig> previous = definitions;
        Map<String, PropRecipeConfig> next = new LinkedHashMap<>(previous);
        next.put(id, config);
        try {
            if (old != null) {
                for (String key : List.of("shopPrice", "shopEnabled", "craftPrice"))
                    if (old.getFileConfiguration().contains(key, true))
                        config.getFileConfiguration().set(key, old.getFileConfiguration().get(key));
                config.processConfigFields();
            }
            var entry = FurnitureCatalog.prepare(models, content, next).get(id);
            if (entry == null || !entry.legacyShape()) return false;
            activateCatalog(next);
            ConfigurationEngine.fileSaverCustomValues(config.getFileConfiguration(), config.getFile());
            return true;
        } catch (RuntimeException failure) {
            if (definitions != previous) activateCatalog(previous);
            Logger.warn("Failed to save recipe for " + id + ": " + failure.getMessage());
            return false;
        }
    }

    public static File getRecipesFolder() {
        return new File(MetadataHandler.PLUGIN.getDataFolder(), "recipes");
    }

    public static Map<String, PropRecipeConfig> getLoadedRecipes() {
        return loadedRecipes;
    }

    /** The shop retains the catalog even when its entries cannot be crafted. */
    public static PropRecipeConfig getCraftableRecipe(String modelId) {
        PropRecipeConfig recipe = loadedRecipes.get(modelId);
        return recipe != null && recipe.isRegistered() ? recipe : null;
    }
}
