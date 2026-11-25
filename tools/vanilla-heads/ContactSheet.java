package com.magmaguy.freeminecraftmodels.seasonal;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.entity.EntityType;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Dev tool, not shipped: fits the Christmas hat to every vanilla head with the plugin's own code
 * ({@link VanillaHeads#fit} and {@link HatFit}) and writes placements.json for contact-sheet.html, which draws every
 * head with its hat so each fit can be judged by eye.
 *
 * <p>It sits in the plugin's package to reach the package-private classes, and runs against the compiled plugin
 * (target/classes) and its Maven dependencies, without a server. From the FMM folder, in Git Bash:
 * <pre>
 * OUT="$TEMP/fmm-hat-sheet"; mkdir -p "$OUT"
 * export JAVA_HOME="C:/Program Files/Java/jdk-21.0.10"
 * mvn -q compile &amp;&amp; mvn -q dependency:build-classpath -Dmdep.outputFile="$OUT/cp.txt"
 * CP="target/classes;$(cat "$OUT/cp.txt")"
 * "$JAVA_HOME/bin/javac" -proc:none -cp "$CP" -d "$OUT/classes" tools/vanilla-heads/ContactSheet.java
 * "$JAVA_HOME/bin/java" -cp "$OUT/classes;$CP" com.magmaguy.freeminecraftmodels.seasonal.ContactSheet . "$OUT"
 * cp tools/vanilla-heads/contact-sheet.html "$OUT/"
 * </pre>
 * A third argument, a path to a copy of vanilla_heads.json, fits that copy instead.
 * Then serve $OUT over HTTP (the page fetches placements.json) and open contact-sheet.html; its header lists the
 * query parameters and a headless screenshot command.
 *
 * <p>The brim is measured the way {@link HatFit#brim} measures it (the hat cube with the largest unturned x by z
 * footprint, the lower one among equals; anchor at the middle of its bottom), reproduced here from the .bbmodel JSON
 * because HatFit.brim needs a parsed SkeletonBlueprint, which needs a running plugin.
 *
 * <p>Every point written is in the mob's model frame as drawn at rest: Blockbench pixels, y up, facing -z. A hat
 * point p goes to {@code anchor + R(rotation) (scale * (p - brim.anchor))} in the head's unturned frame, as
 * {@code BoneBlueprint.attachmentRoot} places it, and the head and its hat then turn by the rest rotation about the
 * head's pivot. Entries without a Bedrock object of their own are written once, as Java.
 */
public final class ContactSheet {
    private static final String HAT = "src/main/resources/models/fmm_default_seasonal/fmm_christmas_hat.bbmodel";
    private static final String TABLE = "src/main/resources/seasonal/vanilla_heads.json";

    private ContactSheet() {
    }

    public static void main(String[] args) throws Exception {
        Path fmm = Path.of(args.length > 0 ? args[0] : ".");
        Path out = Path.of(args.length > 1 ? args[1] : ".");
        // A third argument fits a copy of the table instead, for trying fit options before writing them into the tools.
        Path tablePath = args.length > 2 ? Path.of(args[2]) : fmm.resolve(TABLE);
        Files.createDirectories(out);

        List<HatFit.Box> hatCubes = hatCubes(fmm.resolve(HAT));
        HatFit.Brim brim = brim(hatCubes);
        if (brim == null) throw new IllegalStateException("The hat has no cubes.");

        Map<VanillaHeads.Key, List<VanillaHeads.Head>> fitted;
        try (InputStream stream = Files.newInputStream(tablePath)) {
            fitted = VanillaHeads.fit(stream, brim);
        }

        JsonObject table;
        try (Reader reader = Files.newBufferedReader(tablePath, StandardCharsets.UTF_8)) {
            table = JsonParser.parseReader(reader).getAsJsonObject();
        }

        JsonArray entries = new JsonArray();
        int missing = 0;
        for (JsonElement element : table.getAsJsonArray("entries")) {
            JsonObject entry = element.getAsJsonObject();
            String typeName = entry.get("type").getAsString(), headName = entry.get("head").getAsString();
            JsonElement variantJson = entry.get("variant");
            String variant = variantJson == null || variantJson.isJsonNull() ? null : variantJson.getAsString();
            boolean baby = entry.get("baby").getAsBoolean();
            VanillaHeads.Head head = null;
            try {
                List<VanillaHeads.Head> list = fitted.get(new VanillaHeads.Key(EntityType.valueOf(typeName), variant, baby));
                if (list != null) for (VanillaHeads.Head candidate : list)
                    if (candidate.name().equals(headName)) head = candidate;
            } catch (IllegalArgumentException unknown) {
                // A type this Spigot API lacks: drawn bare.
            }
            if (head == null) missing++;
            entries.add(tile(entry, entry, typeName, variant, baby, headName, "java",
                    head == null ? null : head.java(), brim, hatCubes));
            if (entry.has("bedrock"))
                entries.add(tile(entry, entry.getAsJsonObject("bedrock"), typeName, variant, baby, headName, "bedrock",
                        head == null ? null : head.bedrock(), brim, hatCubes));
        }

        JsonObject root = new JsonObject();
        root.addProperty("minecraft", table.get("minecraft").getAsString());
        root.addProperty("bedrock", table.get("bedrock").getAsString());
        JsonObject brimJson = new JsonObject();
        brimJson.add("anchor", array(brim.anchor()));
        brimJson.addProperty("width", brim.width());
        brimJson.addProperty("depth", brim.depth());
        brimJson.addProperty("height", brim.height());
        root.add("brim", brimJson);
        root.add("entries", entries);
        Gson gson = new GsonBuilder().disableHtmlEscaping().create();
        Files.writeString(out.resolve("placements.json"), gson.toJson(root), StandardCharsets.UTF_8);
        System.out.println("Wrote " + entries.size() + " tiles to " + out.resolve("placements.json").toAbsolutePath()
                + (missing > 0 ? "; " + missing + " table rows have no fitted hat" : ""));
    }

    /** One tile: a head as one client draws it and the hat fitted to it, in the mob's model frame at rest. */
    private static JsonObject tile(JsonObject entry, JsonObject numbers, String type, String variant, boolean baby,
                                   String headName, String edition, HatFit.Placement placement, HatFit.Brim brim,
                                   List<HatFit.Box> hatCubes) {
        Vector3f pivot = vector(numbers.getAsJsonArray("pivot"));
        Quaternionf rest = quaternion(numbers.getAsJsonArray("restRotation"));

        JsonObject tile = new JsonObject();
        tile.addProperty("type", type);
        tile.addProperty("variant", variant);
        tile.addProperty("baby", baby);
        tile.addProperty("head", headName);
        tile.addProperty("edition", edition);
        tile.add("pivot", array(pivot));
        tile.add("rest", array(rest));

        // The head's cubes, built and turned exactly as VanillaHeads.Pose builds them, and its skull as it picks it:
        // the table's "skull" index, else the largest of the head's own cubes that are not "open".
        List<Integer> open = new ArrayList<>();
        if (numbers.has("open")) for (JsonElement index : numbers.getAsJsonArray("open")) open.add(index.getAsInt());
        List<HatFit.Box> cubes = new ArrayList<>(), fitted = new ArrayList<>(), own = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        for (JsonElement element : numbers.getAsJsonArray("cubes")) {
            JsonObject cube = element.getAsJsonObject();
            Vector3f from = vector(cube.getAsJsonArray("from")), to = vector(cube.getAsJsonArray("to"));
            HatFit.Box box = HatFit.Box.cube(new Vector3f(from).min(to), new Vector3f(from).max(to),
                    quaternion(cube.getAsJsonArray("rotation")), vector(cube.getAsJsonArray("pivot")));
            parts.add(cube.get("part").getAsString());
            if (!open.contains(cubes.size())) {
                fitted.add(box);
                if (headName.equalsIgnoreCase(cube.get("part").getAsString())) own.add(box);
            }
            cubes.add(box);
        }
        HatFit.Box skull = numbers.has("skull") ? cubes.get(numbers.get("skull").getAsInt())
                : HatFit.largest(own.isEmpty() ? fitted : own);
        JsonObject options = new JsonObject();
        for (String option : new String[]{"skull", "open", "support", "carry"})
            if (numbers.has(option)) options.add(option, numbers.get(option));
        tile.add("options", options);
        JsonArray headJson = new JsonArray();
        for (int index = 0; index < cubes.size(); index++) {
            JsonObject cube = new JsonObject();
            cube.addProperty("part", parts.get(index));
            cube.addProperty("own", headName.equalsIgnoreCase(parts.get(index)));
            cube.addProperty("open", open.contains(index));
            cube.addProperty("skull", cubes.get(index) == skull);
            cube.add("corners", corners(cubes.get(index).corners(), pivot, rest));
            headJson.add(cube);
        }
        tile.add("cubes", headJson);
        if (placement == null) return tile;

        JsonObject placementJson = new JsonObject();
        placementJson.add("anchor", array(placement.anchor()));
        placementJson.add("rotation", array(placement.rotation()));
        placementJson.add("scale", array(placement.scale()));
        tile.add("placement", placementJson);

        Vector3f angles = placement.rotation();
        Quaternionf turn = new Quaternionf().rotationZYX(angles.z, angles.y, angles.x);
        JsonArray hatJson = new JsonArray();
        List<Vector3f> brimCorners = null;
        for (int index = 0; index < hatCubes.size(); index++) {
            List<Vector3f> placed = new ArrayList<>();
            for (Vector3f corner : hatCubes.get(index).corners())
                placed.add(turn.transform(corner.sub(brim.anchor()).mul(placement.scale())).add(placement.anchor()));
            if (index == 0) brimCorners = placed;
            JsonObject cube = new JsonObject();
            cube.addProperty("index", index);
            cube.addProperty("role", index == 0 ? "brim" : index == hatCubes.size() - 1 ? "pom" : "hat");
            cube.add("corners", corners(placed, pivot, rest));
            hatJson.add(cube);
        }
        tile.add("hat", hatJson);

        // Numbers to read beside the picture, along the hat's own up and across, in the head's unturned frame:
        // how far the brim's underside lies below the skull's top, and how much wider the brim is than the skull.
        Vector3f up = turn.transform(new Vector3f(0, 1, 0)), across = turn.transform(new Vector3f(1, 0, 0));
        float skullTop = Float.NEGATIVE_INFINITY, skullLeft = Float.POSITIVE_INFINITY, skullRight = Float.NEGATIVE_INFINITY;
        if (skull != null) for (Vector3f corner : skull.corners()) {
            skullTop = Math.max(skullTop, corner.dot(up));
            skullLeft = Math.min(skullLeft, corner.dot(across));
            skullRight = Math.max(skullRight, corner.dot(across));
        }
        float brimBottom = Float.POSITIVE_INFINITY;
        if (brimCorners != null) for (Vector3f corner : brimCorners) brimBottom = Math.min(brimBottom, corner.dot(up));
        JsonObject metrics = new JsonObject();
        metrics.addProperty("sinkBelowSkullTop", round(skullTop - brimBottom));
        metrics.addProperty("brimHeight", round(brim.height() * placement.scale().y));
        metrics.addProperty("brimOverSkullWidth", round(brim.width() * placement.scale().x / (skullRight - skullLeft)));
        tile.add("metrics", metrics);
        return tile;
    }

    /** The hat's cubes as HatFit reads a bone's cubes: unturned box, inflation added, turned about its origin. */
    private static List<HatFit.Box> hatCubes(Path file) throws Exception {
        JsonObject model;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            model = JsonParser.parseReader(reader).getAsJsonObject();
        }
        List<HatFit.Box> boxes = new ArrayList<>();
        for (JsonElement element : model.getAsJsonArray("elements")) {
            JsonObject json = element.getAsJsonObject();
            Vector3f from = vector(json.getAsJsonArray("from")), to = vector(json.getAsJsonArray("to"));
            float inflate = json.has("inflate") ? json.get("inflate").getAsFloat() : 0;
            Vector3f low = new Vector3f(from).min(to).sub(inflate, inflate, inflate);
            Vector3f high = new Vector3f(from).max(to).add(inflate, inflate, inflate);
            Vector3f angles = json.has("rotation") ? vector(json.getAsJsonArray("rotation")) : null;
            Vector3f origin = json.has("origin") ? vector(json.getAsJsonArray("origin")) : new Vector3f();
            Quaternionf rotation = angles == null ? new Quaternionf() : new Quaternionf().rotationZYX(
                    (float) Math.toRadians(angles.z), (float) Math.toRadians(angles.y), (float) Math.toRadians(angles.x));
            boxes.add(HatFit.Box.cube(low, high, rotation, origin));
        }
        return boxes;
    }

    /** HatFit.brim's rule on a list of cubes: the largest x by z footprint, the lower one among equals. */
    private static HatFit.Brim brim(List<HatFit.Box> boxes) {
        HatFit.Box widest = null;
        for (HatFit.Box box : boxes)
            if (widest == null || box.footprint() > widest.footprint()
                    || box.footprint() == widest.footprint() && box.low().y < widest.low().y) widest = box;
        if (widest == null || widest.size(0) <= 0 || widest.size(2) <= 0) return null;
        Vector3f anchor = new Vector3f((widest.low().x + widest.high().x) / 2, widest.low().y,
                (widest.low().z + widest.high().z) / 2);
        return new HatFit.Brim(anchor, widest.size(0), widest.size(2), Math.max(widest.size(1), 0));
    }

    /** Eight corners turned by the rest rotation about the pivot, in Box.corners order (bit 0 x, bit 1 y, bit 2 z). */
    private static JsonArray corners(List<Vector3f> corners, Vector3f pivot, Quaternionf rest) {
        JsonArray array = new JsonArray();
        for (Vector3f corner : corners)
            array.add(array(rest.transform(new Vector3f(corner).sub(pivot)).add(pivot)));
        return array;
    }

    private static JsonArray array(Vector3f vector) {
        JsonArray array = new JsonArray();
        array.add(round(vector.x));
        array.add(round(vector.y));
        array.add(round(vector.z));
        return array;
    }

    private static JsonArray array(Quaternionf quaternion) {
        JsonArray array = new JsonArray();
        array.add(round(quaternion.x));
        array.add(round(quaternion.y));
        array.add(round(quaternion.z));
        array.add(round(quaternion.w));
        return array;
    }

    private static float round(float value) {
        return Math.round(value * 1000f) / 1000f;
    }

    private static Vector3f vector(JsonArray array) {
        return new Vector3f(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat());
    }

    private static Quaternionf quaternion(JsonArray array) {
        return new Quaternionf(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat(),
                array.get(3).getAsFloat()).normalize();
    }
}
