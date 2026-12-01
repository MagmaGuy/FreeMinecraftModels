package com.magmaguy.freeminecraftmodels.listeners;

import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.props.PropScriptConfigFields;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.seasonal.ChristmasHats;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * From December 1st to January 1st, any living entity a player kills can drop one Christmas item: an FMM item whose
 * .yml sets {@code christmasDrop: true}. {@code christmasItemDropChance} in config.yml sets the chance.
 */
public class ChristmasItemDrops implements Listener {

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        LivingEntity entity = event.getEntity();
        // An armor stand is a living entity to the server, and breaking one is not a kill.
        if (entity instanceof ArmorStand || entity.getKiller() == null) return;
        double chance = DefaultConfig.christmasItemDropChance;
        if (chance <= 0 || ThreadLocalRandom.current().nextDouble() >= chance || !ChristmasHats.inSeason(today())) return;
        List<Map.Entry<String, PropScriptConfigFields>> items = new ArrayList<>();
        for (var entry : ItemScriptManager.getItemDefinitions().entrySet()) {
            PropScriptConfigFields item = entry.getValue();
            if (item.isEnabled() && item.isChristmasDrop() && item.getUnavailableReason() == null) items.add(entry);
        }
        if (items.isEmpty()) return;
        var picked = items.get(ThreadLocalRandom.current().nextInt(items.size()));
        ItemStack drop;
        try {
            drop = ModelItemFactory.createCustomItem(picked.getKey(), picked.getValue());
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            Logger.warn("Christmas item " + picked.getKey() + " could not drop: " + invalid.getMessage());
            return;
        }
        event.getDrops().add(drop);
    }

    /** Today's date, or the one the {@link ChristmasHats#DATE_PROPERTY} JVM property sets, as for the hats. */
    private static LocalDate today() {
        String date = System.getProperty(ChristmasHats.DATE_PROPERTY);
        if (date != null) {
            try {
                return LocalDate.parse(date.trim());
            } catch (DateTimeParseException invalid) {
                // An unreadable date falls back to the real one.
            }
        }
        return LocalDate.now();
    }
}
