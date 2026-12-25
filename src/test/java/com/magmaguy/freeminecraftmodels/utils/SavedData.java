package com.magmaguy.freeminecraftmodels.utils;

import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.TreeMap;

/** Persistent data that goes through a save as Minecraft's does: a text writeUTF refuses comes back empty. */
public final class SavedData {
    public final Map<String, Object> values = new TreeMap<>();
    public final PersistentDataContainer container = (PersistentDataContainer) Proxy.newProxyInstance(
            SavedData.class.getClassLoader(), new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> {
                String key = args == null || args.length == 0 ? null : ((NamespacedKey) args[0]).toString();
                return switch (method.getName()) {
                    case "has" -> values.containsKey(key) && (args.length == 1 || type(args[1]).isInstance(values.get(key)));
                    case "get" -> type(args[1]).cast(values.get(key));
                    case "set" -> values.put(key, type(args[1]).cast(args[2]));
                    case "remove" -> values.remove(key);
                    case "isEmpty" -> values.isEmpty();
                    case "getKeys" -> values.keySet().stream().map(NamespacedKey::fromString).collect(java.util.stream.Collectors.toSet());
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            });

    private static Class<?> type(Object type) {
        return ((PersistentDataType<?, ?>) type).getPrimitiveType();
    }

    /** What is left after Minecraft saved this and read it again. */
    public void saveAndLoad() {
        values.replaceAll((key, value) -> {
            if (!(value instanceof String text)) return value;
            try (DataOutputStream out = new DataOutputStream(new ByteArrayOutputStream())) {
                out.writeUTF(text);
                return text;
            } catch (UTFDataFormatException tooLong) {
                return "";
            } catch (IOException impossible) {
                throw new AssertionError(impossible);
            }
        });
    }
}
