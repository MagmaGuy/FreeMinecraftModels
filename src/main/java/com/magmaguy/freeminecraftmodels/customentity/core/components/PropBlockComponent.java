package com.magmaguy.freeminecraftmodels.customentity.core.components;

import com.magmaguy.easyminecraftgoals.internal.PacketBarriers;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.props.PropBlocks;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PropBlockComponent {
    private List<PropBlocks> propBlocks = List.of();
    private List<PacketBarriers.Cell> barriers = List.of();
    private final Object owner = new Object();
    private final Map<UUID, PacketBarriers.View> shown = new HashMap<>();
    private final ModeledEntity modeledEntity;

    public PropBlockComponent(ModeledEntity modeledEntity) {
        this.modeledEntity = modeledEntity;
    }

    public List<PropBlocks> getPropBlocks() {
        return propBlocks;
    }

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
        showRealBlocksToAllPlayers();
        this.propBlocks = List.copyOf(propBlocks);
        Location spawnLocation = modeledEntity.getSpawnLocation();
        barriers = this.propBlocks.stream().filter(block -> block.getMaterial() == Material.BARRIER)
                .map(block -> block.getProcessedLocation(spawnLocation))
                .map(loc -> new PacketBarriers.Cell(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ())).toList();
        // The watcher pass admits new viewers. A distance-only broadcast also reaches hidden players
        // who never become viewers, leaving their clients with blocks that nobody will restore.
        showFakePropBlocksToAllPlayers();
    }

    /**
     * Shows the fake prop blocks to a player.
     *
     * @param player Player to show the prop blocks to.
     */
    public void showFakePropBlocksToPlayer(Player player) {
        if (propBlocks.isEmpty() || modeledEntity.isRemoved() || modeledEntity.isHiddenFrom(player)) return;
        // getSpawnLocation() clones — hoist the clone out of the per-block loop.
        // getProcessedLocation never mutates the passed location.
        Location spawnLocation = modeledEntity.getSpawnLocation();
        if (player.getWorld() != spawnLocation.getWorld()) return;
        PacketBarriers.show(player.getUniqueId(), player.getWorld().getUID(), owner, barriers);
        shown.put(player.getUniqueId(), barriers.isEmpty() ? null : PacketBarriers.view(player.getUniqueId()));
        for (PropBlocks propBlock : propBlocks) {
            Location finalLocation = propBlock.getProcessedLocation(spawnLocation);
            player.sendBlockChange(finalLocation, propBlock.getBlockData());
        }
    }

    /**
     * Shows the fake prop blocks to all current entity viewers.
     */
    public void showFakePropBlocksToAllPlayers() {
        for (UUID viewer : modeledEntity.getSkeleton().getSkeletonWatchers().getViewers()) {
            Player player = Bukkit.getPlayer(viewer);
            if (player != null)
                showFakePropBlocksToPlayer(player);
        }
    }

    /**
     * Shows the real blocks to a player.
     *
     * @param player Player to show the real blocks to.
     */
    public void showRealBlocksToPlayer(Player player) {
        hide(player.getUniqueId());
    }

    /** A fast reconnect or round trip between worlds can fit between two viewer passes. */
    public void checkSession(Player player) {
        UUID viewer = player.getUniqueId();
        if (!barriers.isEmpty() && shown.containsKey(viewer) && shown.get(viewer) != PacketBarriers.view(viewer))
            showFakePropBlocksToPlayer(player);
    }

    public void hide(UUID viewer) {
        if (!shown.containsKey(viewer)) return;
        shown.remove(viewer);
        // getSpawnLocation() clones — hoist the clone out of the per-block loop.
        Location spawnLocation = modeledEntity.getSpawnLocation();
        var world = spawnLocation.getWorld();
        if (world == null) return;
        PacketBarriers.hide(viewer, world.getUID(), owner, barriers);
        Player player = Bukkit.getPlayer(viewer);
        if (player == null || !player.isValid() || player.getWorld() != world) return;
        for (PropBlocks propBlock : propBlocks) {
            Location finalLocation = propBlock.getProcessedLocation(spawnLocation);
            if (!locationChunkIsLoaded(finalLocation)) continue;
            player.sendBlockChange(
                    finalLocation,
                    finalLocation.getBlock().getBlockData());
        }
    }

    private boolean locationChunkIsLoaded(Location location) {
        if (location == null || location.getWorld() == null) return false;
        return location.getWorld().isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    /**
     * Shows the real blocks to all current entity viewers.
     */
    public void showRealBlocksToAllPlayers() {
        if (propBlocks.isEmpty()) return;
        // A prop may finish its death animation on the async model clock.
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, this::showRealBlocksToAllPlayers);
            return;
        }
        for (UUID viewer : Set.copyOf(shown.keySet())) hide(viewer);
    }
}
