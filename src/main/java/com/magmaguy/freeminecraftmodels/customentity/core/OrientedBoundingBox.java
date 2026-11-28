package com.magmaguy.freeminecraftmodels.customentity.core;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.customentity.PropEntity;
import lombok.Getter;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Matrix3d;
import org.joml.Vector3d;

import java.util.Optional;
import java.util.Set;

/**
 * Represents a bounding box that can be rotated in any direction.
 * Unlike an axis-aligned bounding box, this can rotate with the model.
 * Optimized for performance with object reuse and dirty flag system.
 * Now supports dynamic scaling.
 */
public class OrientedBoundingBox {

    // Center point of the box
    @Getter
    private final Vector3d center = new Vector3d();
    // Base half-lengths of the box along its local axes (before scaling)
    @Getter
    private final Vector3d baseHalfExtents = new Vector3d();
    // Actual half-lengths after scaling
    @Getter
    private final Vector3d halfExtents = new Vector3d();
    // Rotation matrix representing the box's orientation
    @Getter
    private final Matrix3d rotation = new Matrix3d().identity();
    // Cached inverse rotation matrix
    private final Matrix3d inverseRotation = new Matrix3d().identity();
    // Pre-allocated vectors for axis calculations to avoid allocations
    private final Vector3d xAxis = new Vector3d();
    private final Vector3d yAxis = new Vector3d();
    private final Vector3d zAxis = new Vector3d();
    // Cached corner vectors
    private final Vector3d[] cornerCache = new Vector3d[8];
    // Temporary vectors for corner calculations
    private final Vector3d rightTemp = new Vector3d();
    private final Vector3d upTemp = new Vector3d();
    private final Vector3d forwardTemp = new Vector3d();
    // Reusable vectors for ray intersection
    private final Vector3d localOriginCache = new Vector3d();
    private final Vector3d localDirCache = new Vector3d();
    private final Vector3d containsCache = new Vector3d();
    // Current scale modifier
    @Getter
    private double scaleModifier = 1.0;
    // Cached axis vectors (the 3 principal axes of the OBB)
    private Vector3d[] axes;
    // The 15 SAT candidate axes, rewritten by every intersectsAABB call under this box's lock.
    private final double[][] satAxes = new double[15][3];
    private boolean cornersDirty = true;
    private boolean scaleDirty = true;
    // Cached primitives from the last update(). Used to short-circuit the
    // common case where an entity is stationary or barely moving — avoids
    // even constructing an equals comparison against the last Location.
    // Epsilons: 1e-4 blocks for position, 1e-3 radians for yaw.
    private double lastX = Double.NaN;
    private double lastY = Double.NaN;
    private double lastZ = Double.NaN;
    private double lastYawRadians = Double.NaN;
    private static final double POSITION_EPSILON = 1e-4;
    private static final double YAW_EPSILON = 1e-3;
    private ModeledEntity associatedEntity = null; // Reference to the entity for scale calculations

    /**
     * Creates an oriented bounding box
     *
     * @param center Center point of the box
     * @param width  Width of the box (X axis)
     * @param height Height of the box (Y axis)
     * @param depth  Depth of the box (Z axis)
     */
    public OrientedBoundingBox(Vector3d center, double width, double height, double depth) {
        this.center.set(center);
        this.baseHalfExtents.set(width / 2d, height / 2d, depth / 2d);
        this.halfExtents.set(baseHalfExtents);

        // Initialize corner cache
        for (int i = 0; i < 8; i++) {
            cornerCache[i] = new Vector3d();
        }

        updateAxes();
    }

    /**
     * Creates an oriented bounding box with scale support
     *
     * @param center Center point of the box
     * @param width  Width of the box (X axis)
     * @param height Height of the box (Y axis)
     * @param depth  Depth of the box (Z axis)
     * @param entity Associated ModeledEntity for scale calculations
     */
    public OrientedBoundingBox(Vector3d center, double width, double height, double depth, ModeledEntity entity) {
        this(center, width, height, depth);
        this.associatedEntity = entity;
        updateScale();
    }

