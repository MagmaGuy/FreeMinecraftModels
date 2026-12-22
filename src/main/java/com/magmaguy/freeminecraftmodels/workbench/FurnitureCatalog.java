package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeConfig;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.*;

import static com.magmaguy.freeminecraftmodels.config.PlayerContent.flag;

/** Entries belong to one load. A retained entry loses authority on the next publication. */
public final class FurnitureCatalog {
    private FurnitureCatalog() {}
    private static Map<String, Entry> live = Map.of();
    public static Collection<Entry> entries() { return live.values(); }
    public static Entry get(String id) { return live.get(id); }
    public static void publish(Map<String, Entry> entries) { live = Map.copyOf(entries); }

    public record Entry(String id, String name, String pack, String category, String permission,
                        MaterialCost cost, String source, boolean legacyShape, double craftPrice, boolean sale, double price) {
        public Entry {
            if (!Double.isFinite(craftPrice) || craftPrice < 0) throw new IllegalArgumentException("Invalid craftPrice");
            // Vanilla crafting and shift-clicks cannot settle a Vault payment.
            if (craftPrice > 0) legacyShape = false;
        }

        public boolean requiresDetails() {
            return craftPrice > 0 || cost != null && cost.lines().size() > 3;
        }

        public boolean allowed(Player player) {
            return live.get(id) == this && (permission.isEmpty() || player.hasPermission(permission));
        }
        public boolean craftable(Player player) {
            return cost != null && DefaultConfig.registerCraftingRecipes && allowed(player)
                    && player.hasPermission("freeminecraftmodels.workbench.use");
        }
        public boolean buyable(Player player) {
            return sale && allowed(player) && ShopConfig.isEnabled() && VaultEconomyHook.isEnabled()
                    && player.hasPermission("freeminecraftmodels.shop");
        }
    }

    public static Map<String, Entry> prepare(List<PlayerModel> models, PlayerContent content,
                                              Map<String, PropRecipeConfig> recipes) {
        Map<String, Entry> result = new LinkedHashMap<>();
        DefaultCosts defaults = defaults(content);
        for (PlayerModel model : models) {
            String id = model.id();
            if (MountRegistry.declared(id)) continue;
            try {
                Entry entry = resolve(model, content.furniture().get(id), recipes.get(id), defaults, content.bench());
                if (entry != null) result.put(id, entry);
            } catch (IllegalArgumentException invalid) {
                Logger.warn("Skipping furniture " + id + " at " + model.model().getSourceFile() + ": " + invalid.getMessage());
            }
        }
        return result;
    }

    public static Entry resolveOne(PlayerModel model, PlayerContent settings, PropRecipeConfig legacy) {
        return resolve(model, settings.furniture().get(model.id()), legacy, defaults(settings), settings.bench());
    }

    static DefaultCosts defaults(PlayerContent content) {
        try { return new DefaultCosts(content.bench()); }
        catch (IllegalArgumentException ex) {
            Logger.warn("Invalid workbench.yml defaults: " + ex.getMessage());
            return null;
        }
    }

