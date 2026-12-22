package com.magmaguy.freeminecraftmodels.customentity;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.internal.AbstractPacketBundle;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.core.Bone;
import com.magmaguy.freeminecraftmodels.customentity.core.RegisterModelEntity;
import com.magmaguy.freeminecraftmodels.customentity.core.SkeletonWatchers;
import com.magmaguy.freeminecraftmodels.customentity.core.TravelOrientation;
import com.magmaguy.freeminecraftmodels.customentity.core.TravelTilt;
import com.magmaguy.freeminecraftmodels.customentity.core.TurnInertia;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.dataconverter.HitboxBlueprint;
import com.magmaguy.freeminecraftmodels.utils.ImmutableMapSnapshots;
import com.magmaguy.magmacore.util.AttributeManager;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class DynamicEntity extends ModeledEntity {
    //Note: currently only storing these when they spawn, can't think of a reason why that might be bad for now
    private static final ConcurrentHashMap<UUID, DynamicEntity>
            dynamicEntities = new ConcurrentHashMap<>();
    private static final NamespacedKey namespacedKey = new NamespacedKey(MetadataHandler.PLUGIN, "DynamicEntity");
    @Getter
    @Setter
    private boolean damagesOnContact = true;
    /**
     * Whether the model's position and rotation should be synced with the underlying entity.
     * When true (default), the model follows the entity's location and head rotation.
     * When false, the model stays at its current position and can be moved independently via teleport().
     */
    @Getter
    private boolean syncMovement = true;
    /**
     * When true, the underlying entity's invisibility potion is cosmetic
     * (used to hide the vanilla model while showing the custom one) and
     * should NOT hide the custom model bones.
     */
    @Getter
    private boolean cosmeticInvisibility = false;
    /**
     * When true, the entity stays hidden by default but each Java viewer of the model tracks it as an
     * invisible, bare body (see SkeletonWatchers), so the display bones can ride it like a mount's.
     */
    @Getter
    private boolean viewerTrackedBody = false;
    /**
     * When true, clients get an invisible Interaction entity over the model, so players click the model they see
     * instead of the body's own box. It takes the size of the model's {@code hitbox} bone, or of the model's own
     * bounds when it has none. Off by default: a box that covers a long or rotated model would also catch clicks in
     * its empty corners. Takes effect within two ticks.
     */
    @Getter
    @Setter
    private volatile boolean clickSurface = false;
    private boolean isEvokerAttacking = false;
    // The model's facing, stepped once per model tick toward the mob's body yaw. Read from any thread.
    private final TurnInertia turnInertia = new TurnInertia();
    private volatile float modelYaw = Float.NaN;
    /**
     * How the model leans with its travel; upright by default. A flying or swimming creature can lead with its
     * top or its front instead (see {@link TravelOrientation}).
     */
    @Getter
    private volatile TravelOrientation travelOrientation = TravelOrientation.UPRIGHT;
    // How the model leans while its mob swims; null leans as it does on land.
    private volatile TravelOrientation swimOrientation;
    // A diving pet's model leans with its swim while ridden; any other ridden model stands upright.
    private volatile boolean leansWhileRidden;
    // Stepped only by the model tick, under the skeleton's lock.
    private final TravelTilt travelTilt = new TravelTilt();
    // Whether the body tilt is the travel lean's, still easing out; a tilt set through setBodyTilt is left alone.
    private boolean travelLeaning;
    // Cube root of the hitbox bone's volume at scale 1; 0 when the model has none, -1 until computed.
    private double hitboxSize = -1;
    // The part of the mob's scale that only lifts its saddle onto the model's seat bone (see liftSaddleTo).
    private volatile double seatScale = 1;
    /**
     * Whether the mob was spawned only to carry this model, as /fmm spawn does, so it goes with the model when
     * FreeMinecraftModels stops or reloads. A mob that was there before its model stays (see {@link #shutdownRemove}).
     */
    @Setter
    private boolean bodyOwned;
    // How the mob looked before its model hid it; null until it has one.
    private BodyLook bodyLook;

    private record BodyLook(boolean shown, boolean invisible) {
        static BodyLook of(LivingEntity body) {
            // Saved to disk while it wore a model, the mob is still hidden for that model, not for itself.
            if (body.getPersistentDataContainer().has(namespacedKey, PersistentDataType.BYTE))
                return new BodyLook(true, false);
            return new BodyLook(body.isVisibleByDefault(), body.isInvisible());
        }
    }

    public DynamicEntity(String entityID, Location targetLocation) {
        super(entityID, targetLocation);
        setModeledEntityHitByProjectileCallback((projectile, entity) -> entity.damage(projectile));
        setHitboxContactCallback((player, modeledEntity) -> {
            if (!damagesOnContact) return;
            // A rider always touches the model it rides: never hit them for it.
            if (isRiddenBy(player)) return;
            if (underlyingEntity instanceof LivingEntity livingEntity && !livingEntity.hasAI() ||
                    underlyingEntity instanceof Mob mob && !mob.isAware()) {
                return;
            }
            modeledEntity.attack(player);
        });
    }

    /**
     * Whether the player rides this model: on its underlying mob (a mount horse) or on one of its seats.
     */
    private boolean isRiddenBy(Player player) {
        Entity vehicle = player.getVehicle();
        if (vehicle == null) return false;
        if (underlyingEntity != null && vehicle.getUniqueId().equals(underlyingEntity.getUniqueId())) return true;
        var mounts = getMountPointManager();
        return mounts != null && mounts.isMountVehicle(vehicle);
    }

    public static boolean isDynamicEntity(Entity entity) {
        return dynamicEntities.containsKey(entity.getUniqueId());
    }

    public static DynamicEntity getDynamicEntity(Entity entity) {
        return dynamicEntities.get(entity.getUniqueId());
    }

    public static HashMap<UUID, DynamicEntity> getDynamicEntities() {
        return ImmutableMapSnapshots.hashMapCopyOf(dynamicEntities);
    }

    @Nullable
    public static DynamicEntity create(String entityID, LivingEntity livingEntity) {
        FileModelConverter fileModelConverter = FileModelConverter.getModel(entityID);
        if (fileModelConverter == null) return null;
        DynamicEntity previous = removePreviousModel(livingEntity);
        DynamicEntity dynamicEntity = new DynamicEntity(entityID, livingEntity.getLocation());
        dynamicEntity.spawn(livingEntity);
        dynamicEntity.takeOver(previous);
        boolean bedrockUsesUnderlyingEntity = DefaultConfig.sendCustomModelsToBedrockClientsV2
                && dynamicEntity.getBedrockModeledEntity() != null
                && dynamicEntity.getBedrockModeledEntity().isAvailable()
                && dynamicEntity.getBedrockModeledEntity().isUsingUnderlyingEntity();
        // Paper-only per-viewer suppression. Java clients honour this; Geyser does NOT
        // reliably honour it at the NMS fetch level, so on its own it leaves the mob
        // visible to Bedrock viewers underneath the FMM bone attachables.
        livingEntity.setVisibleByDefault(false);
        // Base-entity INVISIBLE flag (same flag invisibility potions toggle). Geyser
        // does translate this one — Bedrock viewers see the underlying mob as
        // invisible, so only the bone packet armor stands render. Required for FMM
        // disguises on EliteMobs custom bosses to appear correctly on Bedrock.
        livingEntity.setInvisible(!bedrockUsesUnderlyingEntity);
        // Java viewers of the model track this body so the bones can ride it: it is shown to them at admission
        // with its equipment emptied and its invisible flag set on the wire, so a mob Bedrock sees in the flesh
        // still renders nothing for them.
        dynamicEntity.viewerTrackedBody = DefaultConfig.modelViewersTrackHiddenBodies;
        Bukkit.getOnlinePlayers().forEach(player -> {
            if (player.getWorld().equals(dynamicEntity.getLocation().getWorld())) {
                player.hideEntity(MetadataHandler.PLUGIN, livingEntity);
            }
        });

        livingEntity.getPersistentDataContainer().set(namespacedKey, PersistentDataType.BYTE, (byte) 0);
        return dynamicEntity;
    }

    /**
     * Creates a DynamicEntity wrapping the given living entity, using an
     * invisibility potion instead of hiding the entity from clients.
     * This keeps the entity tracked client-side (needed for vehicle steering).
     */
    @Nullable
    public static DynamicEntity createWithInvisibility(String entityID, LivingEntity livingEntity) {
        FileModelConverter fileModelConverter = FileModelConverter.getModel(entityID);
        if (fileModelConverter == null) return null;
        DynamicEntity previous = removePreviousModel(livingEntity);
        DynamicEntity dynamicEntity = new DynamicEntity(entityID, livingEntity.getLocation());
        dynamicEntity.spawn(livingEntity);
        dynamicEntity.takeOver(previous);

        // Make invisible instead of hiding from clients — the entity stays
        // tracked so passengers can steer it
        livingEntity.addPotionEffect(new PotionEffect(
                PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false));
        dynamicEntity.cosmeticInvisibility = true;

        livingEntity.getPersistentDataContainer().set(namespacedKey, PersistentDataType.BYTE, (byte) 0);
        return dynamicEntity;
    }

    /**
     * A mob wears one model. Without this, the model it already had kept running and drawing next to the new one,
     * and the lookups only found the new one, so nothing could reach the old one to hide or remove it.
     */
    @Nullable
    private static DynamicEntity removePreviousModel(LivingEntity livingEntity) {
        DynamicEntity previous = dynamicEntities.get(livingEntity.getUniqueId());
        if (previous != null) previous.removeKeepingBody();
        return previous;
    }

    /** The mob's own look and owner are those from before its first model. */
    private void takeOver(@Nullable DynamicEntity previous) {
        if (previous == null) return;
        bodyLook = previous.bodyLook;
        bodyOwned = previous.bodyOwned;
    }

    public void spawn(LivingEntity entity) {
        bodyLook = BodyLook.of(entity);
        super.spawn(entity);
    }

    @Override
    protected void onSpawnComplete() {
        if (getBedrockModeledEntity() != null) {
            getBedrockModeledEntity().bindToUnderlyingEntity((LivingEntity) getUnderlyingEntity());
        }
        dynamicEntities.put(getUnderlyingEntity().getUniqueId(), this);
        syncSkeletonWithEntity(false);
    }

    @Override
    protected void onSpawnFailed() {
        if (underlyingEntity != null) {
            dynamicEntities.remove(underlyingEntity.getUniqueId(), this);
        }
    }

    @Override
    public void tick(AbstractPacketBundle abstractPacketBundle) {
        // The rider reads below happen at most once per tick; see tickSteeringRider and tickRiddenByPlayer.
        tickRiderRead = false;
        tickRiddenRead = false;
        tickRider = null;
        //todo: investigate if this is still necessary since everything now updates anyway, at least for animations
        syncSkeletonWithEntity(true);
        updateModelYaw();
        boolean swimming = isSwimming();
        updateTravelTilt(swimming);
        getAnimationComponent().setSwimming(swimming);
        super.tick(abstractPacketBundle);
    }

    /** Sets how the model leans with its travel; null stands it upright again. */
    public void setTravelOrientation(@Nullable TravelOrientation orientation) {
        travelOrientation = orientation == null ? TravelOrientation.UPRIGHT : orientation;
    }

    /**
     * Sets how the model leans while its mob swims: a penguin that walks upright leads with its front in water.
     * Null leans as it does on land.
     */
    public void setSwimOrientation(@Nullable TravelOrientation orientation) {
        swimOrientation = orientation;
    }

    /** Lets the model lean with its travel while a player rides it, as a diving pet does. */
    public void setLeansWhileRidden(boolean leans) {
        leansWhileRidden = leans;
    }

    /**
     * Whether the mob swims: it is in water and off the ground. A mob that wades along a shallow bottom walks. Read on
     * the model clock, so it is the mob's state as of its last tick.
     */
    public boolean isSwimming() {
        Entity entity = underlyingEntity;
        return entity != null && entity.isValid() && entity.isInWater() && !entity.isOnGround();
    }

    /**
     * Leans the model with its travel, after its facing and before the bones transform. An upright model skips
     * the work, and leaves alone any tilt set through {@link #setBodyTilt}; one that just turned upright again
     * eases out of its last lean like any other stop.
     */
    private void updateTravelTilt(boolean swimming) {
        TravelOrientation swim = swimOrientation;
        TravelOrientation orientation = swimming && swim != null ? swim : travelOrientation;
        if (orientation.style() == TravelOrientation.Style.UPRIGHT && !travelLeaning) {
            travelTilt.reset();
            return;
        }
        if (underlyingEntity == null || !underlyingEntity.isValid()) return;
        Location at = underlyingEntity.getLocation();
        boolean ridden = tickRiddenByPlayer();
        boolean free = !isDying() && syncMovement && (leansWhileRidden || !ridden);
        // A swim moves the body by its velocity every tick, so the lean follows that velocity as it is, in step with
        // the swim's wave, instead of smoothing it out of positions a quarter of a wave late. A rider's client moves
        // the body it steers and the server only snaps it there, so its velocity reads zero; a ridden lean comes from
        // its positions.
        org.joml.Vector3d motion = null;
        if (swimming && swim != null && !ridden) {
            org.bukkit.util.Vector velocity = underlyingEntity.getVelocity();
            motion = new org.joml.Vector3d(velocity.getX(), velocity.getY(), velocity.getZ());
        }
        org.joml.Quaterniond lean = travelTilt.step(at.getX(), at.getY(), at.getZ(), motion, modelYaw, orientation, free);
        travelLeaning = lean != null;
        setBodyTilt(lean);
    }

    /**
     * Steps the model's facing toward the mob's body yaw once per model tick, before the bones transform, so the
     * bones, the hitbox, locators and the Bedrock carrier all read one yaw. Ridden models turn instantly: their
     * rider's camera and body follow the mob itself.
     */
    private void updateModelYaw() {
        if (isDying() || !syncMovement || underlyingEntity == null || !underlyingEntity.isValid()) return;
        float target = targetBodyYaw(underlyingEntity.getLocation(), tickSteeringRider());
        if (!DefaultConfig.weightedTurning || Float.isNaN(turnInertia.getYaw()) || tickRiddenByPlayer())
            turnInertia.reset(target);
        else
            turnInertia.step(target, turnSize(), DefaultConfig.turnSpeedCap, DefaultConfig.turnAcceleration);
        modelYaw = turnInertia.getYaw();
    }

    private boolean isRiddenByPlayer() {
        if (carriesPlayer(underlyingEntity)) return true;
        return getMountPointManager() != null && getMountPointManager().hasOccupant();
    }

    // The model tick's rider reads, each taken at most once per tick instead of once per step that needs it. Only
    // the model clock's tick, which runs under the skeleton's lock, touches these.
    private boolean tickRiderRead, tickRiddenRead, tickRidden;
    private Player tickRider;

    /** {@link #steeringRider()} as this tick first read it. */
    @Nullable
    private Player tickSteeringRider() {
        if (!tickRiderRead) {
            tickRider = steeringRider();
            tickRiderRead = true;
        }
        return tickRider;
    }

    /** {@link #isRiddenByPlayer()} as this tick first read it. */
    private boolean tickRiddenByPlayer() {
        if (!tickRiddenRead) {
            tickRidden = isRiddenByPlayer();
            tickRiddenRead = true;
        }
        return tickRidden;
    }

    /**
     * Scales the mob so its saddle, the seat a vanilla rider steers it from, lands on the given seat bone at the
     * model's rest pose: the bone's Blockbench origin, in blocks from the model's feet, at the model's own scale. A
     * live bone position would depend on whether the model clock has posed the skeleton yet and on the animation
     * playing. The model leaves that scale out and keeps its size. Does nothing when the server cannot report the
     * saddle height.
     */
    public void liftSaddleTo(Bone seat) {
        liftSaddleToHeight(seat.getBoneBlueprint().getOriginalOrigin().y);
    }

    /**
     * {@link #liftSaddleTo(Bone)} for a seat given as a height above the model's feet, in Blockbench pixels at the
     * model's scale 1, for a model without a seat bone.
     */
    public void liftSaddleToHeight(double pixels) {
        Attribute scaleAttribute = AttributeManager.getAttribute("generic_scale");
        if (scaleAttribute == null || !(underlyingEntity instanceof LivingEntity livingEntity)) return;
        AttributeInstance scale = livingEntity.getAttribute(scaleAttribute);
        org.bukkit.util.Vector saddle = NMSManager.getAdapter().getPassengerSeatOffset(underlyingEntity, 0);
        if (scale == null || saddle == null || saddle.getY() <= 0) return;
        // The model's scale as the clock computes it, read here rather than waiting for the clock to publish it.
        double seatHeight = pixels / 16d * (scale.getValue() / seatScale);
        if (seatHeight <= 0) return;
        // The saddle height grows with the mob's scale, which the attribute caps at 1/16 to 16.
        double target = Math.max(0.0625, Math.min(16, scale.getBaseValue() * seatHeight / saddle.getY()));
        seatScale *= target / scale.getBaseValue();
        scale.setBaseValue(target);
    }

    @Override
    protected double seatScale() {
        return seatScale;
    }

    /**
     * Whether the mob carries a saddle its first passenger steers it by: a horse's, or a nautilus's on a server that
     * has the nautilus.
     */
    private boolean saddled() {
        if (underlyingEntity instanceof AbstractHorse horse) return horse.getInventory().getSaddle() != null;
        return SwimMounts.isSaddled(underlyingEntity);
    }

    /**
     * Seats the player on the mob itself when it is a saddled horse or nautilus nobody rides, as a vanilla rider who
     * steers it. Returns whether they now ride it.
     */
    public boolean seatSteeringRider(Player player) {
        if (underlyingEntity == null || !saddled() || !underlyingEntity.getPassengers().isEmpty()) return false;
        return underlyingEntity.addPassenger(player);
    }

    /** Whether a player could steer this mob: vanilla lets the first passenger of a saddled horse or nautilus ride it. */
    public boolean isSteerableMount() {
        return underlyingEntity != null && saddled();
    }

    public boolean hasSteeringRider() {
        return steeringRider() != null;
    }

    /**
     * The player steering this mob, as vanilla lets the first passenger of a saddled horse or nautilus do; null
     * otherwise.
     */
    @Nullable
    private Player steeringRider() {
        if (underlyingEntity == null || !saddled()) return null;
        List<Entity> passengers = underlyingEntity.getPassengers();
        return !passengers.isEmpty() && passengers.get(0) instanceof Player player ? player : null;
    }

    /** Whether a player rides this entity directly or on top of other passengers, such as a seat entity. */
    private static boolean carriesPlayer(Entity vehicle) {
        for (Entity passenger : vehicle.getPassengers())
            if (passenger instanceof Player || carriesPlayer(passenger)) return true;
        return false;
    }

    /**
     * Size in blocks for turning: the cube root of the hitbox bone's volume times the mob's scale, or of the mob's
     * own box (already scaled) when the model has no hitbox bone.
     */
    private double turnSize() {
        if (hitboxSize < 0) {
            HitboxBlueprint hitbox = getSkeletonBlueprint() == null ? null : getSkeletonBlueprint().getHitbox();
            double volume = hitbox == null ? 0 : hitbox.getWidthX() * hitbox.getWidthZ() * hitbox.getHeight();
            hitboxSize = volume > 0 ? Math.cbrt(volume) : 0;
        }
        if (hitboxSize > 0) return hitboxSize * getScaleModifier();
        double width = underlyingEntity.getWidth();
        return Math.cbrt(width * width * underlyingEntity.getHeight());
    }

    Evoker getEvokerForWatchdog() {
        if (!(underlyingEntity instanceof Evoker evoker)
                || !evoker.isValid()
                || !hasAnimation("attack")) {
            isEvokerAttacking = false;
            return null;
        }
        return evoker;
    }

    void updateEvokerAttackState(boolean attacking) {
        if (attacking && !isEvokerAttacking) {
            playAnimation("attack", false, false);
        }
        isEvokerAttacking = attacking;
    }

    /** {@code inTick} is true only from the model tick, which may reuse its once-per-tick rider read. */
    private void syncSkeletonWithEntity(boolean inTick) {
        if (isDying()) return;

        if ((underlyingEntity == null || !underlyingEntity.isValid())) {
            remove();
            return;
        }

        // Skip all syncing if movement sync is disabled
        if (!syncMovement) return;

        // Update skeleton position and rotation
        if (underlyingEntity instanceof LivingEntity livingEntity) {
            // A steered mount looks where its rider steers and stays level: following the mob's pitch would tilt its
            // head with every look the rider takes up or down.
            Player rider = inTick ? tickSteeringRider() : steeringRider();
            getSkeleton().setCurrentHeadPitch(rider != null ? 0 : livingEntity.getEyeLocation().getPitch());
            getSkeleton().setCurrentHeadYaw(rider != null ? rider.getLocation().getYaw() : livingEntity.getEyeLocation().getYaw());
        }
    }

    @Override
    protected boolean bonesCanRideUnderlyingEntity() {
        // Clients only seat passengers on an entity they track: a mount's cosmetically invisible body always is,
        // a hidden body only for the viewers the watchers show it to, and either only within tracking range.
        return (cosmeticInvisibility || viewerTrackedBody) && syncMovement && !isDying()
                && underlyingEntity != null && underlyingEntity.isValid();
    }

    @Override
    protected boolean ridesUnderlyingEntity() {
        return bonesCanRideUnderlyingEntity() && getSkeleton().getSkeletonWatchers().isEntityTrackedByJavaViewers();
    }

    @Override
    public Location getLocation() {
        if (!syncMovement) return currentLocation != null ? currentLocation.clone() : null;
        if (underlyingEntity != null && underlyingEntity.isValid()) return getBodyLocation();
        if (currentLocation != null) return currentLocation.clone();
        return null;
    }

    /**
     * Sets whether the model's position and rotation should be synced with the underlying entity.
     * When set to false, captures the entity's current position so the model stays where it is. A model frozen in
     * the tick its mob spawned faces the yaw the mob was spawned at.
     *
     * @param syncMovement true to sync with entity, false to freeze at current position
     */
    public void setSyncMovement(boolean syncMovement) {
        // When disabling sync, capture the current position for bone transforms
        if (!syncMovement && this.syncMovement && underlyingEntity != null) {
            Location frozenLocation = getBodyLocation();
            if (followsUnsetBodyYaw(frozenLocation)) frozenLocation.setYaw(underlyingEntity.getLocation().getYaw());
            currentLocation = frozenLocation;
            // Set the cached bone transform location so skeleton uses this frozen position
            setCachedBoneTransformLocation(frozenLocation);
        }
        // When re-enabling sync, clear the cached bone transform location
        if (syncMovement && !this.syncMovement) {
            setCachedBoneTransformLocation(null);
        }
        this.syncMovement = syncMovement;
    }

    /** {@inheritDoc} A model that does not follow its mob is moved by itself: its bones stand on a position of their own. */
    @Override
    public void teleport(Location location, boolean teleportUnderlyingEntity) {
        super.teleport(location, teleportUnderlyingEntity);
        if (!syncMovement && !teleportUnderlyingEntity && location != null) setCachedBoneTransformLocation(location);
    }

    /**
     * Faces the model toward a world position, aiming head bones independently at that position.
     * Does not rotate or move the underlying entity or require vanilla AI. Callers own the target
     * lifecycle and must pass null when releasing gaze. The supplied location is copied.
     */
    public void setLookTarget(@Nullable Location target) {
        getSkeleton().setLookTarget(target);
    }

    @Override
    public void remove() {
        super.remove();
        // Null guard: a DynamicEntity constructed but never spawned has no underlying entity.
        // Two-argument remove: a model replaced on its mob must not drop the entry of the model that took its place.
        if (underlyingEntity != null) dynamicEntities.remove(underlyingEntity.getUniqueId(), this);
        // A horse /fmm mount spawned exists for its model; without it, it is an invisible saddled horse.
        if (underlyingEntity != null && com.magmaguy.freeminecraftmodels.commands.MountCommand.isMountHorse(underlyingEntity)) {
            // The model clock removes a model whose mob is gone, and Bukkit only removes an entity on the primary thread.
            Entity mountHorse = underlyingEntity;
            if (Bukkit.isPrimaryThread() || MetadataHandler.PLUGIN == null || !MetadataHandler.PLUGIN.isEnabled()) {
                mountHorse.remove();
            } else {
                Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, mountHorse::remove);
            }
        }
    }

    @Override
    protected void removeKeepingBody() {
        super.removeKeepingBody();
        if (underlyingEntity != null) dynamicEntities.remove(underlyingEntity.getUniqueId(), this);
    }

    /**
     * FreeMinecraftModels stops or reloads its models. A mob that only carries its model goes with it. A mob another
     * plugin put the model on stays, looking as it did before, for that plugin to dress again (see
     * {@link com.magmaguy.freeminecraftmodels.api.FmmReloadedEvent}).
     */
    @Override
    protected void shutdownRemove() {
        if (bodyOwned || isDying() || com.magmaguy.freeminecraftmodels.commands.MountCommand.isMountHorse(underlyingEntity)) {
            remove();
            return;
        }
        removeKeepingBody();
        if (bodyLook == null || !(underlyingEntity instanceof LivingEntity body) || !body.isValid()) return;
        // Without its model a mob that still counts as a modeled one could not be hit.
        body.getPersistentDataContainer().remove(RegisterModelEntity.ENTITY_KEY);
        body.getPersistentDataContainer().remove(namespacedKey);
        if (cosmeticInvisibility) body.removePotionEffect(PotionEffectType.INVISIBILITY);
        if (body.isInvisible() != bodyLook.invisible()) body.setInvisible(bodyLook.invisible());
        if (body.isVisibleByDefault() != bodyLook.shown()) body.setVisibleByDefault(bodyLook.shown());
    }

    public static void shutdown() {
        dynamicEntities.clear();
    }

    /**
     * Gets the location of the model's body, facing the model's yaw: the mob's body yaw reached with turning
     * inertia when {@code weightedTurning} is on (see {@link #updateModelYaw()}), otherwise the body yaw itself.
     */
    public Location getBodyLocation() {
        Location bodyLoc = underlyingEntity.getLocation();
        float yaw = modelYaw;
        bodyLoc.setYaw(Float.isNaN(yaw) ? targetBodyYaw(bodyLoc) : yaw);
        bodyLoc.setPitch(0); // assume no body pitch
        return bodyLoc;
    }

    /**
     * The yaw the mob's body faces: toward the look target when one is set, otherwise clamped so it never lags the
     * head yaw by more than ±45°.
     * <p>
     * Note: this is done because the body rotation is handled by the client after the caching of the body rotation one the living entity stops moving around.
     * This is not a 1:1 recreation of the body rotation, as Minecraft entities have a further behavior that lerps the body rotation to the position they are looking at if they stare at it for about 1 second.
     * That lerping behavior would be unnecessarily demanding, and the is considered to be close enough for 99.99% of cases.
     */
    private float targetBodyYaw(Location bodyLoc) {
        return targetBodyYaw(bodyLoc, steeringRider());
    }

    /** {@link #targetBodyYaw(Location)} with the steering rider already read. */
    private float targetBodyYaw(Location bodyLoc, @Nullable Player rider) {
        // A player steering the mob turns it to their own facing on their client every tick. The server's copy of
        // the body can trail that by a tick or more (Paper), so the model follows the rider instead.
        if (rider != null) return rider.getLocation().getYaw();

        Location gaze = getSkeleton().getLookDirection(bodyLoc);
        if (gaze != null) return gaze.getYaw();

        // current body yaw (what Minecraft thinks the body is doing)
        float bodyYaw = NMSManager.getAdapter().getBodyRotation(underlyingEntity);
        if (!(underlyingEntity instanceof LivingEntity livingEntity)) return bodyLoc.getYaw();
        // actual head yaw
        float headYaw = livingEntity.getEyeLocation().getYaw();
        // compute signed difference in range –180…+180
        float delta = wrapDegrees(headYaw - bodyYaw);

        // clamp delta to –45…+45
        if (delta > 45) delta = 45;
        if (delta < -45) delta = -45;

        // new body yaw is headYaw minus that clamped delta
        return headYaw - delta;
    }

    /**
     * Whether the model's yaw at this body location comes from a body yaw the server has not set yet. In the tick a
     * mob spawns, its body yaw still reads 0: the server turns the body toward the spawn yaw over the mob's first
     * ticks. Read then, it puts the model up to 45° off the yaw the mob was spawned at. A rider or a look target
     * faces the model without it.
     */
    private boolean followsUnsetBodyYaw(Location bodyLoc) {
        return underlyingEntity.getTicksLived() == 0 && steeringRider() == null
                && getSkeleton().getLookDirection(bodyLoc) == null;
    }

    @Override
    protected Location deathLocation() {
        // Die facing where the model faces, not where the mob does.
        if (underlyingEntity != null) return getBodyLocation();
        return super.deathLocation();
    }

    /**
     * Wrap an angle in degrees to the range –180…+180.
     */
    private float wrapDegrees(float angle) {
        angle %= 360;
        if (angle >= 180) angle -= 360;
        if (angle < -180) angle += 360;
        return angle;
    }

    public static class ModeledEntityEvents implements Listener {
        @EventHandler
        public void onEntityDeath(EntityDeathEvent event) {
            DynamicEntity dynamicEntity = DynamicEntity.getDynamicEntity(event.getEntity());
            if (dynamicEntity == null) return;
            dynamicEntity.removeWithDeathAnimation();
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onEntityRemove(EntityRemoveEvent event) {
            // An unloaded entity comes back with the same id, and the model rebuilt on it keeps its hidden players.
            if (event.getCause() == EntityRemoveEvent.Cause.UNLOAD) return;
            SkeletonWatchers.forgetHiddenPlayers(event.getEntity().getUniqueId());
        }
    }
}
