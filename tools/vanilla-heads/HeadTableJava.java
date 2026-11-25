import net.minecraft.SharedConstants;
import net.minecraft.client.model.geom.LayerDefinitions;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Dev tool, not shipped: reads every vanilla mob's head out of the Minecraft client's model layers and writes the
 * table FreeMinecraftModels fits Christmas hats with (src/main/resources/seasonal/vanilla_heads.json).
 *
 * <p>Everything it writes is in Blockbench pixels and axes (y up, facing -z, feet at y = 0), the frame HatFit works in.
 *
 * <p>Run it with JDK 25 from a scratch directory (the client writes a logs/ folder there). The classpath is the
 * unobfuscated client jar, ~/.gradle/caches/fabric-loom/26.3/minecraft-client.jar, plus every non-native library
 * listed in mojang_minecraft_info.json next to it, found in .minecraft/libraries or the Gradle module cache:
 * <pre>
 * javac -cp "$CP" -d . HeadTableJava.java
 * java -cp "$CP;." HeadTableJava &lt;FMM&gt;/src/main/resources/seasonal/vanilla_heads.json
 * </pre>
 * The last line it prints must say every layer with a head is mapped or skipped. After a Minecraft update: fix any
 * UNMAPPED layer in MAP or SKIPS, compare the Spigot living entity types with MAP, recheck renderers for a fixed
 * PoseStack.scale (RENDERER_SCALE) and a CustomHeadLayer (HEAD_SLOT), recheck the cow/pig/chicken variant "model"
 * keys, and commit the regenerated JSON with the tool. This tool rewrites the whole file and drops the "bedrock"
 * objects, so run HeadTableBedrock after it every time. After a Minecraft update, also recheck FIT (the cube a "skull"
 * or "open" option names must still be the right one) and DROP, and look at the hats again with ContactSheet. A local README.md next to this file (untracked, like all
 * documentation in this repository) has the classpath script and the full list of skips with reasons.
 */
public final class HeadTableJava {

    /** Java model space puts the feet at y = 24 px; LivingEntityRenderer translates by -1.501 blocks, so 24.016 px. */
    private static final float FEET = 1.501f * 16f;

    // ------------------------------------------------------------------------------------------------------------
    // Which layer each Bukkit entity type draws with. Hand-written from EntityRenderers and each renderer's
    // constructor (javap). babyLayer == adultLayer: the renderer draws babies with the adult model at full size.
    // babyLayer == null: no baby exists, or the baby model has no part named "head" (no hat on the baby).
    // head is the model part the hat sits on, "head" except for the wither's three heads.
    // ------------------------------------------------------------------------------------------------------------
    private record Row(String type, String variant, String adultLayer, String babyLayer, float babyScale, String head) {
    }

    private static final List<Row> MAP = new ArrayList<>();

    private static void row(String type, String variant, String adult, String baby) {
        MAP.add(new Row(type, variant, adult, baby, 1f, "head"));
    }

    private static void head(String type, String head, String adult) {
        MAP.add(new Row(type, null, adult, null, 1f, head));
    }

    private static void row(String type, String adult, String baby) {
        row(type, null, adult, baby);
    }

