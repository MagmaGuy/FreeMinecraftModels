package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.dataconverter.SkeletonBlueprint;
import org.bukkit.configuration.ConfigurationSection;
import java.util.*;

final class DefaultCosts {
    private final Map<String, MaterialCost> categories = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final NavigableMap<Double, MaterialCost> tiers = new TreeMap<>();

    DefaultCosts(ConfigurationSection config) {
        var section = config.getConfigurationSection("defaultCosts.categories");
        if (section != null) for (String category : section.getKeys(false))
            categories.put(category, MaterialCost.read(section.get(category)));
        double previous = 0;
        var rows = config.getList("defaultCosts.tiers");
        if (rows == null) throw new IllegalArgumentException("Expected a list of cost tiers");
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> tier)) throw new IllegalArgumentException("Expected a tier with a cost");
            Object value = tier.get("maxVolume");
            double max = value == null ? Double.POSITIVE_INFINITY : value instanceof Number n && Double.isFinite(n.doubleValue()) ? n.doubleValue() : 0;
            if (!(max > previous)) throw new IllegalArgumentException("Cost tiers must increase in volume");
            tiers.put(max, MaterialCost.read(tier.get("cost")));
            previous = max;
        }
        if (!tiers.containsKey(Double.POSITIVE_INFINITY)) throw new IllegalArgumentException("Missing final cost tier");
    }

    record Resolved(MaterialCost cost, boolean estimated) {}

    Resolved lookup(String category, SkeletonBlueprint skeleton) {
        if (categories.containsKey(category)) return new Resolved(categories.get(category), false);
        var hitbox = skeleton.getHitbox();
        double volume = hitbox == null ? 0 : hitbox.getWidthX() * hitbox.getWidthZ() * hitbox.getHeight();
        boolean estimated = !Double.isFinite(volume) || volume <= 0;
        if (estimated) volume = Math.pow(skeleton.getModelWidth(), 2) * (skeleton.getModelTop() - skeleton.getModelBottom());
        if (!Double.isFinite(volume) || volume <= 0) throw new IllegalArgumentException("Invalid furniture dimensions");
        return new Resolved(tiers.ceilingEntry(volume).getValue(), estimated);
    }
}
