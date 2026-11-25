package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.PacketModelEntity;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wither;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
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
 * the display follows the head as the client draws it: the mob's position and body yaw place the model, its head yaw
 * and pitch turn the head, and the mob's size scales both. A pose goes out only when one of those changed, and viewers
 * glide to it over a few ticks, as they glide the mob.
 *
 * <h2>Where the hat is drawn</h2>
 * Everything about a head is in Blockbench pixels, y up, the model facing -z, feet at y = 0 (see {@link VanillaHeads}).
 * The vanilla renderer draws that frame, divided by 16, turned by {@code 180 - bodyYaw} degrees about y and scaled by
 * the mob's scale attribute and the renderer's own scale, k. With Minecraft's yaw, 0 facing +z and 90 facing -x, that
 * turn takes the frame's front, -z, to where the mob faces: yaw 90 takes (0, 0, -1) to (-1, 0, 0).
 *
 * <p>The head turns about its pivot by R = A · rest, A being the look the client adds to the head's rest rotation:
 * the head model sets yRot to the head yaw less the body yaw and xRot to the pitch, in the client's model space (y
 * down), turning by {@code Rz · Ry · Rx}. Model space is the Blockbench frame turned half a turn about z, which turns
 * a rotation about y or x into one the other way, so in the frame A = Ry(-netYaw) · Rx(-pitch). A positive net yaw
 * thus turns the head's front, -z, toward +x, which is the mob's right (front cross up), as a yaw that grows turns
 * clockwise seen from above; a positive pitch tips it down. The hat stands on the head at the placement's anchor,
 * turned by the placement's rotation and scaled in its own frame about the brim anchor, as
 * {@code BoneBlueprint.attachmentRoot} places it on a model. So in the frame:
 * <pre>
 * brim anchor  p = pivot + R (anchor - pivot)
 * hat turn     H = R · Rzyx(placement rotation)
 * </pre>
 * and in the world, with Y = Ry(180 - bodyYaw):
 * <pre>
 * display position = mob position + Y p k / 16
 * display left rotation = Y · H · Ry(180),  scale = placement scale · k
 * </pre>
 * The display stands at yaw and pitch 0, so its own orientation is none. Its transformation is translation · left
 * rotation · scale, and the item display renderer turns the item half a turn about y before drawing it; the item
 * model holds the hat in the Blockbench frame with its brim anchor on the display's origin (see
 * {@link HatItemModels}). The trailing Ry(180) undoes that half turn: it commutes with the per-axis scale, so the
 * hat is scaled in its own frame and then turned by Y · H, as on a model.
 *
 * <p>The wither's centre head follows its look; its side heads look at their own targets, which the server does not
 * share, so their hats follow the body alone.
 */
final class DisplayHats implements HatWearers.Style {
    /** Ticks viewers take to glide the display to a new position, as they glide the mob. */
    private static final int TELEPORT_TICKS = 3;
    /** Ticks viewers take to glide the display to a new turn and size. */
    private static final int TURN_TICKS = 2;
    /** How often, in ticks, a wearer's viewers are compared with the players tracking the mob. */
    private static final int VIEWER_PERIOD = 4;
    /** Ticks a new wither takes to grow from 1.5 to 2 times its size as it charges up, from WitherBossRenderer. */
    private static final float WITHER_CHARGE_TICKS = 220F;
    private static final float WITHER_CHARGE_SHRINK = 0.5F;
    private static final float HALF_TURN = (float) Math.PI;

    private final Map<HatWearers.Wearer, Dressed> dressed = new HashMap<>();
    /** Whether each online player plays on Bedrock; a player object lasts one session, so a rejoin asks again. */
    private final Map<Player, Boolean> bedrock = new WeakHashMap<>();

    /** The displays of one wearer, one per head, the viewers they show to and the pose they last sent. */
    private static final class Dressed {
        final List<Worn> worn = new ArrayList<>();
        final Set<UUID> viewers = new HashSet<>();
        int age;
        boolean posed;
        double x, y, z;
        float bodyYaw, headYaw, pitch, size;
    }

    /** One head's display. */
    private record Worn(VanillaHeads.Head head, boolean looks, PacketModelEntity display) {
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
        LivingEntity entity = wearer.entity();
        Location location = entity.getLocation();
        location.setYaw(0);
        location.setPitch(0);
        Dressed outfit = new Dressed();
        for (VanillaHeads.Head head : wearer.heads()) {
            if (head.headSlot()) continue;
            PacketModelEntity display = NMSManager.getAdapter().createPacketDisplayEntity(location);
            // Packet entities start at the world origin; place it before anyone sees it.
            display.teleport(location);
            display.initializeModel(location, HatItemModels.ITEM_MODEL);
            display.setTeleportDuration(TELEPORT_TICKS);
            outfit.worn.add(new Worn(head, looks(head), display));
        }
        if (outfit.worn.isEmpty()) return;
        dressed.put(wearer, outfit);
        // Posed before anyone sees it, so its first viewers get it on the head at once.
        pose(entity, outfit, null);
        updateViewers(entity, outfit);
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
        LivingEntity entity = wearer.entity();
        // Posed even while no one watches, so a viewer who starts watching gets the hat where the head is now.
        AbstractPacketBundle bundle = outfit.worn.get(0).display().createPacketBundle();
        if (pose(entity, outfit, bundle) && !outfit.viewers.isEmpty()) bundle.send();
        if (outfit.age++ % VIEWER_PERIOD == 0) updateViewers(entity, outfit);
    }

