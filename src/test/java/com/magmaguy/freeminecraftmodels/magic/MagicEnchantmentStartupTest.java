package com.magmaguy.freeminecraftmodels.magic;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** At startup one unreadable enchantment is left out; the others load. */
class MagicEnchantmentStartupTest {
    private static final String BROKEN = "name: Ignition\n\tmaxLevel: 3\n";
    @TempDir
    Path folder;
    private Field serverField;
    private Object previousServer;
    private final Logger logger = Logger.getLogger("enchantment-startup-test");
    private final List<String> logged = new ArrayList<>();
    private final Handler handler = new Handler() {
        @Override public void publish(LogRecord record) { logged.add(record.getMessage()); }
        @Override public void flush() { }
        @Override public void close() { }
    };

    @BeforeEach
    void installServer() throws Exception {
        logger.addHandler(handler);
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> method.getName().equals("getLogger") ? logger : null));
    }

    @AfterEach
    void restoreServer() throws Exception {
        logger.removeHandler(handler);
        serverField.set(null, previousServer);
    }

    @Test
    void anInvalidDefinitionIsLeftOut() throws Exception {
        for (String name : List.of("multicast.yml", "multicast.lua", "ignition.lua")) copyBundled(name);
        Files.writeString(folder.resolve("ignition.yml"), BROKEN);
        assertEquals(Set.of("freeminecraftmodels:multicast"),
                MagicEnchantmentCatalog.withoutInvalid(folder).definitions().keySet());
    }

    @Test
    void aYamlFileBesideTheYmlOfTheSameNameIsLeftOut() throws Exception {
        for (String name : List.of("multicast.yml", "multicast.lua", "ignition.yml", "ignition.lua")) copyBundled(name);
        Files.writeString(folder.resolve("multicast.yaml"),
                Files.readString(folder.resolve("multicast.yml")).replace("name: Multicast", "name: Copy"));
        var catalog = MagicEnchantmentCatalog.withoutInvalid(folder);
        assertEquals(Set.of("freeminecraftmodels:multicast", "freeminecraftmodels:ignition"), catalog.definitions().keySet());
        assertEquals("Multicast", catalog.definitions().get("freeminecraftmodels:multicast").name());
        assertEquals(1, logged.stream().filter(line -> line.contains("Skipping") && line.contains("multicast.yaml")).count());
    }

    @Test
    void aDisabledFileDoesNotPushOutTheOneThatReplacesIt() throws Exception {
        for (String name : List.of("multicast.yml", "multicast.lua", "ignition.lua")) copyBundled(name);
        Files.writeString(folder.resolve("ignition.yml"), BROKEN);
        String own = Files.readString(folder.resolve("multicast.yml"));
        Files.writeString(folder.resolve("multicast.yaml"), own.replace("name: Multicast", "name: Copy"));
        Files.writeString(folder.resolve("multicast.yml"), own.replace("isEnabled: true", "isEnabled: false"));
        assertEquals("Copy", MagicEnchantmentCatalog.withoutInvalid(folder).definitions()
                .get("freeminecraftmodels:multicast").name());
    }

    @Test
    void aBrokenBundledFileDoesNotKeepTheOtherDefaultsFromBeingInstalled() throws Exception {
        Path enchantments = Files.createDirectories(folder.resolve("enchantments"));
        Files.writeString(enchantments.resolve("ignition.yml"), BROKEN);
        Set<String> loaded = MagicEnchantmentCatalog.prepareStartup(plugin()).definitions().keySet();
        assertTrue(loaded.contains("freeminecraftmodels:snowball_throw"), loaded.toString());
        assertFalse(loaded.contains("freeminecraftmodels:ignition"));
        assertEquals(BROKEN, Files.readString(enchantments.resolve("ignition.yml")));
    }

    private void copyBundled(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/enchantments/" + name)) {
            assertNotNull(in, name);
            Files.copy(in, folder.resolve(name));
        }
    }

    /** A plugin that has only a data folder and its bundled files: the rest needs a server. */
    private JavaPlugin plugin() throws Exception {
        Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        JavaPlugin plugin = (JavaPlugin) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(BundledFiles.class);
        Field dataFolder = JavaPlugin.class.getDeclaredField("dataFolder");
        dataFolder.setAccessible(true);
        dataFolder.set(plugin, folder.toFile());
        return plugin;
    }

    static final class BundledFiles extends JavaPlugin {
        @Override public InputStream getResource(String name) { return MagicEnchantmentStartupTest.class.getResourceAsStream("/" + name); }

        @Override public void saveResource(String name, boolean replace) {
            try (InputStream in = getResource(name)) {
                Files.copy(in, getDataFolder().toPath().resolve(name));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
