package com.magmaguy.freeminecraftmodels.magic;

import com.magmaguy.freeminecraftmodels.api.magic.MagicAttackKind;
import com.magmaguy.freeminecraftmodels.api.magic.MagicWeaponKind;
import com.magmaguy.magmacore.enchantments.EnchantmentProviders;
import com.magmaguy.magmacore.enchantments.EnchantmentQueries;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A wand keeps casting, with the enchantments that work, when one it carries is disabled or its plugin is gone. */
class MagicEnchantmentModifiersTest {
    private static final MagicWeaponDefinition WAND = BuiltInMagicWeapons.defaults("test_wand", MagicWeaponKind.WAND);
    private final List<RegisteredServiceProvider<?>> services = new ArrayList<>();
    private final Player player = proxy(Player.class, (proxy, method, args) -> new UUID(0, 1));
    private Field serverField;
    private Object previousServer;
    private EnchantmentProviders.Registration provider;

    @BeforeEach
    void registerProvider() throws Exception {
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) -> null);
        ServicesManager servicesManager = proxy(ServicesManager.class, (proxy, method, args) -> switch (method.getName()) {
            case "register" -> services.add(service(args));
            case "getRegistrations" -> args[0] == BiFunction.class ? List.copyOf(services) : List.of();
            default -> null;
        });
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> true;
            case "getPluginManager" -> plugins;
            case "getServicesManager" -> servicesManager;
            // Asking a material whether it is air looks it up in the server's registries.
            case "getRegistry" -> proxy(Registry.class, (registry, lookup, keys) -> lookup.getName().startsWith("get")
                    ? proxy((Class<?>) args[0], (entry, call, ignored) -> call.getReturnType() == boolean.class ? false : null) : null);
            default -> null;
        }));
        Plugin owner = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "Test";
            case "isEnabled" -> true;
            default -> null;
        });
        provider = EnchantmentProviders.register(owner, "test", Set.of(EnchantmentQueries.CAPABILITY), (operation, request) ->
                operation == EnchantmentProviders.Operation.RESOLVE ? resolve((String) request.get("id")) : fiveMissiles(request));
    }

    @AfterEach
    void restoreServer() throws Exception {
        provider.close();
        serverField.set(null, previousServer);
    }

    @Test
    void anUnavailableEnchantmentDoesNotStopTheOthers() {
        for (String unavailable : List.of("test:disabled", "gone:any", "test:needs_more"))
            assertEquals(5, cast(Map.of(unavailable, 1, "test:missiles", 2)).traits().missileCount(), unavailable);
    }

    @Test
    void aWandWithOnlyAnUnavailableEnchantmentCastsAsItIs() {
        assertSame(WAND, cast(Map.of("test:disabled", 1)));
    }

    private MagicWeaponDefinition cast(Map<String, Integer> levels) {
        return MagicEnchantmentModifiers.apply(player, wand(levels), Map.of(), WAND, MagicAttackKind.WAND_MISSILE);
    }

    private static Map<String, Object> resolve(String id) {
        if (id.equals("test:disabled")) return Map.of("found", false);
        return Map.of("found", true, "definition", Map.ofEntries(Map.entry("version", 1), Map.entry("id", id),
                Map.entry("name", "Name"), Map.entry("description", ""), Map.entry("maxLevel", 3), Map.entry("curse", false),
                Map.entry("validSlots", List.of()), Map.entry("itemTypes", List.of()), Map.entry("attackKinds", List.of()),
                Map.entry("requires", id.equals("test:needs_more") ? List.of("not_offered") : List.of()),
                Map.entry("conflicts", List.of()), Map.entry("stacking", "SOURCE_ITEM"), Map.entry("script", "script.lua"),
                Map.entry("parameters", Map.of())));
    }

    private static Map<String, Object> fiveMissiles(Map<String, Object> query) {
        boolean count = query.get("hook").equals(MagicEnchantmentCatalog.MISSILE_COUNT.getKey());
        return Map.of("kind", EnchantmentQueries.CAPABILITY, "id", query.get("id"), "hook", query.get("hook"),
                "status", "OK", "value", count ? 5D : 0D, "hasValue", count, "chargedNanos", 1L, "instructions", 1L);
    }

    private static ItemStack wand(Map<String, Integer> levels) {
        PersistentDataContainer[] entries = levels.entrySet().stream()
                .map(entry -> data(Map.of("id", entry.getKey(), "level", entry.getValue()))).toArray(PersistentDataContainer[]::new);
        PersistentDataContainer root = data(Map.of("enchantments", data(Map.of("version", 1, "entries", entries))));
        ItemMeta meta = proxy(ItemMeta.class, (proxy, method, args) -> switch (method.getName()) {
            case "getEnchants" -> Map.of();
            case "getPersistentDataContainer" -> root;
            default -> null;
        });
        return new ItemStack() {
            @Override public Material getType() { return Material.BLAZE_ROD; }
            @Override public int getAmount() { return 1; }
            @Override public boolean hasItemMeta() { return true; }
            @Override public ItemMeta getItemMeta() { return meta; }
        };
    }

    private static PersistentDataContainer data(Map<String, Object> values) {
        return proxy(PersistentDataContainer.class, (proxy, method, args) -> switch (method.getName()) {
            case "has" -> values.containsKey(((NamespacedKey) args[0]).getKey());
            case "get" -> values.get(((NamespacedKey) args[0]).getKey());
            case "getKeys" -> values.keySet().stream().map(key -> new NamespacedKey("magmacore", key))
                    .collect(java.util.stream.Collectors.toSet());
            default -> null;
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RegisteredServiceProvider<?> service(Object[] args) {
        return new RegisteredServiceProvider((Class) args[0], args[1], (ServicePriority) args[3], (Plugin) args[2]);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
