package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wither;
import org.bukkit.entity.Wolf;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * Where a hat stands on a vanilla mob's head as a client draws it, shared by the Java and Bedrock hats.
 *
 * <p>Everything about a head is in Blockbench pixels, y up, the model facing -z, feet at y = 0 (see
 * {@link VanillaHeads}). The renderer draws that frame, divided by 16, turned by {@code 180 - bodyYaw} degrees about
 * y and scaled by the mob's scale attribute and the renderer's own scale, k. With Minecraft's yaw, 0 facing +z and 90
 * facing -x, that turn takes the frame's front, -z, to where the mob faces: yaw 90 takes (0, 0, -1) to (-1, 0, 0).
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
 * and in the world, with Y = Ry(180 - bodyYaw), the brim anchor stands at {@code mob position + Y p k / 16} and the
 * hat is turned by Y · H.
 *
 * <p>A wolf tilts its head to one side while it begs, a client-only turn of the head about z after its look: the
 * head model sets zRot to the wolf's interest times 0.15 half turns, and a turn about z is the same in model space and
 * in the frame, so then A = Ry(-netYaw) · Rx(-pitch) · Rz(roll). The interest eases toward 1 while the wolf begs and
 * toward 0 after, by {@value #INTEREST_EASING} of the way each tick, as the client eases it.
 *
 * <p>The wither's centre head follows its look. Each side head looks at its own target: the server works out its yaw
 * and pitch, and the client turns the head by that yaw less the body yaw and by that pitch, as it turns any head. The
 * right head is the one at +x in the frame, the client's {@code right_head}, and the left head the one at -x.
 */
final class HatPose {
    static final float HALF_TURN = (float) Math.PI;
    /** Ticks a new wither takes to grow from 1.5 to 2 times its size as it charges up, from WitherBossRenderer. */
    private static final float WITHER_CHARGE_TICKS = 220F;
    private static final float WITHER_CHARGE_SHRINK = 0.5F;
    /** The wither's side heads as the server numbers them: the client turns right_head by 0 and left_head by 1. */
    private static final int RIGHT_HEAD = 0, LEFT_HEAD = 1;
    /** The share of the way to its target a wolf's interest moves each tick, from Wolf.tick. */
    static final float INTEREST_EASING = 0.4F;
    /** A wolf's head roll at full interest, in radians, from Wolf.getHeadRollAngle. */
    private static final float FULL_INTEREST_ROLL = 0.15F * HALF_TURN;

    private HatPose() {
    }

    /**
     * Where the hat goes on a head with this pivot and rest rotation, for a mob turned to {@code bodyYaw} looking
     * {@code netYaw} degrees right of its body and {@code pitch} degrees down, drawn at size {@code k}: its brim
     * anchor's offset from the mob's position in blocks, and the hat's turn in the world, Y · H.
     */
    static void place(Vector3f pivot, Quaternionf rest, HatFit.Placement placement, float bodyYaw, float netYaw,
                      float pitch, float k, Vector3f offset, Quaternionf turn) {
        place(pivot, rest, placement, bodyYaw, netYaw, pitch, 0F, k, offset, turn);
    }

    /** As {@link #place(Vector3f, Quaternionf, HatFit.Placement, float, float, float, float, Vector3f, Quaternionf)},
     * with the head also rolled {@code roll} radians about z after its look, as a begging wolf's is. */
    static void place(Vector3f pivot, Quaternionf rest, HatFit.Placement placement, float bodyYaw, float netYaw,
                      float pitch, float roll, float k, Vector3f offset, Quaternionf turn) {
        Quaternionf look = new Quaternionf().rotationY((float) Math.toRadians(-netYaw))
                .rotateX((float) Math.toRadians(-pitch)).rotateZ(roll);
        Quaternionf headTurn = look.mul(rest);
        headTurn.transform(new Vector3f(placement.anchor()).sub(pivot), offset).add(pivot);

        Quaternionf body = new Quaternionf().rotationY(HALF_TURN - (float) Math.toRadians(bodyYaw));
        body.transform(offset).mul(k / 16F);

        Vector3f angles = placement.rotation();
        turn.set(body).mul(headTurn).mul(new Quaternionf().rotationZYX(angles.z, angles.y, angles.x));
    }

    /**
     * How a mob stands in one tick, everything a hat's pose is worked out from: its position, its head's yaw and
     * pitch, its body's yaw, its scale attribute, how long a new wither has left to charge, and where a wither's side
     * heads look ({yaw, pitch}, null when the server cannot tell) and how far a begging wolf rolls its head. Read once a
     * pass and shared by every style.
     */
    static final class Stance {
        final World world;
        final double x, y, z;
        final float headYaw, pitch, bodyYaw, scale, roll;
        final int charge;
        final float[] rightHead, leftHead;

        private Stance(World world, double x, double y, double z, float headYaw, float pitch, float bodyYaw,
                       float scale, float roll, int charge, float[] rightHead, float[] leftHead) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.headYaw = headYaw;
            this.pitch = pitch;
            this.bodyYaw = bodyYaw;
            this.scale = scale;
            this.roll = roll;
            this.charge = charge;
            this.rightHead = rightHead;
            this.leftHead = leftHead;
        }

        /** How the mob stands, a wolf's interest being {@code interest}, 0 to 1 (see {@link #interest}). */
        static Stance of(LivingEntity entity, float interest) {
            Location location = entity.getLocation();
            NMSAdapter adapter = NMSManager.getAdapter();
            int charge = 0;
            float[] right = null, left = null;
            if (entity instanceof Wither wither) {
                charge = wither.getInvulnerabilityTicks();
                right = adapter.getWitherHeadRotation(entity, RIGHT_HEAD);
                left = adapter.getWitherHeadRotation(entity, LEFT_HEAD);
            }
            // Bukkit's yaw for a living entity is its head yaw, and its pitch the head's.
            return new Stance(location.getWorld(), location.getX(), location.getY(), location.getZ(),
                    location.getYaw(), location.getPitch(), adapter.getBodyRotation(entity), mobScale(entity),
                    interest * FULL_INTEREST_ROLL, charge, right, left);
        }

        /**
         * A wolf's interest {@code ticks} ticks after it was {@code interest}: eased toward 1 while the wolf begs and
         * toward 0 otherwise, as the client eases it. 0 for any other mob.
         */
        static float interest(LivingEntity entity, float interest, long ticks) {
            if (!(entity instanceof Wolf wolf)) return 0F;
            float target;
            try {
                target = wolf.isInterested() ? 1F : 0F;
            } catch (LinkageError olderServer) {
                return 0F;
            }
            for (long tick = 0; tick < Math.min(ticks, 20L); tick++) interest += (target - interest) * INTEREST_EASING;
            return ticks >= 20L ? target : interest;
        }

        /** Whether every hat stands where it did in {@code other}. */
        boolean sameAs(Stance other) {
            return other != null && world == other.world && x == other.x && y == other.y && z == other.z
                    && headYaw == other.headYaw && pitch == other.pitch && bodyYaw == other.bodyYaw
                    && scale == other.scale && roll == other.roll && charge == other.charge
                    && Arrays.equals(rightHead, other.rightHead) && Arrays.equals(leftHead, other.leftHead);
        }

        /** How many degrees right of the body the head looks. */
        float netYaw(VanillaHeads.Head head) {
            float[] side = side(head);
            if (side != null) return wrapDegrees(side[0] - bodyYaw);
            return sideHead(head) ? 0F : wrapDegrees(headYaw - bodyYaw);
        }

        /** How many degrees down the head looks. */
        float pitch(VanillaHeads.Head head) {
            float[] side = side(head);
            if (side != null) return side[1];
            return sideHead(head) ? 0F : pitch;
        }

        /**
         * The renderer's own scale, {@code scale} for a grown mob: a new wither is drawn smaller while it charges up,
         * as WitherBossRenderer draws it.
         */
        float rendererScale(float scale) {
            if (charge > 0) scale -= charge / WITHER_CHARGE_TICKS * WITHER_CHARGE_SHRINK;
            return scale;
        }

        /** Where a wither's side head looks, null for any other head or when the server cannot tell. */
        private float[] side(VanillaHeads.Head head) {
            if (head.name().equals("right_head")) return rightHead;
            if (head.name().equals("left_head")) return leftHead;
            return null;
        }

        /** Whether the head is a wither side head, which never follows the centre head's look. */
        private static boolean sideHead(VanillaHeads.Head head) {
            return head.name().equals("right_head") || head.name().equals("left_head");
        }
    }

    /** The mob's scale attribute, 1 without one. */
    private static float mobScale(LivingEntity entity) {
        AttributeInstance attribute = entity.getAttribute(Attribute.SCALE);
        return attribute == null ? 1F : (float) attribute.getValue();
    }

    static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360F;
        if (wrapped >= 180F) wrapped -= 360F;
        if (wrapped < -180F) wrapped += 360F;
        return wrapped;
    }
}
