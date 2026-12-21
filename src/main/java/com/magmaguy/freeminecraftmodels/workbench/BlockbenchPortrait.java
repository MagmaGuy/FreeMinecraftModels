package com.magmaguy.freeminecraftmodels.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.joml.Matrix4d;
import org.joml.Vector3d;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Photograph the authored rest pose of companions that have no separate inventory model. */
final class BlockbenchPortrait {
    private BlockbenchPortrait() {}

    record Texture(BufferedImage image, double width, double height) {}

    static BufferedImage render(Path root, FileModelConverter model, Set<String> hidden) throws IOException {
        var images = new HashMap<String, Texture>();
        var folder = root.resolve("textures/entity").resolve(model.getID());
        for (var texture : model.getParsedTextures()) {
            if (!texture.isValid()) continue;
            var image = ImageIO.read(folder.resolve(texture.getFilename()).toFile());
            double w = texture.getTextureWidth(), h = texture.getTextureHeight();
            if (w <= 0 || h <= 0 || image == null) continue;
            if (texture.isAnimated())
                image = image.getSubimage(0, 0, image.getWidth(), (int) Math.round(image.getWidth() * h / w));
            images.put(texture.getId().toString(), new Texture(image, w, h));
        }
        try (var reader = Files.newBufferedReader(model.getSourceFile().toPath())) {
            return render(JsonParser.parseReader(reader).getAsJsonObject(), images, hidden);
        }
    }

    static BufferedImage render(JsonObject source, Map<String, Texture> textures, Set<String> hidden) {
        var groups = new HashMap<String, JsonObject>();
        if (source.has("groups")) for (var element : source.getAsJsonArray("groups")) {
            var group = element.getAsJsonObject();
            groups.put(group.get("uuid").getAsString(), group);
        }
        var poses = new HashMap<String, Matrix4d>();
        if (source.has("outliner")) poses(source.getAsJsonArray("outliner"), groups, poses, new Matrix4d(), hidden);
        Map<String, BufferedImage> images = new HashMap<>();
        textures.forEach((key, texture) -> images.put(key, texture.image));
        var renderer = new FurnitureRenderer();
        var camera = new org.joml.Matrix3d().rotateXYZ(Math.toRadians(15), Math.toRadians(150), 0);
        for (var element : source.getAsJsonArray("elements")) {
            var cube = element.getAsJsonObject();
            if (!cube.has("from") || !cube.has("to") || !cube.has("faces") || hidden(cube)) continue;
            String id = cube.get("uuid").getAsString();
            if (source.has("outliner") && !poses.containsKey(id)) continue;
            var transform = rotate(poses.getOrDefault(id, new Matrix4d()), cube);
            cube.remove("rotation");
            var faces = cube.getAsJsonObject("faces");
            var iterator = faces.entrySet().iterator();
            while (iterator.hasNext()) {
                var face = iterator.next().getValue().getAsJsonObject();
                var ref = face.get("texture");
                var tex = ref == null || ref.isJsonNull() ? null : textures.get(ref.getAsString());
                if (tex == null || !face.has("uv")) { iterator.remove(); continue; }
                var uv = face.getAsJsonArray("uv");
                for (int i = 0; i < 4; i++)
                    uv.set(i, new JsonPrimitive(16 * uv.get(i).getAsDouble() / (i % 2 == 0 ? tex.width : tex.height)));
            }
            renderer.cube(cube, images, camera, transform);
        }
        return renderer.paint();
    }

    private static boolean hidden(JsonObject element) {
        return element.has("export") && !element.get("export").getAsBoolean()
                || element.has("visibility") && !element.get("visibility").getAsBoolean();
    }

    private static void poses(JsonArray children, Map<String, JsonObject> groups,
                              Map<String, Matrix4d> result, Matrix4d parent, Set<String> hidden) {
        for (var child : children) {
            if (child.isJsonPrimitive()) {
                result.put(child.getAsString(), parent);
                continue;
            }
            var node = child.getAsJsonObject();
            var group = node.has("uuid") ? groups.getOrDefault(node.get("uuid").getAsString(), node) : node;
            if (group.has("name")) {
                String name = group.get("name").getAsString();
                if (name.equals("hitbox") || hidden.contains(name)) continue;
            }
            if (!hidden(group) && node.has("children"))
                poses(node.getAsJsonArray("children"), groups, result, rotate(parent, group), hidden);
        }
    }

    private static Matrix4d rotate(Matrix4d parent, JsonObject node) {
        if (!node.has("rotation") || !node.has("origin")) return parent;
        var a = node.getAsJsonArray("rotation");
        var p = node.getAsJsonArray("origin");
        var origin = new Vector3d(p.get(0).getAsDouble(), p.get(1).getAsDouble(), p.get(2).getAsDouble());
        return new Matrix4d(parent).translate(origin).rotateZYX(Math.toRadians(a.get(2).getAsDouble()),
                Math.toRadians(a.get(1).getAsDouble()), Math.toRadians(a.get(0).getAsDouble())).translate(origin.negate());
    }
}
