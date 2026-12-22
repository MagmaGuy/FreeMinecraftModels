package com.magmaguy.freeminecraftmodels.customentity.core;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.easyminecraftgoals.internal.PacketModelEntity;
import com.magmaguy.freeminecraftmodels.config.BoneItemDefinitions;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.BoneBlueprint;
import com.magmaguy.freeminecraftmodels.utils.TransformationMatrix;
import lombok.Getter;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.util.EulerAngle;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.function.Consumer;

public class BoneTransforms {

    private static final float MAX_HEAD_TWIST = 75;
    private final Bone parent;
    private final Bone bone;
    private final TransformationMatrix localMatrix = new TransformationMatrix();
    // Animation rotations are turned half way round the vertical axis into the bones' space.
    private static final double HALF_TURN_COSINE = Math.cos(Math.PI), HALF_TURN_SINE = Math.sin(Math.PI);
    // Per-bone scratch storage for the sequential transform/update path. Packets receive scalars only.
    private final double[] scaleBuffer = new double[3];
    private final double[] headPivot = new double[3];
    private final double[] positionBuffer = new double[3];
    private final double[] rotationBuffer = new double[3];
    private TransformationMatrix globalMatrix = new TransformationMatrix();
    // The root's body tilt about its pivot; created the first time the model leans.
    private TransformationMatrix tiltMatrix;
    private final Vector3d tiltAngles = new Vector3d();
    // A display bone's packet armor stand shows it to viewers its display cannot reach: Bedrock players without a
    // Bedrock model, and every viewer where display entities are off or missing. Next to a display it is built the
    // first time such a viewer comes, in the pose and tint it would have held by then; without one it is built at
    // once, since it then places the bone. Null until built.
    @Getter
    private volatile PacketModelEntity packetArmorStandEntity = null;
    private boolean armorStandBone = false;
    // The pose the armor stand takes when it is built: where the display was made, then each admission's.
    private Location armorStandPoseLocation;
    private EulerAngle armorStandPoseRotation;
    private Color armorStandTint;
    @Getter
    private PacketModelEntity packetDisplayEntity = null;
    // The blueprint's offsets and default rotation, which never change once the model has loaded, read once here
    // instead of copied out of the blueprint for every transform. Skeletons are rebuilt on reload.
    private final Vector3f negativePivot;
    private final Vector3f pivot;
    private final Vector3f modelCenter;
    private final Vector3f negativeParentModelCenter;
    private final double[] defaultTurn;
    private final Vector3f attachmentScale;

    // What the local matrix was last built from, beside the offsets above. The same inputs, bit for bit, build the same
    // matrix, so a bone that holds still keeps it. The matrix is built from these copies, so a change another thread
    // makes meanwhile is a change to the next pass. The body's part is the root's alone.
    private static final int MOVE = 0, TURN = 3, SIZE = 6, YAW = 9, BODY_OFFSET = 10, BODY_MIDDLE = 11;
    private final double[] inputs = new double[12];
    // Never mutated once published, so the same tilt is the same object.
    private Quaterniondc inputTilt;
    // Whether the inputs changed since the local matrix was built.
    private boolean localStale = true;
    // Counts the matrices built, so a bone knows whether its own or its parent's changed since it last joined them.
    private int localRevision, globalRevision;
    private int joinedLocalRevision, joinedParentRevision;
    private float placedHeadYaw, placedHeadPitch;
    private boolean headFollowsTarget;

    public BoneTransforms(Bone bone, Bone parent) {
        this.bone = bone;
        this.parent = parent;
        BoneBlueprint blueprint = bone.getBoneBlueprint();
        this.negativePivot = blueprint.getBlueprintModelPivot().mul(-1);
        this.pivot = blueprint.getBlueprintModelPivot();
        this.modelCenter = blueprint.getModelCenter();
        this.negativeParentModelCenter = parent == null ? null : parent.getBoneBlueprint().getModelCenter().mul(-1);
        Vector3f defaultRotation = blueprint.getBlueprintOriginalBoneRotation();
        this.defaultTurn = TransformationMatrix.turn(defaultRotation.x, defaultRotation.y, defaultRotation.z);
        this.attachmentScale = blueprint.getAttachmentScale();
    }

    public void transform() {
        updateLocalTransform();
        updateGlobalTransform();
    }

    public void updateGlobalTransform() {
        if (parent == null) {
            globalMatrix = localMatrix;
            globalRevision = localRevision;
            return;
        }
        BoneTransforms above = parent.getBoneTransforms();
        boolean moved = joinedLocalRevision != localRevision || joinedParentRevision != above.globalRevision;
        if (bone.getBoneBlueprint().isHead()) {
            if (!updateHeadTransform(above, moved)) return;
        } else {
            if (!moved) return;
            TransformationMatrix.multiplyMatrices(above.globalMatrix, localMatrix, globalMatrix);
        }
        joinedLocalRevision = localRevision;
        joinedParentRevision = above.globalRevision;
        globalRevision++;
    }

