package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.PacketModelEntity;
import com.magmaguy.easyminecraftgoals.internal.PacketNameTagTeams;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The hat on the head of every vanilla mob whose head draws no helmet, for Java viewers: cows, wolves, spiders, the
 * wither and the like.
 *
 * <p>Each head wears one item display of the hat item, {@value HatItemModels#ITEM_MODEL}, that exists only in the
 * packets its viewers get. Its viewers are the Java players tracking the mob; Bedrock players never see it. Every tick
 * someone sees it, the display follows the head as the client draws it: the mob's position and body yaw place the
 * model, its head yaw and pitch turn the head, and the mob's size scales both. A pose goes out only when one of those
 * changed, and only its changed parts. While no one sees it, the display stands still, and it is put where the head
 * is the moment someone starts seeing it.
 *
 * <h2>Riding</h2>
 * The display rides the mob as a passenger only its viewers know of, so their client carries it along from the same
 * smoothed position it draws the mob at: the hat cannot trail a walking, jumping or falling mob. The server's own
 * passengers keep their places (MagmaCore merges the display into every passenger list it sends), and a named mob
 * keeps its name tag, which the client hides on any mob carrying a passenger, through a team only that viewer's client
 * holds ({@link PacketNameTagTeams}). The display then carries the head's offset from the mob's seat in its
 * translation, so only a turn of the body or head sends anything. Mobs that move their seat in ways the server cannot
 * tell the client's from ({@link #SEAT_MOVERS}), and servers whose MagmaCore cannot give the seat, get the hat moved
 * by teleports to the head instead, gliding over {@value #TELEPORT_TICKS} ticks as the client glides the mob.
 *
 * <h2>Where the hat is drawn</h2>
 * {@link HatPose} gives the brim anchor p and the hat's turn H for the head's Java numbers, at the size k the Java
 * renderer draws it. In the world, with Y = Ry(180 - bodyYaw):
 * <pre>
 * hat position = mob position + Y p k / 16
 * display left rotation = Y · H · Ry(180),  scale = placement scale · k
 * </pre>
 * A riding display stands on the seat and is translated by the hat position less the seat; a teleported one stands on
 * the hat position with no translation. The display stands at yaw and pitch 0, so its own orientation is none. Its
 * transformation is translation · left rotation · scale, and the item display renderer turns the item half a turn
 * about y before drawing it; the item model holds the hat in the Blockbench frame with its brim anchor on the
 * display's origin (see {@link HatItemModels}). The trailing Ry(180) undoes that half turn: it commutes with the
 * per-axis scale, so the hat is scaled in its own frame and then turned by Y · H, as on a model.
 */
final class DisplayHats implements HatWearers.Style {
    /** Ticks viewers take to glide a teleported display to a new position, as they glide the mob. */
    private static final int TELEPORT_TICKS = 3;
    /** Ticks viewers take to glide the display to a new turn, offset and size. */
    private static final int TURN_TICKS = 2;
    /**
     * Mobs whose client moves the seat by more than the seat the server reports: a camel seats its riders by how many
     * it carries, which the hat would count too, and llamas and striders shift it with state of their own. Each name
     * is matched against the entity type, so a type an older server lacks costs nothing.
     */
    private static final Set<String> SEAT_MOVERS = Set.of("CAMEL", "CAMEL_HUSK", "LLAMA", "TRADER_LLAMA", "STRIDER");

    private final Map<HatWearers.Wearer, Dressed> dressed = new HashMap<>();
    /** Whether each online player plays on Bedrock; a player object lasts one session, so a rejoin asks again. */
    private final Map<Player, Boolean> bedrock = new WeakHashMap<>();

    /** The displays of one wearer, one per head, the viewers they show to and the stance they were last posed for. */
    private static final class Dressed {
        final List<Worn> worn = new ArrayList<>();
        final Set<UUID> viewers = new HashSet<>();
        /** The mob the displays ride, or null when they are teleported to the head. */
        LivingEntity vehicle;
        /** The viewers whose client holds the name tag team this hat put the mob on. */
        final Set<UUID> keptNames = new HashSet<>();
        HatPose.Stance posed;
    }

    /** One head's display, and the place, translation, turn and scale it last carried. */
    private static final class Worn {
        final VanillaHeads.Head head;
        final PacketModelEntity display;
        double x = Double.NaN, y, z;
        final Vector3f translation = new Vector3f();
        final Quaternionf turn = new Quaternionf();
        final Vector3f scale = new Vector3f();
        boolean transformed;

        Worn(VanillaHeads.Head head, PacketModelEntity display) {
            this.head = head;
            this.display = display;
        }
    }

    @Override
    public boolean start() {
        // Without the item in the pack, Java clients would draw the bare item the display carries.
        return HatItemModels.written() && NMSManager.getAdapter() != null;
    }

    @Override
    public boolean dresses(HatWearers.Wearer wearer) {
        for (VanillaHeads.Head head : wearer.heads()) if (!head.headSlot()) return true;
        return false;
    }

    @Override
    public void wear(HatWearers.Wearer wearer) {
        unwear(wearer);
        HatPose.Stance stance = wearer.stance();
        Location location = new Location(stance.world, stance.x, stance.y, stance.z);
        Dressed outfit = new Dressed();
        dressed.put(wearer, outfit);
        if (rides(wearer.entity())) outfit.vehicle = wearer.entity();
        for (VanillaHeads.Head head : wearer.heads()) {
            if (head.headSlot()) continue;
            PacketModelEntity display = NMSManager.getAdapter().createPacketDisplayEntity(location);
            outfit.worn.add(new Worn(head, display));
            // Packet entities start at the world origin; place it before anyone sees it.
            display.teleport(location);
            display.initializeModel(location, HatItemModels.ITEM_MODEL);
            display.setTeleportDuration(TELEPORT_TICKS);
            // Seated before anyone sees it, each viewer gets the passenger list right after the display.
            if (outfit.vehicle != null) display.mountTo(wearer.entityId());
        }
        if (outfit.worn.isEmpty()) {
            dressed.remove(wearer);
            return;
        }
        updateViewers(wearer, outfit);
    }

    @Override
    public void unwear(HatWearers.Wearer wearer) {
        Dressed outfit = dressed.remove(wearer);
        if (outfit != null) discard(outfit);
    }

    @Override
    public boolean ticks() {
        return true;
    }

    @Override
    public void tick(HatWearers.Wearer wearer) {
        Dressed outfit = dressed.get(wearer);
        if (outfit == null) return;
        if (!outfit.viewers.isEmpty()) {
            HatPose.Stance stance = wearer.stance();
            if (!stance.sameAs(outfit.posed)) {
                AbstractPacketBundle bundle = outfit.worn.get(0).display.createPacketBundle();
                pose(stance, outfit, bundle);
                bundle.send();
            }
        }
        if (wearer.viewersDue()) updateViewers(wearer, outfit);
    }

    @Override
    public void stop() {
        for (Dressed outfit : dressed.values()) discard(outfit);
        dressed.clear();
        bedrock.clear();
    }

    /** Whether the mob carries its hats as passengers (see the class description). */
    private static boolean rides(LivingEntity entity) {
        if (SEAT_MOVERS.contains(entity.getType().name())) return false;
        return seat(entity) != null;
    }

    /**
     * Where the client seats the hat on the mob, from the mob's position, in blocks: the seat after the mob's own
     * passengers, the last one for a mob with fewer seats, as the client clamps it. Null when MagmaCore cannot tell.
     */
    private static Vector3f seat(LivingEntity vehicle) {
        Vector seat = NMSManager.getAdapter().getPassengerSeatOffset(vehicle, vehicle.getPassengers().size());
        return seat == null ? null : new Vector3f((float) seat.getX(), (float) seat.getY(), (float) seat.getZ());
    }

    private static void discard(Dressed outfit) {
        // Removing a riding display sends each viewer the mob's own passengers again.
        for (Worn worn : outfit.worn) worn.display.remove();
        if (outfit.vehicle != null)
            for (UUID id : outfit.keptNames) PacketNameTagTeams.release(Bukkit.getPlayer(id), outfit.vehicle.getUniqueId());
        outfit.keptNames.clear();
        outfit.viewers.clear();
    }

    /**
     * Shows the hat to the Java players who started tracking the mob and hides it from those who stopped. Displays no
     * one saw are posed first, so their first viewers get them where the head is now.
     */
    private void updateViewers(HatWearers.Wearer wearer, Dressed outfit) {
        Collection<? extends Player> trackers = wearer.trackedBy();
        if (trackers.isEmpty() && outfit.viewers.isEmpty()) return;
        Set<UUID> now = new HashSet<>();
        List<Player> added = new ArrayList<>();
        for (Player player : trackers) {
            if (bedrock.computeIfAbsent(player, BedrockChecker::isBedrock)) continue;
            UUID id = player.getUniqueId();
            now.add(id);
            if (!outfit.viewers.contains(id)) added.add(player);
            if (outfit.vehicle != null) keepName(outfit, player);
        }
        for (UUID id : outfit.viewers) {
            if (now.contains(id)) continue;
            for (Worn worn : outfit.worn) worn.display.hideFrom(id);
            if (outfit.keptNames.remove(id))
                PacketNameTagTeams.release(Bukkit.getPlayer(id), wearer.entity().getUniqueId());
        }
        if (!added.isEmpty()) {
            // Viewers of the moment already got this tick's pose; displays no one saw stood still until now.
            if (outfit.viewers.isEmpty()) pose(wearer.stance(), outfit, null);
            // A riding display's own position goes out only in its spawn, so it is put on the seat first, quietly:
            // the bundle its move lands in is never sent, and the viewers seated already never see it move.
            else if (outfit.vehicle != null) placeOnSeat(wearer.stance(), outfit, outfit.worn.get(0).display.createPacketBundle());
        }
        for (Player player : added) for (Worn worn : outfit.worn) worn.display.displayTo(player.getUniqueId());
        outfit.viewers.clear();
        outfit.viewers.addAll(now);
    }

    /**
     * Keeps the name tag of a named mob the hat rides showing to the viewer. Only a team this hat put the mob on is
     * this hat's to lift again; one another label keeps for the same viewer stays theirs.
     */
    private static void keepName(Dressed outfit, Player viewer) {
        LivingEntity mob = outfit.vehicle;
        if (mob.getCustomName() == null || outfit.keptNames.contains(viewer.getUniqueId())) return;
        if (PacketNameTagTeams.isKept(viewer.getUniqueId(), mob.getUniqueId())) return;
        PacketNameTagTeams.keep(viewer, mob);
        if (PacketNameTagTeams.isKept(viewer.getUniqueId(), mob.getUniqueId())) outfit.keptNames.add(viewer.getUniqueId());
    }

    /** Puts each riding display's own position on the mob's seat; its moves go into {@code bundle}. */
    private static void placeOnSeat(HatPose.Stance stance, Dressed outfit, AbstractPacketBundle bundle) {
        Vector3f seat = seat(outfit.vehicle);
        if (seat == null) return;
        Location location = new Location(stance.world, stance.x + seat.x, stance.y + seat.y, stance.z + seat.z);
        for (Worn worn : outfit.worn) worn.display.teleport(location, bundle);
    }

    /**
     * Moves each display to its head's pose when the mob stands otherwise than at the last one, sending only the
     * parts that changed. With a bundle, the changes ride it, viewers gliding to them, and the result says whether
     * any did; without one, they apply to the displays at once, for viewers yet to see them.
     */
    private static boolean pose(HatPose.Stance stance, Dressed outfit, AbstractPacketBundle bundle) {
        if (stance.sameAs(outfit.posed)) return false;
        // A seat MagmaCore cannot give this tick leaves the hats where they were, and the next tick tries again.
        Vector3f seat = outfit.vehicle == null ? null : seat(outfit.vehicle);
        if (outfit.vehicle != null && seat == null) return false;
        outfit.posed = stance;
        Vector3f offset = new Vector3f(), scale = new Vector3f(), translation = new Vector3f();
        Quaternionf turn = new Quaternionf();
        if (seat != null && bundle == null) placeOnSeat(stance, outfit, null);
        for (Worn worn : outfit.worn) {
            VanillaHeads.Head head = worn.head;
            float k = stance.scale * head.babyScale() * stance.rendererScale(head.rendererScale());
            place(head, stance.bodyYaw, stance.netYaw(head), stance.pitch(head), stance.roll, k, offset, turn, scale);
            PacketModelEntity display = worn.display;
            if (seat != null) {
                // The client carries the display on the seat; the head's offset from it is the translation.
                translation.set(offset).sub(seat);
            } else {
                double x = stance.x + offset.x, y = stance.y + offset.y, z = stance.z + offset.z;
                if (x != worn.x || y != worn.y || z != worn.z) {
                    display.teleport(new Location(stance.world, x, y, z), bundle);
                    worn.x = x;
                    worn.y = y;
                    worn.z = z;
                }
            }
            // Setting a transformation restarts the viewers' glide, so an unchanged one is not sent again.
            if (worn.transformed && translation.equals(worn.translation) && turn.equals(worn.turn)
                    && scale.equals(worn.scale)) continue;
            display.setTransformation(new Vector3f(translation), turn, scale, bundle == null ? 0 : TURN_TICKS);
            if (bundle != null) display.queueMetadataUpdate(bundle);
            worn.translation.set(translation);
            worn.turn.set(turn);
            worn.scale.set(scale);
            worn.transformed = true;
        }
        return true;
    }

    /**
     * Where a head's hat goes for a mob turned to {@code bodyYaw} looking {@code netYaw} degrees right of its body and
     * {@code pitch} degrees down, its head rolled {@code roll} radians, drawn at size {@code k}: its brim anchor's
     * offset from the mob's position in blocks, and the item display's left rotation and scale. See the class
     * description.
     */
    static void place(VanillaHeads.Head head, float bodyYaw, float netYaw, float pitch, float roll, float k,
                      Vector3f offset, Quaternionf leftRotation, Vector3f scale) {
        HatFit.Placement placement = head.java();
        HatPose.place(head.pivot(), head.rest(), placement, bodyYaw, netYaw, pitch, roll, k, offset, leftRotation);
        leftRotation.rotateY(HatPose.HALF_TURN);
        scale.set(placement.scale()).mul(k);
    }
}
