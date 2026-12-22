package com.magmaguy.freeminecraftmodels.config;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import org.bukkit.Bukkit;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.UnsafeValues;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A bow drawn from several state models still tells ResourcePackManager the vanilla item it rides on for Bedrock. */
class BowBaseItemTest {
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "getDataFolder" -> directory.toFile();
            default -> fallback(method.getReturnType());
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> Logger.getLogger("test");
            case "getBukkitVersion" -> "26.3-R0.1-SNAPSHOT";
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) -> lookup.getName().startsWith("get")
                    ? proxy((Class<?>) args[0], (entry, call, ignored) -> fallback(call.getReturnType()))
                    : fallback(lookup.getReturnType()));
            case "getUnsafe" -> proxy(UnsafeValues.class, (unsafe, lookup, keys) -> fallback(lookup.getReturnType()));
            default -> fallback(method.getReturnType());
        }));
    }

    @AfterEach
    void restoreServer() throws Exception {
        FileModelConverter.shutdown();
        ItemScriptManager.shutdown();
        DisplayModelRegistry.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void theSetsOwnYamlNamesTheBaseItem() throws Exception {
        Path models = Files.createDirectories(directory.resolve("models/elves"));
        for (String state : List.of("idle", "draw_start", "draw_half", "draw_full")) {
            Files.writeString(models.resolve("Elf_Bow_" + state + ".bbmodel"), new Gson().toJson(Map.of(
                    "meta", Map.of("format_version", "5.0", "model_format", "free"), "elements", List.of(),
                    "outliner", List.of(Map.of("name", "bow", "uuid", "bone-" + state, "origin", List.of(0, 0, 0),
                            "children", List.of())))));
            Files.writeString(models.resolve("Elf_Bow_" + state + ".json"), "{\"elements\":[]}");
        }
        Files.writeString(models.resolve("Elf_Bow.yml"), "isEnabled: true\nmaterial: BOW\n");

        ModelsFolder.initializeConfig();

        assertEquals("{\"base_items\": [\"minecraft:bow\"]}\n", Files.readString(directory.resolve(
                "output/FreeMinecraftModels/assets/freeminecraftmodels/rspm_item_bases/display/elf_bow.json")));
    }

    private static Object fallback(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == short.class) return (short) 0;
        if (type == float.class) return 0F;
        return null;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