    /**
     * Creates an oriented bounding box from a Bukkit location and dimensions
     */
    public OrientedBoundingBox(Location location, double width, double height, double depth) {
        this(new Vector3d(
                        location.getX(),
                        location.getY() + height / 2d,         // ← bump up by half-height
                        location.getZ()
                ),
                width,
                height,
                depth);
    }

    /**
     * Creates an oriented bounding box from a Bukkit location and dimensions with entity reference
     */
    public OrientedBoundingBox(Location location, double width, double height, double depth, ModeledEntity entity) {
        this(new Vector3d(
                        location.getX(),
                        location.getY() + height / 2d,         // ← bump up by half-height
                        location.getZ()
                ),
                width,
                height,
                depth,
                entity);
    }

    /**
     * Perform a ray trace from a player's eye location in the direction they're looking
     *
     * @param player The player performing the ray trace
     * @return The first modeled entity hit by the ray, if any
     */
    public static Optional<ModeledEntity> raytraceFromPlayer(Player player) {
        double livingReach = reachFor(player, false);
        double propReach = reachFor(player, true);
        return raytrace(player.getWorld(), player.getEyeLocation(), Math.max(livingReach, propReach),
                livingReach, propReach);
    }

    /**
     * How far {@code player} reaches a model of this kind: the configured distance, or the player's own entity
     * interaction range when that is longer. The client clicks a model's Interaction entity as far as that range
     * (3 in survival, 5 in creative, more with attribute changes), so the server must accept the same click.
     * The config keys stay a floor that admins can raise.
     */
    static double reachFor(Player player, boolean prop) {
        double configured = prop
                ? DefaultConfig.maxInteractionAndAttackDistanceForProps
                : DefaultConfig.maxInteractionAndAttackDistanceForLivingEntities;
        return reach(configured, entityInteractionRange(player));
    }

    /** The configured distance, raised to the player's own entity interaction range when that is longer. */
    static double reach(double configured, double playerRange) {
        return Math.max(configured, playerRange);
    }

    private static double entityInteractionRange(Player player) {
        try {
            AttributeInstance range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
            double value = range == null ? 0D : range.getValue();
            return Double.isFinite(value) ? value : 0D;
        } catch (RuntimeException | LinkageError unavailable) {
            return 0D;
        }
    }

    /**
     * Whether the click the client aimed at {@code clicked} stands: the player's look ray enters that model's box
     * from outside it, within the player's reach for it, before any solid block. A box that holds the eye does not
     * count, since the client also picks such a box when the player stands inside it, ahead of the model they see.
     */
    public static boolean rayEntersWithinReach(Player player, ModeledEntity clicked) {
        if (clicked == null || clicked.getHitboxComponent() == null) return false;
        OrientedBoundingBox obb = clicked.getHitboxComponent().getObbHitbox();
        if (obb == null) return false;
        Location eye = player.getEyeLocation();
        double reach = reachFor(player, clicked instanceof PropEntity);
        RayHit hit = obb.rayHitIfWithinReach(eye, reach);
        if (hit == null || hit.eyeInside() || hit.distance() > reach) return false;
        return hit.distance() <= unobstructedDistance(eye, (float) reach);
    }

