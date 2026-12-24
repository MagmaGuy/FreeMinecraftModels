package com.magmaguy.freeminecraftmodels.customentity;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.easyminecraftgoals.internal.PacketBarriers;
import com.magmaguy.freeminecraftmodels.api.ModeledEntityInteractEvent;
import com.magmaguy.freeminecraftmodels.config.props.PropBlocks;
import com.magmaguy.freeminecraftmodels.customentity.core.components.PropBlockComponent;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.dataconverter.HitboxBlueprint;
import com.magmaguy.freeminecraftmodels.listeners.ArmorStandListener;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.LuaPropTable;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import com.magmaguy.freeminecraftmodels.utils.ImmutableMapSnapshots;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.freeminecraftmodels.utils.PlayerPlacementPermissionProbe;
import com.magmaguy.magmacore.util.Logger;
import lombok.Getter;
import org.bukkit.*;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

public class PropEntity extends StaticEntity {
    public static final NamespacedKey propNamespacedKey = new NamespacedKey(MetadataHandler.PLUGIN, "prop");
    // ConcurrentHashMap like the sibling registries (DynamicEntity, ModeledEntity):
    // remove() can run off the async model clock while the main thread iterates.
    private static final Map<UUID, PropEntity> propEntities = new java.util.concurrent.ConcurrentHashMap<>();
    // Props ignore click callbacks for this long after spawn so the placement click can't trigger them.
    private static final long POST_SPAWN_INTERACTION_GRACE_MS = 500L;
    @Getter
    private final PropBlockComponent propBlockComponent = new PropBlockComponent(this);
    @Getter
    private boolean persistent = true;
    @Getter
    private boolean voxelize = false;
    @Getter
    private boolean solidify = false;
    private final long spawnTimeMillis = System.currentTimeMillis();

    public void setVoxelizeConfig(boolean voxelize, boolean solidify) {
        this.voxelize = voxelize;
        this.solidify = solidify && voxelize;
    }

    public void applySolidify() {
        if (!solidify || !voxelize) return;

        FileModelConverter converter = FileModelConverter.getModel(getEntityID());
        if (converter == null) return;

        HitboxBlueprint hitbox = converter.getSkeletonBlueprint().getHitbox();
        int modelX, modelY, modelZ;
        if (hitbox != null) {
            modelX = Math.max(1, (int) Math.ceil(hitbox.getWidthX() - 0.4));
            modelY = Math.max(1, (int) Math.ceil(hitbox.getHeight() - 0.4));
            modelZ = Math.max(1, (int) Math.ceil(hitbox.getWidthZ() - 0.4));
        } else {
            modelX = modelY = modelZ = 1;
        }

        // Rotate footprint to match yaw — same logic as ModelItemListener
        float yaw = getSpawnLocation().getYaw() % 360;
        if (yaw < 0) yaw += 360;
        int rotation = Math.round(yaw / 90f) % 4;
        int footX, footZ;
        if (rotation == 1 || rotation == 3) {
            footX = modelZ;
            footZ = modelX;
        } else {
            footX = modelX;
            footZ = modelZ;
        }

        // Generate barriers in world-space using the rotated footprint
        List<PropBlocks> barriers = new ArrayList<>();
        int offsetX = -(footX / 2);
        int offsetZ = -(footZ / 2);

        for (int x = 0; x < footX; x++) {
            for (int y = 0; y < modelY; y++) {
                for (int z = 0; z < footZ; z++) {
                    barriers.add(new PropBlocks(
                            new org.bukkit.util.Vector(offsetX + x, y, offsetZ + z),
                            Material.BARRIER
                    ));
                }
            }
        }

        setPropBlocks(barriers);
    }

    public PropEntity(String entityID, Location spawnLocation) {
        super(requireValidModelId(entityID), spawnLocation);
        initializePropEntity();
    }

    public PropEntity(String entityID, ArmorStand armorStand) {
        this(entityID, armorStand, true);
    }

    private PropEntity(String entityID, ArmorStand armorStand, boolean startScripts) {
        super(requireValidModelId(entityID), armorStand.getLocation());
        initializePropEntity();

        // Use the normal activation path so this restored prop is not exposed
        // to the asynchronous model clock until its entity and displays are
        // completely initialized.
        super.spawn(armorStand);
        if (startScripts) PropScriptManager.onPropSpawn(this);
    }

