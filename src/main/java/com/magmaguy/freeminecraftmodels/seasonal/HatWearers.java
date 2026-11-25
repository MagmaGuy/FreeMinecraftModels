package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.customentity.core.RegisterModelEntity;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Decides which vanilla mobs wear a Christmas hat, from December 1st to January 1st, and hands each one to the hat
 * styles that can draw it.
 *
 * <p>Once a second every living mob someone can see is checked: it wears a hat when the vanilla head table fits one
 * to its head (see {@link VanillaHeads}), its type is not excluded, it is visible, it wears nothing on its head, it is
 * no NPC and no model of FMM's own. Players and armor stands never do. A mob that stops qualifying, dies, is removed
 * or is seen by nobody takes its hat off. Death, removal and turning invisible take it off at once, since the client
 * would otherwise draw a hat for up to a second over nothing.
 *
 * <p>The same check switches hats on and off: outside the season, or with the config's switches off, every hat comes
 * off, and the next check in season puts them back.
 *
 * <p>A {@link Style} draws hats one way, for the viewers and mobs it can serve. Each wearer is worn by every style
 * that dresses it; a style that needs moving every tick says so and is ticked with only its own wearers.
 */
public final class HatWearers {
    private static final long SWEEP_PERIOD = 20L;
    private static final List<Style> STYLES = List.of(new HeadSlotHats(), new DisplayHats(), new BedrockHats());

    private static final Map<UUID, Wearer> wearers = new HashMap<>();
    /** The styles that started when hats last switched on; empty while hats are off. */
    private static final List<Style> running = new ArrayList<>();
    private static boolean on;
    private static BukkitTask sweep;
    private static BukkitTask tick;
    private static Listener events;

    private HatWearers() {
    }

    /**
     * One way of drawing the hat. Calls come on the main thread: {@link #start()} when hats switch on, then
     * {@link #wear} and {@link #unwear} for each wearer it {@link #dresses}, {@link #tick} every tick for those
     * wearers when {@link #ticks()}, and {@link #stop()} when hats switch off, after every wearer has been unworn.
     */
    interface Style {
        /** Gets ready to draw hats; false when it cannot now, so it dresses no one until hats switch on again. */
        boolean start();

        /** Whether this style draws a hat on the wearer. */
        boolean dresses(Wearer wearer);

        void wear(Wearer wearer);

        void unwear(Wearer wearer);

        /** Whether the style moves its hats every tick. */
        default boolean ticks() {
            return false;
        }

        /** Moves the wearer's hat; called every tick for each wearer this style wears, only when {@link #ticks()}. */
        default void tick(Wearer wearer) {
        }

        void stop();
    }

    /** A mob wearing the hat: the entity, its id as packets name it, its fitted heads and the styles drawing it. */
    static final class Wearer {
        private final LivingEntity entity;
        private final int entityId;
        private final List<VanillaHeads.Head> heads;
        private final List<Style> styles;

        private Wearer(LivingEntity entity, List<VanillaHeads.Head> heads, List<Style> styles) {
            this.entity = entity;
            this.entityId = entity.getEntityId();
            this.heads = heads;
            this.styles = styles;
        }

        LivingEntity entity() {
            return entity;
        }

        int entityId() {
            return entityId;
        }

        List<VanillaHeads.Head> heads() {
            return heads;
        }

        private boolean ticks() {
            for (Style style : styles) if (style.ticks()) return true;
            return false;
        }
    }

    /** Starts checking mobs and listening for the events that take a hat off at once. Once per enable or reload. */
    public static void start(Plugin plugin) {
        shutdown();
        events = new Events();
        Bukkit.getPluginManager().registerEvents(events, plugin);
        sweep = Bukkit.getScheduler().runTaskTimer(plugin, HatWearers::sweep, SWEEP_PERIOD, SWEEP_PERIOD);
        tick = Bukkit.getScheduler().runTaskTimer(plugin, HatWearers::tick, 1L, 1L);
    }

    /** Takes every hat off and stops checking. Safe to call when never started. */
    public static void shutdown() {
        if (sweep != null) sweep.cancel();
        sweep = null;
        if (tick != null) tick.cancel();
        tick = null;
        if (events != null) HandlerList.unregisterAll(events);
        events = null;
        switchOff();
    }

    private static boolean enabled() {
        return DefaultConfig.christmasHats && DefaultConfig.christmasHatsVanillaMobs
                && ChristmasHats.inSeason(ChristmasHats.today());
    }

    private static void switchOn() {
        on = true;
        for (Style style : STYLES) if (style.start()) running.add(style);
    }

