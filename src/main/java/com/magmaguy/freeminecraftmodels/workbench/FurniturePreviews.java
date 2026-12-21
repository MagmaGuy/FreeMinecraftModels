package com.magmaguy.freeminecraftmodels.workbench;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.pets.PetSpecies;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.configuration.ConfigurationSection;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Preview assets belong only to the generated pack. Never alter the held or placed model. */
public final class FurniturePreviews {
    private static final Gson JSON = new Gson();
    private static final String NAMESPACE = "freeminecraftmodels:";

    // A subfolder keeps these out of the flat namespace of player models.
    public static final String KIOSK = "home/kiosk";
    public static final String SLEIGH = "home/sleigh";

    private FurniturePreviews() {}

    /** The four item transforms reference one texture, including centered even-width buttons. */
    public enum Size {
        STANDARD("preview", 3, 0, 0), PAIR("preview_pair", 3, 9, 0),
        PROFILE("preview_profile", 3.75, 9, -9), BADGE("preview_badge", 1.75, 9, -9);

        private final String folder;
        private final Number scale;
        private final int x, y;

        Size(String folder, Number scale, int x, int y) {
            this.folder = folder;
            this.scale = scale;
            this.x = x;
            this.y = y;
        }

        public String key(String id) { return NAMESPACE + folder + "/" + id; }
    }

    public static String key(String id) { return Size.STANDARD.key(id); }

    public static void generate(PlayerContent settings, Set<String> recipes) {
        if (settings == null) return;
        Path root = MetadataHandler.PLUGIN.getDataFolder().toPath().resolve("output/FreeMinecraftModels/assets/freeminecraftmodels");
        try {
            installHomeArt(root);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not install Home artwork", failure);
        }
        var pets = PetSpecies.previewModels(ModelsFolder.resolveModelsFolder().toPath());
        Set<String> subjects = new HashSet<>(pets.keySet());
        for (var model : PlayerModel.candidates()) {
            String id = model.id();
            var owner = settings.furniture().get(id);
            var fields = model.settings() == null ? null : model.settings().getFileConfiguration().getConfigurationSection("workbench");
            boolean included = recipes.contains(id) || model.pack() != null && model.pack().isWorkbench();
            if (fields != null) included = fields.getBoolean("enabled", included);
            if (MountRegistry.candidate(model, settings)) subjects.add(id);
            // A disabled listing still needs a portrait in the recipe editor.
            if (!included && owner == null && fields == null) continue;
            try {
                Path source = model.model().getSourceFile().toPath();
                String file = source.getFileName().toString();
                Path custom = source.resolveSibling(file.substring(0, file.lastIndexOf('.')) + ".preview.png");
                if (!Files.isRegularFile(custom) && !DisplayModelRegistry.hasDisplayModel(id)) {
                    subjects.add(id);
                    continue;
                }
                write(root, id, custom, angle(owner, fields, "yaw"), angle(owner, fields, "pitch"));
                DisplayModelRegistry.registerPreview(id);
            } catch (IOException | RuntimeException error) {
                Logger.warn("Using the regular furniture icon for " + id + ": " + error.getMessage());
            }
        }
        // Species (including added colours) and mounts are registered after the pack is zipped.
        for (String id : subjects) {
            var model = FileModelConverter.getModel(id);
            if (model == null || DisplayModelRegistry.hasPreview(id) || !id.matches("[a-z0-9._-]+")) continue;
            try {
                Path source = model.getSourceFile().toPath();
                String file = source.getFileName().toString();
                Path custom = source.resolveSibling(file.substring(0, file.lastIndexOf('.')) + ".preview.png");
                if (Files.isRegularFile(custom) || DisplayModelRegistry.hasDisplayModel(id))
                    write(root, id, custom, null, null);
                else save(root, id, BlockbenchPortrait.render(root, model, pets.getOrDefault(id, Set.of())));
                DisplayModelRegistry.registerPreview(id);
            } catch (IOException | RuntimeException error) {
                Logger.warn("Using the regular menu icon for " + id + ": " + error.getMessage());
            }
        }
    }

    private static Double angle(ConfigurationSection owner, ConfigurationSection fields, String axis) {
        String key = "preview." + axis;
        var section = owner != null && owner.contains(key) ? owner : fields;
        if (section == null || !section.contains(key)) return null;
        if (!(section.get(key) instanceof Number value) || !Double.isFinite(value.doubleValue()))
            throw new IllegalArgumentException("Invalid " + key);
        return value.doubleValue();
    }

