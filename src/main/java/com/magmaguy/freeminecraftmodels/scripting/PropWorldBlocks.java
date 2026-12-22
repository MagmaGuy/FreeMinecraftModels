package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.magmacore.scripting.tables.LuaTableSupport;
import com.magmaguy.magmacore.scripting.tables.LuaWorldTable;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaTable;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaValue;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.UUID;

/** Furniture scripts may decorate empty cells and change only their own unchanged decorations. */
final class PropWorldBlocks {
    private PropWorldBlocks() {}

    static LuaTable build(World world, UUID owner) {
        LuaTable table = LuaWorldTable.build(world);
        table.set("set_block_at", LuaTableSupport.tableMethod(table, args ->
                queue(owner, world, args.checkint(1), args.checkint(2), args.checkint(3), args.checkjstring(4))));
        table.set("set_block_at_location", LuaTableSupport.tableMethod(table, args -> {
            if (!args.arg(1).istable()) return LuaValue.FALSE;
            Location location;
            try {
                location = LuaTableSupport.tableToLocation(args.checktable(1), world);
            } catch (RuntimeException invalid) {
                return LuaValue.FALSE;
            }
            return queue(owner, location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ(),
                    args.checkjstring(2));
        }));
        // A timed block puts the old one back. Without a duration it stays for good, so it follows the rules above.
        LuaValue temporary = table.get("place_temporary_block"), temporaryAt = table.get("place_temporary_block_at_location");
        LuaValue permanent = table.get("set_block_at"), permanentAt = table.get("set_block_at_location");
        table.set("place_temporary_block", LuaTableSupport.tableMethod(table, args ->
                (args.optint(5, 0) > 0 ? temporary : permanent).invoke(args).arg1()));
        table.set("place_temporary_block_at_location", LuaTableSupport.tableMethod(table, args ->
                (args.optint(3, 0) > 0 ? temporaryAt : permanentAt).invoke(args).arg1()));
        return table;
    }

    private static LuaValue queue(UUID owner, World world, int x, int y, int z, String name) {
        Material material = Material.matchMaterial(name);
        if (owner == null || world == null || material == null || !material.isBlock()) return LuaValue.FALSE;
        // Hooks can run off-thread. Check the actual contents at write time, including on destroy.
        Bukkit.getScheduler().runTask(MetadataHandler.PLUGIN, () -> {
            if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return;
            change(owner, world.getBlockAt(x, y, z), material);
        });
        return LuaValue.TRUE;
    }

    private static void change(UUID owner, Block block, Material material) {
        // The backing stand keeps its UUID across reloads. A chunk-local record gives each cell
        // one owner even if two props overlap, and never requires loading the owner's entity.
        var key = new NamespacedKey(MetadataHandler.PLUGIN, "prop_block/" + (block.getX() & 15)
                + "/" + block.getY() + "/" + (block.getZ() & 15));
        var data = block.getChunk().getPersistentDataContainer();
        var claim = data.get(key, PersistentDataType.LIST.strings());
        Material original = block.getType();
        if (claim != null) {
            if (claim.size() != 3 || !claim.get(2).equals(block.getBlockData().getAsString())) {
                data.remove(key); // The world changed independently. Relinquish this cell.
            } else {
                if (!claim.get(0).equals(owner.toString()) || block.getState() instanceof TileState) return;
                original = Material.matchMaterial(claim.get(1));
            }
        }
        if (original == null || !original.isAir()) return;
        if (material.isAir()) {
            if (block.getType().isAir()) return;
            data.remove(key);
            block.setType(original);
        } else if (block.getType() != material) {
            var replacement = material.createBlockData();
            block.setBlockData(replacement);
            if (block.getBlockData().equals(replacement))
                data.set(key, PersistentDataType.LIST.strings(), List.of(owner.toString(), original.name(), replacement.getAsString()));
            else data.remove(key);
        }
    }
}
