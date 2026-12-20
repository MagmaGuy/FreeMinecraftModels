package com.magmaguy.freeminecraftmodels.commands;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.DynamicEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.magmacore.command.AdvancedCommand;
import com.magmaguy.magmacore.command.arguments.DoubleCommandArgument;

import com.magmaguy.magmacore.command.CommandData;
import com.magmaguy.magmacore.command.SenderType;
import com.magmaguy.magmacore.util.Logger;
import com.magmaguy.magmacore.util.VersionChecker;
import org.bukkit.Bukkit;
import java.util.Collection;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.Listener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockShearEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.entity.Entity;
import org.bukkit.World;
import org.bukkit.NamespacedKey;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;

import java.util.List;

public class MountCommand extends AdvancedCommand {

    /** Marks a horse this command spawned: it exists for its model and goes with it. */
    public static final NamespacedKey MOUNT_KEY = new NamespacedKey(MetadataHandler.PLUGIN, "mount_horse");

    public MountCommand() {
        super(List.of("mount"));
        addArgument("model", new com.magmaguy.freeminecraftmodels.commands.arguments.LiveModelIDsArgument("<model>"));
        addOptionalArgument("scale", new DoubleCommandArgument(List.of(1.0, 2.0, 3.0), "[scale]"));
        setDescription("Spawns a rideable model horse, at the model's size or scaled");
        setPermission("freeminecraftmodels.*");
        setUsage("/fmm mount <model> [scale]");
        setSenderType(SenderType.PLAYER);
    }

    @Override
    public void execute(CommandData commandData) {
        Player player = commandData.getPlayerSender();
        String modelID = commandData.getStringArgument("model");

        if (!FileModelConverter.containsModel(modelID)) {
            Logger.sendMessage(player, "\u00a7cModel '" + modelID + "' not found!");
            return;
        }
        Double scale = commandData.getDoubleArgument("scale");
        if (scale != null && (!(scale > 0) || scale > 16)) {
            Logger.sendMessage(player, ChatColor.RED + "Scale must be between 0 and 16.");
            return;
        }

        com.magmaguy.freeminecraftmodels.mounts.MountManager.admin(player, modelID, scale == null ? 1 : scale);
    }

    public static boolean isMountHorse(Entity entity) {
        return entity instanceof Horse && entity.getPersistentDataContainer().has(MOUNT_KEY, PersistentDataType.BYTE);
    }

    /**
     * Removes mount horses that have no model: the plugin does not rebuild a model on a mob loaded from disk, so a
     * horse that outlived its model (a crash, a world saved mid-ride) would stay an invisible saddled horse.
     */
    public static void removeOrphans(Collection<? extends Entity> entities) {
        for (Entity entity : entities)
            if (isMountHorse(entity) && DynamicEntity.getDynamicEntity(entity) == null) entity.remove();
    }

    public static void removeLoadedOrphans() {
        for (World world : Bukkit.getWorlds()) removeOrphans(world.getEntitiesByClass(Horse.class));
    }

    /**
     * The mount horse wears a real saddle so its rider can steer it. These guards keep that saddle (and anything
     * else the horse carries) from ever reaching a player: the horse inventory stays shut, shears and dispensers
     * cannot take the saddle off, and a horse that dies drops nothing.
     */
    public static class MountHorseEvents implements Listener {
        @EventHandler
        public void onEntitiesLoad(EntitiesLoadEvent event) {
            removeOrphans(event.getEntities());
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onInventoryOpen(InventoryOpenEvent event) {
            if (event.getInventory().getHolder() instanceof Entity holder && isMountHorse(holder))
                event.setCancelled(true);
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onShearsClick(PlayerInteractEntityEvent event) {
            if (!isMountHorse(event.getRightClicked())) return;
            ItemStack held = event.getPlayer().getInventory().getItem(event.getHand());
            if (held != null && held.getType() == Material.SHEARS) event.setCancelled(true);
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onPlayerShear(PlayerShearEntityEvent event) {
            if (isMountHorse(event.getEntity())) event.setCancelled(true);
        }

        @EventHandler(priority = EventPriority.LOWEST)
        public void onDispenserShear(BlockShearEntityEvent event) {
            if (isMountHorse(event.getEntity())) event.setCancelled(true);
        }

        @EventHandler(priority = EventPriority.HIGHEST)
        public void onDeath(EntityDeathEvent event) {
            if (!isMountHorse(event.getEntity())) return;
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    /**
     * A saddle that steers the horse but draws nothing. Since 1.21.5 a saddle renders as equipment, which the
     * invisibility effect does not hide, so the horse's saddle and reins would show around the model. A horse counts
     * as saddled while the item can be equipped in its saddle slot, which needs no equipment model.
     */
    public static ItemStack unseenSaddle() {
        ItemStack saddle = new ItemStack(Material.SADDLE);
        if (VersionChecker.serverVersionOlderThan(21, 5)) return saddle;
        ItemMeta meta = saddle.getItemMeta();
        EquippableComponent equippable = meta.getEquippable();
        equippable.setSlot(EquipmentSlot.SADDLE);
        equippable.setModel(null);
        meta.setEquippable(equippable);
        saddle.setItemMeta(meta);
        return saddle;
    }
}