    @Override
    public void stop() {
        for (Dressed outfit : dressed.values()) discard(outfit);
        dressed.clear();
        bedrock.clear();
    }

    private static void discard(Dressed outfit) {
        for (Worn worn : outfit.worn) worn.display().remove();
        outfit.viewers.clear();
    }

    /** Whether the head turns with the mob's look: every head but the wither's side heads. */
    private static boolean looks(VanillaHeads.Head head) {
        return !head.name().equals("left_head") && !head.name().equals("right_head");
    }

    /** Shows the hat to the Java players who started tracking the mob and hides it from those who stopped. */
    private void updateViewers(LivingEntity entity, Dressed outfit) {
        Set<UUID> now = new HashSet<>();
        for (Player player : entity.getTrackedBy()) {
            if (bedrock.computeIfAbsent(player, BedrockChecker::isBedrock)) continue;
            UUID id = player.getUniqueId();
            now.add(id);
            if (outfit.viewers.contains(id)) continue;
            for (Worn worn : outfit.worn) worn.display().displayTo(id);
        }
        for (UUID id : outfit.viewers)
            if (!now.contains(id)) for (Worn worn : outfit.worn) worn.display().hideFrom(id);
        outfit.viewers.clear();
        outfit.viewers.addAll(now);
    }

    /**
     * Moves each display to its head's pose when the mob moved, turned or changed size since the last one. With a
     * bundle, the changes ride it and the result says whether any did; without one, they apply to the displays alone.
     */
    private static boolean pose(LivingEntity entity, Dressed outfit, AbstractPacketBundle bundle) {
        Location location = entity.getLocation();
        // Bukkit's yaw for a living entity is its head yaw, and its pitch the head's.
        float headYaw = location.getYaw(), pitch = location.getPitch();
        float bodyYaw = NMSManager.getAdapter().getBodyRotation(entity);
        float size = mobScale(entity);
        if (outfit.posed && location.getX() == outfit.x && location.getY() == outfit.y && location.getZ() == outfit.z
                && bodyYaw == outfit.bodyYaw && headYaw == outfit.headYaw && pitch == outfit.pitch
                && size == outfit.size) return false;
        outfit.posed = true;
        outfit.x = location.getX();
        outfit.y = location.getY();
        outfit.z = location.getZ();
        outfit.bodyYaw = bodyYaw;
        outfit.headYaw = headYaw;
        outfit.pitch = pitch;
        outfit.size = size;

        float netYaw = wrapDegrees(headYaw - bodyYaw);
        Vector3f offset = new Vector3f(), scale = new Vector3f();
        Quaternionf turn = new Quaternionf();
        location.setYaw(0);
        location.setPitch(0);
        for (Worn worn : outfit.worn) {
            VanillaHeads.Head head = worn.head();
            float k = size * head.babyScale() * rendererScale(entity, head);
            place(head, bodyYaw, worn.looks() ? netYaw : 0, worn.looks() ? pitch : 0, k, offset, turn, scale);
            PacketModelEntity display = worn.display();
            Location at = location.clone().add(offset.x, offset.y, offset.z);
            display.teleport(at, bundle);
            // The first pose snaps, so a viewer never sees the hat glide in from where the display was made.
            display.setTransformation(new Vector3f(), turn, scale, bundle == null ? 0 : TURN_TICKS);
            if (bundle != null) display.queueMetadataUpdate(bundle);
        }
        return true;
    }

    /**
     * Where a head's hat goes for a mob turned to {@code bodyYaw} looking {@code netYaw} degrees right of its body and
     * {@code pitch} degrees down, drawn at size {@code k}: its brim anchor's offset from the mob's position in blocks,
     * and the item display's left rotation and scale. See the class description.
     */
    static void place(VanillaHeads.Head head, float bodyYaw, float netYaw, float pitch, float k,
                      Vector3f offset, Quaternionf leftRotation, Vector3f scale) {
        HatFit.Placement placement = head.java();
        Quaternionf look = new Quaternionf().rotationY((float) Math.toRadians(-netYaw))
                .rotateX((float) Math.toRadians(-pitch));
        Quaternionf headTurn = look.mul(head.rest());
        Vector3f pivot = head.pivot();
        headTurn.transform(new Vector3f(placement.anchor()).sub(pivot), offset).add(pivot);

        Quaternionf body = new Quaternionf().rotationY(HALF_TURN - (float) Math.toRadians(bodyYaw));
        body.transform(offset).mul(k / 16F);

        Vector3f angles = placement.rotation();
        leftRotation.set(body).mul(headTurn).mul(new Quaternionf().rotationZYX(angles.z, angles.y, angles.x))
                .rotateY(HALF_TURN);
        scale.set(placement.scale()).mul(k);
    }

    /** The mob's scale attribute, 1 without one. */
    private static float mobScale(LivingEntity entity) {
        AttributeInstance attribute = entity.getAttribute(Attribute.SCALE);
        return attribute == null ? 1F : (float) attribute.getValue();
    }

    /** The renderer's own scale: a new wither is drawn smaller while it charges up, as WitherBossRenderer draws it. */
    private static float rendererScale(LivingEntity entity, VanillaHeads.Head head) {
        float scale = head.rendererScale();
        if (entity instanceof Wither wither && wither.getInvulnerabilityTicks() > 0)
            scale -= wither.getInvulnerabilityTicks() / WITHER_CHARGE_TICKS * WITHER_CHARGE_SHRINK;
        return scale;
    }

    private static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360F;
        if (wrapped >= 180F) wrapped -= 360F;
        if (wrapped < -180F) wrapped += 360F;
        return wrapped;
    }
}
