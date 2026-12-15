package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.customentity.core.RegisterModelEntity;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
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
 * <p>Once a second every living mob is checked: it wears a hat when the vanilla head table fits one to its head (see
 * {@link VanillaHeads}), its type is not excluded, it is visible, it wears nothing on its head, it is no NPC and no
 * model of FMM's own. Players and armor stands never do. A mob that stops qualifying, dies or is removed takes its hat
 * off. Death, removal and turning invisible take it off at once, since the client would otherwise draw a hat for up
 * to a second over nothing. A mob wears its hat whether anyone sees it or not, so a player who starts seeing it gets
 * the hat with the mob rather than up to a second later.
 *
 * <p>The same check switches hats on and off: outside the season, or with the config's switches off, every hat comes
 * off, and the next check in season puts them back.
 *
 * <p>A {@link Style} draws hats one way, for the viewers and mobs it can serve. Each wearer is worn by every style
 * that dresses it; a style that needs moving every tick says so and is ticked with only its own wearers. Every
 * {@value #VIEWER_PERIOD} ticks each such wearer's styles compare their viewers with the players tracking the mob,
 * the wearers spread over those ticks; in between, a wearer nobody tracks is skipped, so mobs no one sees cost next to
 * nothing. A style that fails on one wearer is logged once and leaves the other wearers and styles be.
 */
public final class HatWearers {
    /**
     * The entity metadata key a mob carries while it wears the hat in its head slot. Its value, read with
     * {@code asDouble()}, is how far the hat stands above the top of the mob's head, in blocks at the mob's normal
     * size (multiply by its scale). Other plugins read it to keep what they draw above the head, such as a
     * nameplate, clear of the hat; the key is theirs to copy, so they need not link against this plugin.
     */
    public static final String HAT_RISE_METADATA = "freeminecraftmodels_hat_rise";
    // EliteMobs tags NPCs before spawn. Their visible disguise can have a different head from the carrier.
    private static final NamespacedKey ELITEMOBS_NPC = NamespacedKey.fromString("elitemobs:npcentity");
    private static final long SWEEP_PERIOD = 20L;
    /** How often, in ticks, each wearer's viewers are compared with the players tracking the mob. */
    static final int VIEWER_PERIOD = 4;
    private static final List<Style> STYLES = List.of(new HeadSlotHats(), new DisplayHats(), new BedrockHats());

    private static final Map<UUID, Wearer> wearers = new HashMap<>();
    /** The wearers drawn by a style that ticks, the only ones the per-tick pass visits. */
    private static final Map<UUID, Wearer> ticking = new HashMap<>();
    /** The styles that started when hats last switched on; empty while hats are off. */
    private static final List<Style> running = new ArrayList<>();
    /** Failures already logged, by cause, so a failing mob or style is reported once rather than every second. */
    private static final Set<String> reported = new HashSet<>();
    private static boolean on;
    private static BukkitTask sweep;
    private static BukkitTask tick;
    private static Listener events;
    /** Counts ticks, so each wearer compares its viewers on its own tick of every {@link #VIEWER_PERIOD}. */
    private static long ticks;
    /** Counts ticks and checks alike, so a wearer's stance and trackers are read once in each. */
    private static long pass;
    /** The viewer tick the next wearer dressed gets, so wearers spread over the period. */
    private static int nextPhase;

    private HatWearers() {
    }

    /**
     * One way of drawing the hat. Calls come on the main thread: {@link #start()} when hats switch on, then
     * {@link #wear} and {@link #unwear} for each wearer it {@link #dresses}, {@link #tick} for those wearers when
     * {@link #ticks()}, and {@link #stop()} when hats switch off, after every wearer has been unworn. A call that
     * throws is logged and skipped; a wearer whose {@link #wear} threw is unworn by that style and not drawn by it.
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

        /**
         * Moves the wearer's hat, only when {@link #ticks()}: called every tick while anyone tracks the mob, and while
         * no one does, on the ticks its viewers are due to be compared ({@link Wearer#viewersDue()}). A new viewer
         * gets the hat where the head is that tick.
         */
        default void tick(Wearer wearer) {
        }

        void stop();
    }

    /**
     * A mob wearing the hat: the entity, its id as packets name it, its fitted heads and the styles drawing it, with
     * how it stands and who tracks it, each read at most once a pass and shared by its styles.
     */
    static final class Wearer {
        private final LivingEntity entity;
        private final int entityId;
        private final List<VanillaHeads.Head> heads;
        private List<Style> styles = List.of();
        /** Which tick of every {@link #VIEWER_PERIOD} this wearer's viewers are compared on. */
        private final int phase;
        private HatPose.Stance stance;
        private long stancePass = -1;
        /** A wolf's interest when last read, and the tick it was read on; none read yet at -1. */
        private float interest;
        private long interestTick = -1;
        private Collection<? extends Player> trackers;
        private long trackersPass = -1;
        /** Whether anyone tracked the mob when last asked; until asked, taken to be so. */
        private boolean watched = true;

        private Wearer(LivingEntity entity, List<VanillaHeads.Head> heads, int phase) {
            this.entity = entity;
            this.entityId = entity.getEntityId();
            this.heads = heads;
            this.phase = phase;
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

        /** How the mob stands now. */
        HatPose.Stance stance() {
            if (stancePass != pass) {
                interest = HatPose.Stance.interest(entity, interest, interestTick < 0 ? Long.MAX_VALUE : ticks - interestTick);
                interestTick = ticks;
                stance = HatPose.Stance.of(entity, interest);
                stancePass = pass;
            }
            return stance;
        }

        /** The players tracking the mob now. */
        Collection<? extends Player> trackedBy() {
            if (trackersPass != pass) {
                trackers = entity.getTrackedBy();
                trackersPass = pass;
                watched = !trackers.isEmpty();
            }
            return trackers;
        }

        /** Whether this tick is the one of every {@link #VIEWER_PERIOD} on which this wearer's viewers are compared. */
        boolean viewersDue() {
            return (ticks + phase) % VIEWER_PERIOD == 0;
        }

        private boolean ticks() {
            for (Style style : styles) if (style.ticks()) return true;
            return false;
        }
    }

    /** Starts checking mobs and listening for the events that take a hat off at once. Once per enable or reload. */
    public static void start(Plugin plugin) {
        shutdown();
        reported.clear();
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
        for (Style style : STYLES) {
            try {
                if (style.start()) running.add(style);
            } catch (RuntimeException | LinkageError failure) {
                report(style, "start", failure);
            }
        }
    }

    private static void switchOff() {
        for (Wearer wearer : new ArrayList<>(wearers.values())) undress(wearer);
        wearers.clear();
        ticking.clear();
        for (Style style : running) {
            try {
                style.stop();
            } catch (RuntimeException | LinkageError failure) {
                report(style, "stop", failure);
            }
        }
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
        pass++;

        Set<UUID> kept = new HashSet<>();
        for (World world : Bukkit.getWorlds()) {
            for (LivingEntity entity : world.getLivingEntities()) {
                // A mob that cannot be read leaves the rest of the check be; it is not kept, so its hat comes off below.
                try {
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
                    if (current != null) remove(id);
                    if (dress(entity, heads)) kept.add(id);
                } catch (RuntimeException | LinkageError failure) {
                    report(null, "check " + entity.getType().name(), failure);
                }
            }
        }
        for (Wearer wearer : new ArrayList<>(wearers.values()))
            if (!kept.contains(wearer.entity.getUniqueId())) remove(wearer.entity.getUniqueId());
    }

    /**
     * Moves the hats of the styles that need it. Visits only the wearers of a style that ticks, and of those, a mob
     * nobody tracked when last asked only on the ticks its viewers are due.
     */
    private static void tick() {
        ticks++;
        if (ticking.isEmpty()) return;
        pass++;
        for (Wearer wearer : ticking.values()) {
            if (!wearer.watched && !wearer.viewersDue()) continue;
            if (!wearer.entity.isValid()) continue;
            for (Style style : wearer.styles) {
                if (!style.ticks()) continue;
                try {
                    style.tick(wearer);
                } catch (RuntimeException | LinkageError failure) {
                    report(style, "tick", failure);
                }
            }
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
        if (entity.hasMetadata("NPC") || entity.getPersistentDataContainer().has(ELITEMOBS_NPC, PersistentDataType.STRING))
            return null;
        if (ModeledEntity.getModeledEntity(entity) != null || RegisterModelEntity.isModelEntity(entity)) return null;
        return heads;
    }

    /**
     * Puts the hat on with every running style that dresses the mob; false when none does. A style that fails to
     * put it on takes back what it did and does not draw this wearer.
     */
    private static boolean dress(LivingEntity entity, List<VanillaHeads.Head> heads) {
        Wearer wearer = new Wearer(entity, heads, nextPhase);
        List<Style> styles = new ArrayList<>();
        for (Style style : running) {
            try {
                if (style.dresses(wearer)) styles.add(style);
            } catch (RuntimeException | LinkageError failure) {
                report(style, "check", failure);
            }
        }
        List<Style> worn = new ArrayList<>();
        for (Style style : styles) {
            try {
                style.wear(wearer);
                worn.add(style);
            } catch (RuntimeException | LinkageError failure) {
                report(style, "wear", failure);
                unwear(style, wearer);
            }
        }
        if (worn.isEmpty()) return false;
        wearer.styles = List.copyOf(worn);
        nextPhase = (nextPhase + 1) % VIEWER_PERIOD;
        UUID id = entity.getUniqueId();
        wearers.put(id, wearer);
        if (wearer.ticks()) ticking.put(id, wearer);
        return true;
    }

    /** Takes the hat off the mob with this id and forgets it. */
    private static void remove(UUID id) {
        ticking.remove(id);
        undress(wearers.remove(id));
    }

    private static void undress(Wearer wearer) {
        if (wearer == null) return;
        for (Style style : wearer.styles) unwear(style, wearer);
    }

    private static void unwear(Style style, Wearer wearer) {
        try {
            style.unwear(wearer);
        } catch (RuntimeException | LinkageError failure) {
            report(style, "unwear", failure);
        }
    }

    /**
     * Logs a failure the first time its cause comes up, the kind of failure and where it was thrown; a broken mob or
     * style would otherwise log every second.
     */
    private static void report(Style style, String action, Throwable failure) {
        StackTraceElement[] trace = failure.getStackTrace();
        String where = trace.length == 0 ? "" : trace[0].toString();
        String doing = (style == null ? "" : style.getClass().getSimpleName() + " ") + action;
        if (!reported.add(doing + " " + failure.getClass().getName() + " " + where)) return;
        Logger.warn("A vanilla mob's Christmas hat failed (" + doing + "), so it may go bare: " + failure
                + (where.isEmpty() ? "" : " at " + where));
    }

    /** Takes the entity's hat off now, if it wears one. */
    private static void takeOff(Entity entity) {
        if (!Bukkit.isPrimaryThread()) return; // The next check takes it off.
        Wearer wearer = wearers.get(entity.getUniqueId());
        if (wearer == null || wearer.entity != entity) return;
        remove(entity.getUniqueId());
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
