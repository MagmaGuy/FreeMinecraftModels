package com.magmaguy.freeminecraftmodels.magic;

import org.junit.jupiter.api.Test;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The bundled enchantments ask whether the wielder may build where the effect lands
 * ({@code em.location.can_build}), not whether any claim or region exists there
 * ({@code em.location.is_protected}), which refused claim owners in their own claims.
 */
class BundledEnchantmentScriptsTest {
    private static final List<String> REGION_GATED = List.of("aqua_prodder", "aquatic_relocator",
            "arboreal_terminator", "brrrpack", "cave_compendium", "chicken_staff", "entropy_scythe", "formula_7",
            "inertial_persuader", "sediment_surveyor", "velocity_enhancer_mk1", "velocity_enhancer_mk2");

    @Test
    void noBundledEnchantmentAsksOnlyWhetherAClaimExists() throws Exception {
        URL directory = BundledEnchantmentScriptsTest.class.getResource("/enchantments");
        assertNotNull(directory);
        List<Path> scripts;
        try (Stream<Path> files = Files.list(Path.of(directory.toURI()))) {
            scripts = files.filter(file -> file.getFileName().toString().endsWith(".lua")).toList();
        }
        assertFalse(scripts.isEmpty());
        for (Path script : scripts) {
            String source = Files.readString(script, StandardCharsets.UTF_8);
            assertFalse(source.contains("em.location.is_protected("), script.getFileName().toString());
        }
        for (String name : REGION_GATED) {
            String source = Files.readString(Path.of(directory.toURI()).resolve(name + ".lua"), StandardCharsets.UTF_8);
            assertTrue(source.contains("em.location.can_build("), name);
        }
    }
}
