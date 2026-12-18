package com.magmaguy.freeminecraftmodels.config;

import com.google.gson.Gson;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The item definitions a model's bones are shown through. A bone's display entity wears an item
 * whose item model names a definition under {@code assets/freeminecraftmodels/items}.
 *
 * <p>Every bone of a model shares one definition, {@code items/bones/<model>.json}. It is a
 * {@code minecraft:select} on the item's custom model data string, with one case per bone that
 * leads to that bone's geometry. Up to 2.19.4 each bone had a file of its own,
 * {@code items/<model>/<bone>.json}; those were nine in ten of the pack's item definitions, and
 * each file costs a zip more in headers than in content.
 *
 * <p>{@link #itemModel} and {@link #part} are what a bone's display is given, and {@link #write}
 * is what the pack holds for it. They live together so the two cannot drift apart.
 */
public final class BoneItemDefinitions {
    private static final String NAMESPACE = "freeminecraftmodels:";
    /**
     * Folder under {@code items} for the shared definitions. ResourcePackManager maps every
     * definition in a subfolder other than {@code display} and {@code particle} to Bedrock under
     * the bone carrier item alone, so this has to stay a subfolder.
     */
    private static final String FOLDER = "bones/";

    private BoneItemDefinitions() {
    }

    /**
     * The item model a bone's display wears, {@code freeminecraftmodels:bones/<model>}.
     *
     * @param boneModelID the bone's geometry, {@code freeminecraftmodels:<model>/<bone>}
     */
    public static String itemModel(String boneModelID) {
        return NAMESPACE + FOLDER + model(boneModelID);
    }

    /**
     * Which case of {@link #itemModel} draws the bone: its name within the model. It goes into
     * the item's custom model data strings at index 0.
     */
    public static String part(String boneModelID) {
        return boneModelID.substring(separator(boneModelID) + 1);
    }

    /**
     * Writes {@code items/bones/<model>.json} for every model that has a bone among
     * {@code boneModelIDs}. A model without bones gets no file: the client refuses a definition
     * with no cases.
     *
     * <p>The files' bytes do not depend on the order the bones arrive in. They are part of the
     * pack's hash, and a hash that changes between boots makes every player download the pack again.
     */
    public static void write(File freeMinecraftModelsAssets, Collection<String> boneModelIDs) throws IOException {
        // Sorted, and a set: the client also refuses a definition that lists one case value twice.
        Map<String, TreeSet<String>> partsByModel = new TreeMap<>();
        for (String boneModelID : boneModelIDs)
            partsByModel.computeIfAbsent(model(boneModelID), ignored -> new TreeSet<>()).add(part(boneModelID));

        Gson gson = new Gson();
        for (Map.Entry<String, TreeSet<String>> entry : partsByModel.entrySet()) {
            File file = new File(freeMinecraftModelsAssets, "items/" + FOLDER + entry.getKey() + ".json");
            Files.createDirectories(file.getParentFile().toPath());
            Files.writeString(file.toPath(), gson.toJson(definition(entry.getKey(), entry.getValue())),
                    StandardCharsets.UTF_8);
        }
    }

    // LinkedHashMap throughout: the maps are serialised straight to disk, so their iteration order
    // is the file's byte order. Map.of orders its keys differently on every server start.
    private static Map<String, Object> definition(String model, Collection<String> parts) {
        List<Object> cases = new ArrayList<>();
        for (String part : parts) {
            Map<String, Object> tint = new LinkedHashMap<>();
            tint.put("type", "minecraft:custom_model_data");
            tint.put("index", 0);
            tint.put("default", 0xFFFFFF);

            Map<String, Object> bone = new LinkedHashMap<>();
            bone.put("tints", List.of(tint));
            bone.put("type", "minecraft:model");
            bone.put("model", NAMESPACE + model + "/" + part);

            Map<String, Object> selected = new LinkedHashMap<>();
            selected.put("when", part);
            selected.put("model", bone);
            cases.add(selected);
        }

        Map<String, Object> select = new LinkedHashMap<>();
        select.put("type", "minecraft:select");
        select.put("property", "minecraft:custom_model_data");
        select.put("cases", cases);

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("model", select);
        return root;
    }

    private static String model(String boneModelID) {
        return boneModelID.substring(NAMESPACE.length(), separator(boneModelID));
    }

    /** Where the model's name ends and the bone's begins. Neither can hold a slash of its own. */
    private static int separator(String boneModelID) {
        int separator = boneModelID == null ? -1 : boneModelID.lastIndexOf('/');
        if (boneModelID == null || !boneModelID.startsWith(NAMESPACE)
                || separator <= NAMESPACE.length() || separator == boneModelID.length() - 1)
            throw new IllegalArgumentException("Not a bone of a model: " + boneModelID);
        return separator;
    }
}
