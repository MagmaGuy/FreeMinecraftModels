package com.magmaguy.freeminecraftmodels.utils;

import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Texts of any length in persistent data. Minecraft saves a text above 65,535 bytes as an empty one, without a word, so
 * a longer one goes into a byte array under a second key. A shorter one stays the text it always was, which 2.20.2 and
 * older read as well. Only one of the two is there, unless such an older version ran in between: it cannot see the
 * bytes, takes the place for empty and writes a new text beside them ({@link #all}).
 */
public final class LongText {
    /** The most bytes of a single value that players or scripts can grow, so one prop cannot swell a world's files. */
    public static final int LONGEST = 4 << 20;
    /** A little below Minecraft's 65,535, so an older version can still add something to the text it finds. */
    static final int LONGEST_AS_TEXT = 60_000;

    private LongText() {
    }

    /** Where the bytes of a long text are. */
    static NamespacedKey bytesKey(NamespacedKey key) {
        return new NamespacedKey(key.getNamespace(), key.getKey() + "/long");
    }

    /** Whether a value players or scripts can grow is still within {@link #LONGEST}. */
    public static boolean fits(String text) {
        return savedBytes(text) <= LONGEST;
    }

    public static void write(PersistentDataContainer data, NamespacedKey key, String text) {
        NamespacedKey bytesKey = bytesKey(key);
        if (savedBytes(text) > LONGEST_AS_TEXT) {
            data.set(bytesKey, PersistentDataType.BYTE_ARRAY, text.getBytes(StandardCharsets.UTF_8));
            data.remove(key);
        } else {
            data.set(key, PersistentDataType.STRING, text);
            data.remove(bytesKey);
        }
    }

    /** The value last written, or null without one. */
    public static String read(PersistentDataContainer data, NamespacedKey key) {
        List<String> all = all(data, key);
        return all.isEmpty() ? data.get(key, PersistentDataType.STRING) : all.getLast();
    }

    /**
     * Every value there is that is not empty: normally one. Two after an older version ran on a long text, which it
     * does not see; what it wrote comes last.
     */
    public static List<String> all(PersistentDataContainer data, NamespacedKey key) {
        List<String> all = new ArrayList<>(2);
        byte[] bytes = data.get(bytesKey(key), PersistentDataType.BYTE_ARRAY);
        if (bytes != null) all.add(new String(bytes, StandardCharsets.UTF_8));
        String text = data.get(key, PersistentDataType.STRING);
        if (text != null && !text.isEmpty()) all.add(text);
        return all;
    }

    public static boolean has(PersistentDataContainer data, NamespacedKey key) {
        return data.has(key, PersistentDataType.STRING) || data.has(bytesKey(key), PersistentDataType.BYTE_ARRAY);
    }

    /** Whether an older version's text grew too long and Minecraft saved it as an empty one: its content is gone. */
    public static boolean lost(PersistentDataContainer data, NamespacedKey key) {
        String text = data.get(key, PersistentDataType.STRING);
        return text != null && text.isEmpty() && !data.has(bytesKey(key), PersistentDataType.BYTE_ARRAY);
    }

    public static void remove(PersistentDataContainer data, NamespacedKey key) {
        data.remove(key);
        data.remove(bytesKey(key));
    }

    /** The bytes Minecraft saves a text in, which is not quite UTF-8 (see {@link java.io.DataOutput#writeUTF}). */
    static long savedBytes(String text) {
        long bytes = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c > 0x7F || c == 0) bytes += c > 0x7FF ? 2 : 1;
        }
        return bytes;
    }
}