    static {
        row("ALLAY", "allay", null);
        row("ARMADILLO", "armadillo", "armadillo_baby");
        row("AXOLOTL", "axolotl", "axolotl_baby");
        row("BAT", "bat", null);
        row("BLAZE", "blaze", null);
        row("BOGGED", "bogged", null);
        row("BREEZE", "breeze", null);
        row("CAMEL", "camel", "camel_baby");
        row("CAMEL_HUSK", "camel", "camel");            // CamelHuskRenderer bakes CAMEL only
        row("CAT", "cat", "cat_baby");
        row("CAVE_SPIDER", "cave_spider", null);
        // Chicken: ChickenVariant model NORMAL (temperate, warm) or COLD; CHICKEN_BABY has no head part.
        row("CHICKEN", "temperate", "chicken", null);
        row("CHICKEN", "warm", "chicken", null);
        row("CHICKEN", "cold", "cold_chicken", null);
        row("COD", "cod", null);
        row("COPPER_GOLEM", "copper_golem", null);
        // Cow: CowVariant model NORMAL (temperate), WARM, COLD, each with its own baby.
        row("COW", "temperate", "cow", "cow_baby");
        row("COW", "warm", "warm_cow", "warm_cow_baby");
        row("COW", "cold", "cold_cow", "cold_cow_baby");
        row("CREAKING", "creaking", null);
        row("CREEPER", "creeper", null);
        row("DOLPHIN", "dolphin", "dolphin_baby");
        row("DONKEY", "donkey", "donkey_baby");
        row("DROWNED", "drowned", "drowned_baby");
        row("ELDER_GUARDIAN", "elder_guardian", null);
        row("ENDERMAN", "enderman", null);
        row("EVOKER", "evoker", null);
        row("FOX", "fox", "fox_baby");
        row("FROG", "frog", "frog");                    // FrogRenderer bakes FROG only
        row("GIANT", "giant", null);
        row("GOAT", "goat", "goat_baby");
        row("GUARDIAN", "guardian", null);
        row("HOGLIN", "hoglin", "hoglin_baby");
        row("HORSE", "horse", "horse_baby");
        row("HUSK", "husk", "husk_baby");
        row("ILLUSIONER", "illusioner", null);
        row("IRON_GOLEM", "iron_golem", null);
        row("LLAMA", "llama", "llama_baby");
        row("MOOSHROOM", "mooshroom", "mooshroom_baby");
        row("MULE", "mule", "mule_baby");
        row("OCELOT", "ocelot", "ocelot_baby");
        row("PANDA", "panda", "panda_baby");
        row("PARCHED", "parched", null);
        row("PARROT", "parrot", "parrot");              // ParrotRenderer bakes PARROT only
        // Pig: PigVariant model NORMAL (temperate, warm) or COLD; every pig baby uses PIG_BABY.
        row("PIG", "temperate", "pig", "pig_baby");
        row("PIG", "warm", "pig", "pig_baby");
        row("PIG", "cold", "cold_pig", "pig_baby");
        row("PIGLIN", "piglin", "piglin_baby");
        row("PIGLIN_BRUTE", "piglin_brute", "piglin_brute"); // PiglinRenderer gets PIGLIN_BRUTE for both models
        row("PILLAGER", "pillager", null);
        row("POLAR_BEAR", "polar_bear", "polar_bear_baby");
        row("RABBIT", "rabbit", "rabbit_baby");
        row("RAVAGER", "ravager", null);
        // Salmon: Salmon.Variant SMALL, MEDIUM, LARGE pick three models; salmon are never babies.
        row("SALMON", "small", "salmon_small", null);
        row("SALMON", "medium", "salmon", null);
        row("SALMON", "large", "salmon_large", null);
        row("SHEEP", "sheep", "sheep_baby");
        row("SKELETON", "skeleton", null);
        row("SKELETON_HORSE", "skeleton_horse", "skeleton_horse_baby");
        row("SNIFFER", "sniffer", "sniffer_baby");
        row("SNOW_GOLEM", "snow_golem", null);
        row("SPIDER", "spider", null);
        row("STRAY", "stray", null);
        row("TRADER_LLAMA", "trader_llama", "trader_llama_baby");
        row("TURTLE", "turtle", "turtle_baby");
        row("VEX", "vex", null);
        row("VILLAGER", "villager", "villager_baby");
        row("VINDICATOR", "vindicator", null);
        row("WANDERING_TRADER", "wandering_trader", "wandering_trader"); // bakes WANDERING_TRADER only
        row("WARDEN", "warden", null);
        row("WITCH", "witch", null);
        // The wither has no part named head: one entry per skull, each wearing its own hat.
        head("WITHER", "center_head", "wither");
        head("WITHER", "left_head", "wither");
        head("WITHER", "right_head", "wither");
        row("WITHER_SKELETON", "wither_skeleton", null);
        row("WOLF", "wolf", "wolf_baby");
        row("ZOGLIN", "zoglin", "zoglin_baby");
        row("ZOMBIE", "zombie", "zombie_baby");
        row("ZOMBIE_HORSE", "zombie_horse", "zombie_horse_baby");
        row("ZOMBIE_VILLAGER", "zombie_villager", "zombie_villager_baby");
        row("ZOMBIFIED_PIGLIN", "zombified_piglin", "zombified_piglin_baby");
    }