    @Override
    protected void onSpawnComplete() {
        if (underlyingEntity == null) return;
        propEntities.put(underlyingEntity.getUniqueId(), this);
    }

    @Override
    protected void onSpawnFailed() {
        if (underlyingEntity != null) {
            propEntities.remove(underlyingEntity.getUniqueId(), this);
        }
    }

    public static void onStartup() {
        for (World world : Bukkit.getWorlds())
            for (Chunk loadedChunk : world.getLoadedChunks())
                restoreProps(Arrays.asList(loadedChunk.getEntities()));
    }

    private static void restoreProps(Collection<? extends Entity> entities) {
        // Deduplicate once, bind the surviving bodies, then dispatch scripts. A spawn
        // script can move another prop without invalidating an unbound batch snapshot.
        List<Entity> snapshot = new ArrayList<>(entities);
        removeDuplicateProps(snapshot);
        List<PropEntity> restored = new ArrayList<>();
        try {
            for (Entity entity : snapshot) {
                if (!(entity instanceof ArmorStand stand) || !isStanding(stand)) continue;
                String modelId = getPropEntityID(stand);
                if (modelId == null) continue;
                LuaPropTable.rescueLongTexts(stand);
                PropEntity previous = propEntities.get(stand.getUniqueId());
                PropEntity prop = attachRestoredProp(modelId, stand, false);
                if (prop != null && prop != previous) restored.add(prop);
            }
        } finally {
            for (PropEntity prop : restored) {
                if (prop.getUnderlyingEntity().isValid()) startScripts(prop);
                // The chunk is still loading, and a script may not touch the world inside that.
                else Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> startScripts(prop));
            }
        }
    }

    private static void startScripts(PropEntity prop) {
        if (!prop.isRemoved() && isStanding(prop.getUnderlyingEntity())) PropScriptManager.onPropSpawn(prop);
    }

    /**
     * Whether the server has this stand, also while its chunk is still loading. Not isValid: on Spigot a stand turns
     * valid only once its chunk is tracked, and a plugin that reads the entities of a chunk as it loads, as EliteMobs
     * does, has them loaded before that. A stand that is only being spawned can still be refused and is not in the
     * world yet.
     */
    private static boolean isStanding(Entity stand) {
        return stand.isInWorld() && !stand.isDead();
    }

    public static void shutdown() {
        propEntities.clear();
    }

    public static PropEntity spawnPropEntity(String entityID, Location spawnLocation) {
        if (!isValidModelId(entityID)) {
            Logger.warn("[FMM Props] Refused to spawn prop with unknown model ID '" + entityID + "'.");
            return null;
        }
        if (spawnLocation != null && spawnLocation.getWorld() != null) {
            removeDuplicatePropsInChunk(spawnLocation.getChunk());
        }
        ArmorStand present = findLoadedPropOnSameBlock(entityID, spawnLocation, null, null);
        if (present != null) {
            // While the chunk is still loading, a plugin that keeps a prop of its own, as ResurrectionChest does, does
            // not find the saved stand and asks for a new prop. Hand it the saved one instead of a second on top.
            PropEntity saved = present.isValid() ? null : propEntities.get(present.getUniqueId());
            if (saved != null && !saved.isRemoved()) return saved;
            Logger.warn("[FMM Props] Prevented duplicate prop spawn for model '" + entityID + "' at "
                    + formatBlockLocation(spawnLocation) + ".");
            return null;
        }
        PropEntity propEntity = new PropEntity(entityID, spawnLocation);
        propEntity.spawn();
        return propEntity;
    }

    public static PropEntity respawnPropEntityFromArmorStand(String entityID, ArmorStand armorStand) {
        return respawnPropEntityFromArmorStand(entityID, armorStand, null);
    }

    /**
     * @param knownChunkEntities entities the caller already holds for this chunk, or
     *                           {@code null} to look them up on demand.
     */
    static PropEntity respawnPropEntityFromArmorStand(String entityID, ArmorStand armorStand, Collection<? extends Entity> knownChunkEntities) {
        if (!isValidModelId(entityID)) return null;
        if (removeIfDuplicateProp(entityID, armorStand, knownChunkEntities)) return null;
        return attachRestoredProp(entityID, armorStand, true);
    }

    private static PropEntity attachRestoredProp(String entityID, ArmorStand armorStand, boolean startScripts) {
        FileModelConverter fileModelConverter = FileModelConverter.getModel(entityID);
        // Uninstalled packs are normal: retain their saved props for a later restore.
        if (fileModelConverter == null || fileModelConverter.getSkeletonBlueprint() == null) return null;
        PropEntity cached = propEntities.get(armorStand.getUniqueId());
        if (cached != null) {
            if (cached.getUnderlyingEntity() == armorStand && !cached.isRemoved()) return cached;
            // Copied worlds reuse UUIDs; only the exact native body owns this wrapper.
            cached.remove(false);
        }
        return new PropEntity(entityID, armorStand, startScripts);
    }

    private static String requireValidModelId(String entityID) {
        if (!isValidModelId(entityID)) {
            throw new IllegalArgumentException("Unknown or invalid FreeMinecraftModels prop model ID: " + entityID);
        }
        return entityID;
    }

    static boolean isValidModelId(String entityID) {
        if (entityID == null || entityID.isBlank()) return false;
        FileModelConverter converter = FileModelConverter.getModel(entityID);
        return converter != null && converter.getSkeletonBlueprint() != null;
    }

    public static HashMap<UUID, PropEntity> getPropEntities() {
        return ImmutableMapSnapshots.hashMapCopyOf(propEntities);
    }

    public static boolean isPropEntity(ArmorStand armorStand) {
        return armorStand.getPersistentDataContainer().has(propNamespacedKey, PersistentDataType.STRING);
    }

    public static String getPropEntityID(ArmorStand armorStand) {
        return armorStand.getPersistentDataContainer().get(propNamespacedKey, PersistentDataType.STRING);
    }

    public static boolean hasLoadedPropOnSameBlock(String entityID, Location location) {
        return findLoadedPropOnSameBlock(entityID, location, null, null) != null;
    }

    /**
     * Convenience overload for callers that are not inside a chunk-load callback
     * (startup sweep, tests). Do not call this from a chunk-load listener; see
     * {@link PropEntityEvents#onEntitiesLoadEvent(EntitiesLoadEvent)}.
     */
    static int removeDuplicatePropsInChunk(Chunk chunk) {
        return removeDuplicateProps(Arrays.asList(chunk.getEntities()));
    }

    static int removeDuplicateProps(Collection<? extends Entity> entities) {
        Map<PropBlockKey, List<ArmorStand>> propsByBlock = new HashMap<>();
        List<ArmorStand> allPropStands = new ArrayList<>();

        for (Entity entity : entities) {
            if (!(entity instanceof ArmorStand armorStand) || !isStanding(armorStand)) continue;

            String propEntityID = getPropEntityID(armorStand);
            if (propEntityID == null) continue;

            allPropStands.add(armorStand);
            PropBlockKey key = PropBlockKey.from(propEntityID, armorStand.getLocation());
            if (key == null) continue;

            propsByBlock.computeIfAbsent(key, unused -> new ArrayList<>()).add(armorStand);
        }

        int removed = 0;
        for (Map.Entry<PropBlockKey, List<ArmorStand>> entry : propsByBlock.entrySet()) {
            List<ArmorStand> props = entry.getValue();
            if (props.size() < 2) continue;

            ArmorStand kept = choosePropToKeep(props);
            int removedForBlock = 0;
            for (ArmorStand armorStand : props) {
                if (armorStand.getUniqueId().equals(kept.getUniqueId())) continue;
                removeDuplicatePropArmorStand(armorStand);
                removedForBlock++;
            }

            removed += removedForBlock;
            alertDuplicatePropsRemoved(entry.getKey(), kept.getUniqueId(), removedForBlock);
        }

        warnOnStackedProps(allPropStands);
        return removed;
    }

    /**
     * Diagnostic for suspected prop entity leaks: two props within 0.1 blocks of
     * each other should basically never happen (the same-block dedupe above already
     * removed same-model overlaps), so any surviving pair this close means props
     * are being multiplied — report it loudly instead of guessing from chunk sizes.
     * Off by default; runtime toggle via /fmm debug props on.
     */
    private static void warnOnStackedProps(List<ArmorStand> propStands) {
        if (!PropDebug.enabled()) return;
        final double maxDistanceSquared = 0.1 * 0.1;
        for (int first = 0; first < propStands.size(); first++) {
            ArmorStand firstStand = propStands.get(first);
            if (!isStanding(firstStand)) continue;
            for (int second = first + 1; second < propStands.size(); second++) {
                ArmorStand secondStand = propStands.get(second);
                if (!isStanding(secondStand)) continue;
                if (firstStand.getLocation().distanceSquared(secondStand.getLocation()) > maxDistanceSquared)
                    continue;
                Logger.warn("[FMM Props] STACKED PROPS DETECTED: prop '" + getPropEntityID(firstStand)
                        + "' (" + firstStand.getUniqueId() + ") and prop '" + getPropEntityID(secondStand)
                        + "' (" + secondStand.getUniqueId() + ") are within 0.1 blocks of each other at "
                        + formatBlockLocation(firstStand.getLocation())
                        + ". This should never happen and indicates a prop entity leak - please report this log line.");
            }
        }
    }

    private static boolean removeIfDuplicateProp(String entityID, ArmorStand armorStand, Collection<? extends Entity> knownChunkEntities) {
        if (armorStand == null || !isStanding(armorStand)) return true;

        ArmorStand existing = findLoadedPropOnSameBlock(entityID, armorStand.getLocation(), armorStand.getUniqueId(), knownChunkEntities);
        if (existing == null) return false;

        PropBlockKey key = PropBlockKey.from(entityID, armorStand.getLocation());
        removeDuplicatePropArmorStand(armorStand);
        if (key != null) alertDuplicatePropsRemoved(key, existing.getUniqueId(), 1);
        return true;
    }

    /**
     * @param knownChunkEntities entities the caller already holds for this chunk, or
     *                           {@code null} to look them up. Callers running inside a
     *                           chunk-load callback must supply the list: looking it up
     *                           there forces a re-entrant entity-manager tick that
     *                           corrupts the server's chunk-unload iteration.
     */
    private static ArmorStand findLoadedPropOnSameBlock(String entityID, Location location, UUID ignoredUuid, Collection<? extends Entity> knownChunkEntities) {
        if (entityID == null || location == null || location.getWorld() == null) return null;

        Collection<? extends Entity> candidates = knownChunkEntities != null
                ? knownChunkEntities
                : Arrays.asList(location.getChunk().getEntities());

        for (Entity entity : candidates) {
            if (!(entity instanceof ArmorStand armorStand) || !isStanding(armorStand)) continue;
            if (ignoredUuid != null && ignoredUuid.equals(armorStand.getUniqueId())) continue;
            if (!entityID.equals(getPropEntityID(armorStand))) continue;
            if (!isSameBlock(location, armorStand.getLocation())) continue;
            return armorStand;
        }

        return null;
    }

    private static boolean isSameBlock(Location first, Location second) {
        if (first == null || second == null || first.getWorld() == null || second.getWorld() == null) return false;
        return first.getWorld().getUID().equals(second.getWorld().getUID())
                && first.getBlockX() == second.getBlockX()
                && first.getBlockY() == second.getBlockY()
                && first.getBlockZ() == second.getBlockZ();
    }

    private static ArmorStand choosePropToKeep(List<ArmorStand> props) {
        for (ArmorStand armorStand : props) {
            if (propEntities.containsKey(armorStand.getUniqueId())) return armorStand;
        }
        return props.get(0);
    }

    private static void removeDuplicatePropArmorStand(ArmorStand armorStand) {
        UUID duplicateUuid = armorStand.getUniqueId();
        PropEntity wrappedDuplicate = propEntities.get(duplicateUuid);
        if (wrappedDuplicate != null) {
            wrappedDuplicate.remove(false);
        } else {
            propEntities.remove(duplicateUuid);
            LuaPropTable.invalidate(duplicateUuid);
        }
        armorStand.remove();
    }

    private static void alertDuplicatePropsRemoved(PropBlockKey key, UUID keptUuid, int removed) {
        Logger.warn("[FMM Props] Removed " + removed + " duplicate prop armor stand(s) for model '"
                + key.entityID() + "' at " + key.formatLocation() + ". Kept " + keptUuid + ".");
    }

    private static String formatBlockLocation(Location location) {
        if (location == null || location.getWorld() == null) return "unknown location";
        return location.getWorld().getName() + " "
                + location.getBlockX() + "," + location.getBlockY() + "," + location.getBlockZ();
    }

    private record PropBlockKey(String entityID, UUID worldId, String worldName, int blockX, int blockY, int blockZ) {
        static PropBlockKey from(String entityID, Location location) {
            if (entityID == null || location == null || location.getWorld() == null) return null;
            return new PropBlockKey(
                    entityID,
                    location.getWorld().getUID(),
                    location.getWorld().getName(),
                    location.getBlockX(),
                    location.getBlockY(),
                    location.getBlockZ()
            );
        }

        String formatLocation() {
            return worldName + " " + blockX + "," + blockY + "," + blockZ;
        }
    }

    private void initializePropEntity() {
        getDamageableComponent().setInternalHealth(3);
        setLeftClickCallback((player, entity) -> {
            if (isWithinPostSpawnGrace()) return;
            // With settings that could not be read, the script that protects the prop or gives it back may be missing.
            if (!PropScriptManager.onPropLeftClick(this, player)
                    && !ItemScriptManager.isUnreadable(PropScriptManager.resolveSiblingYml(getFileModelConverter()))
                    && PlayerPlacementPermissionProbe.canBreakProp(player, getLocation())) {
                entity.damage(player);
            }
            resendFakeBlocks(player);
        });
        setRightClickCallback((player, entity) -> {
            if (isWithinPostSpawnGrace()) return;
            if (!PropScriptManager.onPropRightClick(this, player)) {
                if (com.magmaguy.freeminecraftmodels.content.PlayerModel.BENCH.equals(getEntityID())) {
                    com.magmaguy.freeminecraftmodels.workbench.WorkbenchStations.open(player, this);
                } else if (getMountPointManager() != null && getMountPointManager().hasMountPoints()) {
                    getMountPointManager().tryMount(player);
                }
            }
            resendFakeBlocks(player);
        });
        // No showFakePropBlocksToAllPlayers() here: at construction time the skeleton
        // has zero viewers and propBlocks is empty, so the call was a guaranteed no-op.
    }

    private boolean isWithinPostSpawnGrace() {
        return System.currentTimeMillis() - spawnTimeMillis < POST_SPAWN_INTERACTION_GRACE_MS;
    }

    private void resendFakeBlocks(org.bukkit.entity.Player player) {
        // The outbound packet hook keeps solidified barriers in place through the click itself.
        if (solidify || propBlockComponent.getPropBlocks().isEmpty()) return;
        Bukkit.getScheduler().runTaskLater(MetadataHandler.PLUGIN, () -> {
            if (isRemoved() || !getViewers().contains(player.getUniqueId())) return;
            propBlockComponent.showFakePropBlocksToPlayer(player);
        }, 1L);
    }

    public void setPersistent(boolean persistent) {
        this.persistent = persistent;
        underlyingEntity.setPersistent(persistent);
    }

    @Override
    public void spawn() {
        ArmorStandListener.bypass = true;
        try {
            super.spawn(getSpawnLocation().getWorld().spawn(getSpawnLocation(), EntityType.ARMOR_STAND.getEntityClass(), entity -> {
                ArmorStand armorStand = (ArmorStand) entity;
                armorStand.setVisibleByDefault(false);
                armorStand.setVisible(false);
                armorStand.setMarker(true);
                armorStand.setSmall(true);
                // Base-entity INVISIBLE flag — required for Bedrock/Geyser, which does not honour
                // setVisibleByDefault for entities it fetches at NMS level.
                armorStand.setInvisible(true);
                armorStand.setGravity(false);
                armorStand.setInvulnerable(true);
                armorStand.setPersistent(true);
                armorStand.getPersistentDataContainer().set(propNamespacedKey, PersistentDataType.STRING, getEntityID());
            }));
        } finally {
            // This flag suppresses ArmorStandListener while the persistent
            // backing stand is being constructed. A failed World#spawn or
            // display initialization must never leave every later armor-stand
            // event bypassed for the lifetime of the server.
            ArmorStandListener.bypass = false;
        }
        PropScriptManager.onPropSpawn(this);
    }

    /** Keeps a text of up to {@link LongText#LONGEST} bytes with the prop. Read it with {@link #getCustomDataString} only. */
    public void setCustomDataString(NamespacedKey customNamespacedKey, String data) {
        if (!LongText.fits(data)) throw new IllegalArgumentException("A prop's custom data holds at most " + LongText.LONGEST
                + " bytes; " + customNamespacedKey + " was given more");
        LongText.write(underlyingEntity.getPersistentDataContainer(), customNamespacedKey, data);
    }

    public String getCustomDataString(NamespacedKey customNamespacedKey) {
        return LongText.read(underlyingEntity.getPersistentDataContainer(), customNamespacedKey);
    }

    @Override
    public void remove() {
        remove(true);
    }

    @Override
    protected void shutdownRemove() {
        remove(false);
    }

    public synchronized void remove(boolean notifyScripts) {
        if (isRemoved()) return;
        // The model clock ends a death animation off the primary thread, where a script's on_destroy may not touch
        // the world.
        if (notifyScripts && !Bukkit.isPrimaryThread() && MetadataHandler.PLUGIN.isEnabled()) {
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> remove(true));
            return;
        }
        UUID underlyingUuid = underlyingEntity != null ? underlyingEntity.getUniqueId() : null;
        boolean removePersistentBackingEntity = persistent && isDying() && underlyingUuid != null;

        if (notifyScripts) PropScriptManager.onPropRemove(this);
        else {
            if (underlyingEntity instanceof ArmorStand stand)
                com.magmaguy.freeminecraftmodels.scripting.PropInventoryListener.closeAndUntrackAll(stand);
            if (PropScriptManager.getListener() != null) PropScriptManager.getListener().unregister(this);
        }
        LuaPropTable.invalidate(this);
        super.remove();
        // Release collision on unload, reload and shutdown too, including a footprint across a chunk edge.
        showRealBlocksToAllPlayers();
        if (underlyingUuid != null) propEntities.remove(underlyingUuid, this);
        // Non-persistent props: ModeledEntity.remove() already despawns the underlying
        // entity (thread-safely, via the primary thread when needed) — no duplicate
        // remove() call needed here.
        if (removePersistentBackingEntity) {
            // A disabled plugin cannot schedule, and a server stop is on the primary thread.
            if (MetadataHandler.PLUGIN.isEnabled()) Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, this::removeStand);
            else removeStand();
        }
    }

    public void permanentlyRemove() {
        remove();
        if (underlyingEntity != null)
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, this::removeStand);
    }

    /**
     * Removes the stand for good and drops what a storage or book prop still holds. The scripts' on_destroy drops it
     * first; this is for a prop whose script is gone from its settings or stopped after an error.
     */
    private void removeStand() {
        if (underlyingEntity instanceof ArmorStand stand && stand.isValid()) {
            LuaPropTable.dropInventory(stand);
            LuaPropTable.dropBook(stand);
        }
        underlyingEntity.remove();
    }

    //PropBlockComponent

    /**
     * Sets the prop blocks for this entity. Prop blocks are the fake blocks that are shown to players when they are near the entity.
     * These blocks are not actually placed in the world.
     * The recommended use is to replace real blocks with either air or barriers, depending on your needs.
     * Vectors are relative to the entity's spawn location, and will soon be used in configuration files.
     * Locations are the absolute locations of the blocks, only used by the API.
     *
     * @param propBlocks
     */
    public void setPropBlocks(List<PropBlocks> propBlocks) {
        propBlockComponent.setPropBlocks(propBlocks);
    }

    /**
     * Shows the fake prop blocks to a player.
     *
     * @param player Player to show the prop blocks to.
     */
    public void showFakePropBlocksToPlayer(Player player) {
        propBlockComponent.showFakePropBlocksToPlayer(player);
    }

    /**
     * Shows the fake prop blocks to all current entity viewers.
     */
    public void showFakePropBlocksToAllPlayers() {
        propBlockComponent.showFakePropBlocksToAllPlayers();
    }

    /**
     * Shows the real blocks to a player.
     *
     * @param player Player to show the real blocks to.
     */
    public void showRealBlocksToPlayer(Player player) {
        propBlockComponent.showRealBlocksToPlayer(player);
    }

    /**
     * Shows the real blocks to all current entity viewers.
     */
    public void showRealBlocksToAllPlayers() {
        propBlockComponent.showRealBlocksToAllPlayers();
    }

    public static class PropEntityEvents implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onWorldChange(PlayerChangedWorldEvent event) {
            PacketBarriers.clearViewer(event.getPlayer().getUniqueId());
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onArmorStandInteract(PlayerInteractEntityEvent event) {
            // Older supported Bukkit versions give INTERACT_AT a separate
            // HandlerList, while 26.2 shares the parent list. Let the dedicated
            // handler own that subtype in both layouts so it fires exactly once.
            if (event instanceof PlayerInteractAtEntityEvent) return;
            forwardArmorStandInteraction(event);
        }

        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void onArmorStandInteractAt(PlayerInteractAtEntityEvent event) {
            forwardArmorStandInteraction(event);
        }

        private void forwardArmorStandInteraction(PlayerInteractEntityEvent event) {
            if (event instanceof ModeledEntityInteractEvent) return;
            if (event.getHand() != EquipmentSlot.HAND
                    || !(event.getRightClicked() instanceof ArmorStand armorStand)
                    || !isPropEntity(armorStand)) return;

            event.setCancelled(true);
            PropEntity propEntity = propEntities.get(armorStand.getUniqueId());
            if (propEntity != null) {
                // InteractionComponent owns duplicate suppression, including the
                // rare server versions that surface both entity event variants.
                propEntity.getInteractionComponent().callRightClickEvent(event.getPlayer());
            }
        }

        /**
         * Restores props from their armor stands once the server has actually
         * finished loading a chunk's entities.
         * <p>
         * This deliberately listens to {@link EntitiesLoadEvent} rather than
         * {@code ChunkLoadEvent}. {@code ChunkLoadEvent} is fired from
         * {@code LevelChunk#loadCallback} while the chunk map's callback executor is
         * still mid-update, and at that point the chunk's entities are not loaded yet,
         * so {@code Chunk#getEntities()} forces a re-entrant
         * {@code PersistentEntitySectionManager#tick()}. That re-entrant tick runs
         * {@code processUnloads()}'s {@code chunksToUnload.removeIf(...)} on top of the
         * in-progress chunk load, which corrupts the server's own fastutil
         * {@code LongOpenHashSet} iterator and eventually kills the world tick.
         * {@link EntitiesLoadEvent#getEntities()} hands us the already-materialized
         * list instead, so no forced tick is needed.
         */
        @EventHandler(priority = EventPriority.LOWEST)
        public void onEntitiesLoadEvent(EntitiesLoadEvent event) {
            restoreProps(event.getEntities());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onEntitiesUnloadEvent(EntitiesUnloadEvent event) {
            // This event precedes entity serialization, so closing the shared prop
            // inventory still updates the PDC that is about to be saved.
            Deque<Entity> pending = new ArrayDeque<>(event.getEntities());
            Set<Entity> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            while (!pending.isEmpty()) {
                Entity body = pending.removeFirst();
                if (!seen.add(body)) continue;
                pending.addAll(body.getPassengers());
                removeUnloadingBody(body);
            }
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onEntityRemoved(EntityRemoveEvent event) {
            // Non-persistent bodies need no save and may be absent from the saved
            // entity batch. Native removal is their final cleanup boundary.
            if (event.getCause() == EntityRemoveEvent.Cause.UNLOAD) removeUnloadingBody(event.getEntity());
        }

        private static void removeUnloadingBody(Entity body) {
            PropEntity prop = propEntities.get(body.getUniqueId());
            if (prop != null && prop.getUnderlyingEntity() == body) prop.remove(false);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onWorldUnloadEvent(WorldUnloadEvent event) {
            // Whole-world unload does not reliably pass through chunk cleanup.
            // Remove runtime models while retaining their persistent backing stands.
            for (PropEntity prop : new ArrayList<>(propEntities.values())) {
                Entity backing = prop.getUnderlyingEntity();
                if (backing != null && backing.getWorld() == event.getWorld()) prop.remove(false);
            }
        }
    }
}
