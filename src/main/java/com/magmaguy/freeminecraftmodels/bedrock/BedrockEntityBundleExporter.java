package com.magmaguy.freeminecraftmodels.bedrock;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.magmaguy.easyminecraftgoals.customentity.CustomEntityPropertySchema;
import com.magmaguy.easyminecraftgoals.customentity.PackedBooleanPropertySet;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.dataconverter.AnimationBlueprint;
import com.magmaguy.freeminecraftmodels.dataconverter.AnimationFrame;
import com.magmaguy.freeminecraftmodels.dataconverter.BoneBlueprint;
import com.magmaguy.freeminecraftmodels.dataconverter.CubeBlueprint;
import com.magmaguy.freeminecraftmodels.dataconverter.ExpressionTrack;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.dataconverter.Keyframe;
import com.magmaguy.freeminecraftmodels.dataconverter.ParsedTexture;
import com.magmaguy.freeminecraftmodels.particles.molang.MolangParser;
import com.magmaguy.freeminecraftmodels.seasonal.ChristmasHats;
import com.magmaguy.freeminecraftmodels.utils.LoopType;
import com.magmaguy.freeminecraftmodels.utils.StringToResourcePackFilename;
import com.magmaguy.freeminecraftmodels.utils.TransformationType;
import com.magmaguy.magmacore.util.Logger;
import org.joml.Vector3f;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class BedrockEntityBundleExporter {
    public static final String PROPERTY_NAMESPACE = "freeminecraftmodels";
    public static final String BUNDLE_ROOT = "assets/freeminecraftmodels/rspm_bedrock_pack";
    /**
     * The bone every root bone hangs from, pivoted at the middle of the model's cubes: turning it leans the whole
     * model, as the body tilt does on Java, and moving it raises or lowers the model by its body offset (see
     * {@link BedrockBodyLean}).
     */
    public static final String LEAN_BONE = "freeminecraftmodels_lean";
    /** The lean bone's rotation on x, y and z, in hundredths of a degree. */
    public static final List<String> LEAN_PROPERTIES = List.of(
            PROPERTY_NAMESPACE + ":lean_x", PROPERTY_NAMESPACE + ":lean_y", PROPERTY_NAMESPACE + ":lean_z");
    /** The lean bone's height, in hundredths of a model pixel: the body offset of a model centred on its body. */
    public static final String BODY_OFFSET_PROPERTY = PROPERTY_NAMESPACE + ":body_offset";
    /** Every property the lean bone reads. */
    public static final List<String> LEAN_BONE_PROPERTIES = List.of(
            LEAN_PROPERTIES.get(0), LEAN_PROPERTIES.get(1), LEAN_PROPERTIES.get(2), BODY_OFFSET_PROPERTY);
    private static final String LEAN_KEY = "lean";
    /**
     * Bones the server can hide on Bedrock ({@code ModeledEntity.setBoneHidden}), by Blockbench name: a saddle a pet
     * shows only while it wears one, and a fish a penguin carries home from fishing. Each one a model has gets an
     * animation that shrinks it to nothing, played while it is hidden through the same flags as the model's own
     * animations, after them.
     */
    public static final List<String> HIDEABLE_BONES = List.of("saddle", "fish");
    private static final String HIDE_ANIMATION_PREFIX = PROPERTY_NAMESPACE + "_hide_";
    /**
     * The flag a model sets while it wears its Christmas hat (see {@link ChristmasHats}), after its other flags. The
     * hat is a geometry of its own beside the model's, with copies of the bones down to each head so the model's
     * animations carry it, drawn with the hat model's texture by a second render controller while the flag is set.
     * The model's own geometry, texture and render controller stay as they are. The flag's animation scales the hat
     * to the head it was fitted to.
     */
    public static final String HAT_ANIMATION = PROPERTY_NAMESPACE + "_wear_christmas_hat";
    private static final String HAT_KEY = "christmas_hat";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    /** The models whose custom entity the last export of each wrote whole. */
    private static final Set<String> EXPORTED = ConcurrentHashMap.newKeySet();

    private BedrockEntityBundleExporter() {
    }

    public static void export(FileModelConverter converter) {
        if (converter == null || converter.getSkeletonBlueprint() == null || converter.getID() == null) {
            return;
        }
        EXPORTED.remove(converter.getID());
        File bundleRoot = new File(MetadataHandler.PLUGIN.getDataFolder(), "output/FreeMinecraftModels/" + BUNDLE_ROOT);
        try {
            // Held items reuse these files through their attachables, so they do not depend on entity export.
            BedrockParticleExporter.writeParticles(bundleRoot, converter.getID(), converter);
        } catch (Exception exception) {
            Logger.warn("Failed to export Bedrock particles for " + converter.getID() + ": " + exception.getMessage());
        }
        if (converter.getParsedTextures() == null || converter.getParsedTextures().isEmpty()) {
            Logger.warn("Skipping Bedrock custom entity export for " + converter.getID() + ": model has no textures.");
            return;
        }

        try {
            File root = new File(MetadataHandler.PLUGIN.getDataFolder(),
                    "output/FreeMinecraftModels/" + BUNDLE_ROOT);
            String modelId = converter.getID();
            List<BoneBlueprint> visualBones = visualBones(converter);
            BedrockTextureInfo textureInfo = writeTextures(root, modelId, converter.getParsedTextures());

            writeMaterials(root);
            writeGeometry(root, modelId, textureInfo, visualBones, converter);
            writeRenderController(root, modelId);
            writeAnimations(root, modelId, converter, visualBones);
            writeAnimationControllers(root, modelId, converter, visualBones);
            writeEntity(root, modelId, textureInfo, converter);
            List<BoneBlueprint> hattedHeads = hattedHeads(converter);
            if (!hattedHeads.isEmpty()) writeHat(root, modelId, converter, visualBones, hattedHeads);
            EXPORTED.add(modelId);
        } catch (Exception exception) {
            Logger.warn("Failed to export Bedrock custom entity bundle for "
                    + converter.getID() + ": " + exception.getMessage());
            exception.printStackTrace();
        }
    }

    /** Whether the model's custom entity was written to the Bedrock pack when its model last loaded. */
    public static boolean isExported(String modelId) {
        return EXPORTED.contains(modelId);
    }

    /**
     * The properties a carrier of a model with these {@link #exportedAnimationNames exported animations} declares,
     * as its entity reads them: the packed animation flags, then the lean bone's when there is room for them.
     */
    public static CustomEntityPropertySchema propertySchema(List<String> animations) {
        CustomEntityPropertySchema.Builder schema = CustomEntityPropertySchema.builder()
                .addPackedBooleans(PROPERTY_NAMESPACE + ":anim", animations.size());
        if (leans(animations.size())) LEAN_BONE_PROPERTIES.forEach(schema::addInt);
        return schema.build();
    }

    public static List<String> sortedAnimationNames(FileModelConverter converter) {
        if (converter == null || converter.getAnimationsBlueprint() == null) {
            return List.of();
        }
        return converter.getAnimationsBlueprint().getAnimations().keySet().stream()
                .sorted()
                .toList();
    }

    /**
     * The animations a Bedrock carrier has flags for, in flag order: the model's own sorted (idle alone when it has
     * none), then one hiding each of its {@link #hideableBones hideable bones}.
     */
    public static List<String> exportedAnimationNames(FileModelConverter converter) {
        List<String> sortedAnimations = sortedAnimationNames(converter);
        List<String> names = new ArrayList<>(sortedAnimations.isEmpty() ? List.of("idle") : sortedAnimations);
        for (BoneBlueprint bone : hideableBones(converter)) names.add(hideAnimationName(bone.getOriginalBoneName()));
        if (wearsHat(converter, names.size())) names.add(HAT_ANIMATION);
        return List.copyOf(names);
    }

    /** The head bones of a model that carry a fitted hat on Bedrock; none when the model wears no hat there. */
    public static List<BoneBlueprint> hattedHeads(FileModelConverter converter) {
        return exportedAnimationNames(converter).contains(HAT_ANIMATION) ? fittedHeads(converter) : List.of();
    }

    private static List<BoneBlueprint> fittedHeads(FileModelConverter converter) {
        return visualBones(converter).stream().filter(bone -> !bone.getAttachments().isEmpty()).toList();
    }

    /**
     * Whether a model with this many flags gets one more for its hat: the hats are on, a hat was fitted to it, the
     * hat model has a texture to draw it with, and the flag fits without costing the model its lean.
     */
    private static boolean wearsHat(FileModelConverter converter, int flags) {
        if (!DefaultConfig.christmasHats || fittedHeads(converter).isEmpty()) return false;
        FileModelConverter hat = FileModelConverter.getModel(ChristmasHats.MODEL_ID);
        if (hat == null || hat.getParsedTextures() == null || hat.getParsedTextures().isEmpty()) return false;
        if (leans(flags) != leans(flags + 1)) return false;
        return PackedBooleanPropertySet.requiredPropertyCount(flags + 1)
                + (leans(flags + 1) ? LEAN_BONE_PROPERTIES.size() : 0) <= CustomEntityPropertySchema.MAX_PROPERTIES;
    }

    /** The model's visual bones the server can hide on Bedrock, one per name in {@link #HIDEABLE_BONES}, in its order. */
    public static List<BoneBlueprint> hideableBones(FileModelConverter converter) {
        List<BoneBlueprint> bones = new ArrayList<>();
        List<BoneBlueprint> visual = visualBones(converter);
        for (String name : HIDEABLE_BONES)
            visual.stream().filter(bone -> name.equalsIgnoreCase(bone.getOriginalBoneName())).findFirst()
                    .ifPresent(bones::add);
        return bones;
    }

    /** The Bedrock animation that hides a bone with this Blockbench name. */
    public static String hideAnimationName(String boneName) {
        return HIDE_ANIMATION_PREFIX + boneName.toLowerCase(Locale.ROOT);
    }

    public static List<BoneBlueprint> visualBones(FileModelConverter converter) {
        if (converter == null || converter.getSkeletonBlueprint() == null) {
            return List.of();
        }
        Set<BoneBlueprint> ordered = new LinkedHashSet<>();
        for (BoneBlueprint root : converter.getSkeletonBlueprint().getMainModel()) {
            addVisualBone(root, ordered);
        }
        return new ArrayList<>(ordered);
    }

    private static void addVisualBone(BoneBlueprint bone, Set<BoneBlueprint> ordered) {
        if (bone == null) {
            return;
        }
        if (isVisualBone(bone)) {
            ordered.add(bone);
        }
        for (BoneBlueprint child : bone.getBoneBlueprintChildren()) {
            addVisualBone(child, ordered);
        }
    }

    private static boolean isVisualBone(BoneBlueprint bone) {
        return !bone.isMountPoint()
                && !bone.isNameTag()
                && !"hitbox".equalsIgnoreCase(bone.getOriginalBoneName());
    }

    public static String animationPropertyName(int index) {
        return PROPERTY_NAMESPACE + ":anim" + index;
    }

    public static String identifier(String modelId) {
        return PROPERTY_NAMESPACE + ":" + modelId;
    }

    /**
     * Whether a carrier with this many animations has room for the lean bone's properties beside its packed animation
     * flags. One without stays upright and on its feet on Bedrock.
     */
    public static boolean leans(int animationCount) {
        return PackedBooleanPropertySet.requiredPropertyCount(animationCount) + LEAN_BONE_PROPERTIES.size()
                <= CustomEntityPropertySchema.MAX_PROPERTIES;
    }

    private static boolean leans(FileModelConverter converter) {
        return leans(exportedAnimationNames(converter).size());
    }

    public static String safeBoneName(BoneBlueprint bone) {
        return safeName(bone.getOriginalBoneName());
    }

    public static String safeName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "bone";
        }
        return StringToResourcePackFilename.convert(raw)
                .toLowerCase(Locale.ROOT)
                .replace(':', '_')
                .replace('/', '_')
                .replace('\\', '_');
    }

    private static String animationKey(String name) {
        return "a_" + java.util.HexFormat.of().formatHex(name.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeMaterials(File root) throws Exception {
        JsonObject materials = new JsonObject();
        JsonObject versioned = new JsonObject();
        JsonObject oneSided = new JsonObject();
        JsonArray defines = new JsonArray();
        defines.add("USE_OVERLAY");
        defines.add("USE_COLOR_MASK");
        oneSided.add("+defines", defines);
        versioned.add("entity_change_color_one_sided:entity", oneSided);

        JsonObject alpha = new JsonObject();
        JsonArray alphaDefines = new JsonArray();
        alphaDefines.add("ALPHA_TEST");
        alpha.add("+defines", alphaDefines);
        alpha.addProperty("msaaSupport", "Both");
        versioned.add("entity_alphatest_change_color_one_sided:entity_change_color_one_sided", alpha);

        materials.addProperty("version", "1.0.0");
        for (Map.Entry<String, JsonElement> entry : versioned.entrySet()) {
            materials.add(entry.getKey(), entry.getValue());
        }

        JsonObject rootJson = new JsonObject();
        rootJson.add("materials", materials);
        writeJson(new File(root, "materials/entity.material"), rootJson);
    }

    /** The path {@link #writeTextures} gives a model's texture: its only texture, or the atlas of several. */
    private static String texturePath(String modelId, List<ParsedTexture> textures) {
        String name = textures.size() == 1 ? textures.getFirst().getFilename().replace(".png", "") : "atlas";
        return "textures/entity/" + modelId + "/" + name;
    }

    private static BedrockTextureInfo writeTextures(File root, String modelId, List<ParsedTexture> textures) throws Exception {
        File sourceDir = new File(MetadataHandler.PLUGIN.getDataFolder(),
                "output/FreeMinecraftModels/assets/freeminecraftmodels/textures/entity/" + modelId);
        File destinationDir = new File(root, "textures/entity/" + modelId);
        Files.createDirectories(destinationDir.toPath());

        if (textures.size() == 1) {
            ParsedTexture texture = textures.getFirst();
            File source = new File(sourceDir, texture.getFilename());
            if (source.isFile()) {
                Files.copy(source.toPath(), new File(destinationDir, texture.getFilename()).toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            List<TexturePlacement> placements = List.of(new TexturePlacement(
                    0,
                    0,
                    Math.max(1, (int) Math.round(texture.getTextureWidth())),
                    Math.max(1, (int) Math.round(texture.getTextureHeight()))));
            return new BedrockTextureInfo(
                    "textures/entity/" + modelId + "/" + texture.getFilename().replace(".png", ""),
                    placements.getFirst().width,
                    placements.getFirst().height,
                    placements);
        }

        List<BufferedImage> images = new ArrayList<>();
        List<TexturePlacement> placements = new ArrayList<>();
        int atlasWidth = 0;
        int atlasHeight = 1;
        for (ParsedTexture texture : textures) {
            File source = new File(sourceDir, texture.getFilename());
            BufferedImage image = source.isFile() ? ImageIO.read(source) : null;
            int textureWidth = Math.max(1, (int) Math.round(texture.getTextureWidth()));
            int textureHeight = Math.max(1, (int) Math.round(texture.getTextureHeight()));
            if (image == null) {
                image = new BufferedImage(textureWidth, textureHeight, BufferedImage.TYPE_INT_ARGB);
            }
            images.add(image);
            // The atlas holds the images' own pixels, so a texture with a UV size of its own has its UVs scaled to them.
            // An animated image stacks its frames, and the UVs cover the first.
            double scaleX = (double) image.getWidth() / textureWidth;
            double scaleY = texture.isAnimated() ? scaleX : (double) image.getHeight() / textureHeight;
            placements.add(new TexturePlacement(atlasWidth, 0, textureWidth, textureHeight, scaleX, scaleY));
            atlasWidth += image.getWidth();
            atlasHeight = Math.max(atlasHeight, image.getHeight());
        }
        atlasWidth = Math.max(1, atlasWidth);

        BufferedImage atlas = new BufferedImage(atlasWidth, atlasHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = atlas.createGraphics();
        try {
            int x = 0;
            for (BufferedImage image : images) {
                graphics.drawImage(image, x, 0, null);
                x += image.getWidth();
            }
        } finally {
            graphics.dispose();
        }

        String atlasFilename = "atlas.png";
        ImageIO.write(atlas, "png", new File(destinationDir, atlasFilename));
        return new BedrockTextureInfo(
                "textures/entity/" + modelId + "/" + atlasFilename.replace(".png", ""),
                atlasWidth,
                atlasHeight,
                placements);
    }

    private static void writeGeometry(File root, String modelId, BedrockTextureInfo textureInfo,
                                      List<BoneBlueprint> visualBones, FileModelConverter converter) throws Exception {
        JsonObject description = new JsonObject();
        description.addProperty("identifier", "geometry.freeminecraftmodels." + modelId);
        description.addProperty("texture_width", textureInfo.width);
        description.addProperty("texture_height", textureInfo.height);
        description.addProperty("visible_bounds_width", 8);
        description.addProperty("visible_bounds_height", 8);
        description.add("visible_bounds_offset", array(0, 2, 0));

        JsonArray bones = new JsonArray();
        boolean lean = leans(converter);
        if (lean) {
            JsonObject leanBone = new JsonObject();
            leanBone.addProperty("name", LEAN_BONE);
            leanBone.add("pivot", bedrockPosition(0, converter.getSkeletonBlueprint().getBodyTiltPivot() * 16D, 0));
            bones.add(leanBone);
        }
        for (BoneBlueprint bone : visualBones) {
            JsonObject bedrockBone = boneFrame(bone, parentName(bone, visualBones, lean));
            JsonArray cubes = new JsonArray();
            for (CubeBlueprint cubeBlueprint : bone.getCubeBlueprintChildren()) {
                JsonObject cube = convertCube(bone, cubeBlueprint, textureInfo);
                if (cube != null) {
                    cubes.add(cube);
                }
            }
            if (!cubes.isEmpty()) {
                bedrockBone.add("cubes", cubes);
            }
            JsonObject locators = BedrockParticleExporter.locators(bone, converter, visualBones);
            if (!locators.entrySet().isEmpty()) {
                bedrockBone.add("locators", locators);
            }
            bones.add(bedrockBone);
        }

        JsonObject geometry = new JsonObject();
        geometry.add("description", description);
        geometry.add("bones", bones);

        JsonArray geometryArray = new JsonArray();
        geometryArray.add(geometry);

        JsonObject rootJson = new JsonObject();
        rootJson.addProperty("format_version", "1.21.0");
        rootJson.add("minecraft:geometry", geometryArray);
        writeJson(new File(root, "models/entity/freeminecraftmodels/" + modelId + ".geo.json"), rootJson);
    }

    /** A bone's name, parent, pivot and rest rotation, as the geometry holds them. */
    private static JsonObject boneFrame(BoneBlueprint bone, String parent) {
        JsonObject bedrockBone = new JsonObject();
        bedrockBone.addProperty("name", safeBoneName(bone));
        if (parent != null) bedrockBone.addProperty("parent", parent);
        Vector3f pivot = bone.getOriginalOrigin();
        if (pivot.lengthSquared() > 0.000001f) {
            bedrockBone.add("pivot", bedrockPosition(pivot.x, pivot.y, pivot.z));
        }
        Vector3f rotation = bone.getBlueprintOriginalBoneRotation();
        if (rotation.lengthSquared() > 0.000001f) {
            bedrockBone.add("rotation", bedrockRotation(
                    Math.toDegrees(rotation.x),
                    Math.toDegrees(rotation.y),
                    Math.toDegrees(rotation.z)));
        }
        return bedrockBone;
    }

    /** The bone a model's bone hangs from: its parent, or the lean bone for a bone without one; null for neither. */
    private static String parentName(BoneBlueprint bone, List<BoneBlueprint> visualBones, boolean lean) {
        if (bone.getParent() != null && visualBones.contains(bone.getParent())) return safeBoneName(bone.getParent());
        return lean ? LEAN_BONE : null;
    }

    private static JsonObject convertCube(BoneBlueprint bone, CubeBlueprint cubeBlueprint, BedrockTextureInfo textureInfo) {
        return convertCube(cubeBlueprint, textureInfo, new Vector3f());
    }

    /** A cube moved by {@code shift}, in Blockbench pixels: a hat's cubes keep the hat model's own coordinates. */
    private static JsonObject convertCube(CubeBlueprint cubeBlueprint, BedrockTextureInfo textureInfo, Vector3f shift) {
        Map<String, Object> blockbenchCube = cubeBlueprint.getOriginalCubeJSON();
        Object fromObject = blockbenchCube.get("from");
        Object toObject = blockbenchCube.get("to");
        if (!(fromObject instanceof List<?> from) || !(toObject instanceof List<?> to) || from.size() < 3 || to.size() < 3) {
            return null;
        }

        double fx = number(from.get(0)) + shift.x;
        double fy = number(from.get(1)) + shift.y;
        double fz = number(from.get(2)) + shift.z;
        double tx = number(to.get(0)) + shift.x;
        double ty = number(to.get(1)) + shift.y;
        double tz = number(to.get(2)) + shift.z;

        double originX = Math.min(fx, tx);
        double originY = Math.min(fy, ty);
        double originZ = Math.min(fz, tz);
        double sizeX = Math.abs(tx - fx);
        double sizeY = Math.abs(ty - fy);
        double sizeZ = Math.abs(tz - fz);

        JsonObject cube = new JsonObject();
        cube.add("origin", array(-(originX + sizeX), originY, originZ));
        cube.add("size", array(sizeX, sizeY, sizeZ));
        addCubeInflate(cube, blockbenchCube);
        addCubeRotation(cube, blockbenchCube, shift);

        Object facesObject = blockbenchCube.get("faces");
        if (facesObject instanceof Map<?, ?> faces) {
            JsonObject uv = new JsonObject();
            for (String face : List.of("north", "east", "south", "west", "up", "down")) {
                Object faceObject = faces.get(face);
                if (faceObject instanceof Map<?, ?> faceMap) {
                    JsonObject converted = convertFace(face, faceMap, textureInfo);
                    if (converted != null) {
                        uv.add(face, converted);
                    }
                }
            }
            if (!uv.entrySet().isEmpty()) {
                cube.add("uv", uv);
            }
        }
        return cube;
    }

    private static void addCubeInflate(JsonObject cube, Map<String, Object> blockbenchCube) {
        Object inflate = blockbenchCube.get("inflate");
        if (inflate instanceof Number number && Math.abs(number.doubleValue()) > 0.0001) {
            cube.addProperty("inflate", round(number.doubleValue()));
        }
    }

    private static void addCubeRotation(JsonObject cube, Map<String, Object> blockbenchCube, Vector3f shift) {
        Object rotationObject = blockbenchCube.get("rotation");
        if (!(rotationObject instanceof List<?> rotation) || rotation.size() < 3) {
            return;
        }

        double xRotation = number(rotation.get(0));
        double yRotation = number(rotation.get(1));
        double zRotation = number(rotation.get(2));
        if (Math.abs(xRotation) < 0.0001 && Math.abs(yRotation) < 0.0001 && Math.abs(zRotation) < 0.0001) {
            return;
        }

        cube.add("rotation", bedrockRotation(xRotation, yRotation, zRotation));

        Object originObject = blockbenchCube.get("origin");
        if (originObject instanceof List<?> origin && origin.size() >= 3) {
            cube.add("pivot", bedrockPosition(number(origin.get(0)) + shift.x, number(origin.get(1)) + shift.y,
                    number(origin.get(2)) + shift.z));
        }
    }

    private static JsonObject convertFace(String faceName, Map<?, ?> face, BedrockTextureInfo textureInfo) {
        Object uvObject = face.get("uv");
        if (!(uvObject instanceof List<?> values) || values.size() < 4) {
            return null;
        }
        TexturePlacement placement = textureInfo.placement(textureIndex(face.get("texture")));
        double u1 = clamp(number(values.get(0)), 0.0, placement.width) * placement.scaleX + placement.x;
        double v1 = clamp(number(values.get(1)), 0.0, placement.height) * placement.scaleY + placement.y;
        double u2 = clamp(number(values.get(2)), 0.0, placement.width) * placement.scaleX + placement.x;
        double v2 = clamp(number(values.get(3)), 0.0, placement.height) * placement.scaleY + placement.y;

        double uvX = u1;
        double uvY = v1;
        double uvSizeX = u2 - u1;
        double uvSizeY = v2 - v1;
        if ("up".equals(faceName) || "down".equals(faceName)) {
            uvX += uvSizeX;
            uvY += uvSizeY;
            uvSizeX *= -1;
            uvSizeY *= -1;
        }

        JsonObject result = new JsonObject();
        result.add("uv", array2(uvX, uvY));
        result.add("uv_size", array2(uvSizeX, uvSizeY));
        Object rotation = face.get("rotation");
        if (rotation instanceof Number number && number.intValue() != 0) {
            result.addProperty("uv_rotation", number.intValue());
        }
        return result;
    }

    private static int textureIndex(Object textureObject) {
        if (textureObject instanceof Number number) {
            return number.intValue();
        }
        if (textureObject instanceof String string) {
            String numeric = string.startsWith("#") ? string.substring(1) : string;
            try {
                return Integer.parseInt(numeric);
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static void writeRenderController(File root, String modelId) throws Exception {
        JsonObject controller = new JsonObject();
        controller.addProperty("geometry", "Geometry.default");

        JsonArray materials = new JsonArray();
        JsonObject material = new JsonObject();
        material.addProperty("*", "Material.default");
        materials.add(material);
        controller.add("materials", materials);

        JsonArray textures = new JsonArray();
        textures.add("Texture.default");
        controller.add("textures", textures);

        JsonObject controllers = new JsonObject();
        controllers.add("controller.render.fmm_" + modelId, controller);

        JsonObject rootJson = new JsonObject();
        rootJson.addProperty("format_version", "1.8.0");
        rootJson.add("render_controllers", controllers);
        writeJson(new File(root, "render_controllers/" + modelId + ".render_controllers.json"), rootJson);
    }

    private static void writeAnimations(File root, String modelId, FileModelConverter converter,
                                        List<BoneBlueprint> visualBones) throws Exception {
        JsonObject animations = new JsonObject();
        List<String> exportedAnimations = exportedAnimationNames(converter);
        if (converter.getAnimationsBlueprint() != null) {
            for (String animationName : exportedAnimations) {
                AnimationBlueprint animation = converter.getAnimationsBlueprint().getAnimations().get(animationName);
                if (animation == null) {
                    continue;
                }
                JsonObject animationJson = new JsonObject();
                animationJson.addProperty("animation_length", Math.max(0.05, animation.getDuration() / 20.0));
                writeLoopMode(animationJson, animation.getLoopType());
                // Same rules as the Java pose mixer: override resets the bones this animation keys.
                if (animation.isOverride()) animationJson.addProperty("override_previous_animation", true);
                if (animation.getBlendWeight() != 1) animationJson.addProperty("blend_weight", animation.getBlendWeight());
                animationJson.add("bones", bedrockAnimationBones(
                        animation, visualBones));
                JsonObject particleTimeline = BedrockParticleExporter.timeline(animation);
                if (!particleTimeline.entrySet().isEmpty()) {
                    animationJson.add("particle_effects", particleTimeline);
                }
                animations.add("animation.fmm." + modelId + "." + animationKey(animationName), animationJson);
            }
        }
        if (animations.entrySet().isEmpty()) {
            animations.add("animation.fmm." + modelId + "." + animationKey("idle"), noopAnimation(visualBones));
        }
        for (BoneBlueprint bone : hideableBones(converter))
            animations.add("animation.fmm." + modelId + "." + animationKey(hideAnimationName(bone.getOriginalBoneName())),
                    hideAnimation(bone));
        List<BoneBlueprint> hattedHeads = hattedHeads(converter);
        if (!hattedHeads.isEmpty())
            animations.add("animation.fmm." + modelId + "." + animationKey(HAT_ANIMATION), hatAnimation(hattedHeads));
        if (leans(converter)) animations.add("animation.fmm." + modelId + "." + LEAN_KEY, leanAnimation());

        JsonObject rootJson = new JsonObject();
        rootJson.addProperty("format_version", "1.8.0");
        rootJson.add("animations", animations);
        writeJson(new File(root, "animations/" + modelId + ".animation.json"), rootJson);
    }

    private static void writeAnimationControllers(File root, String modelId, FileModelConverter converter,
                                                  List<BoneBlueprint> visualBones) throws Exception {
        List<String> animations = exportedAnimationNames(converter);
        if (animations.isEmpty()) {
            return;
        }

        JsonObject controllers = new JsonObject();
        for (int i = 0; i < animations.size(); i++) {
            String animation = animations.get(i);
            String query = flagQuery(i);

            JsonObject playState = new JsonObject();
            JsonArray playAnimations = new JsonArray();
            playAnimations.add("anim_" + animationKey(animation));
            playState.add("animations", playAnimations);
            // Bedrock blends over the blend_transition of the state being left: leaving play fades this animation
            // out, leaving stop fades it in. Same times as the Java mixer; other animations switch instantly.
            double fadeOut = fadeOutSeconds(animation);
            double fadeIn = fadeInSeconds(animation);
            if (fadeOut > 0) playState.addProperty("blend_transition", fadeOut);
            JsonArray playTransitions = new JsonArray();
            JsonObject toStop = new JsonObject();
            toStop.addProperty("stop", query + " == 0");
            playTransitions.add(toStop);
            playState.add("transitions", playTransitions);

            JsonObject stopState = new JsonObject();
            if (fadeIn > 0) stopState.addProperty("blend_transition", fadeIn);
            JsonArray stopTransitions = new JsonArray();
            JsonObject toPlay = new JsonObject();
            toPlay.addProperty("play", query + " == 1");
            stopTransitions.add(toPlay);
            stopState.add("transitions", stopTransitions);

            JsonObject states = new JsonObject();
            states.add("play", playState);
            states.add("stop", stopState);

            JsonObject controller = new JsonObject();
            controller.addProperty("initial_state", "stop");
            controller.add("states", states);
            controllers.add("controller.animation.fmm." + modelId + "." + animationKey(animation), controller);
        }
        if (leans(converter)) controllers.add("controller.animation.fmm." + modelId + "." + LEAN_KEY, leanController());

        JsonObject rootJson = new JsonObject();
        rootJson.addProperty("format_version", "1.10.0");
        rootJson.add("animation_controllers", controllers);
        writeJson(new File(root, "animation_controllers/" + modelId + ".animation_controllers.json"), rootJson);
    }

    /** Reads one animation flag, 0 or 1, out of the packed property that carries it. */
    private static String flagQuery(int flag) {
        int propertyIndex = flag / PackedBooleanPropertySet.BITS_PER_PROPERTY;
        int bit = 1 << (flag % PackedBooleanPropertySet.BITS_PER_PROPERTY);
        return "math.mod(math.floor(query.property('" + animationPropertyName(propertyIndex)
                + "') / " + bit + "), 2)";
    }

    private static String hatGeometryIdentifier(String modelId) {
        return "geometry.freeminecraftmodels." + modelId + "." + HAT_KEY;
    }

    private static String hatRenderController(String modelId) {
        return "controller.render.fmm_" + modelId + "." + HAT_KEY;
    }

    /**
     * Writes a model's hat: a geometry of the bones from the model's root down to each head that wears one, without
     * their cubes, then the hat's bones with the hat model's cubes moved onto the head; and the render controller
     * that draws it with the hat model's texture.
     */
    private static void writeHat(File root, String modelId, FileModelConverter converter,
                                 List<BoneBlueprint> visualBones, List<BoneBlueprint> heads) throws Exception {
        FileModelConverter hat = FileModelConverter.getModel(ChristmasHats.MODEL_ID);
        BedrockTextureInfo texture = writeTextures(root, hat.getID(), hat.getParsedTextures());

        JsonObject description = new JsonObject();
        description.addProperty("identifier", hatGeometryIdentifier(modelId));
        description.addProperty("texture_width", texture.width);
        description.addProperty("texture_height", texture.height);
        description.addProperty("visible_bounds_width", 8);
        description.addProperty("visible_bounds_height", 8);
        description.add("visible_bounds_offset", array(0, 2, 0));

        JsonArray bones = new JsonArray();
        boolean lean = leans(converter);
        if (lean) {
            JsonObject leanBone = new JsonObject();
            leanBone.addProperty("name", LEAN_BONE);
            leanBone.add("pivot", bedrockPosition(0, converter.getSkeletonBlueprint().getBodyTiltPivot() * 16D, 0));
            bones.add(leanBone);
        }
        Set<BoneBlueprint> carriers = new LinkedHashSet<>();
        for (BoneBlueprint head : heads) addCarriers(head, visualBones, carriers);
        for (BoneBlueprint carrier : carriers) bones.add(boneFrame(carrier, parentName(carrier, visualBones, lean)));
        for (BoneBlueprint head : heads)
            for (BoneBlueprint worn : head.getAttachments()) addHatBones(worn, safeBoneName(head), texture, bones);

        JsonObject geometry = new JsonObject();
        geometry.add("description", description);
        geometry.add("bones", bones);
        JsonArray geometryArray = new JsonArray();
        geometryArray.add(geometry);
        JsonObject geometryJson = new JsonObject();
        geometryJson.addProperty("format_version", "1.21.0");
        geometryJson.add("minecraft:geometry", geometryArray);
        writeJson(new File(root, "models/entity/freeminecraftmodels/" + modelId + "." + HAT_KEY + ".geo.json"), geometryJson);

        JsonObject controller = new JsonObject();
        controller.addProperty("geometry", "Geometry." + HAT_KEY);
        JsonArray materials = new JsonArray();
        JsonObject material = new JsonObject();
        material.addProperty("*", "Material." + HAT_KEY);
        materials.add(material);
        controller.add("materials", materials);
        JsonArray textures = new JsonArray();
        textures.add("Texture." + HAT_KEY);
        controller.add("textures", textures);
        JsonObject controllers = new JsonObject();
        controllers.add(hatRenderController(modelId), controller);
        JsonObject controllerJson = new JsonObject();
        controllerJson.addProperty("format_version", "1.8.0");
        controllerJson.add("render_controllers", controllers);
        writeJson(new File(root, "render_controllers/" + modelId + "." + HAT_KEY + ".render_controllers.json"), controllerJson);
    }

    /** Adds a bone and the bones above it, topmost first. */
    private static void addCarriers(BoneBlueprint bone, List<BoneBlueprint> visualBones, Set<BoneBlueprint> carriers) {
        if (bone == null || !visualBones.contains(bone)) return;
        addCarriers(bone.getParent(), visualBones, carriers);
        carriers.add(bone);
    }

    private static void addHatBones(BoneBlueprint worn, String parent, BedrockTextureInfo texture, JsonArray bones) {
        JsonObject bedrockBone = boneFrame(worn, parent);
        BoneBlueprint source = worn.getAttachmentSource();
        if (source != null) {
            // The copy stands where its source does in the hat model, moved onto the head.
            Vector3f shift = worn.getOriginalOrigin().sub(source.getOriginalOrigin());
            JsonArray cubes = new JsonArray();
            for (CubeBlueprint cubeBlueprint : source.getCubeBlueprintChildren()) {
                JsonObject cube = convertCube(cubeBlueprint, texture, shift);
                if (cube != null) cubes.add(cube);
            }
            if (!cubes.isEmpty()) bedrockBone.add("cubes", cubes);
        }
        bones.add(bedrockBone);
        for (BoneBlueprint child : worn.getBoneBlueprintChildren()) addHatBones(child, safeBoneName(worn), texture, bones);
    }

    /** Draws each hat at the size it was fitted to its head at, about the point it stands on. */
    private static JsonObject hatAnimation(List<BoneBlueprint> heads) {
        JsonObject bones = new JsonObject();
        for (BoneBlueprint head : heads)
            for (BoneBlueprint worn : head.getAttachments()) {
                Vector3f scale = worn.getAttachmentScale();
                JsonObject bone = new JsonObject();
                bone.add("scale", array(scale.x, scale.y, scale.z));
                bones.add(safeBoneName(worn), bone);
            }
        JsonObject animation = new JsonObject();
        animation.addProperty("loop", true);
        animation.add("bones", bones);
        return animation;
    }

    private static void writeEntity(File root, String modelId, BedrockTextureInfo textureInfo,
                                    FileModelConverter converter) throws Exception {
        JsonObject description = new JsonObject();
        description.addProperty("identifier", identifier(modelId));

        JsonObject materials = new JsonObject();
        materials.addProperty("default", "entity_alphatest_change_color_one_sided");
        description.add("materials", materials);

        JsonObject textures = new JsonObject();
        textures.addProperty("default", textureInfo.path);
        description.add("textures", textures);

        JsonObject geometry = new JsonObject();
        geometry.addProperty("default", "geometry.freeminecraftmodels." + modelId);
        description.add("geometry", geometry);

        List<String> exportedAnimations = exportedAnimationNames(converter);
        boolean hat = exportedAnimations.contains(HAT_ANIMATION);
        if (hat) {
            FileModelConverter hatModel = FileModelConverter.getModel(ChristmasHats.MODEL_ID);
            // A plain material: the hat keeps its own colours on a model that is tinted.
            materials.addProperty(HAT_KEY, "entity_alphatest");
            textures.addProperty(HAT_KEY, texturePath(hatModel.getID(), hatModel.getParsedTextures()));
            geometry.addProperty(HAT_KEY, hatGeometryIdentifier(modelId));
        }
        JsonObject animations = new JsonObject();
        for (String animation : exportedAnimations) {
            String safe = animationKey(animation);
            animations.addProperty("anim_" + safe, "animation.fmm." + modelId + "." + safe);
            animations.addProperty("control_" + safe, "controller.animation.fmm." + modelId + "." + safe);
        }
        boolean lean = leans(converter);
        if (lean) {
            animations.addProperty("anim_" + LEAN_KEY, "animation.fmm." + modelId + "." + LEAN_KEY);
            animations.addProperty("control_" + LEAN_KEY, "controller.animation.fmm." + modelId + "." + LEAN_KEY);
        }
        if (!animations.entrySet().isEmpty()) {
            description.add("animations", animations);
        }

        JsonArray animate = new JsonArray();
        for (String animation : animateOrder(exportedAnimations)) {
            animate.add("control_" + animationKey(animation));
        }
        if (lean) animate.add("control_" + LEAN_KEY);
        if (!animate.isEmpty()) {
            JsonObject scripts = new JsonObject();
            scripts.add("animate", animate);
            description.add("scripts", scripts);
        }

        JsonObject particleEffects = BedrockParticleExporter.clientEntityEffects(modelId, converter);
        if (!particleEffects.entrySet().isEmpty()) {
            description.add("particle_effects", particleEffects);
        }

        JsonArray renderControllers = new JsonArray();
        renderControllers.add("controller.render.fmm_" + modelId);
        if (hat) {
            JsonObject whileWorn = new JsonObject();
            whileWorn.addProperty(hatRenderController(modelId),
                    flagQuery(exportedAnimations.indexOf(HAT_ANIMATION)) + " == 1");
            renderControllers.add(whileWorn);
        }
        description.add("render_controllers", renderControllers);

        JsonObject clientEntity = new JsonObject();
        clientEntity.add("description", description);

        JsonObject rootJson = new JsonObject();
        rootJson.addProperty("format_version", "1.10.0");
        rootJson.add("minecraft:client_entity", clientEntity);
        writeJson(new File(root, "entity/" + modelId + ".entity.json"), rootJson);
    }

    private static void writeJson(File file, JsonObject json) throws Exception {
        Files.createDirectories(file.getParentFile().toPath());
        try (FileWriter writer = new FileWriter(file, StandardCharsets.UTF_8)) {
            GSON.toJson(json, writer);
        }
    }

    private static final List<String> BASE_ANIMATIONS = List.of("idle", "walk", "spawn", "death");

    /**
     * Base animations run first so an action layered after them can add to their pose or, with override, reset
     * it. Property bits keep the sorted order; only the animate order changes.
     */
    static List<String> animateOrder(List<String> exportedAnimations) {
        List<String> ordered = new ArrayList<>();
        for (String base : BASE_ANIMATIONS) if (exportedAnimations.contains(base)) ordered.add(base);
        for (String animation : exportedAnimations) if (!ordered.contains(animation)) ordered.add(animation);
        return ordered;
    }

    private static double fadeInSeconds(String animation) {
        return switch (animation) {
            case "idle", "walk" -> Math.max(0, DefaultConfig.idleWalkBlendTicks) / 20.0;
            case "death" -> Math.max(0, DefaultConfig.deathBlendTicks) / 20.0;
            default -> 0;
        };
    }

    private static double fadeOutSeconds(String animation) {
        return switch (animation) {
            case "idle", "walk" -> Math.max(0, DefaultConfig.idleWalkBlendTicks) / 20.0;
            default -> 0;
        };
    }

    private static void writeLoopMode(JsonObject animationJson, LoopType loopType) {
        if (loopType == null) {
            animationJson.addProperty("loop", true);
            return;
        }
        switch (loopType) {
            case LOOP -> animationJson.addProperty("loop", true);
            case HOLD -> animationJson.addProperty("loop", "hold_on_last_frame");
            case ONCE -> animationJson.addProperty("loop", false);
        }
    }

    /** Shrinks the bone, and the bones under it, to nothing for as long as it plays. */
    private static JsonObject hideAnimation(BoneBlueprint bone) {
        JsonObject scale = new JsonObject();
        scale.addProperty("scale", 0);
        JsonObject bones = new JsonObject();
        bones.add(safeBoneName(bone), scale);
        JsonObject animation = new JsonObject();
        animation.addProperty("loop", true);
        animation.add("bones", bones);
        return animation;
    }

    /**
     * Turns the lean bone by the lean properties and moves it up or down by the body offset, which the server only
     * sends when they change.
     */
    private static JsonObject leanAnimation() {
        JsonArray rotation = new JsonArray();
        for (String property : LEAN_PROPERTIES) rotation.add(propertyQuery(property) + " / 100");
        JsonArray position = new JsonArray();
        position.add(0);
        position.add(propertyQuery(BODY_OFFSET_PROPERTY) + " / 100");
        position.add(0);
        JsonObject bone = new JsonObject();
        bone.add("rotation", rotation);
        bone.add("position", position);
        JsonObject bones = new JsonObject();
        bones.add(LEAN_BONE, bone);
        JsonObject animation = new JsonObject();
        animation.addProperty("loop", true);
        animation.add("bones", bones);
        return animation;
    }

    /**
     * Plays the lean only while the model leans or is drawn off its feet. Its conditions also put the lean bone's
     * properties in a controller, which is where the RSPM Geyser bridge finds the properties to register when it
     * reads the pack at startup.
     */
    private static JsonObject leanController() {
        List<String> placed = new ArrayList<>(), standing = new ArrayList<>();
        for (String property : LEAN_BONE_PROPERTIES) {
            placed.add(propertyQuery(property) + " != 0");
            standing.add(propertyQuery(property) + " == 0");
        }
        JsonObject standingState = new JsonObject();
        standingState.add("transitions", transition("placed", String.join(" || ", placed)));
        JsonObject placedState = new JsonObject();
        JsonArray animations = new JsonArray();
        animations.add("anim_" + LEAN_KEY);
        placedState.add("animations", animations);
        placedState.add("transitions", transition("standing", String.join(" && ", standing)));

        JsonObject states = new JsonObject();
        states.add("standing", standingState);
        states.add("placed", placedState);
        JsonObject controller = new JsonObject();
        controller.addProperty("initial_state", "standing");
        controller.add("states", states);
        return controller;
    }

    private static JsonArray transition(String state, String condition) {
        JsonObject transition = new JsonObject();
        transition.addProperty(state, condition);
        JsonArray transitions = new JsonArray();
        transitions.add(transition);
        return transitions;
    }

    private static String propertyQuery(String property) {
        return "query.property('" + property + "')";
    }

    private static JsonObject noopAnimation(List<BoneBlueprint> visualBones) {
        JsonObject animation = new JsonObject();
        animation.addProperty("animation_length", 0.05);
        animation.addProperty("loop", true);
        animation.add("bones", noopBones(visualBones));
        return animation;
    }

    private static JsonObject noopBones(List<BoneBlueprint> visualBones) {
        JsonObject bones = new JsonObject();
        String boneName = visualBones == null || visualBones.isEmpty()
                ? "freeminecraftmodels_autogenerated_root"
                : safeBoneName(visualBones.getFirst());
        JsonObject bone = new JsonObject();
        JsonObject rotation = new JsonObject();
        rotation.add("0", array(0, 0, 0));
        bone.add("rotation", rotation);
        bones.add(boneName, bone);
        return bones;
    }

    private static JsonObject bedrockAnimationBones(AnimationBlueprint animation, List<BoneBlueprint> visualBones) {
        JsonObject bones = new JsonObject();
        animation.getAnimationFrames().entrySet().stream()
                .sorted(Comparator.comparing(entry -> safeBoneName(entry.getKey())))
                .forEach(entry -> {
                    AnimationFrame[] frames = entry.getValue();
                    if (frames == null || frames.length == 0) {
                        return;
                    }

                    List<ExpressionTrack> expressions = animation.getExpressionTracks().get(entry.getKey());
                    JsonObject bone = new JsonObject();
                    JsonObject rotation = channel(frames, expressions, TransformationType.ROTATION);
                    if (rotation != null) {
                        bone.add("rotation", rotation);
                    }
                    JsonObject position = channel(frames, expressions, TransformationType.POSITION);
                    if (position != null) {
                        bone.add("position", position);
                    }
                    JsonObject scale = channel(frames, expressions, TransformationType.SCALE);
                    if (scale != null) {
                        bone.add("scale", scale);
                    }
                    if (!bone.entrySet().isEmpty()) {
                        bones.add(safeBoneName(entry.getKey()), bone);
                    }
                });
        if (bones.entrySet().isEmpty()) {
            return noopBones(visualBones);
        }
        return bones;
    }

    /** A bone's channel: its authored keyframes when MoLang keys it, otherwise its baked frames. */
    private static JsonObject channel(AnimationFrame[] frames, List<ExpressionTrack> expressions,
                                      TransformationType channel) {
        if (expressions != null)
            for (ExpressionTrack track : expressions)
                if (track.channel() == channel) return expressionChannel(track);
        return channel(frames, channel);
    }

    /**
     * Writes an expression channel with the artist's own keys: Bedrock evaluates MoLang natively, so the keyframes
     * go out at their authored times instead of baked per tick, with the closing {@code ;} Bedrock requires on a
     * complex program ({@link MolangParser#terminatedForBedrock}). The keys blend linearly whatever interpolation
     * was authored.
     * <p>
     * Each axis is in Bedrock's convention, like the baked channels. A format 4 file is authored in it, so its
     * axes go through unchanged. A format 5 file is authored on Blockbench's own axes, where x and y of a rotation
     * and x of a position have the opposite sign ({@link ExpressionTrack#mirrored}): those axes go out negated,
     * a number as its negative and a program with what it returns negated ({@link MolangParser#negated}).
     */
    private static JsonObject expressionChannel(ExpressionTrack track) {
        JsonObject keyframes = new JsonObject();
        for (Keyframe keyframe : track.keyframes()) {
            JsonArray values = new JsonArray();
            for (int axis = 0; axis < 3; axis++) {
                boolean mirrored = track.mirrored(axis);
                String source = keyframe.getSource(axis);
                if (source != null)
                    values.add(MolangParser.terminatedForBedrock(mirrored ? MolangParser.negated(source) : source));
                else values.add(round(mirrored ? -keyframe.getData(axis) : keyframe.getData(axis)));
            }
            keyframes.add(timeKey(keyframe.getExactTimeInTicks() / 20.0), values);
        }
        return keyframes;
    }

    private static JsonObject channel(AnimationFrame[] frames, TransformationType channel) {
        JsonObject keyframes = new JsonObject();
        double[] current = new double[3], previous = new double[3], retained = new double[3];
        double defaultValue = channel == TransformationType.SCALE ? 1 : 0;
        boolean allDefault = true;
        int lastEmitted = -1;
        for (int tick = 0; tick < frames.length; tick++) {
            vector(frames[tick], channel, current);
            for (double component : current)
                if (Math.abs(component - defaultValue) > 0.0001) allDefault = false;
            boolean changed = tick == 0 || !sameVector(retained, current);
            if (changed) {
                // Keep the far end of a held pose before the next changed value.
                if (tick > 0 && lastEmitted < tick - 1)
                    keyframes.add(timeKey(tick - 1), array(previous[0], previous[1], previous[2]));
                keyframes.add(timeKey(tick), array(current[0], current[1], current[2]));
                System.arraycopy(current, 0, retained, 0, 3);
                lastEmitted = tick;
            } else if (tick == frames.length - 1) {
                keyframes.add(timeKey(tick), array(current[0], current[1], current[2]));
            }
            System.arraycopy(current, 0, previous, 0, 3);
        }
        return allDefault ? null : keyframes;
    }

    /**
     * A baked frame as Bedrock reads it, in degrees and pixels. The pose mixer's units are already in Bedrock's
     * convention: Java turns a bone by (-x, -y, z) of its pose rotation and moves it by (-x, y, z) of its pose
     * translation on Blockbench axes (BoneTransforms), which is how Bedrock reads a bone's rotation and position
     * (see {@link BedrockBodyLean}). So the frame goes out with its own signs, whatever format the file is. Rest
     * rotations and pivots are on Blockbench axes instead, which is why the geometry negates theirs.
     */
    private static void vector(AnimationFrame frame, TransformationType channel, double[] result) {
        switch (channel) {
            case ROTATION -> {
                result[0] = Math.toDegrees(frame.xRotation);
                result[1] = Math.toDegrees(frame.yRotation);
                result[2] = Math.toDegrees(frame.zRotation);
            }
            case POSITION -> {
                result[0] = frame.xPosition * 16.0;
                result[1] = frame.yPosition * 16.0;
                result[2] = frame.zPosition * 16.0;
            }
            case SCALE -> {
                result[0] = frame.scaleX == null ? 1.0 : frame.scaleX;
                result[1] = frame.scaleY == null ? 1.0 : frame.scaleY;
                result[2] = frame.scaleZ == null ? 1.0 : frame.scaleZ;
            }
        }
        for (int axis = 0; axis < 3; axis++) result[axis] = round(result[axis]);
    }

    private static boolean sameVector(double[] left, double[] right) {
        for (int axis = 0; axis < 3; axis++)
            if (Math.abs(left[axis] - right[axis]) > 0.0001) return false;
        return true;
    }

    private static String timeKey(int tick) {
        return timeKey(tick / 20.0);
    }

    private static String timeKey(double seconds) {
        String text = String.format(Locale.ROOT, "%.4f", seconds);
        return text.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static JsonArray array(double x, double y, double z) {
        JsonArray array = new JsonArray();
        array.add(round(x));
        array.add(round(y));
        array.add(round(z));
        return array;
    }

    private static JsonArray bedrockPosition(double x, double y, double z) {
        return array(-x, y, z);
    }

    private static JsonArray bedrockRotation(double x, double y, double z) {
        return array(-x, -y, z);
    }

    private static JsonArray array2(double x, double y) {
        JsonArray array = new JsonArray();
        array.add(round(x));
        array.add(round(y));
        return array;
    }

    private static double number(Object object) {
        return object instanceof Number number ? number.doubleValue() : 0.0;
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private static double round(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static final class BedrockTextureInfo {
        private final String path;
        private final int width;
        private final int height;
        private final List<TexturePlacement> placements;

        private BedrockTextureInfo(String path, int width, int height, List<TexturePlacement> placements) {
            this.path = path;
            this.width = width;
            this.height = height;
            this.placements = placements;
        }

        private TexturePlacement placement(int index) {
            if (index >= 0 && index < placements.size()) {
                return placements.get(index);
            }
            return placements.getFirst();
        }
    }

    private static final class TexturePlacement {
        private final int x;
        private final int y;
        private final int width;
        private final int height;
        private final double scaleX;
        private final double scaleY;

        private TexturePlacement(int x, int y, int width, int height) {
            this(x, y, width, height, 1, 1);
        }

        private TexturePlacement(int x, int y, int width, int height, double scaleX, double scaleY) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.scaleX = scaleX;
            this.scaleY = scaleY;
        }
    }
}
