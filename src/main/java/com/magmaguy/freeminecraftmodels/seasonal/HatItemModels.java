package com.magmaguy.freeminecraftmodels.seasonal;

import com.google.gson.Gson;
import com.magmaguy.freeminecraftmodels.dataconverter.BoneBlueprint;
import com.magmaguy.freeminecraftmodels.dataconverter.CubeBlueprint;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.dataconverter.ParsedTexture;
import com.magmaguy.magmacore.util.Logger;
import org.apache.commons.io.FileUtils;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Christmas hat as one item of the Java resource pack, {@code freeminecraftmodels:christmas_hat}, for vanilla mobs.
 *
 * <p>The item's model holds the whole hat at full size with its brim anchor (see {@link HatFit.Brim}) at the model's
 * centre, (8, 8, 8). A mob that draws its head slot wears the item there: the model's head display puts the brim on a
 * humanoid head, fitted with the rule models use. Any other mob wears it on an item display, which draws the model
 * untransformed with the brim anchor on the display's origin, and the display's own transformation places it.
 *
 * <p>Item model elements must lie within -16 to 32 pixels, so a replacement hat too large for that gets no item and a
 * warning instead.
 */
public final class HatItemModels {
    public static final String ITEM_ID = "christmas_hat";
    public static final String ITEM_MODEL = "freeminecraftmodels:" + ITEM_ID;

    /**
     * A head drawn in the head slot covers this span of the item model on every axis: the 8 pixel head, scaled into
     * item model pixels, centred on the model's centre.
     */
    private static final float HEAD_LOW = 1.6f, HEAD_HIGH = 14.4f;
    private static final float CENTRE = 8f;
    private static final float ELEMENT_MIN = -16f, ELEMENT_MAX = 32f;
    private static final float MAX_TRANSLATION = 80f, MAX_SCALE = 4f;
    /** A cube's from, to and pivot are 0.4 of their Blockbench size in a bone's model; see BoneBlueprint. */
    private static final float BONE_MODEL_SCALE = 0.4f;
    private static final float LEVEL_TOLERANCE = 1e-4f;
    /** The client draws a head slot item at 0.625 of its size on a model it draws at 0.9375, the player's and the villager's. */
    private static final double HEAD_ITEM_BLOCKS_PER_PIXEL = 0.625 / 16 * 0.9375;
    private static final Gson GSON = new Gson();

    /** Whether the last model generation wrote the hat item into the pack. */
    private static volatile boolean written;
    /** How far the written hat's highest point stands above the top of the head wearing it, in blocks. */
    private static volatile double headSlotRise;

    private HatItemModels() {
    }

    /** Whether the resource pack holds the hat item, so a mob can wear it. */
    static boolean written() {
        return written;
    }

    /** Records that this model generation wrote no hat item, as when the hats are switched off. */
    public static void forget() {
        written = false;
        headSlotRise = 0;
    }

    /**
     * How far the hat worn in a head slot stands above the top of that head, in blocks at the mob's normal size; 0
     * while the pack holds no hat. What rides above a hatted head, such as a nameplate, clears the hat from there.
     */
    static double headSlotRise() {
        return headSlotRise;
    }