    /**
     * Fixed scales a renderer applies in scale() on top of the model layer. In 26.3 the fixed sizes (giant 6, elder
     * guardian 2.35, cave spider 0.7, every baby) are baked into the layers by MeshTransformer, so the layers already
     * carry them. The wither is the exception: WitherBossRenderer.scale draws it at 2, shrinking to 1.5 only while it
     * charges up after spawning. Scales that change per entity (creeper swelling, phantom size, slime size, the SCALE
     * attribute) are left to runtime.
     */
    private static final Map<String, Float> RENDERER_SCALE = Map.of("WITHER", 2f);

    /** Types drawn with a CustomHeadLayer, so a helmet item or a mob head can sit on the head. */
    private static final Set<String> HEAD_SLOT = Set.of(
            // HumanoidMobRenderer and subclasses
            "ZOMBIE", "HUSK", "DROWNED", "SKELETON", "STRAY", "BOGGED", "PARCHED", "WITHER_SKELETON",
            "PIGLIN", "PIGLIN_BRUTE", "ZOMBIFIED_PIGLIN", "ZOMBIE_VILLAGER",
            // IllagerRenderer subclasses
            "EVOKER", "ILLUSIONER", "PILLAGER", "VINDICATOR",
            // their own CustomHeadLayer
            "VILLAGER", "WANDERING_TRADER", "COPPER_GOLEM");

    /** Layers with a "head" part that are deliberately not mapped, by pattern on the layer id, with the reason. */
    private static final Map<String, String> SKIPS = new LinkedHashMap<>();

    static {
        SKIPS.put(".*#(boots|chestplate|helmet|leggings)", "armor layer");
        SKIPS.put(".*#(outer|armor|saddle|decor|collar|wool|wool_undercoat|eyes|wind|heart|bioluminescent|pulsating_spots|tendrils|cape|ears)",
                "overlay layer drawn over the main model");
        SKIPS.put("minecraft:(horse_armor|undead_horse_armor|wolf_armor)#main", "armor layer");
        SKIPS.put("minecraft:(creeper_head|piglin_head|player_head|skeleton_skull|wither_skeleton_skull|zombie_head|dragon_skull)#main",
                "skull block or item");
        SKIPS.put("minecraft:wither_skull#main", "projectile");
        SKIPS.put("minecraft:(armor_stand|armor_stand_small)#main", "armor stand, not a mob");
        SKIPS.put("minecraft:(player|player_slim)#main", "players and mannequins (AvatarRenderer)");
        SKIPS.put("minecraft:copper_golem_(running|sitting|star)#main", "copper golem statue block poses");
        SKIPS.put("minecraft:(villager|villager_baby|zombie_villager|zombie_villager_baby)_no_hat#main",
                "same geometry as the main layer, used when the profession hides the hat");
        SKIPS.put("minecraft:ender_dragon#main", "head is placed by the neck chain each frame, not by a rest pose");
        SKIPS.put("minecraft:shulker#main", "head sits inside the shell");
        SKIPS.put("minecraft:phantom#main", "renderer scale depends on the phantom's size");
    }