    public static void visualizeOBB(ModeledEntity entity, int durationTicks, Player player) {
        new BukkitRunnable() {
            private int ticksRemaining = durationTicks;

            @Override
            public void run() {
                if (ticksRemaining <= 0 || entity.getWorld() == null) {
                    this.cancel();
                    entity.hideUnderlyingEntity(player);
                    return;
                }

                // Get the entity's cached OBB (updated in place each tick)
                OrientedBoundingBox obb = entity.getHitboxComponent().getObbHitbox();

                // Get the corners of the OBB
                Vector3d[] corners = obb.getCorners();

                // Define the edges of the cube (pairs of corner indices)
                int[][] edges = {
                        {0, 1}, {1, 3}, {3, 2}, {2, 0},  // Top face
                        {4, 5}, {5, 7}, {7, 6}, {6, 4},  // Bottom face
                        {0, 4}, {1, 5}, {2, 6}, {3, 7}   // Connecting edges
                };

                // Draw particles along each edge
                for (int[] edge : edges) {
                    Vector3d start = corners[edge[0]];
                    Vector3d end = corners[edge[1]];

                    // Number of particles to place along the edge
                    int particleCount = 10;

                    for (int i = 0; i <= particleCount; i++) {
                        float t = i / (float) particleCount;
                        double x = start.x + t * (end.x - start.x);
                        double y = start.y + t * (end.y - start.y);
                        double z = start.z + t * (end.z - start.z);

                        Location particleLoc = new Location(entity.getWorld(), x, y, z);
                        entity.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, particleLoc, 1, 0, 0, 0, 0);
                    }
                }

                ticksRemaining--;
            }
        }.runTaskTimer(MetadataHandler.PLUGIN, 0, 1);
    }

    /**
     * Perform a ray trace from a specific point in a specific direction
     *
     * @return The first modeled entity hit by the ray, if any
     */
    public static Optional<ModeledEntity> raytraceFromPoint(
            World world, Location location, float maxDistance) {
        return raytrace(world, location, maxDistance,
                DefaultConfig.maxInteractionAndAttackDistanceForLivingEntities,
                DefaultConfig.maxInteractionAndAttackDistanceForProps);
    }

    /**
     * The nearest model whose box the ray enters within {@code maxDistance} and the reach for its kind. A box that
     * holds the ray's origin loses to any box the ray enters from outside: a player standing in the space a box
     * covers, such as the air over a neighbouring square, means the model in front of them. Only when every hit box
     * holds the origin does the one the ray leaves first win, so a model the player stands inside stays clickable.
     */
    private static Optional<ModeledEntity> raytrace(
            World world, Location location, double maxDistance, double livingReach, double propReach) {

        // Iterate the live registry directly (concurrent set, weakly consistent
        // iteration; nothing in this loop mutates it) instead of copying it per call.
        Set<ModeledEntity> entities = ModeledEntity.getLoadedModeledEntities();

        if (entities.isEmpty()) {
            return Optional.empty();
        }

        // The best hit so far
        ModeledEntity closestEntity = null;
        RayHit closestHit = null;

        // The max unobstructed distance along the look direction, traced through the blocks only once a model
        // is close enough along the ray for it to matter.
        double blockDistance = Double.NaN;

        // Check each entity for intersection
        for (ModeledEntity entity : entities) {
            // Death animations and concurrently removed models cannot own a hit
            // or occlude another model that is still accepting interactions.
            if (!OBBHitDetection.isTargetable(entity)) continue;
            // Only consider entities in the same world.
            // We do NOT exclude entities with packet-interaction here, even though
            // it means static/prop clicks can fire from both paths — the
            // InteractionComponent's per-player left/right-click cooldown dedupes
            // any duplicate dispatches. Excluding them here would silently break
            // clicks whenever the packet path isn't delivering (e.g. visibility
            // races, version-incompatible NMS adapter, or pipeline conflicts).
            World entityWorld = entity.getWorld();
            if (entityWorld == null || !entityWorld.equals(world)) continue;

            // Get the entity's cached OBB (updated in place each tick)
            OrientedBoundingBox obb = entity.getHitboxComponent().getObbHitbox();

            // Snapshot the coarse prefilter and exact ray under the same OBB
            // monitor. Model ticks publish pose updates off-thread; splitting
            // these reads could combine two poses or race the reusable slab
            // vectors and turn a valid, already-consumed packet click into a miss.
            RayHit hit = obb.rayHitIfWithinReach(location, maxDistance);
            if (hit == null || hit.distance() >= maxDistance) continue;
            if (hit.distance() > (entity instanceof PropEntity ? propReach : livingReach)) continue;
            if (closestHit != null && !hit.beats(closestHit)) continue;
            // Skip if there's a solid block between the player and the entity
            if (Double.isNaN(blockDistance)) blockDistance = unobstructedDistance(location, (float) maxDistance);
            if (hit.distance() > blockDistance) continue;
            closestEntity = entity;
            closestHit = hit;
        }

        return Optional.ofNullable(closestEntity);
    }

    /** How far along the look direction the ray goes before a solid block, or the full distance without one. */
    private static double unobstructedDistance(Location location, float maxDistance) {
        Vector direction = location.getDirection();
        RayTraceResult blockHit = location.getWorld().rayTraceBlocks(
                location, direction, maxDistance, FluidCollisionMode.NEVER, true);
        return blockHit != null ? blockHit.getHitPosition().distance(location.toVector()) : maxDistance;
    }

    /**
     * Updates the scale modifier based on the associated entity
     */
    private void updateScale() {
        if (associatedEntity == null) {
            if (scaleModifier != 1.0) {
                scaleModifier = 1.0;
                scaleDirty = true;
            }
            return;
        }

        // ModeledEntity.tick() already refreshes scaleModifier from the underlying
        // LivingEntity's generic_scale attribute every tick, and the visual path
        // (BoneTransforms.getDisplayEntityScale) uses that value directly. Multiplying
        // the attribute in again here squared the hitbox scale for scaled entities.
        double newScaleModifier = associatedEntity.getScaleModifier();

        if (Math.abs(newScaleModifier - scaleModifier) > 0.001) {
            scaleModifier = newScaleModifier;
            scaleDirty = true;
        }
    }

    /**
     * Updates the half extents based on current scale
     */
    /** Blocks above the entity's feet where the box starts: higher or lower for a model centred on its body. */
    private double lift() {
        ModeledEntity entity = associatedEntity;
        return entity == null ? 0D : entity.getBoxLift(2D * halfExtents.y);
    }

    private void updateHalfExtents() {
        if (scaleDirty) {
            halfExtents.set(baseHalfExtents).mul(scaleModifier);
            cornersDirty = true; // Corners need to be recalculated when scale changes
            scaleDirty = false;
        }
    }

    /**
     * Sets the associated entity for scale calculations
     */
    public OrientedBoundingBox setAssociatedEntity(ModeledEntity entity) {
        this.associatedEntity = entity;
        updateScale();
        return this;
    }

    /**
     * Updates both position, rotation, and scale from a Location in one efficient call.
     * This is much more efficient than creating a new OrientedBoundingBox.
     *
     * @param location The location to update from
     * @return this OrientedBoundingBox for method chaining
     */
    public synchronized OrientedBoundingBox update(Location location) {
        double x = location.getX();
        double y = location.getY();
        double z = location.getZ();
        double yaw = Math.toRadians(-location.getYaw() - 90);

        boolean positionUnchanged = Math.abs(x - lastX) < POSITION_EPSILON
                && Math.abs(y - lastY) < POSITION_EPSILON
                && Math.abs(z - lastZ) < POSITION_EPSILON;
        boolean yawUnchanged = Math.abs(yaw - lastYawRadians) < YAW_EPSILON;

        if (positionUnchanged && yawUnchanged) {
            // Still check for scale updates even if pose hasn't changed
            updateScale();
            if (scaleDirty) {
                // The cached center embeds halfExtents.y, so a scale change while
                // stationary must recompute both — otherwise the box keeps the old
                // height offset until the entity next moves past the epsilon.
                updateHalfExtents();
                center.set(x, y + lift() + halfExtents.y, z);
            }
            return this;
        }

        lastX = x;
        lastY = y;
        lastZ = z;

        // Update scale first
        updateScale();
        updateHalfExtents();

        // Update position - account for scale in Y offset
        center.set(
                x,
                y + lift() + halfExtents.y,   // ← use scaled half-extents
                z
        );

        // Only update rotation if it has changed significantly
        if (!yawUnchanged) {
            lastYawRadians = yaw;
            rotation.identity().rotateY(yaw);
            // rotation is a pure rotation matrix → inverse is the transpose.
            // Without this, rayIntersection silently uses a stale identity
            // inverse, breaking click hit-detection on rotated entities.
            rotation.transpose(inverseRotation);
            updateAxes();
        }

        // Always mark corners as dirty when position changes
        cornersDirty = true;

        return this;
    }

    /**
     * Updates the axis vectors based on the current rotation matrix
     */
    private void updateAxes() {
        // Reuse existing vectors
        xAxis.set(1, 0, 0).mul(rotation);
        yAxis.set(0, 1, 0).mul(rotation);
        zAxis.set(0, 0, 1).mul(rotation);

        if (axes == null) {
            axes = new Vector3d[]{xAxis, yAxis, zAxis};
        }
    }

    /**
     * Gets the 8 corners of the OBB in world space
     *
     * @return Array of corner vectors
     */
    public synchronized Vector3d[] getCorners() {
        updateHalfExtents(); // Ensure scale is applied
        if (cornersDirty) {
            updateCorners();
        }
        Vector3d[] snapshot = new Vector3d[cornerCache.length];
        for (int i = 0; i < cornerCache.length; i++) {
            snapshot[i] = new Vector3d(cornerCache[i]);
        }
        return snapshot;
    }

    /**
     * Updates the cached corner positions
     */
    private void updateCorners() {
        // Calculate basis vectors using scaled half extents
        rightTemp.set(axes[0]).mul(halfExtents.x);
        upTemp.set(axes[1]).mul(halfExtents.y);
        forwardTemp.set(axes[2]).mul(halfExtents.z);

        // Update corner positions without creating new objects
        cornerCache[0].set(center).add(rightTemp).add(upTemp).add(forwardTemp);      // top front right
        cornerCache[1].set(center).add(rightTemp).add(upTemp).sub(forwardTemp);      // top back right
        cornerCache[2].set(center).add(rightTemp).sub(upTemp).add(forwardTemp);      // bottom front right
        cornerCache[3].set(center).add(rightTemp).sub(upTemp).sub(forwardTemp);      // bottom back right
        cornerCache[4].set(center).sub(rightTemp).add(upTemp).add(forwardTemp);      // top front left
        cornerCache[5].set(center).sub(rightTemp).add(upTemp).sub(forwardTemp);      // top back left
        cornerCache[6].set(center).sub(rightTemp).sub(upTemp).add(forwardTemp);      // bottom front left
        cornerCache[7].set(center).sub(rightTemp).sub(upTemp).sub(forwardTemp);      // bottom back left

        cornersDirty = false;
    }

    /**
     * Checks if a ray from a player's eye location intersects with this OBB.
     * Optimized version that minimizes object creation.
     *
     * @param eyeLocation The eye location of the player
     * @param maxDistance The maximum distance to check
     * @return The distance to the intersection point, or -1 if no intersection
     */
    public synchronized double rayIntersection(Location eyeLocation, double maxDistance) {
        Vector dir = eyeLocation.getDirection();
        return rayIntersection(
                eyeLocation.getX(), eyeLocation.getY(), eyeLocation.getZ(),
                dir.getX(), dir.getY(), dir.getZ(),
                maxDistance);
    }

    /**
     * Performs the center-distance prefilter and exact slab test against one
     * coherent pose. Both operations intentionally share this monitor with
     * {@link #update(Location)} because model pose updates run asynchronously.
     */
    synchronized RayHit rayHitIfWithinReach(Location origin, double maxDistance) {
        double reach = maxDistance + halfExtents.length();
        double dx = center.x - origin.getX();
        double dy = center.y - origin.getY();
        double dz = center.z - origin.getZ();
        if (dx * dx + dy * dy + dz * dz > reach * reach) return null;
        boolean eyeInside = containsPoint(origin.getX(), origin.getY(), origin.getZ());
        double distance = rayIntersection(origin, maxDistance);
        return distance > 0 ? new RayHit(distance, eyeInside) : null;
    }

    /** Whether the point lies inside this box (faces included), in the pose last published. */
    synchronized boolean containsPoint(double x, double y, double z) {
        // The same transform rayIntersection applies to its origin, in a cache of its own.
        Vector3d local = containsCache.set(x, y, z).sub(center).mul(inverseRotation);
        for (int axis = 0; axis < 3; axis++)
            if (Math.abs(local.get(axis)) > halfExtents.get(axis)) return false;
        return true;
    }

    /**
     * Where a look ray meets a box: the distance to where it enters, or to where it leaves when the ray starts
     * inside the box ({@code eyeInside}).
     */
    record RayHit(double distance, boolean eyeInside) {
        /** A box the ray enters from outside beats one that holds the origin; otherwise the nearer distance wins. */
        boolean beats(RayHit other) {
            if (eyeInside != other.eyeInside) return !eyeInside;
            return distance < other.distance;
        }
    }

    /**
     * Cheap broad phase for the projectile sweep: false only when nothing inside the sphere of {@code radius} around
     * the point can touch this box, because the sphere and the box's circumscribed sphere are apart. Reads the pose
     * {@link #update(Location)} last published; callers that follow it with exact tests hold this box's monitor
     * across both so they see one pose.
     */
    synchronized boolean mayTouchSphere(double x, double y, double z, double radius) {
        double reach = radius + halfExtents.length();
        double dx = center.x - x;
        double dy = center.y - y;
        double dz = center.z - z;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    /**
     * Ray/segment intersection against this OBB from an explicit origin and
     * direction. Identical slab math to the {@link Location} overload, exposed
     * for swept projectile detection: testing the segment a fast projectile
     * traversed between ticks (origin = last position, direction = normalized
     * travel, maxDistance = distance moved) catches arrows that a single-sample
     * AABB overlap test tunnels straight through.
     *
     * @param ox          ray origin X (world space)
     * @param oy          ray origin Y (world space)
     * @param oz          ray origin Z (world space)
     * @param dx          ray direction X (should be unit length)
     * @param dy          ray direction Y (should be unit length)
     * @param dz          ray direction Z (should be unit length)
     * @param maxDistance maximum distance along the ray to consider
     * @return distance to the nearest intersection, or -1 if none within range
     */
    public synchronized double rayIntersection(double ox, double oy, double oz,
                                               double dx, double dy, double dz,
                                               double maxDistance) {
        // Set the local origin/direction caches directly from the parameters
        localOriginCache.set(ox, oy, oz);
        localDirCache.set(dx, dy, dz);

        // Transform origin to local space
        Vector3d tempOrigin = localOriginCache.sub(center);
        tempOrigin.mul(inverseRotation);

        // Transform direction to local space (rotation only, no translation)
        localDirCache.mul(inverseRotation);

        // Standard AABB-ray intersection in local space using scaled half extents
        double tMin = -Double.MAX_VALUE;
        double tMax = Double.MAX_VALUE;

        // For each axis
        for (int i = 0; i < 3; i++) {
            double d = localDirCache.get(i);
            double o = tempOrigin.get(i);
            double e = halfExtents.get(i); // Use scaled half extents

            // Check if ray is parallel to slab
            if (Math.abs(d) < 1e-6) {
                // If origin is outside the slab, no intersection
                if (o > e || o < -e) {
                    return -1;
                }
            } else {
                // Calculate intersections with the axis-aligned slabs
                double t1 = (-e - o) / d;
                double t2 = (e - o) / d;

                // Ensure t1 <= t2
                if (t1 > t2) {
                    double temp = t1;
                    t1 = t2;
                    t2 = temp;
                }

                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);

                // No intersection if tMax < tMin
                if (tMax < tMin) {
                    return -1;
                }
            }
        }

        // Check if intersection is within maxDistance
        if (tMin > maxDistance || tMax < 0) {
            return -1;
        }

        // Return the nearest intersection distance
        return tMin > 0 ? tMin : tMax;
    }

    /**
     * Coarse pre-filter: returns true if the AABB overlaps the OBB's enclosing
     * world-aligned bounding box. Cheap; meant as a quick reject before a full
     * {@link #intersectsAABB} call. "true" means "might collide, check further";
     * "false" means "definitely no collision".
     * <p>
     * The enclosing world AABB half-extent along world axis i is
     * {@code |xAxis_i|*hx + |yAxis_i|*hy + |zAxis_i|*hz} — i.e. the OBB's local
     * half-extents projected onto the world axis. Using the raw local
     * {@code halfExtents} here (the previous behavior) undersized the bound for
     * any rotated OBB and silently rejected valid hits along the rotated
     * model's "fattest" world-axis profile — the source of arrows passing
     * through visibly-correct hitboxes on yawed mobs.
     */
    public synchronized boolean quickAabbReject(BoundingBox aabb) {
        updateHalfExtents();

        double aabbCenterX = (aabb.getMinX() + aabb.getMaxX()) / 2d;
        double aabbCenterY = (aabb.getMinY() + aabb.getMaxY()) / 2d;
        double aabbCenterZ = (aabb.getMinZ() + aabb.getMaxZ()) / 2d;

        double aabbHalfX = (aabb.getMaxX() - aabb.getMinX()) / 2d;
        double aabbHalfY = (aabb.getMaxY() - aabb.getMinY()) / 2d;
        double aabbHalfZ = (aabb.getMaxZ() - aabb.getMinZ()) / 2d;

        // World-axis half-extents of the OBB's enclosing AABB. Each is the sum of
        // |axis-component| * corresponding half-extent across the OBB's three axes.
        double obbWorldHalfX = Math.abs(xAxis.x) * halfExtents.x
                + Math.abs(yAxis.x) * halfExtents.y
                + Math.abs(zAxis.x) * halfExtents.z;
        double obbWorldHalfY = Math.abs(xAxis.y) * halfExtents.x
                + Math.abs(yAxis.y) * halfExtents.y
                + Math.abs(zAxis.y) * halfExtents.z;
        double obbWorldHalfZ = Math.abs(xAxis.z) * halfExtents.x
                + Math.abs(yAxis.z) * halfExtents.y
                + Math.abs(zAxis.z) * halfExtents.z;

        double distX = Math.abs(center.x - aabbCenterX);
        double distY = Math.abs(center.y - aabbCenterY);
        double distZ = Math.abs(center.z - aabbCenterZ);

        return distX <= (obbWorldHalfX + aabbHalfX) &&
                distY <= (obbWorldHalfY + aabbHalfY) &&
                distZ <= (obbWorldHalfZ + aabbHalfZ);
    }

    /**
     * Exact OBB-vs-AABB intersection via the Separating Axis Theorem (15 axes).
     * More expensive than {@link #quickAabbReject}; call after that returns true.
     */
    public synchronized boolean intersectsAABB(BoundingBox aabb) {
        updateHalfExtents();

        double aabbCenterX = (aabb.getMinX() + aabb.getMaxX()) / 2d;
        double aabbCenterY = (aabb.getMinY() + aabb.getMaxY()) / 2d;
        double aabbCenterZ = (aabb.getMinZ() + aabb.getMaxZ()) / 2d;

        double aabbHalfX = (aabb.getMaxX() - aabb.getMinX()) / 2d;
        double aabbHalfY = (aabb.getMaxY() - aabb.getMinY()) / 2d;
        double aabbHalfZ = (aabb.getMaxZ() - aabb.getMinZ()) / 2d;

        // Translation vector from OBB center to AABB center, in world space.
        double tx = aabbCenterX - center.x;
        double ty = aabbCenterY - center.y;
        double tz = aabbCenterZ - center.z;

        // 15 candidate separating axes: 3 world axes, 3 OBB axes, 9 cross products.
        // Each axis (ax, ay, az) need not be unit length — SAT compares projections in the same scale.
        double[][] axesToTest = satAxes;

        // 3 world axes
        axesToTest[0][0] = 1; axesToTest[0][1] = 0; axesToTest[0][2] = 0;
        axesToTest[1][0] = 0; axesToTest[1][1] = 1; axesToTest[1][2] = 0;
        axesToTest[2][0] = 0; axesToTest[2][1] = 0; axesToTest[2][2] = 1;

        // 3 OBB axes
        axesToTest[3][0] = xAxis.x; axesToTest[3][1] = xAxis.y; axesToTest[3][2] = xAxis.z;
        axesToTest[4][0] = yAxis.x; axesToTest[4][1] = yAxis.y; axesToTest[4][2] = yAxis.z;
        axesToTest[5][0] = zAxis.x; axesToTest[5][1] = zAxis.y; axesToTest[5][2] = zAxis.z;

        // 9 cross products (world axis × OBB axis)
        int idx = 6;
        for (int w = 0; w < 3; w++) {
            double wx = (w == 0) ? 1 : 0;
            double wy = (w == 1) ? 1 : 0;
            double wz = (w == 2) ? 1 : 0;
            for (int o = 0; o < 3; o++) {
                Vector3d oa = axes[o];
                // cross = world × obb
                double cx = wy * oa.z - wz * oa.y;
                double cy = wz * oa.x - wx * oa.z;
                double cz = wx * oa.y - wy * oa.x;
                axesToTest[idx][0] = cx;
                axesToTest[idx][1] = cy;
                axesToTest[idx][2] = cz;
                idx++;
            }
        }

        final double EPSILON_SQ = 1e-8;

        for (int i = 0; i < 15; i++) {
            double ax = axesToTest[i][0];
            double ay = axesToTest[i][1];
            double az = axesToTest[i][2];

            double lenSq = ax * ax + ay * ay + az * az;
            if (lenSq < EPSILON_SQ) continue; // degenerate axis (parallel cross product)

            // Project AABB onto axis: sum of |axis · world-axis-i| * half-extent-i
            double aabbProj = Math.abs(ax) * aabbHalfX
                    + Math.abs(ay) * aabbHalfY
                    + Math.abs(az) * aabbHalfZ;

            // Project OBB onto axis: sum of |axis · obbAxis-i| * half-extent-i
            double obbProj = Math.abs(ax * xAxis.x + ay * xAxis.y + az * xAxis.z) * halfExtents.x
                    + Math.abs(ax * yAxis.x + ay * yAxis.y + az * yAxis.z) * halfExtents.y
                    + Math.abs(ax * zAxis.x + ay * zAxis.y + az * zAxis.z) * halfExtents.z;

            // Project center-to-center translation onto axis
            double centerProj = Math.abs(ax * tx + ay * ty + az * tz);

            if (centerProj > aabbProj + obbProj) {
                return false; // separating axis found
            }
        }

        return true;
    }

    /**
     * Runs the cheap enclosing-AABB rejection and the exact SAT test against
     * the same pose. Callers must not compose the two public predicates
     * themselves while {@link #update(Location)} can publish off-thread.
     */
    public synchronized boolean intersectsAABBCoherently(BoundingBox aabb) {
        return quickAabbReject(aabb) && intersectsAABB(aabb);
    }

    /**
     * Returns the center distance when the supplied AABB intersects this exact
     * pose, or {@code -1} when it does not. This keeps projectile acceptance
     * and nearest-target ordering on one published geometry state.
     */
    public synchronized double centerDistanceIfIntersects(
            BoundingBox aabb,
            double x,
            double y,
            double z) {
        if (!quickAabbReject(aabb) || !intersectsAABB(aabb)) return -1D;
        return distanceFromCenter(x, y, z);
    }

    /** Returns the distance from the current coherent OBB center to a point. */
    public synchronized double distanceFromCenter(double x, double y, double z) {
        double dx = center.x - x;
        double dy = center.y - y;
        double dz = center.z - z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
