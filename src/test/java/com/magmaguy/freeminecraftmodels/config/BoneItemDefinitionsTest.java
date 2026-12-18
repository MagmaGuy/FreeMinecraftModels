package com.magmaguy.freeminecraftmodels.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class BoneItemDefinitionsTest {
    private static final List<String> GOBLIN_AND_WOLF = List.of(
            "freeminecraftmodels:goblin/head",
            "freeminecraftmodels:goblin/left_arm",
            "freeminecraftmodels:goblin/body",
            "freeminecraftmodels:wolf/tail",
            "freeminecraftmodels:wolf/head");

    @TempDir
    Path assets;

    @Test
    void everyBoneOfAModelWearsTheSameItemModel() {
        assertEquals("freeminecraftmodels:bones/goblin", BoneItemDefinitions.itemModel("freeminecraftmodels:goblin/head"));
        assertEquals("freeminecraftmodels:bones/goblin", BoneItemDefinitions.itemModel("freeminecraftmodels:goblin/left_arm"));
        assertEquals("freeminecraftmodels:bones/wolf", BoneItemDefinitions.itemModel("freeminecraftmodels:wolf/head"));
    }

    @Test
    void aBoneIsToldApartByItsNameWithinTheModel() {
        assertEquals("head", BoneItemDefinitions.part("freeminecraftmodels:goblin/head"));
        assertEquals("left_arm", BoneItemDefinitions.part("freeminecraftmodels:goblin/left_arm"));
    }

    @Test
    void writesOneDefinitionPerModelAndNonePerBone() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF);

        assertEquals(List.of("items/bones/goblin.json", "items/bones/wolf.json"), writtenFiles());
    }

    @Test
    void theDefinitionSelectsEachBoneModelByTheBoneName() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF);

        JsonObject select = definition("goblin").getAsJsonObject("model");
        assertEquals("minecraft:select", select.get("type").getAsString());
        assertEquals("minecraft:custom_model_data", select.get("property").getAsString());
        JsonArray cases = select.getAsJsonArray("cases");
        assertEquals(3, cases.size());
        JsonObject leftArm = caseFor(cases, "left_arm");
        assertEquals("minecraft:model", leftArm.get("type").getAsString());
        assertEquals("freeminecraftmodels:goblin/left_arm", leftArm.get("model").getAsString());
    }

    @Test
    void everyBoneKeepsTheTintItHadInItsOwnDefinition() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF);

        for (var entry : definition("wolf").getAsJsonObject("model").getAsJsonArray("cases")) {
            JsonArray tints = entry.getAsJsonObject().getAsJsonObject("model").getAsJsonArray("tints");
            assertEquals(1, tints.size());
            JsonObject tint = tints.get(0).getAsJsonObject();
            assertEquals("minecraft:custom_model_data", tint.get("type").getAsString());
            assertEquals(0, tint.get("index").getAsInt());
            assertEquals(0xFFFFFF, tint.get("default").getAsInt());
        }
    }

    /** What the bone's display is given at runtime has to name a case the pack holds. */
    @Test
    void whatABoneWearsResolvesToACaseOfAWrittenDefinition() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF);

        for (String bone : GOBLIN_AND_WOLF) {
            String itemModel = BoneItemDefinitions.itemModel(bone);
            assertTrue(itemModel.startsWith("freeminecraftmodels:"));
            Path file = assets.resolve("items/" + itemModel.substring("freeminecraftmodels:".length()) + ".json");
            assertTrue(Files.isRegularFile(file), "no definition for " + itemModel);
            JsonArray cases = JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                    .getAsJsonObject("model").getAsJsonArray("cases");
            assertEquals(bone, caseFor(cases, BoneItemDefinitions.part(bone)).get("model").getAsString());
        }
    }

    /** The files' bytes are the pack's hash, and a changed hash makes every player download the pack again. */
    @Test
    void theOrderBonesArriveInDoesNotChangeTheFiles() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF);
        String goblin = Files.readString(assets.resolve("items/bones/goblin.json"));
        String wolf = Files.readString(assets.resolve("items/bones/wolf.json"));

        List<String> reversed = new ArrayList<>(GOBLIN_AND_WOLF);
        java.util.Collections.reverse(reversed);
        BoneItemDefinitions.write(assets.toFile(), reversed);

        assertEquals(goblin, Files.readString(assets.resolve("items/bones/goblin.json")));
        assertEquals(wolf, Files.readString(assets.resolve("items/bones/wolf.json")));
    }

    /** The client refuses a whole definition that lists one case value twice. */
    @Test
    void aBoneListedTwiceGetsOneCase() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), List.of(
                "freeminecraftmodels:goblin/head", "freeminecraftmodels:goblin/head", "freeminecraftmodels:goblin/body"));

        assertEquals(2, definition("goblin").getAsJsonObject("model").getAsJsonArray("cases").size());
    }

    /** The client refuses a definition with no cases, so a model without drawn bones gets no file. */
    @Test
    void writesNothingWithoutBones() throws IOException {
        BoneItemDefinitions.write(assets.toFile(), List.of());

        assertEquals(List.of(), writtenFiles());
    }

    @Test
    void refusesAnIdThatIsNotABoneOfAModel() {
        assertThrows(IllegalArgumentException.class, () -> BoneItemDefinitions.itemModel("freeminecraftmodels:christmas_hat"));
        assertThrows(IllegalArgumentException.class, () -> BoneItemDefinitions.part("goblin/head"));
        assertFalse(BoneItemDefinitions.isBone("freeminecraftmodels:christmas_hat"));
        assertFalse(BoneItemDefinitions.isBone("minecraft:goblin/head"));
        assertFalse(BoneItemDefinitions.isBone("freeminecraftmodels:/head"));
        assertFalse(BoneItemDefinitions.isBone(null));
        assertTrue(BoneItemDefinitions.isBone("freeminecraftmodels:goblin/head"));
    }

    /** One such id among a server's models used to stop every model from loading. */
    @Test
    void anIdThatIsNotABoneIsLeftOutAndTheRestIsWritten() throws IOException {
        List<String> leftOut = BoneItemDefinitions.write(assets.toFile(), List.of(
                "minecraft:goblin/head", "freeminecraftmodels:goblin/head", "freeminecraftmodels:christmas_hat"));

        assertEquals(List.of("minecraft:goblin/head", "freeminecraftmodels:christmas_hat"), leftOut);
        assertEquals(List.of("items/bones/goblin.json"), writtenFiles());
        assertEquals(1, definition("goblin").getAsJsonObject("model").getAsJsonArray("cases").size());
    }

    /** A group left unnamed in the model file gives a bone whose id ends in the slash. It is drawn like any other. */
    @Test
    void aBoneWithoutANameIsDrawnUnderAnEmptyCase() throws IOException {
        String unnamed = "freeminecraftmodels:goblin/";
        assertTrue(BoneItemDefinitions.isBone(unnamed));
        assertEquals("freeminecraftmodels:bones/goblin", BoneItemDefinitions.itemModel(unnamed));
        assertEquals("", BoneItemDefinitions.part(unnamed));

        assertEquals(List.of(), BoneItemDefinitions.write(assets.toFile(), List.of(unnamed, "freeminecraftmodels:goblin/head")));

        JsonArray cases = definition("goblin").getAsJsonObject("model").getAsJsonArray("cases");
        assertEquals(2, cases.size());
        assertEquals(unnamed, caseFor(cases, "").get("model").getAsString());
    }

    /** A pack missing one model's definition must not be published, but the other models keep theirs. */
    @Test
    void aModelThatCannotBeWrittenIsReportedAfterTheOthersAreWritten() throws IOException {
        // A folder where goblin's file belongs makes that one write fail.
        Files.createDirectories(assets.resolve("items/bones/goblin.json"));

        IOException failure = assertThrows(IOException.class, () -> BoneItemDefinitions.write(assets.toFile(), GOBLIN_AND_WOLF));

        assertTrue(failure.getMessage().contains("goblin"), failure.getMessage());
        assertFalse(failure.getMessage().contains("wolf"), failure.getMessage());
        assertEquals(2, definition("wolf").getAsJsonObject("model").getAsJsonArray("cases").size());
    }

    private JsonObject definition(String model) throws IOException {
        return JsonParser.parseString(Files.readString(assets.resolve("items/bones/" + model + ".json"))).getAsJsonObject();
    }

    private static JsonObject caseFor(JsonArray cases, String when) {
        for (var entry : cases) {
            JsonObject object = entry.getAsJsonObject();
            if (object.get("when").getAsString().equals(when)) return object.getAsJsonObject("model");
        }
        return fail("no case for " + when);
    }

    private List<String> writtenFiles() throws IOException {
        if (!Files.exists(assets.resolve("items"))) return List.of();
        try (Stream<Path> files = Files.walk(assets.resolve("items"))) {
            return files.filter(Files::isRegularFile)
                    .map(file -> assets.relativize(file).toString().replace('\\', '/'))
                    .sorted().toList();
        }
    }
}
