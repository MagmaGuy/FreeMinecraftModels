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
 *
 * <p>A longer text of theirs is whole as long as it is in memory. An update without a restart finds it there, and
 * {@link #rescue} keeps it.
 */
public final class LongText {
    /** The most bytes of a single value that players or scripts can grow, so one prop cannot swell a world's files. */
    public static final int LONGEST = 4 << 20;
    /** A little below Minecraft's 65,535, so an older version can still add something to the text it finds. */
    static final int LONGEST_AS_TEXT = 60_000;
    /** What Minecraft still saves of a text; one byte more and it saves none of it. */
    private static final int LONGEST_SAVED_TEXT = 65_535;

    private LongText() {
    }

    /** Where the bytes of a long text are. */
    static NamespacedKey bytesKey(NamespacedKey key) {
        return bytesKey(key, 0);
    }

    /** The first bytes, or the later ones that {@link #rescue} had to put beside them. */
    private static NamespacedKey bytesKey(NamespacedKey key, int later) {
        return new NamespacedKey(key.getNamespace(), key.getKey() + (later == 0 ? "/long" : "/long" + (later + 1)));
    }

    /**
     * Turns a text that Minecraft would save as an empty one into bytes, as it is. Only an older version writes such a
     * text, and only its next save destroys it. Bytes from before stay beside it.
     */
    public static void rescue(PersistentDataContainer data, NamespacedKey key) {
        if (!data.has(key, PersistentDataType.STRING)) return;
        String text = data.get(key, PersistentDataType.STRING);
        if (savedBytes(text) <= LONGEST_SAVED_TEXT) return;
        int free = 0;
        while (data.has(bytesKey(key, free), PersistentDataType.BYTE_ARRAY)) free++;
        data.set(bytesKey(key, free), PersistentDataType.BYTE_ARRAY, text.getBytes(StandardCharsets.UTF_8));
        data.remove(key);
    }

    /** Whether a value players or scripts can grow is still within {@link #LONGEST}. */
    public static boolean fits(String text) {
        return savedBytes(text) <= LONGEST;
    }

    public static void write(PersistentDataContainer data, NamespacedKey key, String text) {
        removeBytes(data, key);
        if (savedBytes(text) > LONGEST_AS_TEXT) {
            data.set(bytesKey(key), PersistentDataType.BYTE_ARRAY, text.getBytes(StandardCharsets.UTF_8));
            data.remove(key);
        } else data.set(key, PersistentDataType.STRING, text);
    }

    /** The value last written, or null without one. */
    public static String read(PersistentDataContainer data, NamespacedKey key) {
        List<String> all = all(data, key);
        return all.isEmpty() ? data.get(key, PersistentDataType.STRING) : all.getLast();
    }

    /**
     * Every value there is that is not empty: normally one. More after an older version ran on a long text, which it
     * does not see; what was written last comes last.
     */
    public static List<String> all(PersistentDataContainer data, NamespacedKey key) {
        List<String> all = new ArrayList<>(2);
        byte[] bytes;
        for (int i = 0; (bytes = data.get(bytesKey(key, i), PersistentDataType.BYTE_ARRAY)) != null; i++)
            all.add(new String(bytes, StandardCharsets.UTF_8));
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
        removeBytes(data, key);
    }

    private static void removeBytes(PersistentDataContainer data, NamespacedKey key) {
        for (int i = 0; data.has(bytesKey(key, i), PersistentDataType.BYTE_ARRAY); i++) data.remove(bytesKey(key, i));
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