    /**
     * Where HatFit's rule fits a vanilla head badly, an entry can correct it, each written to the JSON only when set
     * and read by VanillaHeads (look at the result with ContactSheet):
     * <ul>
     * <li>skull: the cube that is the skull, as "part#n", the n-th cube (from 0) of that part, written as the cube's
     * index; the rule picks the head's largest cube.</li>
     * <li>open: cubes whose top is see-through, in the same form, written as indices; they carry nothing and the hat
     * is fitted without them.</li>
     * <li>support: the share of the hat that must be carried where it rests, in place of HatFit's 0.55. Lower lifts
     * the hat on a steep head, where an upright hat otherwise sinks into the ridge.</li>
     * <li>carry: the share of the largest section a cube needs to carry the hat, in place of HatFit's 0.15.</li>
     * <li>lean: how many degrees from level a skull face may tilt and still turn the hat with it, in place of
     * HatFit's 35, so the hat follows a steep head instead of standing upright on it. Java only: Bedrock hats stand
     * level, so VanillaHeads fits them upright whatever this says, and HeadTableBedrock has no such option.</li>
     * </ul>
     * HeadTableBedrock has the same options for the "bedrock" objects; an entry without one uses these on Bedrock too.
     */
    private record Fit(String skull, List<String> open, Float support, Float carry, Float lean) {
        Fit(String skull, List<String> open, Float support, Float carry) {
            this(skull, open, support, carry, null);
        }
    }

    private static final Map<String, Fit> FIT = new LinkedHashMap<>();
    private static final Set<String> FITTED = new TreeSet<>();

    private static void fit(String type, boolean baby, Fit fit) {
        FIT.put(type + "/null/" + baby + "/head", fit);
    }

    static {
        // The camel's head part holds the neck block (7x8x19), the upright head (7x14x7) and the snout: the largest
        // cube is the neck, so the hat sat on it with the head up through it. CAMEL_HUSK draws both ages with this
        // layer. The camel baby's largest cube is already its upright head.
        fit("CAMEL", false, new Fit("head#1", List.of(), null, null));
        fit("CAMEL_HUSK", false, new Fit("head#1", List.of(), null, null));
        fit("CAMEL_HUSK", true, new Fit("head#1", List.of(), null, null));
        // The goat's head part holds the ears and a flat beard; its skull is the nose child part, a 5x7x10 box turned
        // 55 degrees. Standing upright on that ridge, the hat sank 1.8 brim heights into it at the usual support.
        // Frost (2026-11-25) wants the hat to follow the neck: lean 40 lets it lie on the back of the skull, whose
        // face tilts 35 degrees back, just past HatFit's 35.
        fit("GOAT", false, new Fit("nose#0", List.of(), 0.15f, null, 40f));
        // Heads turned 50 degrees at rest: the upright hat sank 1.8 brim heights into the ridge. Below 0.31 the brim
        // shrinks to 0.78 of the head's width (the section under it no longer holds its middle), so this is the
        // lowest share that keeps the brim 12% wider than the head. An upright hat still floated over the back of
        // the head with its tip over the face (Frost, 2026-11-25), so lean 45 lays it on the back of the skull,
        // tilted 40 degrees back with the neck, as on the goat.
        fit("HOGLIN", false, new Fit(null, List.of(), 0.35f, null, 45f));
        fit("HOGLIN", true, new Fit(null, List.of(), 0.35f, null, 45f));
        fit("ZOGLIN", false, new Fit(null, List.of(), 0.35f, null, 45f));
        fit("ZOGLIN", true, new Fit(null, List.of(), 0.35f, null, 45f));
        // The baby armadillo's head is turned 42 degrees: an upright hat sank 2 brim heights into the ridge.
        fit("ARMADILLO", true, new Fit(null, List.of(), 0.15f, null));
        // The frog's eyes (3x2x3 each) were too small to carry the hat, which swallowed them; carried by the eyes, it
        // sits on top of them and leaves their lower half showing.
        fit("FROG", false, new Fit(null, List.of(), 0.2f, 0.1f));
        fit("FROG", true, new Fit(null, List.of(), 0.2f, 0.1f));
        // The creaking's 6x3x6 cube on top of its head is a ring of twigs: its top and bottom faces are see-through
        // in creaking.png, so the hat rests on the head inside the ring instead of floating on it.
        fit("CREAKING", false, new Fit(null, List.of("head#1"), null, null));
    }