    /** Joins a head to its parent and turns it to its gaze; false when neither changed, so it stays as it is. */
    private boolean updateHeadTransform(BoneTransforms above, boolean moved) {
        Skeleton skeleton = bone.getSkeleton();
        Location origin = skeleton.passLocation();
        // A look target is seen from where the head is now, so a head that follows one is placed every time.
        boolean followsTarget = skeleton.hasLookTarget();
        if (!followsTarget && !headFollowsTarget && !moved
                && sameBits(placedHeadYaw, headYaw(origin, null)) && sameBits(placedHeadPitch, headPitch(null)))
            return false;
        headFollowsTarget = followsTarget;

        TransformationMatrix.multiplyMatrices(above.globalMatrix, localMatrix, globalMatrix);
        // Store the inherited scale before resetting
        globalMatrix.getScale(scaleBuffer);
        // Where the rest of the model holds the head: its pivot, which the gaze turns it about.
        globalMatrix.transformPoint(negativePivot.x, negativePivot.y, negativePivot.z, headPivot);

        globalMatrix.resetRotation();
        Location gaze = followsTarget ? skeleton.getLookDirection(getMountPointTargetLocation(origin)) : null;
        placedHeadYaw = headYaw(origin, gaze);
        placedHeadPitch = headPitch(gaze);
        float yaw = -placedHeadYaw + 180;
        globalMatrix.getTranslation(positionBuffer);
        globalMatrix.translateLocal((float) (headPivot[0] - positionBuffer[0]),
                (float) (headPivot[1] - positionBuffer[1]), (float) (headPivot[2] - positionBuffer[2]));
        globalMatrix.rotateY((float) Math.toRadians(yaw));
        globalMatrix.rotateX(-(float) Math.toRadians(placedHeadPitch));

        // Reapply the inherited scale
        globalMatrix.scale(scaleBuffer[0], scaleBuffer[1], scaleBuffer[2]);
        globalMatrix.translateLocal(pivot);
        return true;
    }

    /** The world yaw the head is drawn at, looking along {@code gaze} or, without one, where the skeleton says. */
    private float headYaw(Location origin, Location gaze) {
        float bodyYaw = origin.getYaw();
        float headYaw = gaze != null ? gaze.getYaw()
                : bone.getSkeleton().isHeadYawSet() ? bone.getSkeleton().getCurrentHeadYaw() : bodyYaw;
        // The head leads a slow-turning body but stays within ±75° of it, so the neck never twists around.
        float twist = (float) TurnInertia.wrap(headYaw - bodyYaw);
        return bodyYaw + Math.max(-MAX_HEAD_TWIST, Math.min(MAX_HEAD_TWIST, twist));
    }

    private float headPitch(Location gaze) {
        return gaze == null ? bone.getSkeleton().getCurrentHeadPitch() : gaze.getPitch();
    }

    private static boolean sameBits(float a, float b) {
        return Float.floatToRawIntBits(a) == Float.floatToRawIntBits(b);
    }

    public void updateLocalTransform() {
        readInputs();
        if (!localStale) return;
        localMatrix.resetToIdentityMatrix();
        shiftPivotPoint();
        translateModelCenter();
        translateAnimation();
        rotateDefaultBoneRotation();
        rotateAnimation();
        scaleAnimation();
        shiftPivotPointBack();
        rotateByEntityYaw();
        tiltBody();
        localRevision++;
        localStale = false;
    }

    /** Takes in the pose and, for the root, the body's placement. */
    private void readInputs() {
        Vector3f translation = bone.poseTranslation();
        input(MOVE, translation.x);
        input(MOVE + 1, translation.y);
        input(MOVE + 2, translation.z);
        // Use IK rotation if available, otherwise use animation rotation
        Vector3f rotation = bone.poseRotation();
        input(TURN, rotation.x);
        input(TURN + 1, rotation.y);
        input(TURN + 2, rotation.z);
        // A hidden bone shrinks to nothing about its pivot, and every bone under it inherits the size.
        Vector3f size = bone.isHidden() ? null : getDisplayEntityScale();
        input(SIZE, size == null ? 0F : size.x / 2.5f);
        input(SIZE + 1, size == null ? 0F : size.y / 2.5f);
        input(SIZE + 2, size == null ? 0F : size.z / 2.5f);
        if (parent != null) return;

        input(YAW, bone.getSkeleton().passLocation().getYaw());
        ModeledEntity modeledEntity = bone.getSkeleton().getModeledEntity();
        if (modeledEntity == null) return;
        Quaterniondc tilt = modeledEntity.getBodyTilt();
        if (tilt != inputTilt) {
            inputTilt = tilt;
            localStale = true;
        }
        double offset = modeledEntity.getBodyOffset();
        input(BODY_OFFSET, offset);
        // The middle only matters to a body that leans or is raised.
        if (tilt != null || offset != 0D) input(BODY_MIDDLE, modeledEntity.getModelMiddleHeight());
    }

