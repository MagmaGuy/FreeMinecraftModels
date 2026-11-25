package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.customentity.BedrockCustomEntityBridgeRegistry;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityPropertySchema;
import com.magmaguy.easyminecraftgoals.customentity.FakeCustomEntity;
import com.magmaguy.easyminecraftgoals.customentity.PackedBooleanPropertySet;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.freeminecraftmodels.bedrock.BedrockEntityBundleExporter;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The hat on the head of every vanilla mob that wears one, for Bedrock viewers.
 *
 * <p>Bedrock players see neither the head-slot hat nor the item display Java players get, so every head that wears a
 * hat, a humanoid's too, wears the hat model sent as its own custom Bedrock entity, {@code
 * freeminecraftmodels:fmm_christmas_hat}, which the Bedrock export writes like any other model's. Each head has one such
 * entity, made when a Bedrock player starts tracking the mob and shared by all its Bedrock viewers, and removed when
 * the last of them stops: most mobs are only ever seen from Java, and an entity no one sees costs a carrier for
 * nothing, while making one again is cheap. The entity plays none of the hat model's animations, and has no size, so a
 * player aiming at the mob never hits the hat instead.
 *
 * <h2>Where the hat is drawn</h2>
 * {@link HatPose} gives the brim anchor p and the hat's turn W = Y · H in the world, from the head's Bedrock numbers,
 * at the size k the Bedrock renderer draws the head. Bedrock draws a custom entity's geometry, the hat model's
 * Blockbench frame, as Java draws a mob: divided by 16, turned by {@code 180 - yaw} about y and scaled by the entity's
 * scale. It can turn the entity by its yaw alone, so the hat keeps the yaw of its front, -z, turned by W, and stands
 * level: a head's tilt and pitch move the brim anchor but do not tip the hat. Where the front points straight up or
 * down, the hat's right side, +x, gives the yaw instead. The hat's per-axis scale becomes one, their geometric mean.
 * So, with s that size times k and T = Ry(180 - yaw):
 * <pre>
 * yaw          = atan2(-f.x, f.z), f = W (0, 0, -1)
 * entity scale = s
 * entity position = mob position + Y p k / 16 - T b s / 16
 * </pre>
 * b being the hat model's brim anchor, which the bundled hat holds at its origin; a replacement hat may not.
 */
final class BedrockHats implements HatWearers.Style {
    /** How often, in ticks, a wearer's viewers are compared with the players tracking the mob. */
    private static final int VIEWER_PERIOD = 4;
    /** Below this squared length the hat's front has no direction across the ground to take a yaw from. */
    private static final float LEVEL_EPSILON = 1.0E-4F;

    private final Map<HatWearers.Wearer, Dressed> dressed = new HashMap<>();
    /** Whether each online player plays on Bedrock; a player object lasts one session, so a rejoin asks again. */
    private final Map<Player, Boolean> bedrock = new WeakHashMap<>();
    private CustomEntityPropertySchema schema;
    /** Every animation flag of the hat's entity off. */
    private Map<String, Object> still;
    private Vector3f brimAnchor;
    /** Set when an entity could not be made, so no more are tried until hats switch on again. */
    private boolean failed;

    /** The entities of one wearer, one per head, the viewers they show to and the mob's pose they were last put in. */
    private static final class Dressed {
        final List<Worn> worn = new ArrayList<>();
        final Set<UUID> viewers = new HashSet<>();
        boolean shown;
        int age;
        boolean posed;
        double x, y, z;
        float bodyYaw, headYaw, pitch, size;
    }

    /** One head's entity while shown, and where it stands now and was last sent. */
    private static final class Worn {
        final VanillaHeads.Head head;
        final boolean looks;
        FakeCustomEntity entity;
        Location at;
        float scale;
        Location sentAt;
        float sentScale = Float.NaN;

        Worn(VanillaHeads.Head head) {
            this.head = head;
            this.looks = HatPose.looks(head);
        }
    }

