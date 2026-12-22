package com.magmaguy.freeminecraftmodels.customentity.core;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.customentity.ModeledEntity;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * An h_ bone turns with the mob's gaze about its own pivot, the neck, as Blockbench turns it. A golem with its neck at
 * 40 pixels and the middle of its head at 56 is the shape of the shipped ancient golem.
 */
class HeadPivotTest {
    private static final Vector3f NECK = new Vector3f(0, 40, 1).div(16F), MIDDLE = new Vector3f(0, 56, -6).div(16F),
            BROW = new Vector3f(8, 68, -18).div(16F);
    private static final float BODY_YAW = 30;
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;
    private ModeledEntity model;

    @BeforeEach
    void loadModel() throws Exception {
        previousPlugin = MetadataHandler.PLUGIN;
        MetadataHandler.PLUGIN = (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
                new Class<?>[]{Plugin.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "FreeMinecraftModels";
                    case "getDataFolder" -> directory.toFile();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getLogger" -> Logger.getLogger("test");
                    case "getBukkitVersion" -> "26.3-R0.1-SNAPSHOT";
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
        Path source = directory.resolve("head_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "resolution", Map.of("width", 16, "height", 16),
                "elements", List.of(Map.of("type", "cube", "uuid", "cube-head", "name", "head",
                        "from", List.of(-8, 44, -18), "to", List.of(8, 68, 6),
                        "faces", Map.of("north", Map.of("uv", List.of(0, 0, 1, 1), "texture", 0)))),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 0, 0),
                        "children", List.of(Map.of("name", "h_head", "uuid", "bone-head", "origin", List.of(0, 40, 1),
                                "children", List.of("cube-head"))))))));
        FileModelConverter converter = new FileModelConverter(source.toFile());
        model = new ModeledEntity(converter.getID(), new Location(null, 10, 64, 20, BODY_YAW, 0));
    }

    @AfterEach
    void discardModel() throws Exception {
        FileModelConverter.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    /** Where a point of the model, in blocks, is drawn when it belongs to this bone. */
    private double[] drawn(String boneName, Vector3f point) {
        model.getSkeleton().transformBones();
        double[] result = new double[3];
        model.getSkeleton().getBones().stream()
                .filter(bone -> bone.getBoneBlueprint().getOriginalBoneName().equals(boneName))
                .findFirst().orElseThrow().getBoneTransforms().globalPoint(point, result);
        return result;
    }

    private void look(float yaw, float pitch) {
        model.getSkeleton().setCurrentHeadYaw(yaw);
        model.getSkeleton().setCurrentHeadPitch(pitch);
    }

    @Test
    void theNeckStaysOnTheBodyHoweverTheHeadTurns() {
        double[] neck = drawn("body", NECK);
        for (float yaw : new float[]{-40, 0, 30, 100})
            for (float pitch : new float[]{-80, 0, 45, 90}) {
                look(yaw, pitch);
                assertArrayEquals(neck, drawn("h_head", NECK), 1e-5, "yaw " + yaw + ", pitch " + pitch);
            }
    }

    @Test
    void lookingStraightDownPutsTheHeadInFrontOfTheNeck() {
        look(BODY_YAW, 90);
        double[] neck = drawn("h_head", NECK), middle = drawn("h_head", MIDDLE);
        // At rest the middle is 16 pixels over the neck and 7 in front; a quarter turn down swaps the two.
        assertEquals(-7D / 16D, middle[1] - neck[1], 1e-5);
        double forwardX = -Math.sin(Math.toRadians(BODY_YAW)), forwardZ = Math.cos(Math.toRadians(BODY_YAW));
        assertEquals(1D, (middle[0] - neck[0]) * forwardX + (middle[2] - neck[2]) * forwardZ, 1e-5);
    }

    @Test
    void aHeadLookingWhereTheBodyFacesIsDrawnAsModelled() {
        look(BODY_YAW, 0);
        assertArrayEquals(drawn("body", BROW), drawn("h_head", BROW), 1e-5);
    }

    @Test
    void aModelWithoutAGazeLooksStraightAhead() {
        // Nothing tells a prop's head where to look. It used to turn toward south.
        assertArrayEquals(drawn("body", BROW), drawn("h_head", BROW), 1e-5);
    }
}