    static Entry resolve(PlayerModel model, ConfigurationSection owner, PropRecipeConfig legacy,
                         DefaultCosts defaults, ConfigurationSection bench) {
        var yaml = model.settings() == null ? null : model.settings().getFileConfiguration();
        var fields = yaml == null ? null : yaml.getConfigurationSection("workbench");
        if (yaml != null && yaml.contains("workbench") && fields == null)
            throw new IllegalArgumentException("workbench must be a section");
        boolean included = legacy != null || model.pack() != null && model.pack().isWorkbench();
        included = flag(fields, "enabled", included) && (legacy == null || legacy.isEnabled());
        if (!flag(owner, "enabled", included)) return null;

        String id = model.id();
        String name = model.settings() == null ? "" : model.settings().getItemName();
        if (name == null || name.isBlank()) name = ModelItemFactory.formatModelName(id);
        String category = fields == null ? "" : fields.getString("category", "");
        var permissionSource = owner != null && owner.contains("permission") ? owner : fields;
        String permission = "";
        if (permissionSource != null && permissionSource.contains("permission")) {
            // An owner's blank permission takes the pack's away.
            if (!(permissionSource.get("permission") instanceof String value) || value.isBlank() && permissionSource != owner)
                throw new IllegalArgumentException("Invalid furniture permission");
            permission = value.trim();
        }

        var old = legacy == null ? null : legacy.getFileConfiguration();
        var costSource = sourceFor("cost", owner, fields);
        boolean shopOnly = noMaterials(costSource, old);
        double craftPrice = 0;
        MaterialCost cost = null;
        String source = shopOnly ? "Shop" : "craftPrice settings";
        boolean shape = false;
        if (!shopOnly) try {
            craftPrice = craftPrice(owner, fields, old, bench);
            source = "workbench.yml";
            if (costSource != null) {
                source = costSource == owner ? "workbench_overrides.yml" : model.settings().getFile().getName();
                cost = MaterialCost.read(costSource.get("cost"));
            } else if (legacy != null) {
                source = legacy.getFile().getName();
                cost = MaterialCost.legacy(legacy);
                shape = legacy.isEnabled() && permission.isEmpty();
            } else if (defaults != null) {
                var resolved = defaults.lookup(category, model.model().getSkeletonBlueprint());
                cost = resolved.cost();
                if (resolved.estimated()) source = com.magmaguy.freeminecraftmodels.config.MenusConfig.text("estimate");
            }
        } catch (IllegalArgumentException ex) {
            Logger.warn("Crafting disabled for " + id + " in " + source + ": " + ex.getMessage());
        }
        boolean sale = false;
        double price = ShopConfig.defaultPrice;
        try {
            var flagSource = sourceFor("shopEnabled", owner, old, fields);
            var priceSource = sourceFor("shopPrice", owner, old, fields);
            // Resolve a money-only price here so a malformed fee cannot fall back to the shop default.
            double fallback = shopOnly && priceSource == null ? craftPrice(owner, fields, old, bench) : 0;
            if (priceSource != null) {
                if (!(priceSource.get("shopPrice") instanceof Number number)) throw new IllegalArgumentException("Invalid shopPrice");
                price = number.doubleValue();
            } else if (fallback > 0) price = fallback;
            if (!Double.isFinite(price) || price < 0) throw new IllegalArgumentException("Invalid shopPrice");
            boolean pricedListing = shopOnly && (priceSource != null || fallback > 0);
            sale = flag(flagSource, "shopEnabled", pricedListing || legacy != null && legacy.isEnabled());
            if (sale && price == 0) Logger.warn("Free furniture sale configured for " + id);
        } catch (IllegalArgumentException ex) { Logger.warn("Sale disabled for " + id + ": " + ex.getMessage()); }
        return new Entry(id, ChatColorConverter.convert(name), model.packName(), category, permission,
                cost, source, shape, craftPrice, sale, price);
    }

    // Missing cost inherits materials. Only an explicitly empty map or an ingredientless
    // legacy recipe opts out. Never promote a malformed material bill into a shop listing.
    static boolean noMaterials(ConfigurationSection costSource, ConfigurationSection legacy) {
        if (costSource != null) return emptyMap(costSource.get("cost"));
        if (legacy == null) return false;
        Object shape = legacy.get("shape");
        Object ingredients = legacy.get("ingredients");
        return (shape == null || shape instanceof List<?> rows && rows.isEmpty())
                && (ingredients == null || emptyMap(ingredients));
    }

    private static boolean emptyMap(Object value) {
        return value instanceof ConfigurationSection section && section.getKeys(false).isEmpty()
                || value instanceof Map<?, ?> map && map.isEmpty();
    }

    // The fee and material list are independent. An explicit zero cancels an inherited fee.
    static double craftPrice(ConfigurationSection owner, ConfigurationSection model,
                             ConfigurationSection legacy, ConfigurationSection bench) {
        var section = sourceFor("craftPrice", owner, model, legacy);
        Object value = section != null ? section.get("craftPrice") : bench.get("defaultCraftPrice", 0);
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0)
            throw new IllegalArgumentException("Expected a finite non-negative " +
                    (section == null ? "defaultCraftPrice" : "craftPrice"));
        return number.doubleValue();
    }

    private static ConfigurationSection sourceFor(String key, ConfigurationSection... sections) {
        for (var section : sections) if (section != null && section.contains(key, true)) return section;
        return null;
    }
}
