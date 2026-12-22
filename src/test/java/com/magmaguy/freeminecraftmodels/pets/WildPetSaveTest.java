package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A live wild pet's body is never saved, so a world save lists the pet in the data of the chunk it is in. That copy is
 * all a crash leaves, and it must never add a second pet to a normal unload, reload or stop.
 */
class WildPetSaveTest {
    private static final UUID WORLD = new UUID(0, 9);
    @TempDir
    File folder;
    private final Map<Long, String> chunkData = new HashMap<>();
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUID" -> WORLD;
        case "isChunkLoaded" -> loaded();
        case "getChunkAt" -> chunk((int) args[0], (int) args[1]);
        case "equals" -> proxy == args[0];
        case "hashCode" -> 9;
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final World otherWorld = proxy(World.class, (proxy, method, args) -> {
        if (method.getName().equals("getUID")) return new UUID(0, 10);
        throw new UnsupportedOperationException(method.getName());
    });
    private Plugin previousPlugin;
    private Field serverField, keyField;
    private Object previousServer, previousKey;
    private PetManager manager;
    private double x = 8;
    private boolean valid = true, worldLoaded = true, chunkLoaded = true;

    @BeforeEach
    void createManager() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "FreeMinecraftModels";
            case "getDataFolder" -> folder;
            default -> null;
        });
        serverField = field(Bukkit.class, "server");
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) ->
                method.getName().equals("getWorld") && worldLoaded && WORLD.equals(args[0]) ? world : null));
        keyField = field(PetManager.class, "wildKey");
        previousKey = keyField.get(null);
        keyField.set(null, new NamespacedKey("freeminecraftmodels", "wild_pets"));
        Constructor<PetManager> constructor = PetManager.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        manager = constructor.newInstance();
    }

    @AfterEach
    void restoreGlobals() throws Exception {
        keyField.set(null, previousKey);
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void aWorldSaveListsALivePetInItsChunk() throws Exception {
        live();
        manager.saveWild();
        assertEquals(Map.of(0L, 1), pets());
        WildPetStore.Entry saved = WildPetStore.decodeAll(chunkData.get(0L)).getFirst();
        assertEquals("jellyfish", saved.species());
        assertEquals(5D, saved.health());
    }

    @Test
    void aPetThatMovedOnIsListedOnlyWhereItIsNow() throws Exception {
        live();
        manager.saveWild();
        x = 40;
        manager.saveWild();
        assertEquals(Map.of(WildSpawner.chunkKey(2, 0), 1), pets());
    }

    @Test
    void aStopAfterThePetMovedOnKeepsOnePet() throws Exception {
        PetControl pet = live();
        manager.saveWild();
        x = 40;
        call("store", PetControl.class, pet);
        call("flushWild");
        assertEquals(Map.of(WildSpawner.chunkKey(2, 0), 1), pets());
    }

    @Test
    void aStopAfterAPetJoinedAnotherInItsChunkKeepsOneOfEach() throws Exception {
        PetControl moved = live();
        PetControl stayed = live(2, () -> 40D);
        manager.saveWild();
        assertEquals(Map.of(0L, 1, WildSpawner.chunkKey(2, 0), 1), pets());
        x = 40;
        // Storing the first writes the chunk both are in now, which the second was not listed in before.
        call("store", PetControl.class, stayed);
        call("store", PetControl.class, moved);
        call("flushWild");
        assertEquals(Map.of(WildSpawner.chunkKey(2, 0), 2), pets());
    }

    @Test
    void savingOneWorldLeavesTheOthersToTheirOwnSave() throws Exception {
        live();
        manager.saveWild(otherWorld);
        assertEquals(Map.of(), pets());
        manager.saveWild(world);
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aPetWhoseWorldUnloadsStaysOnDiskOnce() throws Exception {
        PetControl pet = live();
        manager.saveWild();
        worldLoaded = false;
        valid = false;
        call("store", PetControl.class, pet);
        assertEquals(Map.of(0L, 1), pets());
        worldLoaded = true;
        manager.chunkLoaded(chunk(0, 0));
        call("workChunks");
        assertEquals(Map.of(0L, 1), pets(), "The chunk loads again with the one it was saved with");
    }

    @Test
    void anUnloadingChunkKeepsOnePet() throws Exception {
        live();
        manager.saveWild();
        // The server no longer counts a chunk as loaded while it tells plugins that it unloads.
        chunkLoaded = false;
        manager.chunkUnloading(chunk(0, 0));
        assertEquals(Map.of(0L, 1), pets());
        manager.saveWild();
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aPetWhoseBodyIsGoneIsNoLongerListed() throws Exception {
        live();
        manager.saveWild();
        valid = false;
        manager.saveWild();
        assertEquals(Map.of(), pets());
    }

    private boolean loaded() {
        return worldLoaded && chunkLoaded;
    }

    /** How many pets each chunk's data lists. */
    private Map<Long, Integer> pets() {
        Map<Long, Integer> pets = new HashMap<>();
        chunkData.forEach((chunk, data) -> pets.put(chunk, WildPetStore.decodeAll(data).size()));
        return pets;
    }

    private PetControl live() throws Exception {
        return live(1, () -> x);
    }

    private PetControl live(int id, DoubleSupplier x) throws Exception {
        PetSpecies species = species();
        PetControl pet = new PetControl(species, null, null, "em_pet_jellyfish", false, null);
        LivingEntity body = proxy(LivingEntity.class, (proxy, method, args) -> switch (method.getName()) {
            case "getLocation" -> new Location(world, x.getAsDouble(), 70, 8);
            case "getWorld" -> world;
            case "isValid" -> valid;
            case "getHealth" -> 5D;
            case "getUniqueId" -> new UUID(0, id);
            case "isDead" -> !valid;
            case "remove" -> {
                valid = false;
                yield null;
            }
            default -> throw new UnsupportedOperationException(method.getName());
        });
        field(PetControl.class, "body").set(pet, body);
        @SuppressWarnings("unchecked")
        Set<PetControl> wildLive = (Set<PetControl>) field(PetManager.class, "wildLive").get(manager);
        wildLive.add(pet);
        return pet;
    }

    /** A species that is only an id: the rest needs a server's registries. */
    private static PetSpecies species() throws Exception {
        Field unsafeField = field(sun.misc.Unsafe.class, "theUnsafe");
        PetSpecies species = (PetSpecies) ((sun.misc.Unsafe) unsafeField.get(null)).allocateInstance(PetSpecies.class);
        field(PetSpecies.class, "id").set(species, "jellyfish");
        return species;
    }

    private Chunk chunk(int cx, int cz) {
        long key = WildSpawner.chunkKey(cx, cz);
        PersistentDataContainer container = proxy(PersistentDataContainer.class, (proxy, method, args) ->
                switch (method.getName()) {
                    case "has" -> chunkData.containsKey(key);
                    case "get" -> chunkData.get(key);
                    case "set" -> chunkData.put(key, (String) args[2]);
                    case "remove" -> chunkData.remove(key);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        return proxy(Chunk.class, (proxy, method, args) -> switch (method.getName()) {
            case "getWorld" -> world;
            case "getX" -> cx;
            case "getZ" -> cz;
            case "getPersistentDataContainer" -> container;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private void call(String name, Object... typeThenArgument) throws Exception {
        Method method = typeThenArgument.length == 0 ? PetManager.class.getDeclaredMethod(name)
                : PetManager.class.getDeclaredMethod(name, (Class<?>) typeThenArgument[0]);
        method.setAccessible(true);
        if (typeThenArgument.length == 0) method.invoke(manager);
        else method.invoke(manager, typeThenArgument[1]);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
