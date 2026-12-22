package com.magmaguy.freeminecraftmodels.magic;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** At startup one unreadable enchantment is left out; the others load. */
class MagicEnchantmentStartupTest {
    @TempDir
    Path folder;

    @Test
    void anInvalidDefinitionIsLeftOut() throws Exception {
        for (String name : new String[]{"multicast.yml", "multicast.lua", "ignition.lua"})
            try (InputStream in = getClass().getResourceAsStream("/enchantments/" + name)) {
                assertNotNull(in, name);
                Files.copy(in, folder.resolve(name));
            }
        Files.writeString(folder.resolve("ignition.yml"), "name: Ignition\n\tmaxLevel: 3\n");
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object previousServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> method.getName().equals("getLogger") ? Logger.getLogger("test") : null));
        try {
            assertEquals(Set.of("freeminecraftmodels:multicast"),
                    MagicEnchantmentCatalog.withoutInvalid(folder).definitions().keySet());
        } finally {
            serverField.set(null, previousServer);
        }
    }
}