    /**
     * Writes the hat's item and model under {@code assets}, the pack's freeminecraftmodels namespace folder. Writes
     * nothing when the hat model did not load, has no cubes or does not fit an item model.
     */
    public static void write(File assets, Collection<FileModelConverter> models) {
        written = false;
        headSlotRise = 0;
        FileModelConverter hat = null;
        for (FileModelConverter model : models) if (ChristmasHats.MODEL_ID.equals(model.getID())) hat = model;
        if (hat == null || hat.getSkeletonBlueprint() == null) return;
        HatFit.Brim brim = HatFit.brim(hat.getSkeletonBlueprint());
        if (brim == null) return;

        List<BoneBlueprint> bones = new ArrayList<>();
        for (BoneBlueprint root : hat.getSkeletonBlueprint().getMainModel()) collect(root, bones);
        List<Object> elements = new ArrayList<>();
        Vector3f shift = new Vector3f(CENTRE).sub(brim.anchor());
        for (BoneBlueprint bone : bones) {
            if (turned(bone)) {
                Logger.warn("The Christmas hat model " + ChristmasHats.MODEL_ID + " has a turned bone, "
                        + bone.getOriginalBoneName() + ", which an item model cannot hold, so vanilla mobs wear no hat.");
                return;
            }
            // The bone's model moves its cubes so they sit round (8, 8, 8); its model centre is that move plus
            // (8, 8, 8), in bone model pixels.
            Vector3f offset = bone.getModelCenter().mul(16f * BONE_MODEL_SCALE).sub(CENTRE, CENTRE, CENTRE);
            for (CubeBlueprint cube : bone.getCubeBlueprintChildren()) {
                Map<String, Object> element = element(cube, offset, shift);
                if (element == null) {
                    Logger.warn("The Christmas hat model " + ChristmasHats.MODEL_ID + " reaches past the -16 to 32"
                            + " pixels an item model allows around its brim, so vanilla mobs wear no hat.");
                    return;
                }
                elements.add(element);
            }
        }
        if (elements.isEmpty()) return;

        Map<String, Object> textures = new LinkedHashMap<>();
        for (ParsedTexture texture : hat.getParsedTextures()) {
            String filename = texture.getFilename();
            if (filename.endsWith(".png")) filename = filename.substring(0, filename.length() - 4);
            textures.put("" + texture.getId(), "freeminecraftmodels:entity/" + hat.getID() + "/" + filename);
        }

        Map<String, Object> display = new LinkedHashMap<>();
        Map<String, Object> head = headDisplay(brim);
        if (head != null) display.put("head", head);

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("textures", textures);
        model.put("elements", elements);
        model.put("display", display);

        Map<String, Object> itemModel = new LinkedHashMap<>();
        itemModel.put("type", "minecraft:model");
        itemModel.put("model", ITEM_MODEL);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("model", itemModel);

        try {
            FileUtils.writeStringToFile(new File(assets, "models/" + ITEM_ID + ".json"), GSON.toJson(model),
                    StandardCharsets.UTF_8);
            FileUtils.writeStringToFile(new File(assets, "items/" + ITEM_ID + ".json"), GSON.toJson(item),
                    StandardCharsets.UTF_8);
            written = true;
            headSlotRise = head == null ? 0 : rise(elements, head);
        } catch (IOException failure) {
            Logger.warn("Failed to write the Christmas hat item: " + failure.getMessage());
        }
    }

    /**
     * The hat's highest point above the top of the head, in blocks: the elements' top, taken through the head display
     * (which scales and moves about the model's centre), less {@link #HEAD_HIGH}.
     */
    private static double rise(List<Object> elements, Map<String, Object> head) {
        if (!(head.get("scale") instanceof List<?> scale) || !(head.get("translation") instanceof List<?> move)
                || !(scale.get(1) instanceof Number grow) || !(move.get(1) instanceof Number lift)) return 0;
        double top = Double.NEGATIVE_INFINITY;
        for (Object element : elements) if (element instanceof Map<?, ?> cube) top = Math.max(top, top(cube));
        if (top == Double.NEGATIVE_INFINITY) return 0;
        double worn = CENTRE + grow.doubleValue() * (top - CENTRE) + lift.doubleValue();
        return Math.max(0, (worn - HEAD_HIGH) * HEAD_ITEM_BLOCKS_PER_PIXEL);
    }

    /**
     * The highest point of an element, in item model pixels. An element turned about x or z is measured turned either
     * way, so the direction a positive angle turns cannot cut the hat short.
     */
    private static double top(Map<?, ?> element) {
        if (!(element.get("from") instanceof List<?> from) || !(element.get("to") instanceof List<?> to))
            return Double.NEGATIVE_INFINITY;
        double top = Math.max(number(from, 1), number(to, 1));
        if (!(element.get("rotation") instanceof Map<?, ?> turn) || !(turn.get("angle") instanceof Number angle)
                || !(turn.get("origin") instanceof List<?> origin)) return top;
        String axis = String.valueOf(turn.get("axis"));
        if (!axis.equals("x") && !axis.equals("z")) return top;
        int across = axis.equals("x") ? 2 : 0;
        double radians = Math.toRadians(angle.doubleValue());
        double cos = Math.cos(radians), sin = Math.abs(Math.sin(radians));
        double pivotY = number(origin, 1), pivotAcross = number(origin, across);
        for (List<?> y : List.of(from, to))
            for (List<?> side : List.of(from, to))
                top = Math.max(top, pivotY + (number(y, 1) - pivotY) * cos
                        + Math.abs(number(side, across) - pivotAcross) * sin);
        return top;
    }

    private static double number(List<?> point, int axis) {
        return point.size() > axis && point.get(axis) instanceof Number number ? number.doubleValue() : 0;
    }

    /** The bones that draw cubes, in the hat model's outline order. */
    private static void collect(BoneBlueprint bone, List<BoneBlueprint> bones) {
        if (bone.isNameTag() || bone.isMountPoint()) return;
        if (!bone.getCubeBlueprintChildren().isEmpty() && bone.isDisplayModel()) bones.add(bone);
        for (BoneBlueprint child : bone.getBoneBlueprintChildren()) collect(child, bones);
    }

