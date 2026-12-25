package com.magmaguy.freeminecraftmodels.pets;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A player's pets, stored as a JSON list in the player's own persistent data container, so they travel with the
 * player's save and need no database. Only read and written on the server thread while the player is online. A list too
 * long for one of Minecraft's texts is kept as bytes ({@link LongText}).
 */
public final class PetCollection {
    private static final Gson GSON = new Gson();
    private static final Type LIST = new TypeToken<List<PetRecord>>() {
    }.getType();
    private static NamespacedKey key;

    private final Player player;
    private final List<PetRecord> pets;

    private PetCollection(Player player, List<PetRecord> pets) {
        this.player = player;
        this.pets = pets;
    }

    private static NamespacedKey key() {
        if (key == null) key = new NamespacedKey(MetadataHandler.PLUGIN, "pets");
        return key;
    }

    public static PetCollection load(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        LongText.rescue(data, key());
        if (LongText.lost(data, key())) {
            data.remove(key());
            Logger.warn("The pets of " + player.getName() + " (" + player.getUniqueId() + ") are gone. FreeMinecraftModels "
                    + "2.20.2 and older kept them in one text, and Minecraft saves a text above 65535 bytes as an empty one. "
                    + "Only a backup of the player's file in playerdata brings them back. This version has no such limit.");
        }
        Map<String, PetRecord> pets = new LinkedHashMap<>();
        // Two lists after 2.20.2 ran on a long one, which it could not see: the pets tamed there are in the second.
        List<String> unreadable = new ArrayList<>();
        for (String json : LongText.all(data, key())) if (!read(json, pets)) unreadable.add(json);
        PetCollection collection = new PetCollection(player, new ArrayList<>(pets.values()));
        if (!unreadable.isEmpty()) {
            for (String json : unreadable) keepAside(player, json);
            // Without what could not be read, or it would be put aside again at every join.
            collection.save();
        }
        return collection;
    }

    /** Adds the pets a list holds. False when some of it could not be read; the rest is added all the same. */
    private static boolean read(String json, Map<String, PetRecord> pets) {
        List<JsonElement> stored;
        try {
            stored = JsonParser.parseString(json).getAsJsonArray().asList();
        } catch (RuntimeException notAList) {
            return false;
        }
        boolean readable = true;
        for (JsonElement element : stored) {
            try {
                PetRecord record = GSON.fromJson(element, PetRecord.class);
                if (record == null) continue;
                record.uuid();
                record.forgetOldestBabies();
                pets.put(record.id, record);
            } catch (RuntimeException unreadable) {
                readable = false;
            }
        }
        return readable;
    }

    /** Copies a list that could not be read to a key nothing writes to, so that saving the readable pets keeps it. */
    private static void keepAside(Player player, String json) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        long now = System.currentTimeMillis();
        NamespacedKey aside = asideKey(now);
        while (LongText.has(data, aside)) aside = asideKey(++now);
        LongText.write(data, aside, json);
        Logger.warn("Could not read all pets of " + player.getName() + " (" + player.getUniqueId() + "). What was stored "
                + "is kept in the player's file in playerdata as " + aside + ". Please report this with that file.");
    }

    private static NamespacedKey asideKey(long millis) {
        return new NamespacedKey(MetadataHandler.PLUGIN, "pets_unreadable_" + millis);
    }

    public Player player() {
        return player;
    }

    public List<PetRecord> pets() {
        return pets;
    }

    public PetRecord find(UUID id) {
        for (PetRecord record : pets) if (record.uuid().equals(id)) return record;
        return null;
    }

    public List<PetRecord> equipped() {
        List<PetRecord> equipped = new ArrayList<>();
        for (PetRecord record : pets) if (record.equipped) equipped.add(record);
        return equipped;
    }

    public void add(PetRecord record) {
        pets.add(record);
        save();
    }

    public void remove(PetRecord record) {
        pets.removeIf(other -> other.id.equals(record.id));
        save();
    }

    public void save() {
        if (pets.isEmpty()) LongText.remove(player.getPersistentDataContainer(), key());
        else LongText.write(player.getPersistentDataContainer(), key(), GSON.toJson(pets, LIST));
    }
}