    private void input(int index, double value) {
        if (Double.doubleToRawLongBits(inputs[index]) == Double.doubleToRawLongBits(value)) return;
        inputs[index] = value;
        localStale = true;
    }

    /**
     * Places the whole model on its body: raised or lowered by its body offset (a model centred on its body) and
     * leaned by its body tilt, a world-space rotation about the middle of its cubes. Applied to the root after
     * everything else, so every bone, locator and mount point follows.
     */
    private void tiltBody() {
        if (parent != null) return;
        Quaterniondc tilt = inputTilt;
        double offset = inputs[BODY_OFFSET];
        if (tilt == null && offset == 0D) return;
        if (tiltMatrix == null) tiltMatrix = new TransformationMatrix();
        float middle = (float) inputs[BODY_MIDDLE];
        tiltMatrix.resetToIdentityMatrix();
        tiltMatrix.translateLocal(0, (float) (middle + offset), 0);
        if (tilt != null) {
            tilt.getEulerAnglesZYX(tiltAngles);
            tiltMatrix.rotateLocal(tiltAngles.x, tiltAngles.y, tiltAngles.z);
        }
        tiltMatrix.translateLocal(0, -middle, 0);
        TransformationMatrix.multiplyMatrices(tiltMatrix, localMatrix, localMatrix);
    }

    private void scaleAnimation() {
        localMatrix.scale(inputs[SIZE], inputs[SIZE + 1], inputs[SIZE + 2]);
    }

    //Shift to model center
    private void translateModelCenter() {
        localMatrix.translateLocal(modelCenter);

        //The bone is relative to its parent, so remove the offset of the parent
        if (parent != null) localMatrix.translateLocal(negativeParentModelCenter);
    }

    private void shiftPivotPoint() {
        localMatrix.translateLocal(negativePivot);
    }

    private void translateAnimation() {
        localMatrix.translateLocal((float) -inputs[MOVE], (float) inputs[MOVE + 1], (float) inputs[MOVE + 2]);
    }

    private void rotateAnimation() {
        double x = inputs[TURN], y = -inputs[TURN + 1], z = -inputs[TURN + 2];
        localMatrix.rotateAnimation(
                (float) (HALF_TURN_COSINE * x + HALF_TURN_SINE * z),
                (float) y,
                (float) (-HALF_TURN_SINE * x + HALF_TURN_COSINE * z));
    }

    private void rotateDefaultBoneRotation() {
        localMatrix.rotateLocal(defaultTurn);
    }

    private void shiftPivotPointBack() {
        //Remove the pivot point, go back to the model center
        localMatrix.translateLocal(pivot);
    }

    public void generateDisplay() {
        transform();
        // A mount point is never shown and getBoneLocation reads it from the matrices, so it needs no packet entity.
        if (bone.getBoneBlueprint().isMountPoint()) return;
        if (bone.getBoneBlueprint().isDisplayModel()) {
            if (bone.getBoneBlueprint().isNameTag()) {
                return;
            }
            initializeDisplayEntityBone();
            // An armor stand cannot be scaled, so an attachment has none and is skipped where displays are off.
            if (!bone.getBoneBlueprint().isAttachment()) initializeArmorStandBone();
        }
    }

    private void initializeDisplayEntityBone() {
        if (!DefaultConfig.useDisplayEntitiesWhenPossible) return;
        Location displayEntityLocation = getDisplayEntityTargetLocation();
        packetDisplayEntity = NMSManager.getAdapter().createPacketDisplayEntity(displayEntityLocation);
        initializeBoneModel(packetDisplayEntity, displayEntityLocation);
        packetDisplayEntity.sendLocationAndRotationPacket(displayEntityLocation, getDisplayEntityRotation());
    }

    private void initializeArmorStandBone() {
        armorStandBone = true;
        Location armorStandLocation = getArmorStandTargetLocation();
        EulerAngle armorStandRotation = getArmorStandEntityRotation();
        if (packetDisplayEntity == null) {
            packetArmorStandEntity = buildArmorStand(armorStandLocation, armorStandRotation);
        } else {
            armorStandPoseLocation = armorStandLocation;
            armorStandPoseRotation = armorStandRotation;
        }
    }

