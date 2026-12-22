package com.magmaguy.freeminecraftmodels.shop;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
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
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** An economy plugin that throws while it takes the money leaves the payment for review, as the workbench does. */
class PurchaseHandlerTest {
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private boolean previousShop;

    @BeforeEach
    void openShop() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) ->
                method.getName().equals("getName") ? "FreeMinecraftModels" : null);
        ItemFactory items = proxy(ItemFactory.class, (proxy, method, args) -> null);
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLogger" -> Logger.getLogger("test");
            case "getItemFactory" -> items;
            default -> null;
        }));
        previousShop = ShopConfig.enabled;
        ShopConfig.enabled = true;
        economy(true, proxy(Economy.class, (proxy, method, args) -> switch (method.getName()) {
            case "getBalance" -> 500D;
            case "withdrawPlayer" -> throw new IllegalStateException("the money left before this was thrown");
            default -> null;
        }));
    }

    @AfterEach
    void closeShop() throws Exception {
        economy(false, null);
        ShopConfig.enabled = previousShop;
        FurnitureCatalog.publish(Map.of());
        FileModelConverter.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void aPaymentThatThrowsStopsPaymentsAndTellsThePlayer() throws Exception {
        Path source = directory.resolve("shop_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "elements", List.of(),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 8, 0),
                        "children", List.of())))));
        String id = new FileModelConverter(source.toFile()).getID();
        var entry = new FurnitureCatalog.Entry(id, "Probe", "", "", "", null, "", false, 0, true, 120);
        FurnitureCatalog.publish(Map.of(id, entry));
        PlayerInventory inventory = proxy(PlayerInventory.class, (proxy, method, args) ->
                method.getName().equals("getStorageContents") ? new ItemStack[0] : null);
        Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "hasPermission" -> true;
            case "getInventory" -> inventory;
            case "getUniqueId" -> new UUID(0, 1);
            default -> null;
        });

        PurchaseHandler.Outcome outcome = PurchaseHandler.attempt(player, entry);

        assertEquals(PurchaseHandler.Result.DELIVERY_FAILED_REFUND_PENDING, outcome.result);
        assertEquals(120, outcome.price);
        assertFalse(VaultEconomyHook.isEnabled(), "No further charges until an administrator has looked");
    }

    private static void economy(boolean enabled, Economy economy) throws Exception {
        Field flag = VaultEconomyHook.class.getDeclaredField("enabled");
        flag.setAccessible(true);
        flag.setBoolean(null, enabled);
        Field provider = VaultEconomyHook.class.getDeclaredField("economy");
        provider.setAccessible(true);
        provider.set(null, economy);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