    @Override
    public boolean start() {
        if (NMSManager.getAdapter() == null || !BedrockChecker.isBedrockSupportPresent()) return false;
        FileModelConverter hat = FileModelConverter.getModel(ChristmasHats.MODEL_ID);
        if (hat == null || hat.getSkeletonBlueprint() == null
                || !BedrockEntityBundleExporter.isExported(ChristmasHats.MODEL_ID)) return false;
        HatFit.Brim brim = HatFit.brim(hat.getSkeletonBlueprint());
        if (brim == null) return false;
        brimAnchor = new Vector3f(brim.anchor());
        // The same properties the export declared for the hat's entity, or the client may refuse it.
        List<String> animations = BedrockEntityBundleExporter.exportedAnimationNames(hat);
        schema = BedrockEntityBundleExporter.propertySchema(animations);
        Map<String, Object> off = new LinkedHashMap<>();
        List<Integer> packed = PackedBooleanPropertySet.packBooleans(Collections.nCopies(animations.size(), false));
        for (int i = 0; i < packed.size(); i++) off.put(BedrockEntityBundleExporter.animationPropertyName(i), packed.get(i));
        still = Collections.unmodifiableMap(off);
        failed = false;
        return true;
    }

    @Override
    public boolean dresses(HatWearers.Wearer wearer) {
        return true;
    }

    @Override
    public void wear(HatWearers.Wearer wearer) {
        unwear(wearer);
        Dressed outfit = new Dressed();
        for (VanillaHeads.Head head : wearer.heads()) outfit.worn.add(new Worn(head));
        if (outfit.worn.isEmpty()) return;
        dressed.put(wearer, outfit);
        updateViewers(wearer.entity(), outfit);
    }

    @Override
    public void unwear(HatWearers.Wearer wearer) {
        Dressed outfit = dressed.remove(wearer);
        if (outfit != null) undress(outfit);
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
        if (outfit.age++ % VIEWER_PERIOD == 0) updateViewers(entity, outfit);
        if (outfit.shown && pose(entity, outfit)) send(outfit);
    }

    @Override
    public void stop() {
        for (Dressed outfit : dressed.values()) undress(outfit);
        dressed.clear();
        bedrock.clear();
        schema = null;
        still = null;
        brimAnchor = null;
    }

    /** Removes the wearer's entities, which hides them from every viewer. */
    private static void undress(Dressed outfit) {
        for (Worn worn : outfit.worn) {
            if (worn.entity != null) worn.entity.remove();
            worn.entity = null;
            worn.sentAt = null;
            worn.sentScale = Float.NaN;
        }
        outfit.shown = false;
        outfit.posed = false;
        outfit.viewers.clear();
    }

    /**
     * Shows the hat to the Bedrock players who started tracking the mob and hides it from those who stopped, making
     * the entities for the first viewer and removing them after the last.
     */
    private void updateViewers(LivingEntity entity, Dressed outfit) {
        List<Player> now = new ArrayList<>();
        for (Player player : entity.getTrackedBy())
            if (bedrock.computeIfAbsent(player, BedrockChecker::isBedrock)) now.add(player);
        if (now.isEmpty()) {
            if (outfit.shown) undress(outfit);
            return;
        }
        if (!outfit.shown && !show(entity, outfit)) return;
        Set<UUID> ids = new HashSet<>();
        for (Player player : now) {
            UUID id = player.getUniqueId();
            ids.add(id);
            if (outfit.viewers.contains(id)) continue;
            for (Worn worn : outfit.worn) worn.entity.displayTo(player);
        }
        for (UUID id : outfit.viewers)
            if (!ids.contains(id)) for (Worn worn : outfit.worn) worn.entity.hideFrom(id);
        outfit.viewers.clear();
        outfit.viewers.addAll(ids);
    }

