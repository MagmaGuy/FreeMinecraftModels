package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.api.ModeledEntityHitboxContactEvent;
import com.magmaguy.freeminecraftmodels.api.ModeledEntityLeftClickEvent;
import com.magmaguy.freeminecraftmodels.api.ModeledEntityRightClickEvent;
import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.pets.interactions.PetSting;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.HorseJumpEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldSaveEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Routes clicks, damage, deaths, dismounts, removals, new chunks, world saves and player sessions to
 * {@link PetManager}.
 */
public final class PetListeners implements Listener {
    /**
     * Who an attack counts against: the creature that made it, or that shot the projectile, but the owner for an owned
     * pet's attack. Null when no creature is behind it, as for a dispenser's arrow.
     */
    private static UUID aggressor(PetManager manager, Entity damager) {
        Entity source = damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter
                ? shooter : damager;
        PetControl pet = manager.pet(source);
        if (pet != null && !pet.isWild()) return pet.ownerId();
        return source instanceof LivingEntity ? source.getUniqueId() : null;
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player player) return player;
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player) return player;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (!(event instanceof PlayerInteractAtEntityEvent)) click(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractAt(PlayerInteractAtEntityEvent event) {
        click(event);
    }

    /**
     * A right-click on a pet body. Whatever the manager makes of it, the vanilla mob underneath never gets the click:
     * an allay would pocket the food it was offered. A lead still goes through.
     */
    private static void click(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        PetManager manager = PetManager.get();
        if (manager == null) return;
        PetControl pet = manager.pet(event.getRightClicked());
        if (pet == null) return;
        boolean consumed = manager.interact(event.getPlayer(), pet);
        if (consumed || event.getPlayer().getInventory().getItemInMainHand().getType() != Material.LEAD) event.setCancelled(true);
    }

    /**
     * A right-click on the model itself, which hides the body from clients. A saddled pet's click never reaches
     * FreeMinecraftModels' own mount seating, which would seat a player holding a lead without handing the body over
     * from the pet's behaviors; the pet's own ride gesture does that.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onModelRightClick(ModeledEntityRightClickEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        Entity body = event.getEntity().getUnderlyingEntity();
        PetControl pet = body == null ? null : manager.pet(body);
        if (pet == null) return;
        boolean consumed = manager.interact(event.getPlayer(), pet);
        if (consumed || pet.modeled() != null && pet.modeled().isSteerableMount()) event.setCancelled(true);
    }

    /**
     * A left-click on a pet that cannot be hurt never becomes an attack. Cancelling only the damage still let FMM
     * swing at the body and flash the model red, which looked like hitting it.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onModelLeftClick(ModeledEntityLeftClickEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        Entity body = event.getEntity().getUnderlyingEntity();
        PetControl pet = body == null ? null : manager.pet(body);
        if (pet != null && protectedFrom(pet)) event.setCancelled(true);
    }

    /**
     * Owned pets are safe from everyone in COSMETIC mode, and from players, their owner included, when so configured.
     * Otherwise they are mortal, like tamed wolves.
     */
    private static boolean protectedFrom(PetControl pet) {
        if (pet.isWild()) return false;
        return PetsConfig.mode == PetsConfig.Mode.COSMETIC || PetsConfig.petsInvulnerableToPlayers;
    }

    /** A pet body's own healing (an allay's 2 health a second) never applies: pets heal as pets.yml says. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null || manager.pet(event.getEntity()) == null) return;
        EntityRegainHealthEvent.RegainReason reason = event.getRegainReason();
        if (reason == EntityRegainHealthEvent.RegainReason.REGEN || reason == EntityRegainHealthEvent.RegainReason.SATIATED)
            event.setCancelled(true);
    }

    /**
     * A ridden pet's rider only suffocates with their head in a block. Vanilla's test is wider than a diving pet's
     * body, so it also fires beside any wall that body swims against (see {@link PetRides#suffocates}).
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onRiderSuffocation(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.SUFFOCATION || !(event.getEntity() instanceof Player player))
            return;
        PetManager manager = PetManager.get();
        Entity vehicle = player.getVehicle();
        if (manager == null || vehicle == null) return;
        PetControl pet = manager.pet(vehicle);
        if (pet != null && manager.rides().isRidden(pet) && !PetRides.suffocates(player, vehicle)) event.setCancelled(true);
    }

    /** Damage that went through shows the pet's health display and holds back its own healing a while. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent event) {
        PetManager manager = PetManager.get();
        PetControl pet = manager == null ? null : manager.pet(event.getEntity());
        if (pet != null) manager.hurt(pet);
    }

    private static boolean burns(EntityDamageEvent.DamageCause cause) {
        return cause == EntityDamageEvent.DamageCause.FIRE || cause == EntityDamageEvent.DamageCause.FIRE_TICK
                || cause == EntityDamageEvent.DamageCause.LAVA;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        PetControl pet = manager.pet(event.getEntity());
        if (pet == null || pet.isWild()) return;
        // Cosmetic pets cannot be hurt at all, and do not burn: one already alight (see onCombust) is put out.
        if (PetsConfig.mode == PetsConfig.Mode.COSMETIC) {
            event.setCancelled(true);
            if (burns(event.getCause())) event.getEntity().setFireTicks(0);
            return;
        }
        if (!(event instanceof EntityDamageByEntityEvent byEntity)) return;
        Player attacker = attacker(byEntity.getDamager());
        if (attacker != null && protectedFrom(pet)) event.setCancelled(true);
    }

    /**
     * An attack that went through on a player, or on an owned pet: the victim's owner's pets defend against the
     * attacker for a while, as wolves do. That is a player, a mob or a wild pet, or the shooter of a projectile. An
     * owned pet's own sting counts as its owner attacking, so a fight between two players' pets draws both swarms in.
     * Whether PvP is on is the server's call: a cancelled attack never gets here. A player's hit on a wild pet is
     * remembered on that pet instead.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttacked(EntityDamageByEntityEvent event) {
        // A pet's own hit, if this is one, went through (see PetStrike).
        PetStrike.wentThrough(event.getDamager(), event.getEntity(), event.getFinalDamage());
        PetManager manager = PetManager.get();
        if (manager == null) return;
        // A creature an owned pet hurts, a mob it stung say, becomes one its owner's pets fight for a while, as a wolf
        // keeps at what it bit: they press in on it, within its reach, so the fight goes both ways. Players become
        // aggressors only by attacking, as before.
        PetControl hurter = manager.pet(event.getDamager());
        if (hurter != null && !hurter.isWild() && event.getEntity() instanceof LivingEntity hurt && !(hurt instanceof Player)) {
            PetControl hurtPet = manager.pet(hurt);
            if (hurtPet == null || !hurter.ownerId().equals(hurtPet.ownerId())) manager.attacked(hurter.ownerId(), hurt.getUniqueId());
        }
        Player attacker = attacker(event.getDamager());
        UUID aggressor = aggressor(manager, event.getDamager());
        if (aggressor == null) return;
        if (event.getEntity() instanceof Player victim) {
            manager.attacked(victim.getUniqueId(), aggressor);
            return;
        }
        PetControl pet = manager.pet(event.getEntity());
        if (pet == null) return;
        if (!pet.isWild()) manager.attacked(pet.ownerId(), aggressor);
        // A wild pet remembers the player who hurt it, for its retaliate module.
        else if (attacker != null) pet.hurtBy(attacker.getUniqueId(), PetManager.ticks());
    }

    /**
     * Pets target no one; their modules pick their foes. Mobs leave pets alone, as zombies leave wolves, but fight back
     * against one that hurt them or their kin, a pet defending its owner included, so pets are not unkillable in a fight.
     * Cosmetic pets, which cannot be hurt, are never a target.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTargeted(EntityTargetLivingEntityEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        if (manager.pet(event.getEntity()) != null) {
            event.setCancelled(true);
            return;
        }
        if (manager.pet(event.getTarget()) == null) return;
        EntityTargetEvent.TargetReason reason = event.getReason();
        boolean fightsBack = reason == EntityTargetEvent.TargetReason.TARGET_ATTACKED_ENTITY
                || reason == EntityTargetEvent.TargetReason.TARGET_ATTACKED_NEARBY_ENTITY;
        if (!fightsBack || PetsConfig.mode == PetsConfig.Mode.COSMETIC) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        PetControl pet = manager.pet(event.getEntity());
        if (pet == null) return;
        event.getDrops().clear();
        event.setDroppedExp(0);
        manager.bodyDied(pet);
    }

    /** Vanilla throws a rider off a horse once their eyes go under water; a ridden pet that dives takes them under. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.isSneaking()) return;
        PetManager manager = PetManager.get();
        if (manager == null) return;
        PetControl pet = manager.pet(event.getDismounted());
        if (pet != null && manager.rides().keepsUnderwaterRider(pet, player)) event.setCancelled(true);
    }

    /**
     * The rider of a horse body let go of the jump key: a ridden pet's jump, heard as its species' jump sound (see
     * {@link PetRides#jumpAsked}). Vanilla plays a horse's own jump sound straight after this event unless a plugin
     * cancelled it, so the pet's is played here, last of all, once every plugin has had its say: a jump another
     * plugin cancelled makes no sound, as on a horse.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRiddenJump(HorseJumpEvent event) {
        PetManager manager = PetManager.get();
        PetControl pet = manager == null ? null : manager.pet(event.getEntity());
        if (pet != null) manager.rides().jumpAsked(pet, event.getPower());
    }

    /** A pet's model touched a player: a wild pet remembers it for its sting module; no pet deals FMM's contact attack. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onModelContact(ModeledEntityHitboxContactEvent event) {
        PetSting.onContact(event);
    }

    /**
     * A ridden pet's body is a tamed horse, whose rider could open its inventory and take the saddle that only lets
     * them steer; the pet's real saddle is on its record. Pet bodies keep their inventories shut.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryOpen(org.bukkit.event.inventory.InventoryOpenEvent event) {
        if (event.getInventory().getHolder() instanceof Entity holder && PetManager.isPetBody(holder))
            event.setCancelled(true);
    }

    /** Observe the final spawn decision. The manager waits until the animal is actually in the world. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.wildSpawner.spawned(event.getEntity(), event.getSpawnReason());
    }

    /** Pet bodies are never saved, but a crash can leave one in a chunk; nothing would drive or show it. */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        PetManager manager = PetManager.get();
        for (Entity entity : event.getEntities())
            if (PetManager.isPetBody(entity) && (manager == null || manager.pet(entity) == null)) entity.remove();
        if (manager != null) manager.wildSpawner.entitiesLoaded(event.getChunk());
    }

    /** Track new chunks before other load listeners can add animals. Only returning chunks have saved pets. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChunkLoad(ChunkLoadEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        if (event.isNewChunk()) manager.wildSpawner.generated(event.getChunk());
        else manager.chunkLoaded(event.getChunk());
    }

    /** A chunk unloading keeps its wild pets in its persistent data, saved with it. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.chunkUnloading(event.getChunk());
    }

    /** A live wild pet another plugin removed stays gone; one whose chunk stopped ticking waits to come back. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onRemove(EntityRemoveEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null && event.getCause() == EntityRemoveEvent.Cause.PLUGIN) manager.bodyRemovedByPlugin(event.getEntity());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldLoad(WorldLoadEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.worldLoaded(event.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldSave(WorldSaveEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.saveWild(event.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.playerJoined(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        PetManager manager = PetManager.get();
        if (manager != null) manager.playerLeft(event.getPlayer());
    }

    /**
     * The watchdog brings equipped pets to the new world; the bodies the owner had when they left go a tick later, but
     * for pets told to stay, which keep their spot. Not now: a player riding a pet through a portal gets this event
     * from inside the body's own trip, which moves its rider first and then copies the body into the new world without
     * checking that it was removed meanwhile. A body removed here has its Paper scheduler retired, the copy carries
     * that scheduler, and the server crashes with "Already retired" when the copy's chunk unloads.
     * <p>
     * Only those bodies go, picked now, not every body the owner has a tick later: the watchdog may have brought a
     * pet back beside them in between, under a new control, and despawning that would make it blink. A body that
     * crossed with its rider is still one of them and goes too, though it arrived in the owner's world: its Mind let
     * go of it when it left its world and its model stayed behind, so it is a bare mob under the rider. Removing it
     * once the trip is over retires its scheduler once, and the watchdog brings a whole pet back beside the owner.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        PetManager manager = PetManager.get();
        if (manager == null) return;
        List<PetControl> left = new ArrayList<>();
        for (PetControl control : manager.pets())
            if (control.isOwnedBy(event.getPlayer()) && !control.isStaying()) left.add(control);
        if (left.isEmpty()) return;
        Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
            PetManager now = PetManager.get();
            if (now == null) return;
            // The watchdog may have despawned one already, if its body stayed in the old world.
            Collection<PetControl> live = now.pets();
            for (PetControl control : left)
                if (live.contains(control)) now.despawn(control);
        });
    }

    /**
     * A pet body never takes a portal by itself: its Mind lets go of a body that leaves its world, so it would arrive
     * there as a bare mob. The watchdog brings owned pets after their owner instead. A body carrying its rider still
     * goes, with them.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (PetManager.isPetBody(event.getEntity()) && event.getEntity().isEmpty()) event.setCancelled(true);
    }

    /** A pet nobody can hurt does not burn either: cancelled lava and fire damage still left it alight. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        PetManager manager = PetManager.get();
        PetControl pet = manager == null ? null : manager.pet(event.getEntity());
        if (pet != null && !pet.isWild() && PetsConfig.mode == PetsConfig.Mode.COSMETIC) event.setCancelled(true);
    }
}
