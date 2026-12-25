package com.magmaguy.freeminecraftmodels.pets;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.utils.SavedData;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** However many pets a player has, all of them are there after Minecraft saved the player. */
class PetCollectionSaveTest {
    private static final String KEY = "freeminecraftmodels:pets";
    private final SavedData data = new SavedData();
    private final Player player = proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
        case "getPersistentDataContainer" -> data.container;
        case "getName" -> "Tester";
        case "getUniqueId" -> new UUID(0, 1);
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final List<String> console = new ArrayList<>();
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;

    @BeforeEach
    void installPlugin() throws Exception {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(message -> {
            console.add(message.getMessage());
            return false;
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> method.getName().equals("getLogger") ? logger : null));
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = proxy(Plugin.class, (proxy, method, args) ->
                method.getName().equals("getName") ? "FreeMinecraftModels" : null);
    }

    @AfterEach
    void restorePlugin() throws Exception {
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    @Test
    void threeHundredPetsComeBack() {
        List<String> tamed = tame(300);
        data.saveAndLoad();
        assertEquals(tamed, ids());
    }

    @Test
    void aFewPetsStayTheTextOlderVersionsRead() {
        List<String> tamed = tame(20);
        assertEquals(List.of(KEY), List.copyOf(data.values.keySet()));
        assertEquals(tamed, ids(data.values.get(KEY)));
    }

    @Test
    void petsAnOlderVersionSavedComeBack() {
        List<PetRecord> old = new ArrayList<>();
        for (int i = 0; i < 20; i++) old.add(pet());
        data.values.put(KEY, new Gson().toJson(old));
        List<String> expected = new ArrayList<>(old.stream().map(pet -> pet.id).toList());
        assertEquals(expected, ids());
        PetCollection collection = PetCollection.load(player);
        while (expected.size() < 300) {
            PetRecord pet = pet();
            expected.add(pet.id);
            collection.add(pet);
        }
        data.saveAndLoad();
        assertEquals(expected, ids());
    }

    @Test
    void petsTamedOnAnOlderVersionInBetweenJoinTheOthers() {
        List<String> tamed = tame(300);
        data.saveAndLoad();
        // 2.20.2 sees no text, so to it the player has no pets yet.
        PetRecord later = pet();
        data.values.put(KEY, new Gson().toJson(List.of(later)));
        data.saveAndLoad();
        tamed.add(later.id);
        assertEquals(tamed, ids());
        PetCollection collection = PetCollection.load(player);
        collection.remove(collection.find(later.uuid()));
        tamed.remove(later.id);
        data.saveAndLoad();
        assertEquals(tamed, ids());
    }

    @Test
    void petsStillWholeInMemoryAreSafeOnceTheyWereRead() {
        // The update came without a restart: 2.20.2 wrote this for a player who is still online.
        List<PetRecord> old = new ArrayList<>();
        for (int i = 0; i < 250; i++) old.add(pet());
        data.values.put(KEY, new Gson().toJson(old));
        PetCollection.load(player);
        data.saveAndLoad();
        assertEquals(old.stream().map(pet -> pet.id).toList(), ids());
    }

    @Test
    void aSecondLongListInMemoryJoinsTheFirst() {
        List<String> expected = tame(300);
        List<PetRecord> later = new ArrayList<>();
        for (int i = 0; i < 250; i++) later.add(pet());
        later.forEach(pet -> expected.add(pet.id));
        data.values.put(KEY, new Gson().toJson(later));
        PetCollection.load(player);
        data.saveAndLoad();
        assertEquals(expected, ids());
        PetCollection.load(player).save();
        assertEquals(List.of(KEY + "/long"), List.copyOf(data.values.keySet()), "One list again after the next change");
        data.saveAndLoad();
        assertEquals(expected, ids());
    }

    @Test
    void aCollectionThatShrinksAgainIsOneTextAgain() {
        tame(300);
        PetCollection collection = PetCollection.load(player);
        collection.pets().subList(5, 300).clear();
        collection.save();
        assertEquals(List.of(KEY), List.copyOf(data.values.keySet()));
        collection.pets().clear();
        collection.save();
        assertTrue(data.values.isEmpty());
    }

    @Test
    void aCollectionThatCannotBeReadIsKeptAside() {
        String broken = "[{\"id\":\"" + UUID.randomUUID() + "\",\"species\":\"penguin\"";
        data.values.put(KEY, broken);
        PetCollection collection = PetCollection.load(player);
        assertTrue(collection.pets().isEmpty());
        PetRecord pet = pet();
        collection.add(pet);
        data.saveAndLoad();
        assertEquals(List.of(pet.id), ids());
        assertTrue(data.values.values().stream().anyMatch(PetCollectionSaveTest::isBroken), data.values.toString());
        assertEquals(1, console.size(), console.toString());
        assertTrue(console.getFirst().contains("Tester"), console.toString());
        assertEquals(2, data.values.size(), "It is put aside once");
    }

    @Test
    void aCollectionThatCannotBeReadIsNotPutAsideAtEveryJoin() {
        data.values.put(KEY, "[{\"id\":\"broken");
        for (int join = 0; join < 5; join++) PetCollection.load(player);
        assertEquals(1, data.values.size(), data.values.keySet().toString());
        assertEquals(1, console.size(), console.toString());
    }

    private static boolean isBroken(Object value) {
        return (value instanceof byte[] bytes ? new String(bytes) : String.valueOf(value)).endsWith("\"species\":\"penguin\"");
    }

    @Test
    void onePetThatCannotBeReadLeavesTheOthers() {
        PetRecord good = pet();
        String unreadable = new Gson().toJson(pet()).replace("\"bornAt\":1793300000000", "\"bornAt\":\"spring\"");
        data.values.put(KEY, "[" + unreadable + "," + new Gson().toJson(good) + "]");
        assertEquals(List.of(good.id), ids());
        PetCollection.load(player).save();
        data.saveAndLoad();
        assertEquals(List.of(good.id), ids());
        assertTrue(data.values.values().stream().anyMatch(value ->
                (value instanceof byte[] bytes ? new String(bytes) : String.valueOf(value)).contains("spring")));
    }

    @Test
    void aTextMinecraftEmptiedHoldsNoPetsAndIsNotAnError() {
        data.values.put(KEY, "");
        PetCollection collection = PetCollection.load(player);
        assertTrue(collection.pets().isEmpty());
        assertFalse(data.values.containsKey(KEY), "The console says it once, not at every join");
        assertEquals(1, console.size(), console.toString());
    }

    @Test
    void aPairWithFiveHundredBabiesListsTheLastOnesAndCountsAll() {
        PetRecord mother = pet();
        for (int i = 1; i <= 500; i++) mother.addBaby(new PetRecord.Relative("baby" + i, null, mother.model, null));
        PetCollection.load(player).add(mother);
        data.saveAndLoad();
        PetRecord back = PetCollection.load(player).pets().getFirst();
        assertEquals(500, back.babyTotal());
        assertEquals("baby500", back.babies.getLast().id);
        assertEquals("baby477", back.babies.getFirst().id);
        assertTrue(((String) data.values.get(KEY)).length() < 5000);
    }

    @Test
    void aLongListOfBabiesFromBeforeIsShortenedAndCounted() {
        PetRecord old = pet();
        old.babies = new ArrayList<>();
        for (int i = 1; i <= 400; i++) old.babies.add(new PetRecord.Relative("baby" + i, null, old.model, null));
        data.values.put(KEY, new Gson().toJson(List.of(old)));
        PetRecord back = PetCollection.load(player).pets().getFirst();
        assertEquals(400, back.babyTotal());
        assertEquals(24, back.babies.size());
        back.addBaby(new PetRecord.Relative("next", null, old.model, null));
        assertEquals(401, back.babyTotal());
        assertEquals("next", back.babies.getLast().id);
    }

    private List<String> tame(int count) {
        PetCollection collection = PetCollection.load(player);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            PetRecord pet = pet();
            ids.add(pet.id);
            collection.add(pet);
        }
        return ids;
    }

    /** As one tamed in the wild. */
    private static PetRecord pet() {
        PetRecord pet = new PetRecord("driftjelly", "fmm_driftjelly_frostveil", false, 1793300000000L);
        pet.stats = new PetStats(1.0123456789, 0.987654321, 1.1234567, 1.0101010101);
        pet.origin = PetRecord.TAMED;
        return pet;
    }

    private List<String> ids() {
        return PetCollection.load(player).pets().stream().map(pet -> pet.id).toList();
    }

    /** As 2.20.2 reads it. */
    private static List<String> ids(Object text) {
        List<String> ids = new ArrayList<>();
        for (PetRecord pet : new Gson().fromJson((String) text, PetRecord[].class)) ids.add(pet.id);
        return ids;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
