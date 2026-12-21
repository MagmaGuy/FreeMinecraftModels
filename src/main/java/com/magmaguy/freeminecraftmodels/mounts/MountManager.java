package com.magmaguy.freeminecraftmodels.mounts;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.api.MountSummonEvent;
import com.magmaguy.freeminecraftmodels.commands.MountCommand;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.customentity.DynamicEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

import java.util.*;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

public final class MountManager implements Listener {
    private static final Map<UUID, Ride> rides = new HashMap<>();
    private static final Map<UUID, Long> cooldowns = new HashMap<>();
    private static PlayerContent config;

    private static final class Ride {
        final Player rider;
        final MountRegistry.Mount mount;
        final boolean admin;
        Horse horse;
        DynamicEntity model;
        boolean boarding;
        boolean seated;

        Ride(Player rider, MountRegistry.Mount mount, boolean admin) {
            this.rider = rider;
            this.mount = mount;
            this.admin = admin;
        }

        boolean current() { return rides.get(rider.getUniqueId()) == this; }

        boolean permitted() {
            return current() && rider.isOnline() && !rider.isDead() && config != null
                    && FileModelConverter.containsModel(mount.id())
                    && (admin ? rider.hasPermission("freeminecraftmodels.*")
                    : mount.allowed(rider)
                    && rider.getGameMode() != GameMode.SPECTATOR);
        }

        void end() {
            if (!rides.remove(rider.getUniqueId(), this)) return;
            if (model != null && !model.isRemoved()) model.remove();
            else if (horse != null && horse.isValid()) horse.remove();
        }

        void seat() {
            if (!current()) return;
            try {
                if (!permitted() || !horse.isValid() || model.isRemoved() || rider.isInsideVehicle()
                        || rider.getWorld() != horse.getWorld()
                        || rider.getLocation().distanceSquared(horse.getLocation()) > 4) return;
                var points = model.getMountPointManager();
                if (mount.seatHeight() != null) model.liftSaddleToHeight(mount.seatHeight());
                else if (points != null && points.hasMountPoints()) model.liftSaddleTo(points.getSeats().getFirst().getBone());
                if (!admin && (!grounded(rider) || !room(horse, rider))) return;
                boarding = true;
                if (!model.seatSteeringRider(rider) || !current() || rider.getVehicle() != horse
                        || horse.getPassengers().isEmpty() || horse.getPassengers().getFirst() != rider) return;
                seated = true;
                if (!admin) cooldowns.put(rider.getUniqueId(), System.nanoTime() + config.cooldownSeconds() * 1_000_000_000L);
            } finally {
                boarding = false;
                if (!seated && current()) {
                    end();
                    rider.sendMessage(text("mountBlocked"));
                }
            }
        }
    }

    public static void initialize(PlayerContent content) { config = content; }

    public static void shutdown() {
        config = null;
        List.copyOf(rides.values()).forEach(Ride::end);
        cooldowns.clear();
        MountRegistry.clear();
    }

    public static void tick() {
        cooldowns.values().removeIf(until -> until <= System.nanoTime());
        for (Ride ride : List.copyOf(rides.values()))
            if (!ride.permitted() || ride.seated && (ride.rider.getVehicle() != ride.horse
                    || !ride.horse.isValid() || ride.model.isRemoved())) ride.end();
    }

    public static boolean riding(Player player, String id) {
        Ride ride = rides.get(player.getUniqueId());
        return ride != null && ride.mount.id().equals(id);
    }

    public static boolean active(Player player) { return rides.containsKey(player.getUniqueId()); }

    public static void dismiss(Player player) {
        Ride ride = rides.get(player.getUniqueId());
        if (ride != null) ride.end();
    }

    public static int remaining(Player player) {
        if (player.hasPermission("freeminecraftmodels.mounts.bypasscooldown")) return 0;
        Long until = cooldowns.get(player.getUniqueId());
        return until == null ? 0 : (int) Math.ceil(Math.max(0, until - System.nanoTime()) / 1e9);
    }

    public static void summon(Player player, MountRegistry.Mount mount) {
        if (mount == null || !mount.allowed(player)) {
            player.sendMessage(text("unavailable"));
            return;
        }
        int seconds = remaining(player);
        if (seconds > 0) {
            player.sendMessage(text("cooldown", "$seconds", seconds));
            return;
        }
        spawn(new Ride(player, mount, false));
    }

    public static void admin(Player player, String id, double scale) {
        spawn(new Ride(player, new MountRegistry.Mount(id, id, Material.SADDLE, "", scale, 0.3, 0.7, null), true));
    }