    /** Every bone of a model wears the model's one item definition and names its own case in it. */
    private void initializeBoneModel(PacketModelEntity entity, Location location) {
        String modelID = bone.getBoneBlueprint().getModelID();
        // An id that is not a bone of a model has no case to name; it keeps an item model of its own.
        if (BoneItemDefinitions.isBone(modelID))
            entity.initializeModel(location, BoneItemDefinitions.itemModel(modelID), BoneItemDefinitions.part(modelID));
        else entity.initializeModel(location, modelID);
    }

    private PacketModelEntity buildArmorStand(Location location, EulerAngle rotation) {
        PacketModelEntity armorStand = NMSManager.getAdapter().createPacketArmorStandEntity(location);
        initializeBoneModel(armorStand, location);
        armorStand.sendLocationAndRotationPacket(location, rotation);
        if (armorStandTint != null) armorStand.setHorseLeatherArmorColor(armorStandTint);
        return armorStand;
    }

    /** Whether this bone has a packet armor stand for viewers its display cannot reach, built or not yet. */
    public boolean hasArmorStand() {
        return armorStandBone;
    }

    /** The bone's packet armor stand, built now if no viewer needed it before; null for a bone without one. */
    PacketModelEntity armorStand() {
        PacketModelEntity armorStand = packetArmorStandEntity;
        if (armorStand != null || !armorStandBone) return armorStand;
        synchronized (bone.getSkeleton()) {
            if (packetArmorStandEntity == null)
                packetArmorStandEntity = buildArmorStand(armorStandPoseLocation, armorStandPoseRotation);
            return packetArmorStandEntity;
        }
    }

    /** Tints the armor stand, or the one built later. */
    void setArmorStandTint(Color color) {
        if (!armorStandBone) return;
        PacketModelEntity armorStand = packetArmorStandEntity;
        if (armorStand == null) {
            synchronized (bone.getSkeleton()) {
                armorStandTint = color;
                armorStand = packetArmorStandEntity;
            }
        }
        if (armorStand != null) armorStand.setHorseLeatherArmorColor(color);
    }

    private void rotateByEntityYaw() {
        //rotate by yaw amount
        if (parent == null) {
            localMatrix.rotateLocal(0, (float) -Math.toRadians((float) inputs[YAW] + 180), 0);
        }
    }

    /**
     * World offset, relative to the skeleton location, of a model-space point (blocks, Blockbench
     * axes) that belongs to this bone. Uses the same chain as mount points.
     */
    public void globalPoint(Vector3f modelSpacePoint, double[] result) {
        globalMatrix.transformPoint(modelSpacePoint.x - modelCenter.x, modelSpacePoint.y - modelCenter.y,
                modelSpacePoint.z - modelCenter.z, result);
    }

    /** The bone's world rotation with scale removed. */
    public org.joml.Quaterniond globalRotation(org.joml.Quaterniond result) {
        return globalMatrix.getRotation(result);
    }

    /**
     * Returns the bone's world position derived purely from the global
     * transform matrix, with no armor-stand pivot offset. Used for mount
     * points where the raw pivot position is needed.
     */
    protected Location getMountPointTargetLocation() {
        // Hoisted: getCurrentLocation() rebuilds a Location per call (NMS
        // body-rotation lookup + clone for dynamic entities) — snapshot once.
        return getMountPointTargetLocation(bone.getSkeleton().getCurrentLocation());
    }

    private Location getMountPointTargetLocation(Location currentLocation) {
        double[] translatedGlobalMatrix = globalMatrix.getTranslation();
        return new Location(currentLocation.getWorld(),
                translatedGlobalMatrix[0],
                translatedGlobalMatrix[1],
                translatedGlobalMatrix[2])
                .add(currentLocation);
    }

    protected Location getArmorStandTargetLocation() {
        Location currentLocation = bone.getSkeleton().getCurrentLocation();
        double[] position = new double[3];
        readTargetPosition(currentLocation, position, true);
        return createTargetLocation(currentLocation, position);
    }

    protected Location getDisplayEntityTargetLocation() {
        Location currentLocation = bone.getSkeleton().getCurrentLocation();
        double[] position = new double[3];
        readTargetPosition(currentLocation, position, false);
        return createTargetLocation(currentLocation, position);
    }

    protected EulerAngle getDisplayEntityRotation() {
        double[] rotation = new double[3];
        readTargetRotation(rotation, false);
        return new EulerAngle(rotation[0], rotation[1], rotation[2]);
    }

    protected EulerAngle getArmorStandEntityRotation() {
        double[] rotation = new double[3];
        readTargetRotation(rotation, true);
        return new EulerAngle(rotation[0], rotation[1], rotation[2]);
    }