    static void write(Path root, String id, Path custom, Double yaw, Double pitch) throws IOException {
        if (!id.matches("[a-z0-9._-]+")) throw new IOException("Invalid preview id");
        BufferedImage image;
        if (Files.isRegularFile(custom)) {
            image = ImageIO.read(custom.toFile());
            if (image == null || image.getWidth() != FurnitureRenderer.SIZE || image.getHeight() != FurnitureRenderer.SIZE)
                throw new IOException("Expected a 128x128 preview PNG");
        } else {
            Path display = root.resolve("models/display/" + id + ".json");
            var model = JsonParser.parseString(Files.readString(display)).getAsJsonObject();
            if (!model.has("elements") || !model.has("textures")) throw new IOException("No cuboid display model");
            image = FurnitureRenderer.render(model, textures(root, model.getAsJsonObject("textures")), yaw, pitch);
        }
        save(root, id, image);
    }

    static void installHomeArt(Path root) throws IOException {
        for (String id : List.of(KIOSK, SLEIGH)) {
            String name = id.substring(id.lastIndexOf('/') + 1);
            try (var source = FurniturePreviews.class.getResourceAsStream("/menu-ui/" + name + ".png")) {
                if (source == null) throw new IOException("Missing Home portrait " + name);
                var folder = Files.createDirectories(root.resolve("textures/item/preview/home"));
                Files.copy(source, folder.resolve(name + ".png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            writeItem(root, id, Size.STANDARD);
            writeItem(root, id, Size.PAIR);
            if (id.equals(KIOSK)) writeItem(root, id, Size.BADGE);
            DisplayModelRegistry.registerPreview(id);
        }
    }

    private static void save(Path root, String id, BufferedImage image) throws IOException {
        Path png = Files.createDirectories(root.resolve("textures/item/preview")).resolve(id + ".png");
        if (!ImageIO.write(image, "png", png.toFile())) throw new IOException("No PNG writer");
        for (Size size : Size.values()) writeItem(root, id, size);
    }

    private static void writeItem(Path root, String id, Size size) throws IOException {
        // Map.of iteration order varies between JVMs. Keep identical packs byte-stable on restart.
        var target = new JsonObject();
        target.addProperty("type", "minecraft:model");
        target.addProperty("model", size.key(id));
        var item = new JsonObject();
        item.addProperty("oversized_in_gui", true);
        item.add("model", target);

        var gui = new JsonObject();
        gui.add("scale", JSON.toJsonTree(List.of(size.scale, size.scale, size.scale)));
        gui.add("translation", JSON.toJsonTree(List.of(size.x, size.y, 0)));
        var model = new JsonObject();
        model.addProperty("parent", "minecraft:item/generated");
        model.addProperty("gui_light", "front");
        model.add("textures", JSON.toJsonTree(Map.of("layer0", NAMESPACE + "item/preview/" + id)));
        model.add("display", JSON.toJsonTree(Map.of("gui", gui)));
        Path path = Path.of(size.folder, id + ".json");
        Path modelFile = root.resolve("models").resolve(path);
        Path itemFile = root.resolve("items").resolve(path);
        Files.createDirectories(modelFile.getParent());
        Files.createDirectories(itemFile.getParent());
        Files.writeString(modelFile, JSON.toJson(model));
        Files.writeString(itemFile, JSON.toJson(item));
    }

    private static Map<String, BufferedImage> textures(Path root, JsonObject refs) throws IOException {
        var images = new HashMap<String, BufferedImage>();
        var loaded = new HashMap<String, BufferedImage>();
        Path textures = root.resolve("textures/entity");
        for (String key : refs.keySet()) {
            String ref = refs.get(key).getAsString();
            var seen = new HashSet<String>();
            while (ref.startsWith("#") && seen.add(ref) && refs.has(ref.substring(1)))
                ref = refs.get(ref.substring(1)).getAsString();
            if (!ref.startsWith(NAMESPACE + "entity/")) continue;
            Path path = textures.resolve(ref.substring((NAMESPACE + "entity/").length()) + ".png").normalize();
            if (!path.startsWith(textures) || !Files.isRegularFile(path)) continue;
            if (!loaded.containsKey(ref)) loaded.put(ref, ImageIO.read(path.toFile()));
            images.put("#" + key, loaded.get(ref));
        }
        return images;
    }
}
