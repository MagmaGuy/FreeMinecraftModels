package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.utils.LongText;
import com.magmaguy.freeminecraftmodels.utils.SavedData;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A live wild pet's body is never saved, so a world save lists the pet in the data of the chunk it is in. That copy is
 * all a crash leaves, and it must never add a second pet to a normal unload, reload or stop.
 */
class WildPetSaveTest {
    private static final UUID WORLD = new UUID(0, 9);
    private static final NamespacedKey KEY = new NamespacedKey("freeminecraftmodels", "wild_pets");
    @TempDir
    File folder;
    private final Map<Long, SavedData> chunkData = new HashMap<>();
    private boolean valid = true, worldLoaded = true;
    /** The chunks that are not loaded, and how often one was loaded by asking for it. */
    private final Set<Long> gone = new HashSet<>();
    private int loads, asked;
    /** While the server walks over its unloading chunks, no other may load. */
    private boolean walking;
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "getUID" -> WORLD;
        case "isChunkLoaded" -> worldLoaded && !gone.contains(WildSpawner.chunkKey((int) args[0], (int) args[1]));
        case "getChunkAt" -> {
            long key = WildSpawner.chunkKey((int) args[0], (int) args[1]);
            if (gone.contains(key)) {
                assertFalse(walking, "The server is in the middle of its walk");
                gone.remove(key);
                loads++;
            }
            yield chunk((int) args[0], (int) args[1]);
        }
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
        keyField.set(null, KEY);
        restart();
    }

    /** A server that starts again: nothing but the chunks' data is left. */
    private void restart() throws Exception {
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
        WildPetStore.Entry saved = saved(0L).getFirst();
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
        manager.chunkUnloading(chunk(0, 0));
        gone.add(0L);
        assertEquals(Map.of(0L, 1), pets());
        manager.saveWild();
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aThousandPetsInOneChunkComeBack() throws Exception {
        for (int i = 1; i <= 1000; i++) live(i, () -> 8D);
        manager.saveWild();
        assertEquals(Map.of(0L, 1000), pets());
        chunkData.get(0L).saveAndLoad();
        assertEquals(Map.of(0L, 1000), pets());
        // The server starts again: nothing but the chunk's data knows them.
        restart();
        manager.chunkLoaded(chunk(0, 0));
        call("workChunks");
        manager.saveWild();
        assertEquals(Map.of(0L, 1000), pets());
    }

    @Test
    void wildPetsStillWholeInMemoryAreSafeOnceTheirChunkWasRead() throws Exception {
        for (int i = 1; i <= 1000; i++) live(i, () -> 8D);
        manager.saveWild();
        // The update came without a restart: 2.20.2 wrote them as a text, and nothing about them changes.
        String text = WildPetStore.encodeAll(saved(0L));
        chunkData.get(0L).values.clear();
        chunkData.get(0L).values.put(KEY.toString(), text);
        restart();
        manager.chunkLoaded(chunk(0, 0));
        call("workChunks");
        chunkData.get(0L).saveAndLoad();
        assertEquals(Map.of(0L, 1000), pets());
    }

    @Test
    void aPetWhoseBodyIsGoneIsNoLongerListed() throws Exception {
        live();
        manager.saveWild();
        valid = false;
        manager.saveWild();
        assertEquals(Map.of(), pets());
    }

    @Test
    void aChunkWithoutPetsIsNotAskedAsItUnloads() throws Exception {
        manager.chunkLoaded(chunk(0, 0));
        call("workChunks");
        asked = 0;
        manager.chunkUnloading(chunk(0, 0));
        assertEquals(0, asked);
        // Nor is one that unloads before it was read, with a pet in it.
        chunkData.get(0L).values.put(KEY.toString(), WildPetStore.encodeAll(List.of(entry(8))));
        manager.chunkLoaded(chunk(0, 0));
        manager.chunkUnloading(chunk(0, 0));
        assertEquals(0, asked);
        gone.add(0L);
        call("workChunks");
        assertEquals(0, asked);
        assertEquals(0, inMemory());
        load(0);
        assertEquals(1, inMemory());
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aLivePetInAChunkThatIsGoneAlreadyIsWrittenOnTheNextTick() throws Exception {
        live();
        manager.saveWild();
        x = 12;
        unloadLate(0);
        assertEquals(1, inMemory());
        call("workChunks");
        assertEquals(1, loads);
        assertEquals(Map.of(0L, 1), pets(), "Were the server to crash now");
        assertEquals(12D, saved(0L).getFirst().x());
        unloadLate(0);
        call("workChunks");
        assertEquals(1, loads, "Its data was right this time");
        assertEquals(0, inMemory());
        load(0);
        assertEquals(1, inMemory());
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aPetWhoseGoneChunkHasItRightStaysInItsData() throws Exception {
        for (boolean waiting : new boolean[]{true, false}) {
            restart();
            valid = true;
            loads = 0;
            PetControl pet = live();
            if (waiting) call("store", PetControl.class, pet);
            else manager.saveWild();
            unloadLate(0);
            call("workChunks");
            assertEquals(0, loads);
            assertEquals(0, inMemory());
            load(0);
            assertEquals(1, inMemory());
            assertEquals(Map.of(0L, 1), pets());
            chunkData.clear();
        }
    }

    @Test
    void aPetThatCrossedTheBorderBetweenTwoGoneChunksStaysOne() throws Exception {
        for (boolean both : new boolean[]{false, true}) {
            restart();
            chunkData.clear();
            valid = true;
            x = 15.9;
            live();
            manager.saveWild();
            x = 16.1;
            if (both) gone.add(1L << 32);
            unloadLate(0);
            if (both) unloadLate(1);
            call("workChunks");
            if (!both) manager.saveWild();
            assertEquals(Map.of(1L << 32, 1), pets());
            assertEquals(1, inMemory() + manager.wildPets().size());
            gone.clear();
        }
    }

    @Test
    void aChunkThatIsGoneBeforeItWasReadKeepsItsPetsAndGetsTheNewOne() throws Exception {
        live(2, () -> 40D);
        chunk(0, 0);
        chunkData.get(0L).values.put(KEY.toString(), WildPetStore.encodeAll(List.of(entry(3))));
        manager.chunkLoaded(chunk(0, 0));
        live();
        unloadLate(0);
        assertEquals(Map.of(0L, 1), pets());
        call("workChunks");
        assertEquals(Map.of(0L, 2), pets());
        assertEquals(List.of(3D, 8D), saved(0L).stream().map(WildPetStore.Entry::x).toList());
        assertEquals(2, inMemory());
    }

    @Test
    void aChunkThatIsBackBeforeTheServerTellsOfItsUnloadKeepsOnePet() throws Exception {
        live();
        manager.saveWild();
        x = 12;
        // Gone and loaded again, and then both events.
        manager.chunkUnloading(chunk(0, 0));
        manager.chunkLoaded(chunk(0, 0));
        call("workChunks");
        assertEquals(1, inMemory());
        assertEquals(Map.of(0L, 1), pets());
        // The same the other way round.
        manager.chunkLoaded(chunk(0, 0));
        manager.chunkUnloading(chunk(0, 0));
        call("workChunks");
        assertEquals(1, inMemory(), "It waits for a player to come near");
        assertEquals(Map.of(0L, 1), pets());
    }

    @Test
    void aPetWhoseChunkIsBackWithItsLastSaveIsNoSecondOne() throws Exception {
        PetControl pet = live();
        manager.saveWild();
        x = 12;
        // The chunk is gone, its body with it, and no event tells of it yet.
        gone.add(0L);
        call("store", PetControl.class, pet);
        load(0);
        assertEquals(1, inMemory());
        assertEquals(Map.of(0L, 1), pets());
        assertEquals(12D, saved(0L).getFirst().x());
    }

    @Test
    void aWorldThatLoadsAgainIsReadAnew() throws Exception {
        PetControl pet = live();
        live(2, () -> 40D);
        call("store", PetControl.class, pet);
        manager.saveWild();
        assertEquals(Map.of(0L, 1, WildSpawner.chunkKey(2, 0), 1), pets());
        // No event told of its chunks, and the body of the second is lost with it.
        valid = false;
        manager.worldLoaded(world);
        for (int cx : new int[]{0, 2}) load(cx);
        assertEquals(2, inMemory());
        assertEquals(Map.of(0L, 1, WildSpawner.chunkKey(2, 0), 1), pets());
    }

    @Test
    void aStopKeepsThePetsOfGoneChunks() throws Exception {
        live();
        manager.saveWild();
        x = 12;
        unloadLate(0);
        call("flushWild");
        assertEquals(Map.of(0L, 1), pets());
        assertEquals(12D, saved(0L).getFirst().x());
        assertEquals(0, inMemory());
    }

    @Test
    void aStopBeforeTheServerToldOfAGoneChunkKeepsOnePet() throws Exception {
        PetControl pet = live();
        manager.saveWild();
        x = 40;
        gone.add(0L);
        call("store", PetControl.class, pet);
        call("flushWild");
        assertEquals(Map.of(WildSpawner.chunkKey(2, 0), 1), pets());
    }

    @Test
    void aStopAddsAPetToAnUnloadedChunkThatHasOthers() throws Exception {
        chunk(0, 0);
        chunkData.get(0L).values.put(KEY.toString(), WildPetStore.encodeAll(List.of(entry(3))));
        gone.add(0L);
        call("store", PetControl.class, live());
        // The plugin is being disabled and hears of no load event.
        call("flushWild");
        assertEquals(Map.of(0L, 2), pets());
    }

    /** Spigot tells of an unload when the chunk is gone, in the middle of its walk over all that unload. */
    private void unloadLate(int cx) {
        gone.add(WildSpawner.chunkKey(cx, 0));
        walking = true;
        manager.chunkUnloading(chunk(cx, 0));
        walking = false;
    }

    private void load(int cx) throws Exception {
        gone.remove(WildSpawner.chunkKey(cx, 0));
        manager.chunkLoaded(chunk(cx, 0));
        call("workChunks");
    }

    private int inMemory() throws Exception {
        return ((WildPetStore) field(PetManager.class, "wildStore").get(manager)).size();
    }

    private static WildPetStore.Entry entry(double x) {
        return new WildPetStore.Entry("jellyfish", "em_pet_jellyfish", false, x, 70, 8, x, 70, 8);
    }

    /** How many pets each chunk's data lists. */
    private Map<Long, Integer> pets() {
        Map<Long, Integer> pets = new HashMap<>();
        for (long chunk : chunkData.keySet()) if (!saved(chunk).isEmpty()) pets.put(chunk, saved(chunk).size());
        return pets;
    }

    private List<WildPetStore.Entry> saved(long chunk) {
        return WildPetStore.decodeAll(String.join("\n", LongText.all(chunkData.get(chunk).container, KEY)));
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
        SavedData container = chunkData.computeIfAbsent(key, ignored -> new SavedData());
        return proxy(Chunk.class, (proxy, method, args) -> switch (method.getName()) {
            case "getWorld" -> world;
            case "getX" -> cx;
            case "getZ" -> cz;
            case "getPersistentDataContainer" -> {
                asked++;
                assertFalse(walking && gone.contains(key), "Asking a chunk that is gone loads it again");
                yield container.container;
            }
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