    private void readTargetPosition(Location origin, double[] position, boolean armorStand) {
        globalMatrix.getTranslation(position);
        position[0] += origin.getX();
        position[1] += origin.getY();
        position[2] += origin.getZ();
        if (armorStand) position[1] -= BoneBlueprint.getARMOR_STAND_PIVOT_POINT_HEIGHT();
    }

    private Location createTargetLocation(Location origin, double[] position) {
        return new Location(origin.getWorld(), position[0], position[1], position[2], 180, 0);
    }

    private void readTargetRotation(double[] rotation, boolean armorStand) {
        globalMatrix.getRotation(rotation);
        if (armorStand) {
            rotation[0] = -rotation[0];
            rotation[1] = -rotation[1];
        } else {
            rotation[0] = -rotation[0];
            rotation[2] = -rotation[2];
        }
    }

    // ---- per-tick change detection ----------------------------------------
    // The model clock asks every visible bone to resend its move + metadata
    // packets every tick. Historically that happened unconditionally, so a
    // perfectly still NPC still blasted 2 packets per bone per viewer per tick.
    // We now cache the last-sent target transform per packet entity and skip the
    // resend when nothing moved. forceNextUpdate guarantees the first tick after
    // (re)display, and any non-transform change (tint, text) that still needs a
    // metadata packet, always goes out. See DefaultConfig.skipUnchangedBoneUpdates.
    private static final double TRANSFORM_EPSILON = 1.0E-4;
    // volatile: markDirty() is called from the main thread (damage flash, tint, text
    // changes) while sendUpdatePacket reads it on the async model-clock thread.
    private volatile boolean forceNextUpdate = true;
    private boolean armorStandStateValid = false;
    private double asLx, asLy, asLz, asRx, asRy, asRz;
    private boolean displayStateValid = false;
    private double deLx, deLy, deLz, deRx, deRy, deRz, deSx, deSy, deSz;

    /**
     * Forces this bone to resend its packets on the next tick regardless of whether
     * its transform changed. Call after any non-transform mutation that relies on the
     * per-tick metadata packet to reach clients (tint/leather-armor color, text).
     */
    public void markDirty() {
        forceNextUpdate = true;
    }

    public void sendUpdatePacket(AbstractPacketBundle packetBundle) {
        boolean force = forceNextUpdate || !DefaultConfig.skipUnchangedBoneUpdates;
        forceNextUpdate = false;

        if (packetArmorStandEntity != null && packetArmorStandEntity.hasViewers()) {
            Location origin = bone.getSkeleton().passLocation();
            readTargetPosition(origin, positionBuffer, true);
            readTargetRotation(rotationBuffer, true);
            if (force || armorStandChanged(positionBuffer, rotationBuffer)) {
                if (packetBundle == null) packetBundle = packetArmorStandEntity.createPacketBundle();
                sendArmorStandUpdatePacket(packetBundle, createTargetLocation(origin, positionBuffer),
                        new EulerAngle(rotationBuffer[0], rotationBuffer[1], rotationBuffer[2]));
            }
        }
        if (packetDisplayEntity != null && packetDisplayEntity.hasViewers()) {
            if (isRidden()) {
                // Between pose ticks viewers are still gliding to the last pose; a forced pose goes out at once.
                int interval = bone.getSkeleton().riddenPoseInterval();
                if (!force && !bone.getSkeleton().isRiddenPoseTick(interval)) return;
                readRiddenPose();
                // A viewer whose connection fell behind skipped a pose, so a still bone sends it one more.
                if (force || riddenChanged() || packetDisplayEntity.owesPose()) {
                    if (packetBundle == null) packetBundle = packetDisplayEntity.createPacketBundle();
                    sendRiddenPosePacket(packetBundle, interval);
                }
                return;
            }
            Location origin = bone.getSkeleton().passLocation();
            readTargetPosition(origin, positionBuffer, false);
            readTargetRotation(rotationBuffer, false);
            globalMatrix.getScale(scaleBuffer);
            if (force || displayChanged(positionBuffer, rotationBuffer, scaleBuffer) || packetDisplayEntity.owesPose()) {
                if (packetBundle == null) packetBundle = packetDisplayEntity.createPacketBundle();
                sendDisplayEntityUpdatePacket(packetBundle, createTargetLocation(origin, positionBuffer),
                        new EulerAngle(rotationBuffer[0], rotationBuffer[1], rotationBuffer[2]), scaleBuffer);
            }
        }

    }