    private static void switchOff() {
        for (Wearer wearer : new ArrayList<>(wearers.values())) undress(wearer);
        wearers.clear();
        for (Style style : running) style.stop();
        running.clear();
        on = false;
    }

    private static void sweep() {
        if (!enabled()) {
            if (on) switchOff();
            return;
        }
        if (!on) switchOn();
        if (running.isEmpty()) return;

        Set<UUID> kept = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            for (LivingEntity entity : world.getLivingEntities()) {
                List<VanillaHeads.Head> heads = heads(entity);
                if (heads == null) continue;
                UUID id = entity.getUniqueId();
                Wearer current = wearers.get(id);
                // The same mob with the same heads keeps its hat; a mob grown up or loaded again is dressed anew.
                if (current != null && current.entity == entity && current.entityId == entity.getEntityId()
                        && current.heads == heads) {
                    kept.add(id);
                    continue;
                }
                if (current != null) undress(wearers.remove(id));
                if (dress(entity, heads)) kept.add(id);
            }
        }
        for (Wearer wearer : new ArrayList<>(wearers.values()))
            if (!kept.contains(wearer.entity.getUniqueId())) undress(wearers.remove(wearer.entity.getUniqueId()));
    }

    /** Moves the hats of the styles that need it; touches no wearer whose styles all stand still. */
    private static void tick() {
        if (wearers.isEmpty()) return;
        boolean anyTicks = false;
        for (Style style : running) anyTicks |= style.ticks();
        if (!anyTicks) return;
        for (Wearer wearer : wearers.values()) {
            if (!wearer.ticks()) continue;
            if (!wearer.entity.isValid()) continue;
            for (Style style : wearer.styles) if (style.ticks()) style.tick(wearer);
        }
    }

    /** The heads the mob wears a hat on, or null when it wears none now. */
    private static List<VanillaHeads.Head> heads(LivingEntity entity) {
        if (entity instanceof Player || entity instanceof ArmorStand) return null;
        if (!entity.isValid() || entity.isDead()) return null;
        if (DefaultConfig.christmasHatsExcludedEntityTypes.contains(entity.getType().name())) return null;
        List<VanillaHeads.Head> heads = VanillaHeads.of(entity);
        if (heads.isEmpty()) return null;
        EntityEquipment equipment = entity.getEquipment();
        if (equipment != null) {
            ItemStack helmet = equipment.getHelmet();
            if (helmet != null && !helmet.getType().isAir()) return null;
        }
        if (entity.isInvisible() || entity.hasPotionEffect(PotionEffectType.INVISIBILITY)) return null;
        if (entity.hasMetadata("NPC")) return null;
        if (ModeledEntity.getModeledEntity(entity) != null || RegisterModelEntity.isModelEntity(entity)) return null;
        if (entity.getTrackedBy().isEmpty()) return null;
        return heads;
    }

    /** Puts the hat on with every running style that dresses the mob; false when none does. */
    private static boolean dress(LivingEntity entity, List<VanillaHeads.Head> heads) {
        Wearer probe = new Wearer(entity, heads, List.of());
        List<Style> styles = new ArrayList<>();
        for (Style style : running) if (style.dresses(probe)) styles.add(style);
        if (styles.isEmpty()) return false;
        Wearer wearer = new Wearer(entity, heads, List.copyOf(styles));
        wearers.put(entity.getUniqueId(), wearer);
        for (Style style : wearer.styles) style.wear(wearer);
        return true;
    }

    private static void undress(Wearer wearer) {
        if (wearer == null) return;
        for (Style style : wearer.styles) style.unwear(wearer);
    }

    /** Takes the entity's hat off now, if it wears one. */
    private static void takeOff(Entity entity) {
        if (!Bukkit.isPrimaryThread()) return; // The next check takes it off.
        Wearer wearer = wearers.get(entity.getUniqueId());
        if (wearer == null || wearer.entity != entity) return;
        undress(wearers.remove(entity.getUniqueId()));
    }

    /** Takes a hat off the moment its mob dies, leaves the world or turns invisible. */
    private static final class Events implements Listener {
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onDeath(EntityDeathEvent event) {
            takeOff(event.getEntity());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onRemove(EntityRemoveEvent event) {
            takeOff(event.getEntity());
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onPotion(EntityPotionEffectEvent event) {
            if (event.getNewEffect() == null) return;
            if (!PotionEffectType.INVISIBILITY.equals(event.getModifiedType())) return;
            takeOff(event.getEntity());
        }
    }
}
