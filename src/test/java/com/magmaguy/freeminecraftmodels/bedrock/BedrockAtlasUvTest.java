package com.magmaguy.freeminecraftmodels.bedrock;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Bedrock gets one image per model, so a model's several textures become an atlas. A face must find on the atlas the
 * pixels Blockbench shows on it, also for a texture whose image is larger than its UV size or holds stacked frames.
 */
class BedrockAtlasUvTest {
    private static final int RED = 0xFFFF0000, GREEN = 0xFF00FF00, BLUE = 0xFF0000FF, WHITE = 0xFFFFFFFF;
    @TempDir
    Path directory;
    private Plugin previousPlugin;
    private Field serverField;
    private Object previousServer;

    @BeforeEach
    void installServer() throws Exception {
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
                    default -> null;
                }));
    }

    @AfterEach
    void restoreServer() throws Exception {
        FileModelConverter.shutdown();
        serverField.set(null, previousServer);
        MetadataHandler.PLUGIN = previousPlugin;
    }

    /** An image of four quarters: red and green over blue and white, once for each frame. */
    private static Map<String, Object> texture(String name, int width, int height, int frames) throws Exception {
        BufferedImage image = new BufferedImage(width, height * frames, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < width; x++)
            for (int y = 0; y < height * frames; y++)
                image.setRGB(x, y, y % height < height / 2 ? x < width / 2 ? RED : GREEN : x < width / 2 ? BLUE : WHITE);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return Map.of("name", name, "uuid", name, "width", width, "height", height * frames, "uv_width", 16,
                "uv_height", 16, "frame_time", 1,
                "source", "data:image/png;base64," + Base64.getEncoder().encodeToString(png.toByteArray()));
    }

    /** A cube whose north face shows the green quarter, x 8 to 16 and y 0 to 8 of the UV size, of a texture. */
    private static Map<String, Object> cube(int texture) {
        return Map.of("type", "cube", "uuid", "cube-" + texture, "name", "cube-" + texture, "from", List.of(0, 0, 0),
                "to", List.of(4, 4, 4), "origin", List.of(0, 0, 0),
                "faces", Map.of("north", Map.of("uv", List.of(8, 0, 16, 8), "texture", texture)));
    }

    @Test
    void everyFaceShowsItsOwnPixelsOfTheAtlas() throws Exception {
        // At its UV size, twice as fine, animated and twice as fine, and coarser than its UV size.
        List<Map<String, Object>> textures = List.of(texture("plain.png", 16, 16, 1), texture("fine.png", 32, 32, 1),
                texture("frames.png", 32, 32, 3), texture("coarse.png", 8, 8, 1));
        Path source = directory.resolve("atlas_probe.bbmodel");
        Files.writeString(source, new Gson().toJson(Map.of(
                "meta", Map.of("format_version", "5.0", "model_format", "free"),
                "resolution", Map.of("width", 16, "height", 16),
                "textures", textures, "elements", List.of(cube(0), cube(1), cube(2), cube(3)),
                "outliner", List.of(Map.of("name", "body", "uuid", "bone-body", "origin", List.of(0, 0, 0),
                        "children", List.of("cube-0", "cube-1", "cube-2", "cube-3"))))));
        BedrockEntityBundleExporter.export(new FileModelConverter(source.toFile()));

        BufferedImage atlas = null;
        JsonObject geometry = null;
        try (var files = Files.walk(directory)) {
            for (Path file : files.toList()) {
                if (file.endsWith("atlas_probe/atlas.png")) atlas = ImageIO.read(file.toFile());
                if (file.endsWith("atlas_probe.geo.json"))
                    geometry = JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                            .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
            }
        }
        JsonObject description = geometry.getAsJsonObject("description");
        double pixelsPerU = (double) atlas.getWidth() / description.get("texture_width").getAsInt();
        double pixelsPerV = (double) atlas.getHeight() / description.get("texture_height").getAsInt();
        int cubes = 0;
        for (var bone : geometry.getAsJsonArray("bones")) {
            if (!bone.getAsJsonObject().has("cubes")) continue;
            for (var cube : bone.getAsJsonObject().getAsJsonArray("cubes")) {
                JsonObject north = cube.getAsJsonObject().getAsJsonObject("uv").getAsJsonObject("north");
                JsonArray uv = north.getAsJsonArray("uv"), size = north.getAsJsonArray("uv_size");
                for (double across : new double[]{0.1, 0.9})
                    for (double down : new double[]{0.1, 0.9}) {
                        int x = (int) ((uv.get(0).getAsDouble() + size.get(0).getAsDouble() * across) * pixelsPerU);
                        int y = (int) ((uv.get(1).getAsDouble() + size.get(1).getAsDouble() * down) * pixelsPerV);
                        assertEquals(Integer.toHexString(GREEN), Integer.toHexString(atlas.getRGB(x, y)),
                                "cube " + cubes + " at " + x + "," + y);
                    }
                cubes++;
            }
        }
        assertEquals(4, cubes);
    }
}