    private static boolean grounded(Player player) {
        return !player.isFlying() && !player.isGliding() && !player.isSwimming() && player.isOnGround()
                && !player.getLocation().getBlock().isLiquid();
    }

    private static boolean room(Horse horse, Player rider) {
        World world = horse.getWorld();
        BoundingBox box = horse.getBoundingBox().clone().expand(0, 0, 0, 0, rider.getHeight(), 0);
        if (box.getMinY() < world.getMinHeight() || box.getMaxY() > world.getMaxHeight()
                || !world.getWorldBorder().isInside(box.getMin().toLocation(world))
                || !world.getWorldBorder().isInside(box.getMax().toLocation(world))) return false;
        for (int x = (int) Math.floor(box.getMinX()); x < box.getMaxX(); x++)
            for (int z = (int) Math.floor(box.getMinZ()); z < box.getMaxZ(); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
                for (int y = (int) Math.floor(box.getMinY()); y < box.getMaxY(); y++) {
                    var block = world.getBlockAt(x, y, z);
                    if (!block.isPassable() && block.getBoundingBox().overlaps(box)) return false;
                }
            }
        return true;
    }

    private static void spawn(Ride ride) {
        Player player = ride.rider;
        if (player.isInsideVehicle() || rides.putIfAbsent(player.getUniqueId(), ride) != null) {
            player.sendMessage(text("alreadyRiding"));
            return;
        }
        boolean pending = false;
        try {
            if (!ride.permitted() || !ride.admin && !grounded(player)) return;
            var mount = ride.mount;
            var event = new MountSummonEvent(player, mount.id());
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled() || !ride.permitted()) return;
            ride.horse = player.getWorld().spawn(player.getLocation(), Horse.class, horse -> {
                horse.setTamed(true);
                horse.setOwner(player);
                horse.setAdult();
                horse.setPersistent(false);
                horse.setSilent(true);
                horse.setRemoveWhenFarAway(false);
                horse.getPersistentDataContainer().set(MountCommand.MOUNT_KEY, PersistentDataType.BYTE, (byte) 1);
                horse.getInventory().setSaddle(MountCommand.unseenSaddle());
                horse.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(mount.speed());
                horse.getAttribute(Attribute.JUMP_STRENGTH).setBaseValue(mount.jump());
                horse.getAttribute(Attribute.SCALE).setBaseValue(mount.scale());
            });
            if (!ride.horse.isValid() || !ride.current()) return;
            ride.model = DynamicEntity.createWithInvisibility(mount.id(), ride.horse);
            if (ride.model == null) return;
            ride.model.setDamagesOnContact(false);
            ride.model.setRightClickCallback((ignored, entity) -> {});
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, ride::seat);
            pending = true;
        } catch (RuntimeException failure) {
            Logger.warn("Cannot summon " + ride.mount.id() + ": " + failure.getMessage());
        } finally {
            if (!pending) {
                if (ride.current()) ride.end();
                else if (ride.horse != null) ride.horse.remove();
                player.sendMessage(text("mountBlocked"));
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void enter(EntityMountEvent event) {
        if (!MountCommand.isMountHorse(event.getMount())) return;
        Ride ride = rides.get(event.getEntity().getUniqueId());
        if (ride == null || ride.horse != event.getMount() || !ride.boarding) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void interact(PlayerInteractEntityEvent event) {
        if (MountCommand.isMountHorse(event.getRightClicked())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void leash(PlayerLeashEntityEvent event) {
        if (MountCommand.isMountHorse(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dismount(EntityDismountEvent event) {
        Ride ride = rides.get(event.getEntity().getUniqueId());
        if (ride == null || ride.horse != event.getDismounted()) return;
        Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
            if (ride.rider.getVehicle() != ride.horse) ride.end();
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        Ride ride = rides.get(event.getPlayer().getUniqueId());
        if (ride == null) return;
        // Spigot can report a rotation correction as a teleport inside addPassenger, particularly with Geyser.
        Location from = event.getFrom(), to = event.getTo();
        if (ride.boarding && ride.rider.getVehicle() == ride.horse
                && event.getCause() == PlayerTeleportEvent.TeleportCause.UNKNOWN
                && to != null && from.getWorld() == to.getWorld() && from.distanceSquared(to) == 0) return;
        ride.end();
    }
    @EventHandler public void quit(PlayerQuitEvent event) { dismiss(event.getPlayer()); }
    @EventHandler public void world(PlayerChangedWorldEvent event) { dismiss(event.getPlayer()); }
    @EventHandler public void death(PlayerDeathEvent event) { dismiss(event.getEntity()); }
}