    /** Makes each head's entity where its hat stands now, before anyone sees it; false when it cannot now. */
    private boolean show(LivingEntity entity, Dressed outfit) {
        // Geyser's bridge can come up after hats switch on, so it is asked for each time an entity is needed.
        if (failed || !BedrockCustomEntityBridgeRegistry.isAvailable()) return false;
        outfit.posed = false;
        pose(entity, outfit);
        try {
            for (Worn worn : outfit.worn) {
                worn.entity = NMSManager.getAdapter().fakeCustomEntityBuilder()
                        .identifier(BedrockEntityBundleExporter.identifier(ChristmasHats.MODEL_ID))
                        .carrierEntityType(EntityType.PIG)
                        .dimensions(0F, 0F)
                        .scale(worn.scale)
                        .tracked(false)
                        .propertySchema(schema)
                        .build(worn.at);
                worn.entity.setProperties(still);
                worn.sentAt = worn.at;
                worn.sentScale = worn.scale;
            }
        } catch (RuntimeException failure) {
            undress(outfit);
            failed = true;
            Logger.warn("Could not show the Christmas hat to Bedrock players, so they see none until hats switch on again: "
                    + failure.getMessage());
            return false;
        }
        outfit.shown = true;
        return true;
    }

    /** Sends each entity its new place and size, only where they changed. */
    private static void send(Dressed outfit) {
        for (Worn worn : outfit.worn) {
            if (worn.entity == null) continue;
            if (!sameSpot(worn.at, worn.sentAt)) {
                worn.entity.teleport(worn.at);
                worn.sentAt = worn.at;
            }
            if (Float.compare(worn.scale, worn.sentScale) != 0) {
                worn.entity.setScale(worn.scale);
                worn.sentScale = worn.scale;
            }
        }
    }

    private static boolean sameSpot(Location a, Location b) {
        return b != null && a.getWorld() == b.getWorld() && a.getX() == b.getX() && a.getY() == b.getY()
                && a.getZ() == b.getZ() && a.getYaw() == b.getYaw();
    }

    /**
     * Works out where each head's hat stands when the mob moved, turned or changed size since the last pose; the
     * result says whether it did.
     */
    private boolean pose(LivingEntity entity, Dressed outfit) {
        Location location = entity.getLocation();
        // Bukkit's yaw for a living entity is its head yaw, and its pitch the head's.
        float headYaw = location.getYaw(), pitch = location.getPitch();
        float bodyYaw = NMSManager.getAdapter().getBodyRotation(entity);
        float size = HatPose.mobScale(entity);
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

        float netYaw = HatPose.wrapDegrees(headYaw - bodyYaw);
        World world = location.getWorld();
        Vector3f offset = new Vector3f();
        Quaternionf turn = new Quaternionf();
        for (Worn worn : outfit.worn) {
            VanillaHeads.Head head = worn.head;
            HatFit.Placement placement = head.bedrock();
            float k = size * head.bedrockBabyScale() * HatPose.rendererScale(entity, head.bedrockRendererScale());
            HatPose.place(head.bedrockPivot(), head.bedrockRest(), placement, bodyYaw,
                    worn.looks ? netYaw : 0, worn.looks ? pitch : 0, k, offset, turn);
            float yaw = facing(turn);
            Vector3f axes = placement.scale();
            float scale = (float) Math.cbrt(Math.abs(axes.x * axes.y * axes.z)) * k;
            // The entity stands on the hat model's origin, so the brim anchor lands on the head.
            Vector3f origin = new Quaternionf().rotationY(HatPose.HALF_TURN - (float) Math.toRadians(yaw))
                    .transform(new Vector3f(brimAnchor)).mul(scale / 16F);
            worn.at = new Location(world, location.getX() + offset.x - origin.x, location.getY() + offset.y - origin.y,
                    location.getZ() + offset.z - origin.z, yaw, 0F);
            worn.scale = scale;
        }
        return true;
    }

    /** The Minecraft yaw the hat faces when turned by {@code turn} in the world. */
    private static float facing(Quaternionf turn) {
        Vector3f front = turn.transform(new Vector3f(0, 0, -1));
        if (front.x * front.x + front.z * front.z > LEVEL_EPSILON)
            return HatPose.wrapDegrees((float) Math.toDegrees(Math.atan2(-front.x, front.z)));
        Vector3f right = turn.transform(new Vector3f(1, 0, 0));
        return HatPose.wrapDegrees((float) Math.toDegrees(Math.atan2(-right.z, -right.x)));
    }
}