    /** Refresh packet-entity state once at admission, even when no viewer existed. */
    void prepareDisplayPose(AbstractPacketBundle packetBundle) {
        Location origin = bone.getSkeleton().passLocation();
        if (armorStandBone) {
            readTargetPosition(origin, positionBuffer, true);
            readTargetRotation(rotationBuffer, true);
            sendArmorStandUpdatePacket(packetBundle, createTargetLocation(origin, positionBuffer),
                    new EulerAngle(rotationBuffer[0], rotationBuffer[1], rotationBuffer[2]));
        }
        if (packetDisplayEntity != null) {
            if (isRidden()) {
                readRiddenPose();
                // Admission runs on the primary thread; the next clock pass sets the model's own interval.
                sendRiddenPosePacket(packetBundle, 1);
                return;
            }
            readTargetPosition(origin, positionBuffer, false);
            readTargetRotation(rotationBuffer, false);
            globalMatrix.getScale(scaleBuffer);
            sendDisplayEntityUpdatePacket(packetBundle, createTargetLocation(origin, positionBuffer),
                    new EulerAngle(rotationBuffer[0], rotationBuffer[1], rotationBuffer[2]), scaleBuffer);
        }
    }

    // ---- ridden placement ----------------------------------------------------
    // The display rides the entity as a packet passenger (Skeleton.setRiddenPlacement), so viewers put it at
    // the seat every tick and only its transformation changes. The entity position never enters the pose.
    private volatile int riddenVehicleId = -1;
    private final double[] seatBuffer = new double[3];
    private final Vector3f translationBuffer = new Vector3f();
    // Reused every pass: the packet layer reads the seat at once and keeps nothing of it.
    private final Location seatLocation = new Location(null, 0, 0, 0, 180, 0);
    private boolean riddenStateValid = false;
    private double rdTx, rdTy, rdTz, rdRx, rdRy, rdRz, rdSx, rdSy, rdSz;

    private boolean isRidden() {
        return riddenVehicleId != -1;
    }

    /**
     * Mounts the display on the vehicle, or frees it with -1; either way the next pass resends the full pose.
     * Returns the mount packet step for the skeleton to run on the main thread into its bundle (which may be null),
     * or null when nothing changes.
     */
    Consumer<AbstractPacketBundle> setRiddenVehicle(int vehicleId) {
        if (packetDisplayEntity == null || !packetDisplayEntity.supportsRiddenPlacement()) return null;
        if (riddenVehicleId == vehicleId) return null;
        riddenVehicleId = vehicleId;
        // A ridden display is placed by its viewers, never teleported, and the rotation MagmaCore puts back after
        // every passenger packet (a horse turns each passenger it takes to its own view) must land at once; a free
        // display glides one tick between its per-tick teleports. This pass's pose packet carries the change.
        packetDisplayEntity.setTeleportDuration(vehicleId == -1 ? 1 : 0);
        // The free pose carries no translation and the ridden pose no position, so neither cache applies.
        displayStateValid = false;
        riddenStateValid = false;
        forceNextUpdate = true;
        sentLow = Double.NaN;
        cullingHoldPoses = CULLING_HOLD_POSES;
        PacketModelEntity display = packetDisplayEntity;
        return vehicleId == -1 ? bundle -> display.dismount(bundle) : bundle -> display.mountTo(vehicleId, bundle);
    }

    // ---- off-screen culling ----------------------------------------------------
    // Java viewers skip drawing a display whose culling box is off screen. The box stands on the entity, up from it
    // or down from it when its height is negative, and viewers widen it by half a block on every side, so it can hold
    // cubes that stay within CULLING_MARGIN of the entity on its other side. A bone reaching further both ways gets
    // no box and is drawn wherever it is. A ridden display stands on the seat; a free one on its own display point.
    private static final double CULLING_MARGIN = 0.45D;
    // Poses after a change of placement that keep no box, while viewers move the display to its new spot.
    private static final int CULLING_HOLD_POSES = 3;
    private float cullingWidth, cullingHeight;
    private double sentLow = Double.NaN, sentHigh, sentReach;
    private int cullingHoldPoses;

