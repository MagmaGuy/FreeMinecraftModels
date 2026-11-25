import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Dev tool, not shipped: adds Bedrock's own head numbers to src/main/resources/seasonal/vanilla_heads.json for the
 * entries where Bedrock's vanilla geometry draws the head somewhere else than Java does.
 *
 * <p>Run order: HeadTableJava first (it rewrites the file from the Java client and drops every "bedrock" object),
 * then this tool, which reads that file, strips any old "bedrock" objects, recomputes them and rewrites the file in
 * HeadTableJava's exact format. Both tools are byte-stable, so rerunning either one on unchanged inputs changes
 * nothing. Plain JDK 21 or newer, no classpath, run from any directory:
 * <pre>
 * java HeadTableBedrock.java "C:/Program Files/WindowsApps/Microsoft.MinecraftUWP_&lt;version&gt;_x64__8wekyb3d8bbwe/data" \
 *     &lt;FMM&gt;/src/main/resources/seasonal/vanilla_heads.json
 * </pre>
 * Get-AppxPackage Microsoft.MinecraftUWP prints the install folder. The vanilla packs are read in place and never
 * copied; only derived numbers go into the JSON, plus a top-level "bedrock" key naming the newest pack read. The tool
 * prints one line per entry (same, DIFFERS, Java numbers kept, or no Bedrock geometry) and a summary. After a Bedrock
 * update: rerun, fix any MAP row it rejects, recheck POSES and JAVA, and commit the JSON.
 *
 * <h2>Where the numbers come from</h2>
 * <ul>
 * <li>Geometry: resource_packs/vanilla*&#47;__brarchive/models.brarchive and models/entity.brarchive. Packs stack:
 * vanilla &lt; vanilla_1.14 &lt; ... &lt; vanilla_1.26.65, compared as version numbers, and the newest pack that
 * defines an identifier wins. Legacy "geometry.child:geometry.parent" inheritance is resolved by name: a child bone
 * with a parent bone's name overrides that bone's fields and adds its cubes to the parent's (an assumption; it only
 * matters for the witch's nose).</li>
 * <li>Which geometry a mob uses: MAP below names the client entity and the key in its description.geometry map, read
 * from resource_packs/vanilla*&#47;__brarchive/entity.brarchive. Since Bedrock 1.26.10 babies have their own
 * geometries, like Java's baby layers.</li>
 * <li>Scale: the client entity's scripts.scale (Molang, evaluated with query.is_baby 0 or 1) times the vanilla
 * behavior pack's minecraft:scale for the adult or baby (behavior_packs/vanilla*&#47;__brarchive/entities.brarchive;
 * a component group with "baby" or "adult" in its name, else the entity's own component, else 1). Bedrock's baby
 * scripts cancel the behavior scale (is_baby ? 2.0 with scale 0.5), so most babies draw at their geometry's size.</li>
 * <li>Rest pose: the geometry's bone rotations, plus POSES, the animations a type always runs with constant channels
 * on bones the head hangs from or carries (the cow's "setup" clears the body's rotation, the parrot's "base" clears
 * the head's). They were picked by reading each client entity's animate list and its controllers' initial states;
 * a channel that needs runtime state on a bone the head uses is an error. Types whose rest pose comes from
 * runtime-driven animations Bedrock-side are listed in JAVA and keep the Java numbers.</li>
 * </ul>
 *
 * <h2>Frame</h2>
 * Bedrock geometry is y up with the feet at 0 and the face toward -z, like Blockbench, but its x is mirrored: Blockbench
 * imports a cube as from.x = -(origin.x + size.x), a pivot as -pivot.x, and a rotation [rx, ry, rz] (degrees, applied
 * x then y then z) as [-rx, -ry, rz]. This tool does the same, so Bedrock numbers land in HeadTableJava's space: the
 * zombie's head pivot comes out (0, 24, 0), the Java entry's (0, 24.016, 0). Java entries carry the renderer's 1.501
 * block lift (0.016 px, times the layer's baked scale); Bedrock draws the feet at 0 with no lift, so the bedrock
 * numbers are Bedrock's raw numbers and the comparison adds 0.016 * scale to Bedrock's y before comparing.
 * Bones marked neverRender (the zombie's hat overlay) or hidden at rest by the entity's render controllers (a
 * horse's bridle and reins, a donkey's horse ears) contribute no cubes; their children still do.
 *
 * <h2>The "bedrock" object</h2>
 * Written only when Bedrock's drawn head (raw numbers times scale) differs from the Java entry: the head pivot or a
 * cube corner by more than 0.01 px beyond the lift, the rest rotation by more than 0.0005 in a quaternion component,
 * or the cube count. Fields follow the Java entry's conventions, including the optional fit options ("skull", "open",
 * "support", "carry"; see HeadTableJava.FIT), which this tool copies from the Java entry and sets on the "bedrock"
 * object from FIT below: "geometry" is the identifier, "pivot",
 * "restRotation" and "cubes" are Bedrock's raw numbers in the head's unrotated frame, "rendererScale" is the adult's
 * scale (script times behavior), "babyScale" the baby's total scale divided by the adult's (1 on adult entries), so the
 * head as drawn on Bedrock is the numbers times rendererScale times babyScale, about the feet. Where no "bedrock"
 * object exists the Java numbers already describe Bedrock's head. Part names are Bedrock's bone names, which differ
 * from Java's (the villager's "helmet" and "brim" are Java's "hat" and "hat_rim"). An unrotated cube's pivot is its
 * bone's pivot, as drawn.
 */
public final class HeadTableBedrock {

    private static final double LIFT = 0.016;
    private static final double TOLERANCE = 0.01;
    private static final double ROTATION_TOLERANCE = 0.0005;

    // ------------------------------------------------------------------------------------------------------------
    // Which Bedrock client entity and geometry key each table entry uses. adultKey/babyKey index the client entity's
    // description.geometry map. babyKey null: Bedrock has no geometry for the Java baby entry. scaleGroup names the
    // behavior component group whose minecraft:scale applies (salmon sizes); null picks it by the rule above.
    // Entities are the ones Geyser spawns for the Java type: villager_v2 and zombie_villager_v2 for villagers,
    // zombie_pigman for zombified piglins, evocation_illager for evokers. head is the Java entry's "head" field, bone
    // the Bedrock bone it maps to (both "head" except for the wither).
    // ------------------------------------------------------------------------------------------------------------
    private record Row(String type, String variant, String head, String entity, String adultKey, String babyKey,
                       String scaleGroup, String bone) {
    }

    private static final Map<String, Row> MAP = new LinkedHashMap<>();
    /** Types whose Java numbers are kept for Bedrock, with the reason. */
    private static final Map<String, String> JAVA = new LinkedHashMap<>();
    /** Types whose Bedrock geometry is posed by always-running animations: the client entity's short names. */
    private static final Map<String, List<String>> POSES = new HashMap<>();
    /** Types with Java entries but no Bedrock entity of their own, with the reason. */
    private static final Map<String, String> NONE = new LinkedHashMap<>();
    /**
     * Scales a client entity sets through scripts.scalex/scaley/scalez with variables the evaluator cannot read. The
     * tool refuses an entity with those scripts unless it is listed here.
     */
    private static final Map<String, Double> SCRIPT_SCALE = new HashMap<>();

    private static void row(String type, String variant, String entity, String adultKey, String babyKey, String group) {
        MAP.put(type + "/" + variant + "/head",
                new Row(type, variant, "head", "minecraft:" + entity, adultKey, babyKey, group, "head"));
    }

    private static void head(String type, String head, String entity, String bone) {
        MAP.put(type + "/null/" + head, new Row(type, null, head, "minecraft:" + entity, "default", null, null, bone));
    }

    private static void row(String type, String entity, String babyKey) {
        row(type, null, entity, "default", babyKey, null);
    }

    static {
        row("ALLAY", "allay", null);
        row("ARMADILLO", "armadillo", "baby");
        row("AXOLOTL", "axolotl", "baby");
        row("BAT", "bat", null);
        row("BLAZE", "blaze", null);
        row("BOGGED", "bogged", null);
        row("BREEZE", "breeze", null);
        row("CAMEL", "camel", "baby");
        row("CAMEL_HUSK", "camel_husk", "default");       // Java draws the baby with the adult model too
        row("CAT", "cat", "baby");
        row("CAVE_SPIDER", "cave_spider", null);
        row("CHICKEN", "temperate", "chicken", "default", null, null);
        row("CHICKEN", "warm", "chicken", "warm", null, null);
        row("CHICKEN", "cold", "chicken", "cold", null, null);
        row("COD", "cod", null);
        row("COPPER_GOLEM", "copper_golem", null);
        row("COW", "temperate", "cow", "default", "baby", null);  // one baby geometry for every cow variant
        row("COW", "warm", "cow", "warm", "baby", null);
        row("COW", "cold", "cow", "cold", "baby", null);
        row("CREAKING", "creaking", null);
        row("CREEPER", "creeper", null);
        row("DOLPHIN", "dolphin", "baby");
        row("DONKEY", "donkey", "baby");
        row("DROWNED", "drowned", "baby");
        row("ELDER_GUARDIAN", "elder_guardian", null);
        row("ENDERMAN", "enderman", null);
        row("EVOKER", "evocation_illager", null);
        row("FOX", "fox", "baby");
        row("FROG", "frog", "default");
        row("GOAT", "goat", "baby");
        row("GUARDIAN", "guardian", null);
        row("HOGLIN", "hoglin", "baby");
        row("HORSE", "horse", "baby");
        row("HUSK", "husk", "baby");
        row("IRON_GOLEM", "iron_golem", null);
        row("LLAMA", "llama", "baby");
        row("MOOSHROOM", "mooshroom", "baby");
        row("MULE", "mule", "baby");
        row("OCELOT", "ocelot", "baby");
        row("PANDA", "panda", "baby");
        row("PARCHED", "parched", null);
        row("PARROT", "parrot", "default");
        // Pig: Bedrock has one adult pig geometry for every variant (the cold pig differs by texture only).
        row("PIG", "temperate", "pig", "default", "baby", null);
        row("PIG", "warm", "pig", "default", "baby", null);
        row("PIG", "cold", "pig", "default", "baby", null);
        row("PIGLIN", "piglin", "baby");
        row("PIGLIN_BRUTE", "piglin_brute", "default");
        row("PILLAGER", "pillager", null);
        row("POLAR_BEAR", "polar_bear", "baby");
        row("RABBIT", "rabbit", "baby");
        row("RAVAGER", "ravager", null);
        // Salmon: one geometry, sized by the behavior pack's scale_small / scale_normal / scale_large groups.
        row("SALMON", "small", "salmon", "default", null, "scale_small");
        row("SALMON", "medium", "salmon", "default", null, "scale_normal");
        row("SALMON", "large", "salmon", "default", null, "scale_large");
        // Sheep: the Java table holds the bare head, which is Bedrock's sheared geometry.
        row("SHEEP", null, "sheep", "sheared", "baby", null);
        row("SKELETON", "skeleton", null);
        row("SKELETON_HORSE", "skeleton_horse", "baby");
        row("SNIFFER", "sniffer", "baby");
        row("SNOW_GOLEM", "snow_golem", null);
        row("SPIDER", "spider", null);
        row("STRAY", "stray", null);
        row("TRADER_LLAMA", "trader_llama", "baby");
        row("TURTLE", "turtle", "baby");
        row("VEX", "vex", null);
        row("VILLAGER", "villager_v2", "baby");
        row("VINDICATOR", "vindicator", null);
        row("WANDERING_TRADER", "wandering_trader", "default");
        row("WARDEN", "warden", null);
        row("WITCH", "witch", null);
        row("WITHER_SKELETON", "wither_skeleton", null);
        row("WOLF", "wolf", "baby");
        row("ZOGLIN", "zoglin", "baby");
        row("ZOMBIE", "zombie", "baby");
        row("ZOMBIE_HORSE", "zombie_horse", "baby");
        row("ZOMBIE_VILLAGER", "zombie_villager_v2", "baby");
        row("ZOMBIFIED_PIGLIN", "zombie_pigman", "baby");

        // geometry.witherBoss: head1 is the centre skull; head2 sits at Bedrock x -9, which is Blockbench +9, Java's
        // right_head (+8); head3 at Blockbench -9 is left_head (-10).
        head("WITHER", "center_head", "wither", "head1");
        head("WITHER", "left_head", "wither", "head3");
        head("WITHER", "right_head", "wither", "head2");
        // scalex/y/z = variable.scale_xz/scale_y * variable.base_scale (2); the swell factors are 1 outside the
        // spawn animation.
        SCRIPT_SCALE.put("minecraft:wither", 2.0);

        NONE.put("GIANT", "Bedrock has no giant; Geyser draws a zombie scaled by 6");
        NONE.put("ILLUSIONER", "Bedrock has no illusioner; Geyser substitutes another illager");

        // The Bedrock geometry's rest pose is not what is drawn and the animation that places it depends on runtime
        // variables, so the Java numbers stay. The guardian's body cubes match Java's exactly.
        JAVA.put("GUARDIAN", "spikes, eye and tail are placed by animation.guardian.spikes/swim and move_eye");
        JAVA.put("ELDER_GUARDIAN", "spikes, eye and tail are placed by animation.guardian.spikes/swim and move_eye");
        // geometry.enderman.v1.8 puts the head inside the body (pivot y 24) and animation.enderman.base_pose lifts the
        // legacy "reset" bones; taken literally that pose puts the body 11 px too high, so the legacy semantics are not
        // understood well enough to trust a Bedrock head here.
        JAVA.put("ENDERMAN", "legacy reset bones posed by animation.enderman.base_pose, not reproduced");

        // Animations that always run and set a constant pose (the client entity's short names). Only constants and
        // "this" are evaluated; for a rotation "this" is the geometry's angle, for a position 0. Read from the
        // client entity's animation list and its controllers' default state; recheck after a Bedrock update.
        for (String type : List.of("COW", "MOOSHROOM", "PIG", "FOX", "LLAMA", "TRADER_LLAMA"))
            POSES.put(type, List.of("setup"));
        POSES.put("CHICKEN", List.of("general"));
        POSES.put("TURTLE", List.of("general"));
        POSES.put("PARROT", List.of("base"));
        POSES.put("WARDEN", List.of("base_pose"));
        POSES.put("WOLF", List.of("wolf_setup"));
        POSES.put("RAVAGER", List.of("idle_mouth"));
    }

    /**
     * Fit options for the "bedrock" objects, as HeadTableJava.FIT has them for the Java entries: skull and open name
     * cubes as "part#n", the n-th cube of that Bedrock bone. An entry without a "bedrock" object uses the Java entry's
     * options on Bedrock too, so a row here must match an entry that gets one.
     */
    private record Fit(String skull, List<String> open, Double support, Double carry) {
    }

    private static final Map<String, Fit> FIT = new LinkedHashMap<>();

    private static void fit(String type, boolean baby, Fit fit) {
        FIT.put(type + "/null/" + baby + "/head", fit);
    }

    static {
        // The same corrections as the Java entries, for the heads Bedrock draws differently (reasons in HeadTableJava).
        fit("CAMEL", false, new Fit("head#1", List.of(), null, null));
        fit("CAMEL_HUSK", false, new Fit("head#1", List.of(), null, null));
        fit("CAMEL_HUSK", true, new Fit("head#1", List.of(), null, null));
        // Bedrock's goat head holds the turned nose box itself, so the rule finds the skull; only the ridge needs help.
        fit("GOAT", false, new Fit(null, List.of(), 0.15, null));
        fit("HOGLIN", false, new Fit(null, List.of(), 0.35, null));
        fit("ZOGLIN", false, new Fit(null, List.of(), 0.35, null));
        fit("ARMADILLO", true, new Fit(null, List.of(), 0.15, null));
    }

    // ------------------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.err.println("usage: java HeadTableBedrock.java <Bedrock install>/data <vanilla_heads.json>");
            System.exit(2);
        }
        Path data = Path.of(args[0]);
        Path table = Path.of(args[1]);

        List<String> resourcePacks = packs(data.resolve("resource_packs"));
        List<String> behaviorPacks = packs(data.resolve("behavior_packs"));
        String bedrockVersion = resourcePacks.get(resourcePacks.size() - 1).replace("vanilla_", "");

        Map<String, Geometry> geometries = new HashMap<>();
        Map<String, Map<String, Object>> clientEntities = new HashMap<>();
        Map<String, Map<String, Object>> animations = new HashMap<>();
        Map<String, Map<String, Object>> renderControllers = new HashMap<>();
        for (String pack : resourcePacks) {
            Path dir = data.resolve("resource_packs").resolve(pack).resolve("__brarchive");
            for (Path archive : List.of(dir.resolve("models.brarchive"), dir.resolve("models/entity.brarchive")))
                for (Map.Entry<String, String> file : archive(archive).entrySet())
                    if (file.getKey().endsWith(".json")) readGeometries(pack, file.getValue(), geometries);
            for (String text : archive(dir.resolve("render_controllers.brarchive")).values()) {
                Map<String, Object> list = obj(Json.parse(text), "render_controllers");
                if (list != null) for (Map.Entry<String, Object> c : list.entrySet())
                    if (c.getValue() instanceof Map<?, ?> m) renderControllers.put(c.getKey(), (Map<String, Object>) m);
            }
            for (String text : archive(dir.resolve("animations.brarchive")).values()) {
                Map<String, Object> list = obj(Json.parse(text), "animations");
                if (list != null) for (Map.Entry<String, Object> a : list.entrySet())
                    if (a.getValue() instanceof Map<?, ?> m) animations.put(a.getKey(), (Map<String, Object>) m);
            }
            for (String text : archive(dir.resolve("entity.brarchive")).values()) {
                Map<String, Object> description = obj(obj(Json.parse(text), "minecraft:client_entity"), "description");
                if (description != null && description.get("identifier") instanceof String id)
                    clientEntities.put(id, description);
            }
        }
        Map<String, Map<String, Object>> behaviorEntities = new HashMap<>();
        for (String pack : behaviorPacks)
            for (String text : archive(data.resolve("behavior_packs").resolve(pack).resolve("__brarchive/entities.brarchive")).values()) {
                Map<String, Object> entity = obj(Json.parse(text), "minecraft:entity");
                Map<String, Object> description = obj(entity, "description");
                if (description != null && description.get("identifier") instanceof String id)
                    behaviorEntities.put(id, entity);
            }

        Map<String, Object> root = (Map<String, Object>) Json.parse(Files.readString(table, StandardCharsets.UTF_8));
        String minecraft = (String) root.get("minecraft");
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Object o : (List<?>) root.get("entries")) {
            Map<String, Object> entry = (Map<String, Object>) o;
            entry.remove("bedrock");
            entries.add(entry);
        }

        int same = 0, differ = 0, missing = 0;
        Set<String> fitted = new java.util.TreeSet<>();
        for (Map<String, Object> entry : entries) {
            String type = (String) entry.get("type");
            String variant = (String) entry.get("variant");
            boolean baby = (Boolean) entry.get("baby");
            String headPart = (String) entry.get("head");
            if (headPart == null) throw new IllegalStateException(type + ": entry has no \"head\" field; rerun HeadTableJava");
            String label = type + (variant == null ? "" : " " + variant) + (baby ? " baby" : "")
                    + (headPart.equals("head") ? "" : " " + headPart);
            if (NONE.containsKey(type)) {
                missing++;
                System.out.println("  no Bedrock geometry  " + label + "  (" + NONE.get(type) + ")");
                continue;
            }
            Row row = MAP.get(type + "/" + variant + "/" + headPart);
            if (row == null) throw new IllegalStateException(label + ": no row in MAP or NONE");
            String key = baby ? row.babyKey() : row.adultKey();
            if (key == null) {
                missing++;
                System.out.println("  no Bedrock geometry  " + label + "  (no baby geometry on Bedrock)");
                continue;
            }
            Map<String, Object> client = clientEntities.get(row.entity());
            if (client == null) throw new IllegalStateException(label + ": no client entity " + row.entity());
            Object geometryId = obj(client, "geometry") == null ? null : obj(client, "geometry").get(key);
            if (!(geometryId instanceof String id))
                throw new IllegalStateException(label + ": " + row.entity() + " has no geometry key " + key);

            double adultScale = scriptScale(client, false) * behaviorScale(behaviorEntities.get(row.entity()), false, row.scaleGroup());
            double totalScale = baby ? scriptScale(client, true) * behaviorScale(behaviorEntities.get(row.entity()), true, row.scaleGroup())
                    : adultScale;
            Map<String, double[][]> pose = basePose(type, client, animations, label);
            Visibility visibility = visibility(client, renderControllers, key, baby);
            Head head = head(id, row.bone(), geometries, pose, visibility, label);
            head.rendererScale = adultScale;
            head.babyScale = totalScale / adultScale;

            String difference = compare(entry, head);
            if (JAVA.containsKey(type)) {
                same++;
                System.out.println("  Java numbers kept    " + label + "  (" + id + "; " + JAVA.get(type)
                        + (difference == null ? "" : "; raw geometry: " + difference) + ")");
            } else if (difference == null) {
                same++;
                System.out.println("  same                 " + label + "  (" + id + ")");
            } else {
                differ++;
                String fitKey = type + "/" + variant + "/" + baby + "/" + headPart;
                Fit fit = FIT.get(fitKey);
                if (fit != null) {
                    fitted.add(fitKey);
                    if (fit.skull() != null) head.skull = cubeIndex(head, fit.skull(), label);
                    for (String cube : fit.open()) head.open.add(cubeIndex(head, cube, label));
                    head.support = fit.support();
                    head.carry = fit.carry();
                }
                entry.put("bedrock", head);
                System.out.println("  DIFFERS              " + label + "  (" + id + "): " + difference);
            }
        }

        for (String key : FIT.keySet())
            if (!fitted.contains(key)) throw new IllegalStateException("FIT row " + key + " matches no entry with a bedrock object");
        Files.writeString(table, json(minecraft, bedrockVersion, entries), StandardCharsets.UTF_8);
        System.out.println("Bedrock " + bedrockVersion + " (" + resourcePacks.size() + " resource packs): " + entries.size()
                + " entries, " + same + " use the Java numbers, " + differ + " with a bedrock object, " + missing
                + " without Bedrock geometry -> " + table);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Packs and archives
    // ------------------------------------------------------------------------------------------------------------

    /** "vanilla" and "vanilla_X.Y.Z" folders, oldest first. */
    private static List<String> packs(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            List<String> names = new ArrayList<>(list.map(p -> p.getFileName().toString())
                    .filter(n -> n.equals("vanilla") || n.matches("vanilla_\\d+(\\.\\d+)*")).toList());
            names.sort(Comparator.comparing(HeadTableBedrock::version, HeadTableBedrock::compareVersions));
            if (names.isEmpty()) throw new IllegalStateException("no vanilla packs in " + dir);
            return names;
        }
    }

    private static int[] version(String pack) {
        if (pack.equals("vanilla")) return new int[0];
        String[] parts = pack.substring("vanilla_".length()).split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }

    private static int compareVersions(int[] a, int[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); i++) if (a[i] != b[i]) return Integer.compare(a[i], b[i]);
        return Integer.compare(a.length, b.length);
    }

    /**
     * A .brarchive: 8-byte magic, u32 count, u32 version, then count 256-byte entries (u8 name length, name, u32 data
     * offset at +248 and u32 size at +252, little endian), then the files. Offsets count from the end of the entries.
     */
    private static Map<String, String> archive(Path file) throws IOException {
        Map<String, String> out = new TreeMap<>();
        if (!Files.exists(file)) return out;
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN);
        int count = buffer.getInt(8);
        int base = 16 + count * 256;
        for (int i = 0; i < count; i++) {
            int entry = 16 + i * 256;
            int length = buffer.get(entry) & 0xFF;
            String name = new String(buffer.array(), entry + 1, length, StandardCharsets.UTF_8);
            int offset = buffer.getInt(entry + 248), size = buffer.getInt(entry + 252);
            if (offset < 0 || size < 0 || base + (long) offset + size > buffer.capacity())
                throw new IllegalStateException(file + ": entry " + name + " is out of bounds");
            out.put(name, new String(buffer.array(), base + offset, size, StandardCharsets.UTF_8));
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Geometry
    // ------------------------------------------------------------------------------------------------------------

    private record Geometry(String pack, String parent, List<Map<String, Object>> bones) {
    }

    @SuppressWarnings("unchecked")
    private static void readGeometries(String pack, String text, Map<String, Geometry> out) {
        Object parsed = Json.parse(text);
        if (!(parsed instanceof Map<?, ?> file)) return;
        if (file.get("minecraft:geometry") instanceof List<?> list) {
            for (Object g : list) {
                Map<String, Object> geometry = (Map<String, Object>) g;
                String id = (String) obj(geometry, "description").get("identifier");
                out.put(id, new Geometry(pack, null, bones(geometry)));
            }
            return;
        }
        for (Map.Entry<?, ?> e : file.entrySet()) {
            String key = (String) e.getKey();
            if (!key.startsWith("geometry.") || !(e.getValue() instanceof Map<?, ?> geometry)) continue;
            int colon = key.indexOf(':');
            String id = colon < 0 ? key : key.substring(0, colon);
            out.put(id, new Geometry(pack, colon < 0 ? null : key.substring(colon + 1), bones((Map<String, Object>) geometry)));
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> bones(Map<String, Object> geometry) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (geometry.get("bones") instanceof List<?> list) for (Object b : list) out.add((Map<String, Object>) b);
        return out;
    }

    /** The geometry's bones with legacy inheritance resolved, in file order (parent's bones first). */
    private static List<Map<String, Object>> resolve(String id, Map<String, Geometry> geometries, int depth) {
        Geometry geometry = geometries.get(id);
        if (geometry == null) throw new IllegalStateException("no geometry " + id + " in any vanilla pack");
        if (depth > 8) throw new IllegalStateException("inheritance loop at " + id);
        if (geometry.parent() == null) return geometry.bones();
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        for (Map<String, Object> bone : resolve(geometry.parent(), geometries, depth + 1))
            byName.put((String) bone.get("name"), new LinkedHashMap<>(bone));
        for (Map<String, Object> bone : geometry.bones()) {
            Map<String, Object> merged = byName.computeIfAbsent((String) bone.get("name"), n -> new LinkedHashMap<>());
            List<Object> cubes = new ArrayList<>();
            if (merged.get("cubes") instanceof List<?> l) cubes.addAll(l);
            if (bone.get("cubes") instanceof List<?> l) cubes.addAll(l);
            merged.putAll(bone);
            merged.put("cubes", cubes);
        }
        return new ArrayList<>(byName.values());
    }

    private record Cube(String part, double[] from, double[] to, double[] rotation, double[] pivot) {
    }

    private static final class Head {
        String geometry;
        double[] pivot, rest;
        List<Cube> cubes = new ArrayList<>();
        double rendererScale, babyScale;
        Integer skull;
        List<Integer> open = new ArrayList<>();
        Double support, carry;
    }

    /** The index in the head's cubes of "part#n", the n-th cube of that bone. */
    private static int cubeIndex(Head head, String cube, String label) {
        String part = cube.substring(0, cube.indexOf('#'));
        int wanted = Integer.parseInt(cube.substring(cube.indexOf('#') + 1));
        for (int index = 0, seen = 0; index < head.cubes.size(); index++)
            if (head.cubes.get(index).part().equals(part) && seen++ == wanted) return index;
        throw new IllegalStateException(label + ": no cube " + cube + " in " + head.geometry);
    }

    /** Affine map p -> q p + t in Blockbench space. */
    private record Pose(double[] q, double[] t) {
        static final Pose IDENTITY = new Pose(new double[]{0, 0, 0, 1}, new double[]{0, 0, 0});

        double[] apply(double[] p) {
            return add(rotate(q, p), t);
        }

        /** this after other: p -> this(other(p)). */
        Pose after(Pose other) {
            return new Pose(mul(q, other.q), apply(other.t));
        }

        /** Rotation q about point c. */
        static Pose about(double[] q, double[] c) {
            return new Pose(q, sub(c, rotate(q, c)));
        }
    }

    /**
     * The constant pose the type's POSES animations give each bone: lowercase bone name -> {rotation terms, position
     * offset}, in Bedrock's raw axes. Bedrock adds each channel's value to the value before it, which "this" names:
     * the geometry's angle for a rotation, 0 for a position. Rotation terms {a0, a1, a2, b0, b1, b2} mean final angle
     * = a * geometry angle + b per axis, since every channel used here is linear in "this" ("-this" gives a = 0).
     */
    @SuppressWarnings("unchecked")
    private static Map<String, double[][]> basePose(String type, Map<String, Object> client,
                                                    Map<String, Map<String, Object>> animations, String label) {
        Map<String, double[][]> out = new HashMap<>();
        for (String name : POSES.getOrDefault(type, List.of())) {
            Map<String, Object> list = obj(client, "animations");
            if (list == null || !(list.get(name) instanceof String animationId))
                throw new IllegalStateException(label + ": client entity has no animation " + name);
            Map<String, Object> animation = animations.get(animationId);
            if (animation == null) throw new IllegalStateException(label + ": no animation " + animationId);
            Map<String, Object> bones = obj(animation, "bones");
            if (bones == null) continue;
            for (Map.Entry<String, Object> bone : bones.entrySet()) {
                Map<String, Object> channels = (Map<String, Object>) bone.getValue();
                double[][] state = out.computeIfAbsent(bone.getKey().toLowerCase(Locale.ROOT),
                        k -> new double[][]{{1, 1, 1, 0, 0, 0}, {0, 0, 0}});
                if (channels.get("rotation") instanceof List<?> rotation)
                    for (int i = 0; i < 3; i++) {
                        // new = current + f(current), f(x) = f0 + k x
                        double f0 = channel(rotation.get(i), 0, label), k = channel(rotation.get(i), 1, label) - f0;
                        state[0][i] *= 1 + k;
                        state[0][i + 3] = state[0][i + 3] * (1 + k) + f0;
                    }
                if (channels.get("position") instanceof List<?> position)
                    for (int i = 0; i < 3; i++) state[1][i] += channel(position.get(i), state[1][i], label);
            }
        }
        return out;
    }

    /** A channel's value, or NaN when it depends on runtime state; bonePose refuses NaN on bones the head uses. */
    private static double channel(Object value, double current, String label) {
        if (value instanceof Number n) return n.doubleValue();
        try {
            return new Molang((String) value, false, current, true).evaluate();
        } catch (IllegalStateException e) {
            return Double.NaN;
        }
    }

    /**
     * Which bones are drawn at rest: the part_visibility rules of every render controller that draws this geometry
     * key. A bone is drawn when any of those controllers shows it. Within a controller later patterns override
     * earlier ones; an expression that needs runtime state (a variable) counts as shown, and queries take their
     * idle value (Molang rest mode: not saddled, no rider, not chested, not sleeping). Bedrock applies
     * part_visibility per bone: hiding a bone hides its own cubes, not its children's.
     */
    private record Visibility(List<List<Map.Entry<String, Object>>> controllers, boolean baby) {
        boolean shows(String bone) {
            if (controllers.isEmpty()) return true;
            for (List<Map.Entry<String, Object>> rules : controllers) {
                boolean shown = true;
                for (Map.Entry<String, Object> rule : rules)
                    if (bone.toLowerCase(Locale.ROOT).matches(glob(rule.getKey()))) shown = truth(rule.getValue());
                if (shown) return true;
            }
            return false;
        }

        private boolean truth(Object value) {
            if (value instanceof Boolean b) return b;
            if (value instanceof Number n) return n.doubleValue() != 0;
            try {
                return new Molang((String) value, baby, 0, true).evaluate() != 0;
            } catch (IllegalStateException e) {
                return true;
            }
        }

        private static String glob(String pattern) {
            StringBuilder out = new StringBuilder();
            for (char c : pattern.toLowerCase(Locale.ROOT).toCharArray())
                out.append(c == '*' ? ".*" : Pattern.quote(String.valueOf(c)));
            return out.toString();
        }
    }

    @SuppressWarnings("unchecked")
    private static Visibility visibility(Map<String, Object> client, Map<String, Map<String, Object>> controllers,
                                         String key, boolean baby) {
        List<List<Map.Entry<String, Object>>> drawing = new ArrayList<>();
        if (client.get("render_controllers") instanceof List<?> list)
            for (Object o : list) {
                String name = o instanceof String n ? n
                        : o instanceof Map<?, ?> m && !m.isEmpty() ? (String) m.keySet().iterator().next() : null;
                Map<String, Object> controller = name == null ? null : controllers.get(name);
                if (controller == null || !key.equalsIgnoreCase(geometryKey(controller.get("geometry"), baby, key))) continue;
                List<Map.Entry<String, Object>> rules = new ArrayList<>();
                if (controller.get("part_visibility") instanceof List<?> entries)
                    for (Object e : entries)
                        if (e instanceof Map<?, ?> m) for (Map.Entry<?, ?> rule : m.entrySet())
                            rules.add(Map.entry((String) rule.getKey(), rule.getValue() == null ? Boolean.TRUE : rule.getValue()));
                drawing.add(rules);
            }
        return new Visibility(drawing, baby);
    }

    /** The geometry key a render controller's "geometry" expression picks; an unparsed expression counts as key. */
    private static String geometryKey(Object expression, boolean baby, String key) {
        if (!(expression instanceof String text)) return key;
        Matcher m = Pattern.compile("(?i)\\s*query\\.is_baby\\s*\\?\\s*geometry\\.(\\w+)\\s*:\\s*geometry\\.(\\w+)\\s*")
                .matcher(text);
        if (m.matches()) return baby ? m.group(1) : m.group(2);
        m = Pattern.compile("(?i)\\s*geometry\\.(\\w+)\\s*").matcher(text);
        return m.matches() ? m.group(1) : key;
    }

    private static Head head(String id, String boneName, Map<String, Geometry> geometries, Map<String, double[][]> pose,
                             Visibility visibility, String label) {
        List<Map<String, Object>> bones = resolve(id, geometries, 0);
        if (!pose.isEmpty()) {
            List<Map<String, Object>> posed = new ArrayList<>();
            for (Map<String, Object> bone : bones) {
                double[][] state = pose.get(((String) bone.get("name")).toLowerCase(Locale.ROOT));
                if (state == null) {
                    posed.add(bone);
                    continue;
                }
                Map<String, Object> copy = new LinkedHashMap<>(bone);
                double[] g = vec(bone.get("rotation"), new double[3]);
                copy.put("rotation", List.of(state[0][0] * g[0] + state[0][3], state[0][1] * g[1] + state[0][4],
                        state[0][2] * g[2] + state[0][5]));
                copy.put("offset", List.of(state[1][0], state[1][1], state[1][2]));
                posed.add(copy);
            }
            bones = posed;
        }
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> children = new TreeMap<>();
        Map<String, Object> head = null;
        for (Map<String, Object> bone : bones) {
            String name = (String) bone.get("name");
            byName.put(name.toLowerCase(Locale.ROOT), bone);
            if (name.equalsIgnoreCase(boneName)) {
                if (head != null) throw new IllegalStateException(label + ": " + id + " has two head bones");
                head = bone;
            }
        }
        if (head == null) throw new IllegalStateException(label + ": " + id + " has no bone named " + boneName);
        for (Map<String, Object> bone : bones)
            if (bone.get("parent") instanceof String parent)
                children.computeIfAbsent(parent.toLowerCase(Locale.ROOT), p -> new ArrayList<>()).add(bone);
        children.values().forEach(l -> l.sort(Comparator.comparing(b -> (String) b.get("name"))));

        // The head's pose: each ancestor's rest rotation about its pivot, root first.
        List<Map<String, Object>> chain = new ArrayList<>();
        for (Map<String, Object> bone = head; bone != null; ) {
            chain.add(0, bone);
            Object parent = bone.get("parent");
            bone = parent == null ? null : byName.get(((String) parent).toLowerCase(Locale.ROOT));
            if (parent != null && bone == null) throw new IllegalStateException(label + ": missing bone " + parent);
            if (chain.size() > 64) throw new IllegalStateException(label + ": bone parent loop");
        }
        Pose headPose = Pose.IDENTITY;
        for (Map<String, Object> bone : chain) headPose = headPose.after(bonePose(bone));
        double[] headPivot = pivot(head);
        double[] drawnPivot = headPose.apply(headPivot);

        Head out = new Head();
        out.geometry = id;
        out.pivot = drawnPivot;
        out.rest = normalized(headPose.q());
        collect(out, head, Pose.IDENTITY, sub(drawnPivot, headPivot), children, visibility, true);
        if (out.cubes.isEmpty()) throw new IllegalStateException(label + ": " + id + " head has no cubes");
        return out;
    }

    /**
     * Adds the cubes of a bone and its descendants. {@code relative} maps the bone's geometry into the head's
     * unrotated geometry (identity for the head); {@code shift} moves the head's geometry to the drawn pivot.
     */
    @SuppressWarnings("unchecked")
    private static void collect(Head out, Map<String, Object> bone, Pose relative, double[] shift,
                                Map<String, List<Map<String, Object>>> children, Visibility visibility, boolean isHead) {
        Pose pose = isHead ? relative : relative.after(bonePose(bone));
        String name = (String) bone.get("name");
        if (!Boolean.TRUE.equals(bone.get("neverRender")) && visibility.shows(name) && bone.get("cubes") instanceof List<?> cubes) {
            for (Object c : cubes) {
                Map<String, Object> cube = (Map<String, Object>) c;
                double[] origin = vec(cube.get("origin"), null), size = vec(cube.get("size"), null);
                if (origin == null || size == null) continue;
                double inflate = cube.get("inflate") instanceof Number n ? n.doubleValue() : 0;
                double[] from = {-(origin[0] + size[0]) - inflate, origin[1] - inflate, origin[2] - inflate};
                double[] to = {-origin[0] + inflate, origin[1] + size[1] + inflate, origin[2] + size[2] + inflate};
                Pose cubePose = pose;
                double[] reference = pivot(bone);
                double[] cubeRotation = vec(cube.get("rotation"), null);
                if (cubeRotation != null && (cubeRotation[0] != 0 || cubeRotation[1] != 0 || cubeRotation[2] != 0)) {
                    double[] center = {(from[0] + to[0]) / 2, (from[1] + to[1]) / 2, (from[2] + to[2]) / 2};
                    double[] raw = vec(cube.get("pivot"), null);
                    reference = raw == null ? center : new double[]{-raw[0], raw[1], raw[2]};
                    cubePose = pose.after(Pose.about(euler(cubeRotation), reference));
                }
                double[] moved = add(cubePose.apply(reference), shift);
                double[] offset = sub(moved, reference);
                boolean turned = Math.abs(normalized(cubePose.q())[3] - 1) > 1e-9;
                out.cubes.add(new Cube(name, add(from, offset), add(to, offset),
                        turned ? normalized(cubePose.q()) : new double[]{0, 0, 0, 1},
                        isHead && !turned ? add(pivot(bone), shift) : moved));
            }
        }
        for (Map<String, Object> child : children.getOrDefault(name.toLowerCase(Locale.ROOT), List.of()))
            collect(out, child, pose, shift, children, visibility, false);
    }

    /** A bone's rest rotation about its pivot, then any animation position offset (Bedrock axes, x mirrored). */
    private static Pose bonePose(Map<String, Object> bone) {
        double[] rotation = vec(bone.get("rotation"), new double[3]);
        Pose pose = Pose.about(euler(rotation), pivot(bone));
        double[] offset = vec(bone.get("offset"), null);
        for (double v : offset == null ? rotation : new double[]{rotation[0], rotation[1], rotation[2], offset[0], offset[1], offset[2]})
            if (Double.isNaN(v))
                throw new IllegalStateException("bone " + bone.get("name") + " is posed by a non-constant animation channel");
        return offset == null ? pose
                : new Pose(new double[]{0, 0, 0, 1}, new double[]{-offset[0], offset[1], offset[2]}).after(pose);
    }

    /** A bone's pivot in Blockbench space. */
    private static double[] pivot(Map<String, Object> bone) {
        double[] p = vec(bone.get("pivot"), new double[3]);
        return new double[]{-p[0], p[1], p[2]};
    }

    /** Bedrock rotation [rx, ry, rz] in degrees -> Blockbench quaternion: Euler [-rx, -ry, rz], applied x, y, z. */
    private static double[] euler(double[] r) {
        double[] qx = axis(0, -r[0]), qy = axis(1, -r[1]), qz = axis(2, r[2]);
        return mul(qz, mul(qy, qx));
    }

    private static double[] axis(int axis, double degrees) {
        double half = Math.toRadians(degrees) / 2;
        double[] q = {0, 0, 0, Math.cos(half)};
        q[axis] = Math.sin(half);
        return q;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Scale
    // ------------------------------------------------------------------------------------------------------------

    private static double scriptScale(Map<String, Object> client, boolean baby) {
        Map<String, Object> scripts = obj(client, "scripts");
        Double fixed = SCRIPT_SCALE.get((String) client.get("identifier"));
        if (fixed != null) return fixed;
        if (scripts != null && (scripts.containsKey("scalex") || scripts.containsKey("scaley") || scripts.containsKey("scalez")))
            throw new IllegalStateException(client.get("identifier") + " scales with scalex/y/z: add it to SCRIPT_SCALE");
        Object scale = scripts == null ? null : scripts.get("scale");
        if (scale == null) return 1;
        if (scale instanceof Number n) return n.doubleValue();
        return new Molang((String) scale, baby, 0).evaluate();
    }

    private static double behaviorScale(Map<String, Object> entity, boolean baby, String group) {
        if (entity == null) return 1;
        Map<String, Object> groups = obj(entity, "component_groups");
        if (group != null) {
            Double value = scale(groups == null ? null : obj(groups, group));
            if (value == null) throw new IllegalStateException("no minecraft:scale in component group " + group);
            return value;
        }
        if (groups != null)
            for (String name : new TreeMap<>(groups).keySet())
                if (name.contains(baby ? "baby" : "adult")) {
                    Double value = scale(obj(groups, name));
                    if (value != null) return value;
                }
        Double value = scale(obj(entity, "components"));
        return value == null ? 1 : value;
    }

    private static Double scale(Map<String, Object> components) {
        Map<String, Object> scale = obj(components, "minecraft:scale");
        return scale != null && scale.get("value") instanceof Number n ? n.doubleValue() : null;
    }

    /**
     * A small Molang evaluator: numbers, true/false, ! - * / + - &lt; &lt;= &gt; &gt;= == != &amp;&amp; ||, a ? b : c,
     * parentheses, this, and query.is_baby. With {@code rest} set, every other query (query.is_saddled,
     * query.is_pregnant, ...) is 0, the state of a mob standing idle with nothing on it. Variables, functions and
     * anything else are an error, which callers treat as "depends on runtime state".
     */
    private static final class Molang {
        private final String text;
        private final double baby, self;
        private final boolean rest;
        private int at;

        Molang(String text, boolean baby, double self) {
            this(text, baby, self, false);
        }

        Molang(String text, boolean baby, double self, boolean rest) {
            this.text = text.toLowerCase(Locale.ROOT).replace(" ", "").replaceAll(";$", "");
            this.baby = baby ? 1 : 0;
            this.self = self;
            this.rest = rest;
        }

        double evaluate() {
            double value = ternary();
            if (at != text.length()) throw error();
            return value;
        }

        private double ternary() {
            double condition = or();
            if (!eat("?")) return condition;
            double yes = ternary();
            if (!eat(":")) throw error();
            double no = ternary();
            return condition != 0 ? yes : no;
        }

        private double or() {
            double value = and();
            while (eat("||")) value = (and() != 0 | value != 0) ? 1 : 0;
            return value;
        }

        private double and() {
            double value = comparison();
            while (eat("&&")) value = (comparison() != 0 & value != 0) ? 1 : 0;
            return value;
        }

        private double comparison() {
            double value = sum();
            while (true) {
                if (eat("==")) value = value == sum() ? 1 : 0;
                else if (eat("!=")) value = value != sum() ? 1 : 0;
                else if (eat("<=")) value = value <= sum() ? 1 : 0;
                else if (eat(">=")) value = value >= sum() ? 1 : 0;
                else if (eat("<")) value = value < sum() ? 1 : 0;
                else if (eat(">")) value = value > sum() ? 1 : 0;
                else return value;
            }
        }

        private double sum() {
            double value = product();
            while (true) {
                if (eat("+")) value += product();
                else if (eat("-")) value -= product();
                else return value;
            }
        }

        private double product() {
            double value = unary();
            while (true) {
                if (eat("*")) value *= unary();
                else if (eat("/")) value /= unary();
                else return value;
            }
        }

        private double unary() {
            if (eat("-")) return -unary();
            if (eat("!")) return unary() == 0 ? 1 : 0;
            if (eat("(")) {
                double value = ternary();
                if (!eat(")")) throw error();
                return value;
            }
            int start = at;
            if (at < text.length() && Character.isLetter(text.charAt(at))) {
                while (at < text.length() && (Character.isLetterOrDigit(text.charAt(at)) || "._".indexOf(text.charAt(at)) >= 0))
                    at++;
                String name = text.substring(start, at);
                if (at < text.length() && text.charAt(at) == '(') throw error();
                switch (name) {
                    case "true": return 1;
                    case "false": return 0;
                    case "this": return self;
                    case "query.is_baby", "q.is_baby": return baby;
                    default:
                        if (rest && (name.startsWith("query.") || name.startsWith("q."))) return 0;
                        at = start;
                        throw error();
                }
            }
            while (at < text.length() && (Character.isDigit(text.charAt(at)) || text.charAt(at) == '.')) at++;
            if (start == at) throw error();
            return Double.parseDouble(text.substring(start, at));
        }

        private boolean eat(String token) {
            if (!text.startsWith(token, at)) return false;
            // "<" must not eat the "<" of "<=", nor "!" the "!" of "!=": the longer operators are tried first.
            at += token.length();
            return true;
        }

        private IllegalStateException error() {
            return new IllegalStateException("unsupported Molang \"" + text + "\" at " + at);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Comparison
    // ------------------------------------------------------------------------------------------------------------

    /** Null when the Java entry already describes Bedrock's drawn head, else what differs. */
    private static String compare(Map<String, Object> entry, Head head) {
        double javaScale = num(entry.get("rendererScale")) * num(entry.get("babyScale"));
        double scale = head.rendererScale * head.babyScale;
        List<String> out = new ArrayList<>();

        double[] javaPivot = mulScalar(arr(entry.get("pivot")), javaScale);
        double pivotDiff = distance(javaPivot, drawn(head.pivot, scale));
        if (pivotDiff > TOLERANCE) out.add("pivot " + fmt(javaPivot) + " vs " + fmt(drawn(head.pivot, scale)));

        double[] javaRest = arr(entry.get("restRotation"));
        if (maxDiff(javaRest, head.rest) > ROTATION_TOLERANCE)
            out.add("rest rotation " + fmt(javaRest) + " vs " + fmt(head.rest));

        List<double[][]> java = new ArrayList<>();
        for (Object o : (List<?>) entry.get("cubes")) {
            Map<?, ?> c = (Map<?, ?>) o;
            java.add(corners(mulScalar(arr(c.get("from")), javaScale), mulScalar(arr(c.get("to")), javaScale),
                    arr(c.get("rotation")), mulScalar(arr(c.get("pivot")), javaScale)));
        }
        List<double[][]> bedrock = new ArrayList<>();
        for (Cube c : head.cubes)
            bedrock.add(corners(drawn(c.from(), scale), drawn(c.to(), scale), c.rotation(), drawn(c.pivot(), scale)));
        if (java.size() != bedrock.size()) out.add("cube count " + java.size() + " vs " + bedrock.size());

        // Pair each Java cube with the closest unused Bedrock cube, then report the worst pair.
        boolean[] used = new boolean[bedrock.size()];
        double worst = 0;
        for (double[][] j : java) {
            int best = -1;
            double bestDiff = Double.MAX_VALUE;
            for (int i = 0; i < bedrock.size(); i++) {
                if (used[i]) continue;
                double d = 0;
                for (int k = 0; k < 8; k++) d = Math.max(d, distance(j[k], bedrock.get(i)[k]));
                if (d < bestDiff) {
                    bestDiff = d;
                    best = i;
                }
            }
            if (best >= 0) {
                used[best] = true;
                worst = Math.max(worst, bestDiff);
            }
        }
        if (worst > TOLERANCE) out.add(String.format(Locale.ROOT, "cube corners up to %.3f px apart", worst));
        if (out.isEmpty()) return null;
        out.add(0, String.format(Locale.ROOT, "scale %s", number(scale)));
        return String.join("; ", out);
    }

    /** A Bedrock point as drawn: times the scale about the feet, plus the lift Java entries carry. */
    private static double[] drawn(double[] p, double scale) {
        return new double[]{p[0] * scale, (p[1] + LIFT) * scale, p[2] * scale};
    }

    /** The eight corners of a cube after its rotation about its pivot, in a fixed order. */
    private static double[][] corners(double[] from, double[] to, double[] rotation, double[] pivot) {
        double[][] out = new double[8][];
        for (int i = 0; i < 8; i++) {
            double[] p = {(i & 1) == 0 ? from[0] : to[0], (i & 2) == 0 ? from[1] : to[1], (i & 4) == 0 ? from[2] : to[2]};
            out[i] = add(rotate(rotation, sub(p, pivot)), pivot);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Output, in HeadTableJava's exact format plus the "bedrock" objects
    // ------------------------------------------------------------------------------------------------------------

    private static String json(String minecraft, String bedrock, List<Map<String, Object>> entries) {
        StringBuilder out = new StringBuilder();
        out.append("{\n  \"minecraft\": \"").append(minecraft).append("\",\n  \"bedrock\": \"").append(bedrock)
                .append("\",\n  \"entries\": [\n");
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> e = entries.get(i);
            Object variant = e.get("variant");
            out.append("    {\"type\": \"").append(e.get("type")).append("\", \"variant\": ")
                    .append(variant == null ? "null" : "\"" + variant + "\"")
                    .append(", \"baby\": ").append(e.get("baby"))
                    .append(", \"layer\": \"").append(e.get("layer")).append("\", \"head\": \"").append(e.get("head"))
                    .append("\",\n")
                    .append("     \"pivot\": ").append(array(arr(e.get("pivot"))))
                    .append(", \"restRotation\": ").append(array(arr(e.get("restRotation"))))
                    .append(", \"rendererScale\": ").append(number(num(e.get("rendererScale"))))
                    .append(", \"babyScale\": ").append(number(num(e.get("babyScale"))))
                    .append(", \"headSlot\": ").append(e.get("headSlot"))
                    .append(options(e.get("skull"), e.get("open"), e.get("support"), e.get("carry"), e.get("lean")))
                    .append(",\n")
                    .append("     \"cubes\": [\n");
            List<?> cubes = (List<?>) e.get("cubes");
            for (int j = 0; j < cubes.size(); j++) {
                Map<?, ?> c = (Map<?, ?>) cubes.get(j);
                cube(out, "       ", (String) c.get("part"), arr(c.get("from")), arr(c.get("to")), arr(c.get("rotation")),
                        arr(c.get("pivot")), j + 1 < cubes.size());
            }
            out.append("     ]");
            if (e.get("bedrock") instanceof Head h) {
                out.append(",\n     \"bedrock\": {\"geometry\": \"").append(h.geometry).append("\", \"pivot\": ")
                        .append(array(h.pivot)).append(", \"restRotation\": ").append(array(h.rest))
                        .append(", \"rendererScale\": ").append(number(h.rendererScale))
                        .append(", \"babyScale\": ").append(number(h.babyScale))
                        .append(options(h.skull, h.open.isEmpty() ? null : h.open, h.support, h.carry, null))
                        .append(",\n")
                        .append("       \"cubes\": [\n");
                for (int j = 0; j < h.cubes.size(); j++) {
                    Cube c = h.cubes.get(j);
                    cube(out, "         ", c.part(), c.from(), c.to(), c.rotation(), c.pivot(), j + 1 < h.cubes.size());
                }
                out.append("       ]}");
            }
            out.append("}").append(i + 1 < entries.size() ? ",\n" : "\n");
        }
        return out.append("  ]\n}\n").toString();
    }

    /**
     * The fit options in HeadTableJava's format: the ones set, in the order skull, open, support, carry, lean. Only a
     * Java entry has a lean, which this tool keeps as HeadTableJava wrote it.
     */
    private static String options(Object skull, Object open, Object support, Object carry, Object lean) {
        StringBuilder out = new StringBuilder();
        if (skull != null) out.append(", \"skull\": ").append(Math.round(num(skull)));
        if (open != null) {
            List<String> indices = new ArrayList<>();
            for (Object index : (List<?>) open) indices.add(String.valueOf(Math.round(num(index))));
            out.append(", \"open\": [").append(String.join(", ", indices)).append("]");
        }
        if (support != null) out.append(", \"support\": ").append(number(num(support)));
        if (carry != null) out.append(", \"carry\": ").append(number(num(carry)));
        if (lean != null) out.append(", \"lean\": ").append(number(num(lean)));
        return out.toString();
    }

    private static void cube(StringBuilder out, String indent, String part, double[] from, double[] to,
                             double[] rotation, double[] pivot, boolean more) {
        out.append(indent).append("{\"part\": \"").append(part).append("\", \"from\": ").append(array(from))
                .append(", \"to\": ").append(array(to))
                .append(", \"rotation\": ").append(array(rotation))
                .append(", \"pivot\": ").append(array(pivot)).append("}")
                .append(more ? ",\n" : "\n");
    }

    private static String array(double[] values) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) out.append(i == 0 ? "" : ", ").append(number(values[i]));
        return out.append("]").toString();
    }

    /** HeadTableJava's number format: four decimals at most, trailing zeros dropped, no -0.0. */
    private static String number(double value) {
        double rounded = Math.round(value * 10000.0) / 10000.0;
        if (rounded == 0) rounded = 0;
        String text = String.format(Locale.ROOT, "%.4f", rounded);
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text + "0" : text;
    }

    private static String fmt(double[] values) {
        return array(values);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Small vector and quaternion helpers ([x, y, z] and [x, y, z, w])
    // ------------------------------------------------------------------------------------------------------------

    private static double[] add(double[] a, double[] b) {
        return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]};
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] mulScalar(double[] a, double s) {
        double[] out = a.clone();
        for (int i = 0; i < out.length; i++) out[i] *= s;
        return out;
    }

    private static double distance(double[] a, double[] b) {
        return maxDiff(a, b);
    }

    private static double maxDiff(double[] a, double[] b) {
        double d = 0;
        for (int i = 0; i < a.length; i++) d = Math.max(d, Math.abs(a[i] - b[i]));
        return d;
    }

    private static double[] mul(double[] a, double[] b) {
        return new double[]{
                a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
                a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
                a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
                a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]};
    }

    private static double[] rotate(double[] q, double[] v) {
        double[] r = mul(mul(q, new double[]{v[0], v[1], v[2], 0}), new double[]{-q[0], -q[1], -q[2], q[3]});
        return new double[]{r[0], r[1], r[2]};
    }

    private static double[] normalized(double[] q) {
        double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        double s = q[3] < 0 ? -1 / n : 1 / n;
        return new double[]{q[0] * s, q[1] * s, q[2] * s, q[3] * s};
    }

    // ------------------------------------------------------------------------------------------------------------
    // JSON access
    // ------------------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Object parent, String key) {
        return parent instanceof Map<?, ?> m && m.get(key) instanceof Map<?, ?> child ? (Map<String, Object>) child : null;
    }

    private static double num(Object o) {
        return ((Number) o).doubleValue();
    }

    private static double[] arr(Object o) {
        List<?> list = (List<?>) o;
        double[] out = new double[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = num(list.get(i));
        return out;
    }

    private static double[] vec(Object o, double[] fallback) {
        return o instanceof List<?> l && l.size() == 3 ? arr(l) : fallback;
    }

    /** A small JSON reader: objects keep key order; numbers are Doubles; // and /* *&#47; comments are skipped. */
    private static final class Json {
        private final String s;
        private int at;

        private Json(String s) {
            this.s = s;
        }

        static Object parse(String text) {
            Json json = new Json(text.startsWith("\uFEFF") ? text.substring(1) : text);
            Object value = json.value();
            json.space();
            if (json.at != json.s.length()) throw json.error("trailing text");
            return value;
        }

        private Object value() {
            space();
            if (at >= s.length()) throw error("unexpected end");
            char c = s.charAt(at);
            if (c == '{') {
                at++;
                Map<String, Object> out = new LinkedHashMap<>();
                space();
                if (peek('}')) return out;
                do {
                    space();
                    String key = string();
                    space();
                    expect(':');
                    out.put(key, value());
                    space();
                    if (peek('}')) return out;
                } while (comma());
                throw error("expected , or }");
            }
            if (c == '[') {
                at++;
                List<Object> out = new ArrayList<>();
                space();
                if (peek(']')) return out;
                do {
                    out.add(value());
                    space();
                    if (peek(']')) return out;
                } while (comma());
                throw error("expected , or ]");
            }
            if (c == '"') return string();
            if (s.startsWith("true", at)) {
                at += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", at)) {
                at += 5;
                return Boolean.FALSE;
            }
            if (s.startsWith("null", at)) {
                at += 4;
                return null;
            }
            int start = at;
            while (at < s.length() && "+-0123456789.eE".indexOf(s.charAt(at)) >= 0) at++;
            if (start == at) throw error("unexpected character");
            return Double.parseDouble(s.substring(start, at));
        }

        private String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (at >= s.length()) throw error("unterminated string");
                char c = s.charAt(at++);
                if (c == '"') return out.toString();
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char e = s.charAt(at++);
                switch (e) {
                    case 'n' -> out.append('\n');
                    case 't' -> out.append('\t');
                    case 'r' -> out.append('\r');
                    case 'b' -> out.append('\b');
                    case 'f' -> out.append('\f');
                    case 'u' -> {
                        out.append((char) Integer.parseInt(s.substring(at, at + 4), 16));
                        at += 4;
                    }
                    default -> out.append(e);
                }
            }
        }

        private boolean comma() {
            space();
            if (at < s.length() && s.charAt(at) == ',') {
                at++;
                space();
                return true;
            }
            return false;
        }

        /** Consumes c if it is next; also accepts it after a trailing comma. */
        private boolean peek(char c) {
            if (at < s.length() && s.charAt(at) == c) {
                at++;
                return true;
            }
            return false;
        }

        private void expect(char c) {
            if (at >= s.length() || s.charAt(at) != c) throw error("expected " + c);
            at++;
        }

        private void space() {
            while (at < s.length()) {
                char c = s.charAt(at);
                if (Character.isWhitespace(c)) at++;
                else if (s.startsWith("//", at)) {
                    int end = s.indexOf('\n', at);
                    at = end < 0 ? s.length() : end;
                } else if (s.startsWith("/*", at)) {
                    int end = s.indexOf("*/", at + 2);
                    at = end < 0 ? s.length() : end + 2;
                } else return;
            }
        }

        private IllegalStateException error(String message) {
            return new IllegalStateException("JSON " + message + " at " + at);
        }
    }
}