    /** Parts left out of a type's head, as "TYPE/part". A part named here is skipped with its children. */
    private static final Set<String> DROP = Set.of(
            // The witch's hat keeps VillagerModel's hat_rim as a child (PartDefinition.addOrReplaceChild keeps the
            // replaced part's children), but witch.png draws none of it, so the invisible plane must not carry the hat.
            "WITCH/hat_rim");

    // ------------------------------------------------------------------------------------------------------------

    private static Field CUBES;
    private static Field CHILDREN;
    private static Field POLYGONS_VERTICES;
    private static Field VX, VY, VZ;

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: HeadTableJava <output vanilla_heads.json>");
            System.exit(2);
        }
        SharedConstants.tryDetectVersion();
        String version = SharedConstants.getCurrentVersion().name();
        reflect();

        Map<String, ModelPart> layers = new TreeMap<>();
        for (Map.Entry<ModelLayerLocation, LayerDefinition> e : LayerDefinitions.createRoots().entrySet())
            layers.put(e.getKey().toString(), e.getValue().bakeRoot());

        List<Entry> entries = new ArrayList<>();
        Set<String> used = new TreeSet<>();
        for (Row row : MAP) {
            entries.add(build(row, false, row.adultLayer(), 1f, layers, used));
            if (row.babyLayer() != null)
                entries.add(build(row, true, row.babyLayer(), row.babyScale(), layers, used));
        }
        for (String key : FIT.keySet())
            if (!FITTED.contains(key)) throw new IllegalStateException("FIT row " + key + " matches no entry");
        entries.sort(Comparator.comparing((Entry e) -> e.type)
                .thenComparing(e -> e.variant == null ? "" : "1" + e.variant)
                .thenComparing(e -> e.baby)
                .thenComparing(e -> e.head));

        Files.writeString(Path.of(args[0]), json(version, entries), StandardCharsets.UTF_8);

        System.out.println("Minecraft " + version + ": " + entries.size() + " entries, "
                + MAP.stream().map(Row::type).distinct().count() + " entity types -> " + args[0]);
        int unexplained = 0;
        for (Map.Entry<String, ModelPart> layer : layers.entrySet()) {
            if (used.contains(layer.getKey()) || findHead(layer.getValue(), "head") == null) continue;
            String reason = null;
            for (Map.Entry<String, String> skip : SKIPS.entrySet())
                if (layer.getKey().matches(skip.getKey())) {
                    reason = skip.getValue();
                    break;
                }
            if (reason == null) unexplained++;
            System.out.println((reason == null ? "  UNMAPPED " : "  skipped  ") + layer.getKey()
                    + (reason == null ? "" : "  (" + reason + ")"));
        }
        System.out.println(unexplained == 0 ? "Every layer with a head is mapped or skipped on purpose."
                : unexplained + " layer(s) with a head are neither mapped nor skipped: map them or add a skip.");
    }

    // ------------------------------------------------------------------------------------------------------------

    private record Cube(String part, float[] from, float[] to, float[] rotation, float[] pivot) {
    }

    private static final class Entry {
        String type, variant, layer, head;
        boolean baby;
        float[] pivot, rest;
        List<Cube> cubes = new ArrayList<>();
        float rendererScale, babyScale;
        boolean headSlot;
        Integer skull;
        List<Integer> open = new ArrayList<>();
        Float support, carry, lean;
    }

    private static Entry build(Row row, boolean baby, String layerName, float babyScale,
                               Map<String, ModelPart> layers, Set<String> used) {
        String id = "minecraft:" + layerName + "#main";
        ModelPart root = layers.get(id);
        if (root == null) throw new IllegalStateException(row.type() + ": no layer " + id);
        List<ModelPart> chain = findHead(root, row.head());
        if (chain == null) throw new IllegalStateException(row.type() + ": " + id + " has no part named " + row.head());
        used.add(id);

        // Pose of the head in Java model space (pixels, y down), its rest rotation and its accumulated scale.
        Matrix4f headPose = new Matrix4f();
        Quaternionf rest = new Quaternionf();
        float scale = 1f;
        for (ModelPart part : chain) {
            apply(headPose, part);
            rest.mul(rotation(part));
            scale *= uniformScale(part, id);
        }
        Vector3f pivot = headPose.transformPosition(new Vector3f());
        Quaternionf unrest = new Quaternionf(rest).conjugate();

        Entry entry = new Entry();
        entry.type = row.type();
        entry.variant = row.variant();
        entry.baby = baby;
        entry.layer = id;
        entry.head = row.head();
        entry.pivot = toBlockbench(pivot);
        entry.rest = toBlockbench(rest);
        entry.rendererScale = RENDERER_SCALE.getOrDefault(row.type(), 1f);
        entry.babyScale = baby ? babyScale : 1f;
        // A baby's head is smaller than the 8 pixel head the head slot item is drawn for, and the client draws that
        // item the same size on a baby (26.3; Frost 2026-11-25), so babies wear the hat on an item display instead.
        entry.headSlot = HEAD_SLOT.contains(row.type()) && !baby;

        ModelPart head = chain.get(chain.size() - 1);
        collect(entry, row.head(), head, headPose, new Quaternionf(), scale, pivot, unrest, true);
        if (entry.cubes.isEmpty()) throw new IllegalStateException(row.type() + ": " + id + " head has no cubes");
        String fitKey = row.type() + "/" + row.variant() + "/" + baby + "/" + row.head();
        Fit fit = FIT.get(fitKey);
        if (fit != null) {
            FITTED.add(fitKey);
            if (fit.skull() != null) entry.skull = cubeIndex(entry, fit.skull());
            for (String cube : fit.open()) entry.open.add(cubeIndex(entry, cube));
            entry.support = fit.support();
            entry.carry = fit.carry();
            entry.lean = fit.lean();
        }
        return entry;
    }

    /** The index in the entry's cubes of "part#n", the n-th cube of that part. */
    private static int cubeIndex(Entry entry, String cube) {
        String part = cube.substring(0, cube.indexOf('#'));
        int wanted = Integer.parseInt(cube.substring(cube.indexOf('#') + 1));
        for (int index = 0, seen = 0; index < entry.cubes.size(); index++)
            if (entry.cubes.get(index).part().equals(part) && seen++ == wanted) return index;
        throw new IllegalStateException(entry.type + (entry.baby ? " baby" : "") + ": no cube " + cube + " in " + entry.layer);
    }

    /**
     * Adds the cubes of {@code part} and its children. {@code pose} is the part's full pose in Java model space,
     * {@code relative} its rotation relative to the head, {@code scale} its accumulated uniform scale.
     */
    private static void collect(Entry entry, String name, ModelPart part, Matrix4f pose, Quaternionf relative,
                                float scale, Vector3f headPivot, Quaternionf unrest, boolean isHead) {
        // The part's origin with the head's rest rotation taken off, about the head pivot.
        Vector3f origin = pose.transformPosition(new Vector3f()).sub(headPivot);
        unrest.transform(origin).add(headPivot);
        float[] partPivot = isHead ? toBlockbench(headPivot) : toBlockbench(origin);
        float[] partRotation = isHead ? new float[]{0, 0, 0, 1} : toBlockbench(relative);

        for (Object cube : cubes(part)) {
            float[] box = extent(cube);
            // Axis-aligned in the part's own frame: origin + scale * corner, then into Blockbench space.
            float[] a = toBlockbench(new Vector3f(box[0], box[1], box[2]).mul(scale).add(origin));
            float[] b = toBlockbench(new Vector3f(box[3], box[4], box[5]).mul(scale).add(origin));
            float[] from = {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2])};
            float[] to = {Math.max(a[0], b[0]), Math.max(a[1], b[1]), Math.max(a[2], b[2])};
            entry.cubes.add(new Cube(name, from, to, partRotation, partPivot));
        }
        for (Map.Entry<String, ModelPart> child : children(part).entrySet()) {
            if (DROP.contains(entry.type + "/" + child.getKey())) continue;
            ModelPart c = child.getValue();
            Matrix4f childPose = new Matrix4f(pose);
            apply(childPose, c);
            Quaternionf childRelative = new Quaternionf(relative).mul(rotation(c));
            collect(entry, child.getKey(), c, childPose, childRelative, scale * uniformScale(c, entry.layer),
                    headPivot, unrest, false);
        }
    }

    /** The path from the root to the first part with this name, breadth first; null when there is none. */
    private static List<ModelPart> findHead(ModelPart root, String name) {
        List<List<ModelPart>> queue = new ArrayList<>();
        queue.add(List.of(root));
        while (!queue.isEmpty()) {
            List<ModelPart> path = queue.remove(0);
            for (Map.Entry<String, ModelPart> child : children(path.get(path.size() - 1)).entrySet()) {
                List<ModelPart> next = new ArrayList<>(path);
                next.add(child.getValue());
                if (child.getKey().equals(name)) return next;
                queue.add(next);
            }
        }
        return null;
    }

    /** ModelPart.translateAndRotate in pixels: translate, rotate ZYX, scale. */
    private static void apply(Matrix4f pose, ModelPart part) {
        pose.translate(part.x, part.y, part.z);
        pose.rotate(rotation(part));
        if (part.xScale != 1f || part.yScale != 1f || part.zScale != 1f)
            pose.scale(part.xScale, part.yScale, part.zScale);
    }

    private static Quaternionf rotation(ModelPart part) {
        return new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
    }

    private static float uniformScale(ModelPart part, String layer) {
        if (Math.abs(part.xScale - part.yScale) > 1e-5f || Math.abs(part.xScale - part.zScale) > 1e-5f)
            throw new IllegalStateException(layer + ": non-uniform part scale " + part.xScale + "," + part.yScale
                    + "," + part.zScale + " is not supported");
        return part.xScale;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Java model space -> Blockbench space. Java: y down, feet at 24.016, model faces -z before LivingEntityRenderer
    // flips it with scale(-1, -1, 1). Blockbench: y up, feet at 0, facing -z. C = diag(-1, -1, 1) is a half turn
    // about z, so a rotation R becomes C R C: the quaternion's x and y change sign.
    // ------------------------------------------------------------------------------------------------------------

    private static float[] toBlockbench(Vector3f p) {
        return new float[]{-p.x, FEET - p.y, p.z};
    }

    private static float[] toBlockbench(Quaternionf q) {
        Quaternionf r = new Quaternionf(-q.x, -q.y, q.z, q.w).normalize();
        if (r.w < 0) r.set(-r.x, -r.y, -r.z, -r.w);
        return new float[]{r.x, r.y, r.z, r.w};
    }

    // ------------------------------------------------------------------------------------------------------------
    // Reflection into ModelPart: cubes and children are private; a cube's drawn extent comes from its polygons'
    // vertices, which include any inflation (the zombie's hat overlay, for example), unlike Cube.min/max.
    // ------------------------------------------------------------------------------------------------------------

    private static void reflect() throws ReflectiveOperationException {
        CUBES = ModelPart.class.getDeclaredField("cubes");
        CUBES.setAccessible(true);
        CHILDREN = ModelPart.class.getDeclaredField("children");
        CHILDREN.setAccessible(true);
        POLYGONS_VERTICES = ModelPart.Polygon.class.getDeclaredField("vertices");
        POLYGONS_VERTICES.setAccessible(true);
        VX = ModelPart.Vertex.class.getDeclaredField("x");
        VY = ModelPart.Vertex.class.getDeclaredField("y");
        VZ = ModelPart.Vertex.class.getDeclaredField("z");
        VX.setAccessible(true);
        VY.setAccessible(true);
        VZ.setAccessible(true);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> cubes(ModelPart part) {
        try {
            return (List<Object>) CUBES.get(part);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ModelPart> children(ModelPart part) {
        try {
            return new TreeMap<>((Map<String, ModelPart>) CHILDREN.get(part));
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** minX, minY, minZ, maxX, maxY, maxZ of the cube as drawn, in the part's pixels. */
    private static float[] extent(Object cube) {
        float[] box = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        try {
            for (ModelPart.Polygon polygon : ((ModelPart.Cube) cube).polygons)
                for (ModelPart.Vertex v : (ModelPart.Vertex[]) POLYGONS_VERTICES.get(polygon)) {
                    float[] p = {VX.getFloat(v), VY.getFloat(v), VZ.getFloat(v)};
                    for (int i = 0; i < 3; i++) {
                        box[i] = Math.min(box[i], p[i]);
                        box[i + 3] = Math.max(box[i + 3], p[i]);
                    }
                }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        if (box[0] == Float.MAX_VALUE) {
            ModelPart.Cube c = (ModelPart.Cube) cube;
            return new float[]{c.minX, c.minY, c.minZ, c.maxX, c.maxY, c.maxZ};
        }
        return box;
    }

    // ------------------------------------------------------------------------------------------------------------

    private static String json(String version, List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        out.append("{\n  \"minecraft\": \"").append(version).append("\",\n  \"entries\": [\n");
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            out.append("    {\"type\": \"").append(e.type).append("\", \"variant\": ")
                    .append(e.variant == null ? "null" : "\"" + e.variant + "\"")
                    .append(", \"baby\": ").append(e.baby)
                    .append(", \"layer\": \"").append(e.layer).append("\", \"head\": \"").append(e.head).append("\",\n")
                    .append("     \"pivot\": ").append(array(e.pivot))
                    .append(", \"restRotation\": ").append(array(e.rest))
                    .append(", \"rendererScale\": ").append(number(e.rendererScale))
                    .append(", \"babyScale\": ").append(number(e.babyScale))
                    .append(", \"headSlot\": ").append(e.headSlot)
                    .append(e.skull == null ? "" : ", \"skull\": " + e.skull)
                    .append(e.open.isEmpty() ? "" : ", \"open\": " + e.open)
                    .append(e.support == null ? "" : ", \"support\": " + number(e.support))
                    .append(e.carry == null ? "" : ", \"carry\": " + number(e.carry))
                    .append(e.lean == null ? "" : ", \"lean\": " + number(e.lean)).append(",\n")
                    .append("     \"cubes\": [\n");
            for (int j = 0; j < e.cubes.size(); j++) {
                Cube c = e.cubes.get(j);
                out.append("       {\"part\": \"").append(c.part()).append("\", \"from\": ").append(array(c.from()))
                        .append(", \"to\": ").append(array(c.to()))
                        .append(", \"rotation\": ").append(array(c.rotation()))
                        .append(", \"pivot\": ").append(array(c.pivot())).append("}")
                        .append(j + 1 < e.cubes.size() ? ",\n" : "\n");
            }
            out.append("     ]}").append(i + 1 < entries.size() ? ",\n" : "\n");
        }
        return out.append("  ]\n}\n").toString();
    }

    private static String array(float[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) out.append(i == 0 ? "" : ", ").append(number(values[i]));
        return out.append("]").toString();
    }

    private static String number(float value) {
        double rounded = Math.round(value * 10000.0) / 10000.0;
        if (rounded == 0) rounded = 0; // no -0.0
        String text = String.format(Locale.ROOT, "%.4f", rounded);
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text + "0" : text;
    }
}
