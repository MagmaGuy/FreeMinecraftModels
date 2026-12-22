package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaTable;
import com.magmaguy.magmacore.shaded.luaj.vm2.LuaValue;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A "temporary" block without a duration stays for good, so a prop may not put one over an existing block. */
class PropWorldBlocksTest {
    private static final UUID WORLD = new UUID(0, 1);
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private final List<Runnable> scheduled = new ArrayList<>();
    private final List<Material> written = new ArrayList<>();

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) ->
                method.getName().equals("getName") ? "FreeMinecraftModels" : null);
        BukkitScheduler scheduler = proxy(BukkitScheduler.class, (proxy, method, args) -> {
            scheduled.add((Runnable) args[1]);
            return null;
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getScheduler" -> scheduler;
            case "isPrimaryThread" -> true;
            // Looking a material up asks the block registry, which here knows every block.
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) -> lookup.getName().startsWith("get")
                    ? proxy((Class<?>) args[0], (entry, call, ignored) -> fallback(call.getReturnType()))
                    : fallback(lookup.getReturnType()));
            case "getUnsafe" -> proxy(UnsafeValues.class, (unsafe, lookup, keys) -> fallback(lookup.getReturnType()));
            default -> fallback(method.getReturnType());
        }));
    }

    @AfterEach
    void restoreServer() throws Exception {
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void aBlockWithoutADurationLeavesAChestAlone() {
        PersistentDataContainer data = proxy(PersistentDataContainer.class, (proxy, method, args) -> null);
        Chunk chunk = proxy(Chunk.class, (proxy, method, args) -> data);
        World[] world = new World[1];
        Block chest = proxy(Block.class, (proxy, method, args) -> switch (method.getName()) {
            case "getType" -> Material.CHEST;
            case "getX", "getY", "getZ" -> 1;
            case "getChunk" -> chunk;
            case "getWorld" -> world[0];
            case "hasMetadata" -> false;
            case "setType" -> {
                written.add((Material) args[0]);
                yield null;
            }
            default -> fallback(method.getReturnType());
        });
        world[0] = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "world";
            case "getUID" -> WORLD;
            case "isChunkLoaded" -> true;
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "getBlockAt" -> chest;
            case "getWorld" -> proxy;
            default -> fallback(method.getReturnType());
        });
        LuaTable table = PropWorldBlocks.build(world[0], new UUID(0, 2));
        LuaValue[] call = {table, LuaValue.valueOf(1), LuaValue.valueOf(1), LuaValue.valueOf(1), LuaValue.valueOf("STONE")};
        assertTrue(table.get("place_temporary_block").invoke(LuaValue.varargsOf(call)).arg1().toboolean());
        List.copyOf(scheduled).forEach(Runnable::run);
        assertEquals(List.of(), written);
    }

    private static Object fallback(Class<?> type) {
        return type == boolean.class ? (Object) false : type == int.class ? (Object) 0 : null;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
