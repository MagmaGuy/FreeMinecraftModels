package com.magmaguy.freeminecraftmodels.seasonal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.magmaguy.magmacore.util.Logger;
import com.magmaguy.magmacore.util.VersionChecker;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Salmon;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Christmas hat fitted to the heads of vanilla mobs, which have no model file to measure.
 *
 * <p>The heads come from {@value #RESOURCE}, a table read out of the Minecraft and Bedrock clients by the tools in
 * {@code tools/vanilla-heads}. Each row is one head of one mob as Java draws it, and as Bedrock draws it where that
 * differs: its cubes in Blockbench pixels, y up, facing -z, feet at y = 0, in the head's unturned frame, with the point
 * the head turns about and how it is turned at rest. The hat is fitted to those cubes with the rule models use (see
 * {@link HatFit}), so a placement's anchor and rotation are in the same unturned head frame. A row can correct the
 * rule where a vanilla head needs it: "skull" names the skull's cube by index, "open" lists cubes with a see-through
 * top, "support" and "carry" replace HatFit's support and carry shares for that head, and "lean" lets the hat tilt
 * with a skull face up to that many degrees from level, where HatFit stands it upright past 35. Lean is Java's alone:
 * a Bedrock hat stands level whatever its head does (see {@link BedrockHats}), so it keeps the upright fit.
 *
 * <p>A mob is looked up by its type, its variant where the variant changes the model (the cow's, pig's and chicken's
 * climate, the salmon's size) and whether it is a baby. A baby without a row of its own wears no hat.
 */
final class VanillaHeads {
    static final String RESOURCE = "seasonal/vanilla_heads.json";
    /** The variant whose model stands in for a variant the table does not list. */
    private static final String FALLBACK_VARIANT = "temperate";

    private static volatile Map<Key, List<Head>> heads = Map.of();

    private VanillaHeads() {
    }

    /** Which mobs share a head: the type, the variant name as the table writes it or null, and whether a baby. */
    record Key(EntityType type, String variant, boolean baby) {
    }

    /**
     * One head of a vanilla mob and the hat fitted to it, for Java and for Bedrock. The pivot is where the head turns,
     * the rest rotation how it is turned before the mob looks anywhere, and the placement where the hat stands in the
     * head's unturned frame. The head is drawn at the renderer scale times the baby scale, times the mob's own scale.
     * A head slot means the renderer draws a helmet or a mob head worn on that head.
     */
    record Head(String name, Vector3f pivot, Quaternionf rest, HatFit.Placement java,
                Vector3f bedrockPivot, Quaternionf bedrockRest, HatFit.Placement bedrock,
                float rendererScale, float babyScale, float bedrockRendererScale, float bedrockBabyScale,
                boolean headSlot) {
    }

    /** What reading the table gave: the fitted heads, the rows for types this server lacks and the heads left bare. */
    private record Table(Map<Key, List<Head>> heads, int unknownTypes, int unfitted) {
    }

    /** Fits the hat to every head in the table. Reads the stream only, so it runs without a server. */
    static Map<Key, List<Head>> fit(InputStream json, HatFit.Brim brim) {
        return read(json, brim).heads();
    }

    /** Fits the hat to the table in the plugin jar; without a hat, no vanilla mob wears one. */
    static void load(HatFit.Brim brim) {
        if (brim == null) {
            heads = Map.of();
            return;
        }
        try (InputStream stream = VanillaHeads.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                heads = Map.of();
                Logger.warn("The vanilla head table " + RESOURCE + " is missing from the plugin, so no vanilla mob wears a Christmas hat.");
                return;
            }
            Table table = read(stream, brim);
            heads = table.heads();
            int fitted = 0;
            for (List<Head> list : table.heads().values()) fitted += list.size();
            String message = "Fitted the Christmas hat to " + fitted + " vanilla mob heads";
            if (table.unknownTypes() > 0) message += ", skipped " + table.unknownTypes() + " for mob types this server does not have";
            if (table.unfitted() > 0) message += ", left " + table.unfitted() + " bare that the hat could not be fitted to";
            Logger.info(message + ".");
        } catch (IOException | RuntimeException unreadable) {
            heads = Map.of();
            Logger.warn("Could not read the vanilla head table " + RESOURCE + ", so no vanilla mob wears a Christmas hat: "
                    + unreadable.getMessage());
        }
    }

    /** The heads of this mob that wear a hat; empty when it has none in the table. */
    static List<Head> of(LivingEntity entity) {
        Map<Key, List<Head>> table = heads;
        if (table.isEmpty()) return List.of();
        EntityType type = entity.getType();
        boolean baby = entity instanceof Ageable ageable && !ageable.isAdult();
        String variant = variant(entity);
        if (variant != null) {
            List<Head> found = table.get(new Key(type, variant, baby));
            if (found != null) return found;
        }
        List<Head> found = table.get(new Key(type, null, baby));
        if (found != null) return found;
        // A variant the table does not know, such as one a data pack adds, is drawn with the temperate model, as are
        // cows, pigs and chickens before 1.21.5, which have that model alone and no variant to read.
        return table.getOrDefault(new Key(type, FALLBACK_VARIANT, baby), List.of());
    }

    /** Every fitted head by mob. */
    static Map<Key, List<Head>> all() {
        return heads;
    }

    /**
     * The variant name the table uses for mobs whose model changes with it; null for every other mob, and for cows,
     * pigs and chickens before 1.21.5, which had no variants.
     */
    private static String variant(LivingEntity entity) {
        if (entity instanceof Salmon salmon)
            return salmon.getVariant() == null ? null : salmon.getVariant().name().toLowerCase(Locale.ROOT);
        EntityType type = entity.getType();
        if (type != EntityType.COW && type != EntityType.PIG && type != EntityType.CHICKEN) return null;
        if (VersionChecker.serverVersionOlderThan(21, 5)) return null;
        return ClimateVariants.of(entity);
    }

    /**
     * The climate variants of 1.21.5. The variant is fetched by name: FMM declares an older api-version, so Spigot
     * rewrites a compiled reference to Cow into one to AbstractCow, which has no variant, and a direct call fails on
     * every cow. Its key comes from Keyed, which Spigot and Paper both have; Spigot's RegistryAware is missing on
     * Paper, where naming it failed every cow, pig and chicken.
     */
    private static final class ClimateVariants {
        private ClimateVariants() {
        }

        static String of(LivingEntity entity) {
            EntityType type = entity.getType();
            if (type != EntityType.COW && type != EntityType.PIG && type != EntityType.CHICKEN) return null;
            try {
                return entity.getClass().getMethod("getVariant").invoke(entity) instanceof Keyed variant
                        ? name(variant.getKey()) : null;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unreadable) {
                return null;
            }
        }

        /** A vanilla variant by its bare name; one a data pack adds keeps its namespace, so it finds no row. */
        private static String name(NamespacedKey key) {
            if (key == null) return null;
            return NamespacedKey.MINECRAFT.equals(key.getNamespace()) ? key.getKey() : key.toString();
        }
    }

    private static Table read(InputStream json, HatFit.Brim brim) {
        JsonObject root;
        try (Reader reader = new InputStreamReader(json, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
        Map<Key, List<Head>> fitted = new LinkedHashMap<>();
        int unknownTypes = 0, unfitted = 0;
        for (JsonElement element : root.getAsJsonArray("entries")) {
            JsonObject entry = element.getAsJsonObject();
            EntityType type;
            try {
                type = EntityType.valueOf(entry.get("type").getAsString());
            } catch (IllegalArgumentException unknown) {
                unknownTypes++;
                continue;
            }
            String name = entry.get("head").getAsString();
            Pose java = Pose.of(entry, name, brim, true);
            JsonObject bedrockEntry = entry.has("bedrock") ? entry.getAsJsonObject("bedrock") : null;
            Pose bedrock = bedrockEntry != null ? Pose.of(bedrockEntry, name, brim, false)
                    : entry.has("lean") ? Pose.of(entry, name, brim, false) : java;
            if (java.placement() == null || bedrock.placement() == null) {
                unfitted++;
                continue;
            }
            JsonElement variant = entry.get("variant");
            Key key = new Key(type, variant == null || variant.isJsonNull() ? null : variant.getAsString(),
                    entry.get("baby").getAsBoolean());
            fitted.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Head(name,
                    java.pivot(), java.rest(), java.placement(), bedrock.pivot(), bedrock.rest(), bedrock.placement(),
                    java.rendererScale(), java.babyScale(), bedrock.rendererScale(), bedrock.babyScale(),
                    entry.get("headSlot").getAsBoolean()));
        }
        Map<Key, List<Head>> frozen = new LinkedHashMap<>();
        fitted.forEach((key, list) -> frozen.put(key, List.copyOf(list)));
        return new Table(Collections.unmodifiableMap(frozen), unknownTypes, unfitted);
    }

    /** One client's numbers for a head and the hat fitted to them. */
    private record Pose(Vector3f pivot, Quaternionf rest, HatFit.Placement placement, float rendererScale,
                        float babyScale) {
        /** The pose of a head and its fitted hat; a hat that cannot {@code tilt} ignores the row's lean. */
        static Pose of(JsonObject numbers, String head, HatFit.Brim brim, boolean tilt) {
            Quaternionf rest = quaternion(numbers.getAsJsonArray("restRotation"));
            // Cubes listed as open have a see-through top, such as the creaking's ring of twigs: they are drawn but
            // carry nothing, so the hat is fitted without them.
            List<Integer> open = new ArrayList<>();
            if (numbers.has("open")) for (JsonElement index : numbers.getAsJsonArray("open")) open.add(index.getAsInt());
            List<HatFit.Box> all = new ArrayList<>(), cubes = new ArrayList<>(), own = new ArrayList<>();
            JsonArray cubeArray = numbers.getAsJsonArray("cubes");
            for (int index = 0; index < cubeArray.size(); index++) {
                JsonObject cube = cubeArray.get(index).getAsJsonObject();
                Vector3f from = vector(cube.getAsJsonArray("from")), to = vector(cube.getAsJsonArray("to"));
                HatFit.Box box = HatFit.Box.cube(new Vector3f(from).min(to), new Vector3f(from).max(to),
                        quaternion(cube.getAsJsonArray("rotation")), vector(cube.getAsJsonArray("pivot")));
                all.add(box);
                if (open.contains(index)) continue;
                cubes.add(box);
                if (head.equalsIgnoreCase(cube.get("part").getAsString())) own.add(box);
            }
            // As on a model, the skull is the head's own largest cube, or the largest of the parts under it when the
            // head holds none of its own: the zombie's skull is its head, not the hat layer drawn over it. Where that
            // picks wrong, the table names the skull's cube: the camel's upright head, not its larger neck block.
            HatFit.Box skull = numbers.has("skull") ? all.get(numbers.get("skull").getAsInt())
                    : HatFit.largest(own.isEmpty() ? cubes : own);
            Float support = numbers.has("support") ? numbers.get("support").getAsFloat() : null;
            Float carry = numbers.has("carry") ? numbers.get("carry").getAsFloat() : null;
            Float lean = tilt && numbers.has("lean") ? numbers.get("lean").getAsFloat() : null;
            HatFit.Placement placement = skull == null ? null
                    : HatFit.place(new HatFit.HeadShape(cubes, skull, rest, support, carry, lean), brim, null);
            return new Pose(vector(numbers.getAsJsonArray("pivot")), rest, placement,
                    numbers.get("rendererScale").getAsFloat(), numbers.get("babyScale").getAsFloat());
        }
    }

    private static Vector3f vector(JsonArray array) {
        return new Vector3f(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat());
    }

    /** A quaternion written as x, y, z, w. */
    private static Quaternionf quaternion(JsonArray array) {
        return new Quaternionf(array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat(),
                array.get(3).getAsFloat()).normalize();
    }
}
