package com.magmaguy.freeminecraftmodels.workbench;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FurniturePreviewsTest {
    @TempDir Path root;

    private static final String MODEL = """
            {
              "textures":{"0":"freeminecraftmodels:entity/test/wood","top":"#0"},
              "display":{"gui":{"rotation":[0,0,0],"translation":[12,12,0],"scale":[0.1,0.1,0.1]}},
              "elements":[
                {"from":[-6,1,7],"to":[2,9,10],"faces":{"south":{"texture":"#top","uv":[8,0,16,16]}}},
                {"from":[-10,1,3],"to":[6,9,4],"faces":{
                    "south":{"texture":"#0","uv":[0,0,8,16]},
                    "north":{"texture":"#0","uv":[8,0,16,16]}}}
              ]
            }
            """;

    private static BufferedImage wood() {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++)
            image.setRGB(x, y, x < 8 ? 0xffc80000 : 0xff00c800);
        return image;
    }

    private JsonObject json(String path) throws IOException {
        return JsonParser.parseString(Files.readString(root.resolve(path))).getAsJsonObject();
    }

    @Test void bakesCenteredDepthTestedSpriteWithoutChangingTheInventoryModel() throws IOException {
        var display = Files.createDirectories(root.resolve("models/display")).resolve("test.json");
        Files.writeString(display, MODEL);
        ImageIO.write(wood(), "png", Files.createDirectories(root.resolve("textures/entity/test")).resolve("wood.png").toFile());
        FurniturePreviews.write(root, "test", root.resolve("missing.png"), null, null);
        assertEquals(MODEL, Files.readString(display));
        var item = json("items/preview/test.json");
        assertTrue(item.get("oversized_in_gui").getAsBoolean());
        assertEquals(FurniturePreviews.key("test"), item.getAsJsonObject("model").get("model").getAsString());
        var model = json("models/preview/test.json");
        assertEquals("[3,3,3]", model.getAsJsonObject("display").getAsJsonObject("gui").get("scale").toString());
        assertEquals("freeminecraftmodels:item/preview/test", model.getAsJsonObject("textures").get("layer0").getAsString());
        var im = ImageIO.read(root.resolve("textures/item/preview/test.png").toFile());
        assertEquals(128, im.getWidth());
        assertEquals(128, im.getHeight());
        assertInstanceOf(IndexColorModel.class, im.getColorModel());
        assertEquals(0, im.getRGB(6,64));
        assertEquals(0, im.getRGB(121,64));
        assertEquals(0, im.getRGB(64,34));
        assertNotEquals(0, im.getRGB(7,64) & 0xff0000);
        assertNotEquals(0, im.getRGB(120,64) & 0xff0000);
        assertNotEquals(0, im.getRGB(64,64) & 0xff00);
    }

    @Test void dedicatedHomePicturesAreIsolatedFromInstalledModels() throws IOException {
        FurniturePreviews.installHomeArt(root);
        // The serialized bytes, including nested key order, contribute to the client pack hash.
        assertEquals("{\"oversized_in_gui\":true,\"model\":{\"type\":\"minecraft:model\","
                        + "\"model\":\"freeminecraftmodels:preview/home/kiosk\"}}",
                Files.readString(root.resolve("items/preview/home/kiosk.json")));
        assertEquals("{\"parent\":\"minecraft:item/generated\",\"gui_light\":\"front\","
                        + "\"textures\":{\"layer0\":\"freeminecraftmodels:item/preview/home/sleigh\"},"
                        + "\"display\":{\"gui\":{\"scale\":[3,3,3],\"translation\":[9,0,0]}}}",
                Files.readString(root.resolve("models/preview_pair/home/sleigh.json")));
        for (String name : List.of("kiosk", "sleigh")) {
            String id = "home/" + name;
            var image = ImageIO.read(root.resolve("textures/item/preview/" + id + ".png").toFile());
            assertEquals(128, image.getWidth());
            assertEquals(128, image.getHeight());
            assertEquals(0, image.getRGB(0, 0) >>> 24);
            assertFalse(Files.exists(root.resolve("items/preview/" + name + ".json")));
            for (String folder : List.of("preview", "preview_pair", "preview_badge")) {
                if (folder.equals("preview_badge") && name.equals("sleigh")) continue;
                String key = folder + "/" + id;
                assertEquals("freeminecraftmodels:" + key, json("items/" + key + ".json")
                        .getAsJsonObject("model").get("model").getAsString());
                assertEquals("freeminecraftmodels:item/preview/" + id, json("models/" + key + ".json")
                        .getAsJsonObject("textures").get("layer0").getAsString());
            }
        }
    }

    @Test void everyPanelSizeReusesTheTextureAndOnlyChangesTheTransform() throws IOException {
        var path = root.resolve("custom.png");
        ImageIO.write(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "png", path.toFile());
        FurniturePreviews.write(root, "shop", path, null, null);
        for (var size : FurniturePreviews.Size.values()) {
            String id = size.key("shop").split(":")[1];
            assertEquals(size.key("shop"), json("items/" + id + ".json").getAsJsonObject("model").get("model").getAsString());
            var model = json("models/" + id + ".json");
            assertEquals("freeminecraftmodels:item/preview/shop", model.getAsJsonObject("textures").get("layer0").getAsString());
            assertTrue(model.getAsJsonObject("display").getAsJsonObject("gui").has("translation"));
        }
        try (var files = Files.walk(root.resolve("textures"))) {
            assertEquals(1, files.filter(Files::isRegularFile).count());
        }
    }

    @Test void portraitUsesTheAuthoredSkinAndIgnoresHitboxesAndHiddenAccessories() {
        var source = JsonParser.parseString("""
                {"groups":[{"uuid":"a","name":"fish"},{"uuid":"b","name":"hitbox"}],
                 "outliner":["body",{"uuid":"a","children":["accessory"]},{"uuid":"b","children":["box"]}],
                 "elements":[
                   {"uuid":"body","from":[0,0,0],"to":[4,4,4],"faces":{"north":{"texture":0,"uv":[0,0,8,16]}}},
                   {"uuid":"accessory","from":[0,0,-1],"to":[4,4,0],"faces":{"north":{"texture":0,"uv":[8,0,16,16]}}},
                   {"uuid":"box","from":[0,0,-2],"to":[4,4,-1],"faces":{"north":{"texture":0,"uv":[8,0,16,16]}}}
                 ]}
                """).getAsJsonObject();
        var image = BlockbenchPortrait.render(source, Map.of("0", new BlockbenchPortrait.Texture(wood(), 16, 16)), Set.of("fish"));
        assertEquals(128, image.getWidth());
        assertNotEquals(0, image.getRGB(64, 64) & 0xff0000);
        assertEquals(0, image.getRGB(64, 64) & 0x00ff00);
    }

    @Test void cameraOverrideSeesBackAndMissingTexturesAreRejected() {
        var model = JsonParser.parseString(MODEL).getAsJsonObject();
        var image = FurnitureRenderer.render(model, Map.of("#0", wood()), 180., 0.);
        assertNotEquals(0, image.getRGB(16, 64) & 0xff00);
        assertThrows(IllegalArgumentException.class, () -> FurnitureRenderer.render(model, Map.of(), null, null));
    }

    @Test void customImageWorksWithoutADisplayModelAndWrongSizeIsRejected() throws IOException {
        var path = root.resolve("test.preview.png");
        ImageIO.write(wood(), "png", path.toFile());
        assertThrows(IOException.class, () -> FurniturePreviews.write(root, "test", path, null, null));
        assertFalse(Files.exists(root.resolve("items/preview/test.json")));
        var original = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        original.setRGB(7, 37, 0x779944ff);
        ImageIO.write(original, "png", path.toFile());
        FurniturePreviews.write(root, "test", path, null, null);
        assertEquals(0x779944ff, ImageIO.read(root.resolve("textures/item/preview/test.png").toFile()).getRGB(7, 37));
    }
}
