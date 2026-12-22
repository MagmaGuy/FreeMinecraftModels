package com.magmaguy.freeminecraftmodels.dataconverter;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What makes Minecraft refuse a bone is said in the console, and what a model draws decides its measured height. */
class UndrawableBoneTest {
    private static final List<String> FACES = List.of("north", "east", "south", "west", "up", "down");
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private final List<String> said = new ArrayList<>();
    private int models;

    @BeforeEach
    void installServer() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "FreeMinecraftModels";
                    case "getDataFolder" -> directory.toFile();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        Logger logger = new Logger("undrawable-bone-test", null) {
            @Override public void log(LogRecord record) { said.add(record.getMessage()); }
        };
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLogger" -> logger;
                    case "getBukkitVersion" -> "26.3-R0.1-SNAPSHOT";
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
    }

    @AfterEach
    void restoreServer() throws Exception {
        FileModelConverter.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    private static Map<String, Object> cube(String uuid, List<Integer> from, List<Integer> to, boolean textured, int turn) {
        Map<String, Object> faces = new HashMap<>();
        for (String face : FACES)
            faces.put(face, textured ? Map.of("uv", List.of(0, 0, 1, 1), "texture", 0) : Map.of("uv", List.of(0, 0, 1, 1)));
        return Map.of("type", "cube", "uuid", uuid, "name", uuid, "from", from, "to", to, "faces", faces,
                "origin", List.of(0, 0, 0), "rotation", List.of(0, 0, turn));
    }

    private static Map<String, Object> bone(String name, Object... children) {
        return Map.of("name", name, "uuid", "bone-" + name, "origin", List.of(0, 0, 0), "children", List.of(children));
    }

    private SkeletonBlueprint model(List<Map<String, Object>> elements, Object... outliner) throws Exception {
        said.clear();
        Path source = directory.resolve("undrawable_probe_" + models++ + ".bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "resolution", Map.of("width", 16, "height", 16),
                "elements", elements, "outliner", List.of(outliner))));
        return new FileModelConverter(source.toFile()).getSkeletonBlueprint();
    }

    private long said(String text) {
        return said.stream().filter(line -> line.contains(text)).count();
    }

    @Test
    void aBonePastTheClientsRangeIsNamed() throws Exception {
        model(List.of(cube("beam", List.of(-60, 0, 0), List.of(60, 4, 4), true, 0)), bone("body", "beam"));
        assertEquals(0, said("120 pixels"), "120 pixels is the client's 48 units at 0.4");
        model(List.of(cube("beam", List.of(-60, 0, 0), List.of(61, 4, 4), true, 0)), bone("body", "beam"));
        assertEquals(1, said("bone body is larger than the 120 pixels"));
        // Far apart counts as much as large.
        model(List.of(cube("foot", List.of(0, 0, 0), List.of(4, 4, 4), true, 0),
                cube("hat", List.of(0, 130, 0), List.of(4, 134, 4), true, 0)), bone("body", "foot", "hat"));
        assertEquals(1, said("120 pixels"));
    }

    @Test
    void aCubeTurnedOutOfTheRangeCounts() throws Exception {
        // 100 pixels along x with its hinge at one end: turned upright it leaves the range the bone was centred in.
        model(List.of(cube("gate", List.of(0, 0, 0), List.of(100, 4, 4), true, 90)), bone("body", "gate"));
        assertEquals(1, said("120 pixels"));
    }

    @Test
    void aCubeWithoutATextureIsNamedUnlessItIsNeverDrawn() throws Exception {
        List<Map<String, Object>> plain = List.of(cube("plain", List.of(0, 0, 0), List.of(4, 4, 4), false, 0));
        model(plain, bone("body", "plain"));
        assertEquals(1, said("the cube plain in bone body has no texture"));
        model(plain, bone("body", bone("hitbox", "plain")));
        assertEquals(0, said("has no texture"));
    }

    @Test
    void theModelsHeightLeavesOutNestedHitboxAndNameTagCubes() throws Exception {
        List<Map<String, Object>> cubes = List.of(cube("torso", List.of(-4, 8, -4), List.of(4, 24, 4), true, 0),
                cube("box", List.of(-16, 0, -16), List.of(16, 48, 16), true, 0),
                cube("label", List.of(-1, 60, -1), List.of(1, 64, 1), true, 0));
        SkeletonBlueprint model = model(cubes, bone("body", "torso", bone("hitbox", "box"), bone("tag_name", "label")));
        assertEquals(1.5, model.getModelTop());
        assertEquals(0.5, model.getModelBottom());
        assertEquals(0.5, model.getModelWidth());
    }

    @Test
    void aNullObjectAtTheTopOfTheOutlinerBendsItsChain() throws Exception {
        SkeletonBlueprint model = model(List.of(
                        Map.of("type", "null_object", "uuid", "reach", "name", "reach", "position", List.of(0, 0, 0),
                                "ik_source", "bone-thigh", "ik_target", "bone-foot")),
                bone("thigh", bone("shin", bone("foot"))), "reach");
        assertEquals(1, model.getIkChains().size());
        assertTrue(model.getNullObjectMap().containsKey("reach"));
    }
}