    /**
     * Before a pose goes out, makes this display's culling box hold its cubes in that pose and in the one before it,
     * which viewers are still gliding from. {@code centerY} and {@code centerReach} place the point the display
     * stands on above, and away from the vertical axis of, the entity; the cubes stay within the bone's display reach,
     * times its scale, of that point however it turns. The box only changes when the poses leave it, and the change
     * goes out with this pose.
     */
    private void cullFor(double centerY, double centerReach, double[] scale) {
        double reach = bone.getBoneBlueprint().getDisplayReach();
        if (reach <= 0D) return;
        double radius = reach * Math.max(Math.abs(scale[0]), Math.max(Math.abs(scale[1]), Math.abs(scale[2])));
        double poseLow = centerY - radius, poseHigh = centerY + radius, poseReach = centerReach + radius;
        double low = poseLow, high = poseHigh, across = poseReach;
        if (!Double.isNaN(sentLow)) {
            low = Math.min(low, sentLow);
            high = Math.max(high, sentHigh);
            across = Math.max(across, sentReach);
        }
        sentLow = poseLow;
        sentHigh = poseHigh;
        sentReach = poseReach;
        if (!DefaultConfig.cullOffscreenBones || cullingHoldPoses > 0 || !Double.isFinite(low + high + across)) {
            if (cullingHoldPoses > 0) cullingHoldPoses--;
            applyCullingBox(0F, 0F);
            return;
        }
        if (cullingBoxHolds(cullingWidth, cullingHeight, low, high, across)) return;
        float[] box = cullingBoxFor(low, high, across);
        applyCullingBox(box[0], box[1]);
    }

    /**
     * Whether a culling box of this width and height, height negative when it hangs down, holds cubes spanning
     * {@code low} to {@code high} above the entity and {@code across} from its vertical axis. No box holds nothing,
     * so a bone without one gets a new box as soon as its cubes fit one.
     */
    static boolean cullingBoxHolds(float width, float height, double low, double high, double across) {
        if (width <= 0F || height == 0F || across > width / 2D) return false;
        return height > 0F ? low >= -CULLING_MARGIN && high <= height : high <= CULLING_MARGIN && low >= height;
    }

    /**
     * A culling box with room to spare for cubes spanning {@code low} to {@code high} above the entity and
     * {@code across} from its vertical axis: up from the entity when they stay above it, give or take the margin,
     * down from it when they stay below, otherwise none ({0, 0}).
     */
    static float[] cullingBoxFor(double low, double high, double across) {
        float width = padCulling(2D * across);
        if (low >= -CULLING_MARGIN) return new float[]{width, padCulling(Math.max(high, 0.0625D))};
        if (high <= CULLING_MARGIN) return new float[]{width, -padCulling(-low)};
        return new float[]{0F, 0F};
    }

    private static float padCulling(double size) {
        return (float) (size * 1.25D + 0.125D);
    }

    private void applyCullingBox(float width, float height) {
        if (width == cullingWidth && height == cullingHeight) return;
        cullingWidth = width;
        cullingHeight = height;
        packetDisplayEntity.setCullingBox(width, height);
    }

    /**
     * Pose relative to the seat. Viewers rotate a fixed display by its own yaw before applying the
     * transformation, and bones face yaw 180 (see createTargetLocation), so x and z flip.
     */
    private void readRiddenPose() {
        globalMatrix.getTranslation(positionBuffer);
        bone.getSkeleton().getSeatOffset(seatBuffer);
        translationBuffer.set(
                (float) -(positionBuffer[0] - seatBuffer[0]),
                (float) (positionBuffer[1] - seatBuffer[1]),
                (float) -(positionBuffer[2] - seatBuffer[2]));
        readTargetRotation(rotationBuffer, false);
        globalMatrix.getScale(scaleBuffer);
    }

    private boolean riddenChanged() {
        if (!riddenStateValid) return true;
        return !same(rdTx, translationBuffer.x) || !same(rdTy, translationBuffer.y) || !same(rdTz, translationBuffer.z)
                || !same(rdRx, rotationBuffer[0]) || !same(rdRy, rotationBuffer[1]) || !same(rdRz, rotationBuffer[2])
                || !same(rdSx, scaleBuffer[0]) || !same(rdSy, scaleBuffer[1]) || !same(rdSz, scaleBuffer[2]);
    }

    private void sendRiddenPosePacket(AbstractPacketBundle packetBundle, int interval) {
        Location origin = bone.getSkeleton().passLocation();
        // Location.setWorld wraps the world in a new reference each call, so it only runs when the world changes.
        if (!seatLocation.isWorldLoaded() || seatLocation.getWorld() != origin.getWorld())
            seatLocation.setWorld(origin.getWorld());
        seatLocation.setX(origin.getX() + seatBuffer[0]);
        seatLocation.setY(origin.getY() + seatBuffer[1]);
        seatLocation.setZ(origin.getZ() + seatBuffer[2]);
        cullFor(translationBuffer.y, Math.hypot(translationBuffer.x, translationBuffer.z), scaleBuffer);
        // The packet layer copies the translation if it keeps it, so the buffer goes as it is.
        packetDisplayEntity.generateRiddenTransformationPackets(packetBundle, seatLocation, translationBuffer,
                new EulerAngle(rotationBuffer[0], rotationBuffer[1], rotationBuffer[2]),
                (float) scaleBuffer[0] * 2.5f, (float) scaleBuffer[1] * 2.5f, (float) scaleBuffer[2] * 2.5f,
                // Each pose glides over the whole interval, so viewers reach it as the next one arrives.
                Math.max(0, DefaultConfig.riddenBoneInterpolationTicks) * interval);
        rdTx = translationBuffer.x;
        rdTy = translationBuffer.y;
        rdTz = translationBuffer.z;
        rdRx = rotationBuffer[0];
        rdRy = rotationBuffer[1];
        rdRz = rotationBuffer[2];
        rdSx = scaleBuffer[0];
        rdSy = scaleBuffer[1];
        rdSz = scaleBuffer[2];
        riddenStateValid = true;
    }

