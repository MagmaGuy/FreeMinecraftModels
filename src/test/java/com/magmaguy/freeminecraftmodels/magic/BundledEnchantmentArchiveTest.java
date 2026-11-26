package com.magmaguy.freeminecraftmodels.magic;

import com.magmaguy.magmacore.config.OutdatedConfigurationArchive;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * outdated-config-keys.yml retires unedited copies of the enchantment effects released before 9666b6cb, so the
 * current effect is written again. A current effect listed there would be archived and rewritten on every start.
 */
class BundledEnchantmentArchiveTest {
    private static final List<String> RETIRED = List.of("aqua_prodder", "aquatic_relocator",
            "arboreal_terminator", "brrrpack", "cave_compendium", "chicken_staff", "entropy_scythe", "formula_7",
            "inertial_persuader", "sediment_surveyor", "velocity_enhancer_mk1", "velocity_enhancer_mk2");
    /** cave_compendium.lua as released in 2.12.4 to 2.17.0. */
    private static final String CAVE_COMPENDIUM_2_17_0 =
            "02db7c5d493b7f8438566b776d9a230a6a0ccc694e260b7c72fa07729ba1094e";

    @TempDir
    Path folder;

    private static byte[] resource(String name) throws Exception {
        try (InputStream in = BundledEnchantmentArchiveTest.class.getResourceAsStream("/" + name)) {
            assertNotNull(in, name);
            return in.readAllBytes();
        }
    }

    /** The rule hashes a file's text with its carriage returns removed. */
    private static String hash(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.replace("\r", "").getBytes(StandardCharsets.UTF_8)));
    }

    private static Map<String, Set<String>> listedEnchantments() throws Exception {
        YamlConfiguration rules = new YamlConfiguration();
        rules.loadFromString(new String(resource(OutdatedConfigurationArchive.RULES_RESOURCE), StandardCharsets.UTF_8));
        Map<String, Set<String>> listed = new HashMap<>();
        for (Map<?, ?> rule : rules.getMapList("enchantments"))
            for (Object file : (List<?>) rule.get("files"))
                for (Object hash : (List<?>) rule.get("sha256"))
                    listed.computeIfAbsent(file.toString(), ignored -> new HashSet<>()).add(hash.toString());
        return listed;
    }

    @Test
    void everyChangedEffectIsListedAndNoCurrentEffectIs() throws Exception {
        Map<String, Set<String>> listed = listedEnchantments();
        assertEquals(RETIRED.stream().map(name -> name + ".lua").collect(java.util.stream.Collectors.toSet()),
                listed.keySet());
        for (String name : RETIRED) {
            String current = new String(resource("enchantments/" + name + ".lua"), StandardCharsets.UTF_8);
            assertFalse(listed.get(name + ".lua").contains(hash(current)),
                    "the shipped " + name + ".lua is listed for archiving, so it would be replaced on every start");
        }
    }

    @Test
    void anUneditedReleasedEffectIsArchivedAndEditedOrCurrentOnesStay() throws Exception {
        // MagmaCore's own parser and file pass, as FreeMinecraftModels runs them before writing defaults.
        Method readRules = OutdatedConfigurationArchive.class.getDeclaredMethod("readRules", byte[].class);
        readRules.setAccessible(true);
        Object rules = readRules.invoke(null, (Object) resource(OutdatedConfigurationArchive.RULES_RESOURCE));
        Method archive = OutdatedConfigurationArchive.class.getDeclaredMethod("archive", Path.class, Path.class, Map.class);
        archive.setAccessible(true);

        String current = new String(resource("enchantments/cave_compendium.lua"), StandardCharsets.UTF_8);
        String released = current.replace("not em.location.can_build(player, loc)", "em.location.is_protected(loc)");
        assertEquals(CAVE_COMPENDIUM_2_17_0, hash(released), "the 2.17.0 text is rebuilt exactly");

        Path data = Files.createDirectories(folder.resolve("FreeMinecraftModels"));
        Path enchantments = Files.createDirectories(data.resolve("enchantments"));
        // A Windows server's copy may carry CRLF line endings.
        String windowsCopy = released.replace("\r", "").replace("\n", "\r\n");
        Files.writeString(enchantments.resolve("cave_compendium.lua"), windowsCopy);
        Files.write(enchantments.resolve("cave_compendium.yml"), resource("enchantments/cave_compendium.yml"));
        Files.writeString(enchantments.resolve("sediment_surveyor.lua"), released + "-- my edit\n");
        Files.write(enchantments.resolve("brrrpack.lua"), resource("enchantments/brrrpack.lua"));
        Path storage = folder.resolve("MagmaCore").resolve(OutdatedConfigurationArchive.DIRECTORY);

        List<?> archived = (List<?>) archive.invoke(null, data, storage, rules);

        assertEquals(1, archived.size());
        assertFalse(Files.exists(enchantments.resolve("cave_compendium.lua")));
        assertTrue(Files.exists(enchantments.resolve("cave_compendium.yml")));
        assertTrue(Files.exists(enchantments.resolve("sediment_surveyor.lua")));
        assertTrue(Files.exists(enchantments.resolve("brrrpack.lua")));
        try (Stream<Path> files = Files.walk(storage)) {
            List<Path> originals = files.filter(Files::isRegularFile).toList();
            assertEquals(1, originals.size());
            assertEquals(windowsCopy, Files.readString(originals.getFirst()));
        }
    }
}
