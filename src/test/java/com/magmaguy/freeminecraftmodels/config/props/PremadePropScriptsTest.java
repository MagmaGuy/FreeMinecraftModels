package com.magmaguy.freeminecraftmodels.config.props;

import com.magmaguy.freeminecraftmodels.config.props.premade.PickupablePropConfig;
import com.magmaguy.freeminecraftmodels.config.props.premade.StorageDoublePropConfig;
import com.magmaguy.freeminecraftmodels.config.props.premade.StorageSinglePropConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Inside a claim or region the premade pickup and storage scripts let in players who may build there, not only
 * ops (Discord ticket 1575468394596143225), and an unedited copy of the 2.16.0/2.17.0 default on disk upgrades.
 */
class PremadePropScriptsTest {
    /** SHA-256 of each default as 2.16.0 and 2.17.0 wrote it, line endings LF. */
    private static final Map<String, String> RELEASED = Map.of(
            "pickupable.lua", "1d1b0c6799b1318ae384cfc93291218df8a56b19086a326f5bdeda685cc8a721",
            "storage_single.lua", "3db8855ea5b2216a61f8c993e6154909870de7f89f0036ae452c8d9ee56ce1aa",
            "storage_double.lua", "eaaf41a4140699a94cc6dcecc8b8ed8938ccdabf40c20ef4bb89a92a147ef528");

    private static final List<PropScriptLuaConfigFields> SCRIPTS =
            List.of(new PickupablePropConfig(), new StorageSinglePropConfig(), new StorageDoublePropConfig());

    @TempDir
    Path scripts;

    @Test
    void playerChecksAskWhetherThatPlayerMayBuild() {
        for (PropScriptLuaConfigFields script : SCRIPTS) {
            String source = script.getSource();
            assertTrue(source.contains("em.location.can_build(player, "), script.getFilename());
            assertTrue(source.contains("em.location.is_in_dungeon("), script.getFilename());
            assertTrue(source.contains("freeminecraftmodels.bypassregionprotection"), script.getFilename());
            assertFalse(RELEASED.get(script.getFilename()).equals(sha256(source)), script.getFilename());
        }
    }

    @Test
    void releasedDefaultsAreRecognisedAsUnedited() {
        for (PropScriptLuaConfigFields script : SCRIPTS) {
            assertTrue(script.getLegacySources().stream().map(PremadePropScriptsTest::sha256)
                            .anyMatch(RELEASED.get(script.getFilename())::equals),
                    script.getFilename() + " lists its released default as a legacy source");
        }
    }

    @Test
    void anUneditedReleasedScriptUpgradesAndAnEditedOneStays() throws Exception {
        PickupablePropConfig pickupable = new PickupablePropConfig();
        String released = pickupable.getLegacySources().get(0).replace("\n", "\r\n");
        Files.writeString(scripts.resolve("pickupable.lua"), released, StandardCharsets.UTF_8);
        String edited = new StorageDoublePropConfig().getLegacySources().get(0) + "-- my edit\n";
        Files.writeString(scripts.resolve("storage_double.lua"), edited, StandardCharsets.UTF_8);

        new PropScriptLuaConfig(scripts.toFile());

        assertEquals(pickupable.getSource(), Files.readString(scripts.resolve("pickupable.lua")));
        assertEquals(edited, Files.readString(scripts.resolve("storage_double.lua")));
        assertEquals(new StorageSinglePropConfig().getSource(), Files.readString(scripts.resolve("storage_single.lua")));
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.replace("\r", "").getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