    /** Whether the bone or one above it is turned at rest, which the bone's own model leaves to the bone. */
    private static boolean turned(BoneBlueprint bone) {
        for (BoneBlueprint at = bone; at != null; at = at.getParent())
            if (at.getBlueprintOriginalBoneRotation().lengthSquared() > LEVEL_TOLERANCE) return true;
        return false;
    }

    /**
     * A cube as a full size item model element, moved by {@code shift}. The element starts from the cube as its bone's
     * model has it, with faces, texture coordinates and rotation already converted, and undoes the bone model's scale
     * and offset. Null when the element reaches past what an item model allows.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> element(CubeBlueprint cube, Vector3f offset, Vector3f shift) {
        Map<String, Object> source = cube.getCubeJSON();
        Map<String, Object> element = new LinkedHashMap<>();
        for (String corner : List.of("from", "to")) {
            List<Double> point = fullSize(source.get(corner), offset, shift);
            if (point == null) return null;
            element.put(corner, point);
        }
        if (source.get("rotation") instanceof Map<?, ?> rotation) {
            List<Double> origin = fullSize(rotation.get("origin"), offset, shift);
            if (origin == null) return null;
            Map<String, Object> turn = new LinkedHashMap<>();
            turn.put("angle", rotation.get("angle"));
            turn.put("axis", rotation.get("axis"));
            turn.put("origin", origin);
            element.put("rotation", turn);
        }
        for (String key : List.of("shade", "shade_direction_override", "light_emission"))
            if (source.containsKey(key)) element.put(key, source.get(key));
        if (source.get("faces") instanceof Map<?, ?> faces) {
            Map<String, Object> copied = new LinkedHashMap<>();
            for (Map.Entry<?, ?> face : faces.entrySet()) {
                if (!(face.getValue() instanceof Map<?, ?> faceJson)) continue;
                Map<String, Object> copy = new LinkedHashMap<>();
                // The item has no tint source: its faces keep their texture's own colours.
                for (Map.Entry<?, ?> entry : faceJson.entrySet())
                    if (!"tintindex".equals(entry.getKey())) copy.put(String.valueOf(entry.getKey()), entry.getValue());
                copied.put(String.valueOf(face.getKey()), copy);
            }
            element.put("faces", copied);
        }
        return element;
    }

    /** A point of a bone's model in full size item model pixels; null when past what an item model allows. */
    private static List<Double> fullSize(Object value, Vector3f offset, Vector3f shift) {
        if (!(value instanceof List<?> list) || list.size() < 3) return null;
        List<Double> point = new ArrayList<>();
        for (int axis = 0; axis < 3; axis++) {
            if (!(list.get(axis) instanceof Number number)) return null;
            double full = (number.doubleValue() + offset.get(axis)) / BONE_MODEL_SCALE + shift.get(axis);
            full = Math.round(full * 10_000D) / 10_000D;
            if (full < ELEMENT_MIN || full > ELEMENT_MAX) return null;
            point.add(full);
        }
        return point;
    }

    /**
     * The head display: the hat fitted to a level head filling {@link #HEAD_LOW} to {@link #HEAD_HIGH}, then moved so
     * the brim anchor, the model's centre, lands where the fit stands it. The display translates, turns and scales
     * about the model's centre, so the translation alone carries the anchor there.
     */
    private static Map<String, Object> headDisplay(HatFit.Brim brim) {
        Vector3f low = new Vector3f(HEAD_LOW), high = new Vector3f(HEAD_HIGH);
        HatFit.Box skull = HatFit.Box.cube(low, high, new Quaternionf(), new Vector3f(CENTRE));
        HatFit.HeadShape head = new HatFit.HeadShape(List.of(skull), skull, new Quaternionf());
        HatFit.Placement placement = HatFit.place(head, brim, null);
        if (placement == null) return null;
        if (placement.rotation().lengthSquared() > LEVEL_TOLERANCE)
            Logger.warn("The Christmas hat fits a level head turned by " + placement.rotation()
                    + " radians; its head display leaves it unturned.");

        Vector3f translation = new Vector3f(placement.anchor()).sub(CENTRE, CENTRE, CENTRE);
        Map<String, Object> display = new LinkedHashMap<>();
        display.put("rotation", List.of(0D, 0D, 0D));
        display.put("translation", List.of(clamp(translation.x, MAX_TRANSLATION), clamp(translation.y, MAX_TRANSLATION),
                clamp(translation.z, MAX_TRANSLATION)));
        Vector3f scale = placement.scale();
        display.put("scale", List.of(clamp(scale.x, MAX_SCALE), clamp(scale.y, MAX_SCALE), clamp(scale.z, MAX_SCALE)));
        return display;
    }

    private static double clamp(float value, float limit) {
        double clamped = Math.max(-limit, Math.min(limit, value));
        return Math.round(clamped * 10_000D) / 10_000D;
    }
}
