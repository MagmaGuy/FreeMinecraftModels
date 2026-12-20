package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeConfig;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** A validated bill of materials. Exact ingredients always get first claim on stacks. */
public record MaterialCost(List<Line> lines) {
    public record Line(String name, Set<Material> allowed, int amount) {
        public boolean tag() { return name.startsWith("#"); }
        public Material icon() { return allowed.stream().min(Comparator.comparing(Material::name)).orElseThrow(); }
    }

    public record Quote(List<Integer> have, List<Map<Material, Integer>> allocation, boolean enough) {}

    public MaterialCost {
        if (lines.isEmpty()) throw new IllegalArgumentException("Empty cost");
        Set<String> names = new HashSet<>();
        Set<Material> tagged = EnumSet.noneOf(Material.class);
        long total = 0;
        for (Line line : lines) {
            if (!names.add(line.name())) throw new IllegalArgumentException("Duplicate ingredient " + line.name());
            if (line.tag()) for (Material type : line.allowed())
                if (!tagged.add(type)) throw new IllegalArgumentException("Overlapping ingredient tags at " + type);
            int maxStack = line.allowed().stream().mapToInt(Material::getMaxStackSize).max().orElseThrow();
            if (line.amount() < 1 || line.amount() > 36 * maxStack)
                throw new IllegalArgumentException("Invalid count for " + line.name());
            total += line.amount();
        }
        if (total > 36 * 64) throw new IllegalArgumentException("Cost exceeds inventory capacity");
        lines = lines.stream().sorted(Comparator.comparing(Line::tag)).toList();
    }

    public static Line ingredient(String key, int amount) {
        if (key.startsWith("#")) {
            NamespacedKey id = NamespacedKey.fromString(key.substring(1).toLowerCase(Locale.ROOT));
            Tag<Material> tag = id == null ? null : Bukkit.getTag(Tag.REGISTRY_ITEMS, id, Material.class);
            if (tag == null || tag.getValues().isEmpty()) throw new IllegalArgumentException("Unknown or empty tag " + key);
            return new Line("#" + id, Set.copyOf(tag.getValues()), amount);
        }
        Material type = Material.matchMaterial(key);
        if (type == null || type.isAir() || !type.isItem()) throw new IllegalArgumentException("Invalid item " + key);
        return new Line(type.name(), Set.of(type), amount);
    }

    public static MaterialCost read(Object raw) {
        if (raw instanceof ConfigurationSection section) raw = section.getValues(false);
        if (!(raw instanceof Map<?, ?> map)) throw new IllegalArgumentException("Expected a material cost map");
        List<Line> lines = new ArrayList<>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof Integer count))
                throw new IllegalArgumentException("Expected an integer count at " + entry.getKey());
            lines.add(ingredient(key, count));
        }
        return new MaterialCost(lines);
    }

    public static MaterialCost legacy(PropRecipeConfig recipe) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<String> rows = recipe.getShapeList();
        validateShape(rows);
        for (String row : rows) for (char cell : row.toCharArray()) {
            if (cell == ' ') continue;
            Material type = recipe.getParsedIngredients().get(cell);
            if (type == null) throw new IllegalArgumentException("Unknown ingredient " + cell);
            counts.merge(type.name(), 1, Integer::sum);
        }
        return read(counts);
    }

    static void validateShape(List<String> rows) {
        if (rows.isEmpty() || rows.size() > 3 || rows.getFirst().isEmpty() || rows.getFirst().length() > 3
                || rows.stream().anyMatch(row -> row.length() != rows.getFirst().length())
                || rows.stream().allMatch(String::isBlank))
            throw new IllegalArgumentException("Invalid recipe shape");
    }

    public static boolean plain(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && stack.getAmount() > 0
                && stack.isSimilar(new ItemStack(stack.getType()));
    }

    /** Read storage once per render. Preserve slot order when selecting wood for a tag. */
    public static final class Stock {
        private final Material[] types;
        private final int[] amounts;

        public Stock(ItemStack[] storage) {
            types = new Material[storage.length];
            amounts = new int[storage.length];
            for (int i = 0; i < storage.length; i++) {
                if (!plain(storage[i])) continue;
                types[i] = storage[i].getType();
                amounts[i] = storage[i].getAmount();
            }
        }
    }

    public Quote quote(ItemStack[] storage) { return quote(new Stock(storage)); }

    public Quote quote(Stock stock) {
        int[] left = stock.amounts.clone();
        List<Map<Material, Integer>> allocation = new ArrayList<>();
        List<Integer> have = new ArrayList<>();
        boolean enough = true;
        for (Line line : lines) {
            Map<Material, Integer> payment = new LinkedHashMap<>();
            int need = line.amount(), available = 0;
            for (int i = 0; i < left.length; i++) {
                if (left[i] == 0 || !line.allowed().contains(stock.types[i])) continue;
                available += left[i];
                if (need == 0) continue;
                int take = Math.min(need, left[i]);
                payment.merge(stock.types[i], take, Integer::sum);
                left[i] -= take;
                need -= take;
            }
            have.add(available);
            allocation.add(Collections.unmodifiableMap(payment));
            if (need != 0) enough = false;
        }
        return new Quote(List.copyOf(have), List.copyOf(allocation), enough);
    }

    /** Simulate delivery after debit. Never mutate the caller's stacks, including on failure. */
    public static ItemStack[] delivery(ItemStack[] before, Quote quote, ItemStack output) {
        if (!quote.enough() || output.getAmount() != 1) return null;
        ItemStack[] after = before.clone();
        Map<Material, Integer> remaining = new EnumMap<>(Material.class);
        for (var line : quote.allocation()) line.forEach((type, count) -> remaining.merge(type, count, Integer::sum));
        int free = -1;
        for (int i = 0; i < after.length; i++) {
            ItemStack stack = after[i];
            if (stack != null && remaining.containsKey(stack.getType()) && plain(stack)) {
                int need = remaining.get(stack.getType());
                int take = Math.min(need, stack.getAmount());
                if (take == need) remaining.remove(stack.getType());
                else remaining.put(stack.getType(), need - take);
                if (take == stack.getAmount()) after[i] = null;
                else {
                    after[i] = stack.clone();
                    after[i].setAmount(stack.getAmount() - take);
                }
            }
            if (free < 0 && (after[i] == null || after[i].getType().isAir())) free = i;
        }
        if (!remaining.isEmpty()) return null;
        for (int i = 0; i < after.length; i++) {
            if (!output.isSimilar(after[i]) || after[i].getAmount() >= output.getMaxStackSize()) continue;
            after[i] = after[i].clone();
            after[i].setAmount(after[i].getAmount() + 1);
            return after;
        }
        if (free < 0) return null;
        after[free] = output.clone();
        return after;
    }
}
