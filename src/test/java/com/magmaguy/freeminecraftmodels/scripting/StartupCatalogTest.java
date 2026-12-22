package com.magmaguy.freeminecraftmodels.scripting;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One bad settings file beside a model is skipped and named at startup, and still rejects a reload. */
class StartupCatalogTest {
    @TempDir
    Path models;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private final Logger logger = Logger.getLogger("startup-catalog-test");
    private final List<String> logged = new ArrayList<>();
    private final Handler handler = new Handler() {
        @Override public void publish(LogRecord record) { logged.add(record.getMessage()); }
        @Override public void flush() { }
        @Override public void close() { }
    };

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class}, (proxy, method, args) ->
                        method.getName().equals("getName") ? "FreeMinecraftModels" : null);
        logger.addHandler(handler);
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> method.getName().equals("getLogger") ? logger : null));
        Files.writeString(models.resolve("chair.yml"), "isEnabled: true\nvoxelize: true\n");
        Files.writeString(models.resolve("tabbed.yml"), "isEnabled: true\n\tname: broken\n");
        Files.writeString(models.resolve("field.yml"), "isEnabled: sometimes\n");
    }

    @AfterEach
    void restoreServer() throws Exception {
        logger.removeHandler(handler);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void startupSkipsTheBadFilesAndNamesThem() {
        ItemScriptManager.ItemCatalog catalog = ItemScriptManager.prepareStartupCatalog(models.toFile());
        assertEquals(Set.of("chair"), catalog.props().keySet());
        for (String name : List.of("tabbed.yml", "field.yml"))
            assertEquals(1, logged.stream().filter(line -> line.contains("Skipping") && line.contains(name)).count(), name);
    }

    @Test
    void aReloadIsRejectedNamingTheFile() throws Exception {
        Files.delete(models.resolve("field.yml"));
        IllegalArgumentException rejected = assertThrows(IllegalArgumentException.class,
                () -> ItemScriptManager.prepareCatalog(new File(models.toString())));
        assertTrue(rejected.getMessage().contains("tabbed.yml"), rejected.getMessage());
    }
}