    private boolean armorStandChanged(double[] position, double[] rotation) {
        if (!armorStandStateValid) return true;
        return !same(asLx, position[0]) || !same(asLy, position[1]) || !same(asLz, position[2])
                || !same(asRx, rotation[0]) || !same(asRy, rotation[1]) || !same(asRz, rotation[2]);
    }

    private boolean displayChanged(double[] position, double[] rotation, double[] scale) {
        if (!displayStateValid) return true;
        return !same(deLx, position[0]) || !same(deLy, position[1]) || !same(deLz, position[2])
                || !same(deRx, rotation[0]) || !same(deRy, rotation[1]) || !same(deRz, rotation[2])
                || !same(deSx, scale[0]) || !same(deSy, scale[1]) || !same(deSz, scale[2]);
    }

    private static boolean same(double a, double b) {
        return Math.abs(a - b) < TRANSFORM_EPSILON;
    }

    private void sendArmorStandUpdatePacket(AbstractPacketBundle packetBundle, Location loc, EulerAngle rot) {
        if (armorStandBone) {
            PacketModelEntity armorStand = packetArmorStandEntity;
            if (armorStand != null) {
                armorStand.generateLocationAndRotationAndScalePackets(
                        packetBundle,
                        loc,
                        rot,
                        1f);
            } else {
                // Not built yet: no viewer could receive the pose, so it is kept for the build.
                armorStandPoseLocation = loc;
                armorStandPoseRotation = rot;
            }
            asLx = loc.getX();
            asLy = loc.getY();
            asLz = loc.getZ();
            asRx = rot.getX();
            asRy = rot.getY();
            asRz = rot.getZ();
            armorStandStateValid = true;
        }
    }

    private void sendDisplayEntityUpdatePacket(AbstractPacketBundle packetBundle, Location loc, EulerAngle rot, double[] scale) {
        if (packetDisplayEntity != null) {
            // A free display stands on its own display point.
            cullFor(0D, 0D, scale);
            packetDisplayEntity.generateLocationAndRotationAndScalePackets(
                    packetBundle,
                    loc,
                    rot,
                    (float) scale[0] * 2.5f,
                    (float) scale[1] * 2.5f,
                    (float) scale[2] * 2.5f);
            deLx = loc.getX();
            deLy = loc.getY();
            deLz = loc.getZ();
            deRx = rot.getX();
            deRy = rot.getY();
            deRz = rot.getZ();
            deSx = scale[0];
            deSy = scale[1];
            deSz = scale[2];
            displayStateValid = true;
        }
    }

    /** The size the bone is drawn at after the last transform, per axis, its parents' sizes included. */
    void readDrawnScale(double[] scale) {
        globalMatrix.getScale(scale);
    }

    protected Vector3f getDisplayEntityScale() {
        Vector3f animScale = bone.poseScale();
        float scaleX = animScale.x == -1 ? 2.5f : animScale.x * 2.5f;
        float scaleY = animScale.y == -1 ? 2.5f : animScale.y * 2.5f;
        float scaleZ = animScale.z == -1 ? 2.5f : animScale.z * 2.5f;
        //Only the root bone/head should be scaling up globally like this, otherwise the scale will be inherited by each bone and then become progressively larger or smaller
        if (bone.getParent() == null) {
            // scaleModifier already tracks the underlying LivingEntity's generic_scale
            // attribute (ModeledEntity.tick refreshes it every tick). A ModeledEntity is
            // never itself a Bukkit LivingEntity, so no extra attribute lookup is needed.
            double scaleModifier = bone.getSkeleton().getModeledEntity().getScaleModifier();
            scaleX *= (float) scaleModifier;
            scaleY *= (float) scaleModifier;
            scaleZ *= (float) scaleModifier;
        }
        // An attachment's first bone fits the model it carries to the bone wearing it.
        if (attachmentScale != null) {
            scaleX *= attachmentScale.x;
            scaleY *= attachmentScale.y;
            scaleZ *= attachmentScale.z;
        }
        return new Vector3f(scaleX, scaleY, scaleZ);
    }

}
