package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeConfig;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog.Entry;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.*;

/** One admin's detached edits. No player inventory or pack file participates in an edit. */
public final class RecipeDraft {
    public enum Mode {
        BOTH, CRAFT, SHOP, DISABLED;
        public boolean crafts() { return this == BOTH || this == CRAFT; }
        public boolean sells() { return this == BOTH || this == SHOP; }
    }

    private static final List<String> FIELDS = List.of("enabled", "cost", "craftPrice", "shopEnabled", "shopPrice");
    public record Values(Mode mode, Map<String, Integer> items, double fee, double price) {
        public Values {
            items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        }

        static Values from(Entry entry, boolean enabled) {
            var items = new LinkedHashMap<String, Integer>();
            if (entry.cost() != null)
                for (var line : entry.cost().lines()) items.put(line.name(), line.amount());
            Mode mode = !enabled ? Mode.DISABLED : items.isEmpty() ? (entry.sale() ? Mode.SHOP : Mode.DISABLED)
                    : entry.sale() ? Mode.BOTH : Mode.CRAFT;
            return new Values(mode, items, entry.craftPrice(), entry.price());
        }
    }

    private final PlayerModel model;
    private final PlayerContent source;
    private final Entry original;
    private final Entry subject;
    private final Values initial;
    private final Values defaults;
    private Values current;
    private boolean reset;

    public RecipeDraft(PlayerModel model, PlayerContent content, PropRecipeConfig legacy) {
        this.model = model;
        source = content;
        original = FurnitureCatalog.get(model.id());
        var tiers = FurnitureCatalog.defaults(content);
        var owner = content.furniture().get(model.id());
        var enabled = new YamlConfiguration();
        if (owner != null) owner.getValues(false).forEach(enabled::set);
        enabled.set("enabled", true);
        subject = original != null ? original : FurnitureCatalog.resolve(model, enabled, legacy, tiers, content.bench());
        initial = current = Values.from(subject, original != null);
        Entry pack = FurnitureCatalog.resolve(model, null, legacy, tiers, content.bench());
        if (pack == null) {
            var include = new YamlConfiguration();
            include.set("enabled", true);
            defaults = Values.from(FurnitureCatalog.resolve(model, include, legacy, tiers, content.bench()), false);
        } else defaults = Values.from(pack, true);
    }

    public PlayerModel model() { return model; }
    public Entry subject() { return subject; }
    public Values values() { return current; }
    public Values defaults() { return defaults; }
    public boolean dirty() { return reset || !current.equals(initial); }
    public boolean currentFor(PlayerContent content) {
        return source == content && original == FurnitureCatalog.get(model.id());
    }

    public void reset() { reset = true; current = defaults; }

    public void mode(Mode mode) {
        Map<String, Integer> items = current.items;
        if (mode.crafts() && items.isEmpty()) items = defaults.items;
        current = new Values(mode, items, current.fee, current.price);
    }

    public void money(boolean fee, double amount) {
        if (!Double.isFinite(amount) || amount < 0) throw new IllegalArgumentException("Invalid price");
        current = new Values(current.mode, current.items, fee ? amount : current.fee, fee ? current.price : amount);
    }

    public void quantity(String key, int amount) {
        var items = new LinkedHashMap<>(current.items);
        items.put(key, amount);
        MaterialCost.read(items);
        current = new Values(current.mode, items, current.fee, current.price);
    }

    public void remove(String key) {
        var items = new LinkedHashMap<>(current.items);
        items.remove(key);
        if (items.isEmpty()) {
            double price = !current.mode.sells() && current.fee > 0 ? current.fee : current.price;
            current = new Values(Mode.SHOP, items, 0, price);
        } else current = new Values(current.mode, items, current.fee, current.price);
    }

    public PlayerContent prepare() {
        if (current.mode.crafts()) MaterialCost.read(current.items);
        return source.edit(model.id(), row -> patch(row, reset ? defaults : initial, current, reset));
    }

    /** Leave inherited costs inherited. Changing a price alone must not replace a pack recipe. */
    static void patch(Map<String, Object> row, Values before, Values after, boolean reset) {
        if (reset) FIELDS.forEach(row::remove);
        if (before.mode != after.mode) {
            if (after.mode == Mode.DISABLED) {
                row.put("enabled", false);
                return;
            }
            if (before.mode == Mode.DISABLED) row.put("enabled", true);
            row.put("shopEnabled", after.mode.sells());
        }
        if (after.mode == Mode.DISABLED) return;
        if (after.mode == Mode.SHOP) {
            if (before.mode != Mode.SHOP) row.put("cost", Map.of());
            if (before.mode != Mode.SHOP || before.price != after.price) row.put("shopPrice", after.price);
        } else {
            if (before.mode == Mode.SHOP || !before.items.equals(after.items))
                row.put("cost", after.items);
            if (before.fee != after.fee || before.mode == Mode.SHOP) row.put("craftPrice", after.fee);
            if (before.price != after.price) row.put("shopPrice", after.price);
        }
    }

    public void verify(Entry resolved) {
        if (current.mode == Mode.DISABLED) {
            if (resolved != null && (resolved.sale() || resolved.cost() != null))
                throw new IllegalArgumentException("Recipe still enabled");
            return;
        }
        if (resolved == null || resolved.sale() != current.mode.sells()
                || (resolved.cost() != null) != current.mode.crafts()
                || current.mode.sells() && resolved.price() != current.price
                || current.mode.crafts() && (resolved.craftPrice() != current.fee
                || !Values.from(resolved, true).items.equals(current.items)))
            throw new IllegalArgumentException("Saved settings do not match preview");
    }
}
