package com.magmaguy.freeminecraftmodels.seasonal;

import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wither;
import org.joml.Quaternionf;
import org.joml.Vector3f;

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
 * <p>The wither's centre head follows its look; its side heads look at their own targets, which the server does not
 * share, so their hats follow the body alone.
 */
final class HatPose {
    static final float HALF_TURN = (float) Math.PI;
    /** Ticks a new wither takes to grow from 1.5 to 2 times its size as it charges up, from WitherBossRenderer. */
    private static final float WITHER_CHARGE_TICKS = 220F;
    private static final float WITHER_CHARGE_SHRINK = 0.5F;

    private HatPose() {
    }

    /**
     * Where the hat goes on a head with this pivot and rest rotation, for a mob turned to {@code bodyYaw} looking
     * {@code netYaw} degrees right of its body and {@code pitch} degrees down, drawn at size {@code k}: its brim
     * anchor's offset from the mob's position in blocks, and the hat's turn in the world, Y · H.
     */
    static void place(Vector3f pivot, Quaternionf rest, HatFit.Placement placement, float bodyYaw, float netYaw,
                      float pitch, float k, Vector3f offset, Quaternionf turn) {
        Quaternionf look = new Quaternionf().rotationY((float) Math.toRadians(-netYaw))
                .rotateX((float) Math.toRadians(-pitch));
        Quaternionf headTurn = look.mul(rest);
        headTurn.transform(new Vector3f(placement.anchor()).sub(pivot), offset).add(pivot);

        Quaternionf body = new Quaternionf().rotationY(HALF_TURN - (float) Math.toRadians(bodyYaw));
        body.transform(offset).mul(k / 16F);

        Vector3f angles = placement.rotation();
        turn.set(body).mul(headTurn).mul(new Quaternionf().rotationZYX(angles.z, angles.y, angles.x));
    }

    /** Whether the head turns with the mob's look: every head but the wither's side heads. */
    static boolean looks(VanillaHeads.Head head) {
        return !head.name().equals("left_head") && !head.name().equals("right_head");
    }

    /** The mob's scale attribute, 1 without one. */
    static float mobScale(LivingEntity entity) {
        AttributeInstance attribute = entity.getAttribute(Attribute.SCALE);
        return attribute == null ? 1F : (float) attribute.getValue();
    }

    /**
     * The renderer's own scale, {@code scale} for a grown mob: a new wither is drawn smaller while it charges up, as
     * WitherBossRenderer draws it.
     */
    static float rendererScale(LivingEntity entity, float scale) {
        if (entity instanceof Wither wither && wither.getInvulnerabilityTicks() > 0)
            scale -= wither.getInvulnerabilityTicks() / WITHER_CHARGE_TICKS * WITHER_CHARGE_SHRINK;
        return scale;
    }

    static float wrapDegrees(float degrees) {
        float wrapped = degrees % 360F;
        if (wrapped >= 180F) wrapped -= 360F;
        if (wrapped < -180F) wrapped += 360F;
        return wrapped;
    }
}
