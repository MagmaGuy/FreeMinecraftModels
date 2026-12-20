package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.api.ModeledEntityInteractEvent;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.customentity.PropEntity;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.freeminecraftmodels.utils.PlayerPlacementPermissionProbe;
import com.magmaguy.magmacore.location.LocationQueryRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.UUID;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** A reference to this particular loaded bench, never a lookup by block alone. */
public record WorkbenchStations(PropEntity station, UUID stand, Location origin) {
    public static void open(Player player, PropEntity prop) {
        var body = prop.getUnderlyingEntity();
        if (body == null) return;
        var binding = new WorkbenchStations(prop, body.getUniqueId(), body.getLocation());
        if (binding.valid(player) && binding.canBuild(player)) PlayerMenu.openStation(player, binding);
        else player.sendMessage(text("unavailable"));
    }

    public boolean valid(Player player) {
        if (!player.isOnline() || player.isDead() || !player.hasPermission(WorkbenchRecipe.USE)
                || player.getWorld() != origin.getWorld() || player.getLocation().distanceSquared(origin) > 36
                || station.isRemoved() || station.isDying() || !PlayerModel.BENCH.equals(station.getEntityID())
                || !WorkbenchRecipe.stationReady()) return false;
        var body = station.getUnderlyingEntity();
        return body != null && body.isValid() && stand.equals(body.getUniqueId())
                && body.getWorld() == origin.getWorld() && body.getLocation().distanceSquared(origin) < 0.01;
    }

    private boolean canBuild(Player player) {
        if (player.hasPermission("freeminecraftmodels.bypassregionprotection")) return true;
        boolean alongX = alongX(origin);
        return !LocationQueryRegistry.isInAnyDungeon(origin)
                && PlayerPlacementPermissionProbe.canPlaceVolume(player, origin, alongX ? 3 : 1, 1, alongX ? 1 : 3);
    }

    public boolean confirm(Player player) {
        if (!valid(player) || !canBuild(player)) return false;
        Location eye = player.getEyeLocation();
        var delta = origin.clone().add(0, 0.75, 0).subtract(eye).toVector();
        if (delta.lengthSquared() > 0.01 && player.getWorld().rayTraceBlocks(eye, delta.clone().normalize(),
                delta.length(), org.bukkit.FluidCollisionMode.NEVER, true) != null) return false;
        var event = new ModeledEntityInteractEvent(player, station);
        Bukkit.getPluginManager().callEvent(event);
        return !event.isCancelled() && valid(player);
    }

    private static boolean alongX(Location origin) { return Math.round(origin.getYaw() / 90f) % 2 == 0; }

    /** Fake barriers do not occupy Bukkit blocks. Check every loaded, restored station too. */
    public static boolean free(Location origin, int[] size) {
        if (!WorkbenchRecipe.stationReady()) return false;
        var stations = PropEntity.getPropEntities().values().stream()
                .filter(p -> PlayerModel.BENCH.equals(p.getEntityID()) && !p.isRemoved())
                .map(PropEntity::getSpawnLocation).filter(l -> l.getWorld() == origin.getWorld()
                        && l.getBlockY() == origin.getBlockY()).toList();
        return PlayerPlacementPermissionProbe.forEachFootprintCell(origin, size[0], size[1], size[2], cell -> {
            int x = cell.getBlockX(), z = cell.getBlockZ();
            if (!cell.getWorld().isChunkLoaded(x >> 4, z >> 4) || !cell.getWorld().getWorldBorder().isInside(cell)) return false;
            for (Location station : stations) {
                int dx = Math.abs(x - station.getBlockX()), dz = Math.abs(z - station.getBlockZ());
                if (alongX(station) ? dz == 0 && dx <= 1 : dx == 0 && dz <= 1) return false;
            }
            return true;
        });
    }
}
