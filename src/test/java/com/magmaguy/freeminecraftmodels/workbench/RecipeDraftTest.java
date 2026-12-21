package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft.Mode;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft.Values;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RecipeDraftTest {
    private static final String ORIGINAL = """
            # Owner settings
            models:
              - model: Chair
                permission: server.rank
                preview: { yaw: 138 }
                cost: { "#minecraft:planks": 6 }
                shopPrice: 75
              - model: lamp
                enabled: false
            """;

    private final Values base = new Values(Mode.BOTH, Map.of("OAK_FENCE", 4), 0, 100);
    private final PlayerContent source = new PlayerContent(5, Set.of(), Map.of(), Map.of(), new YamlConfiguration(), ORIGINAL);

    @Test void changeOnlyFeeLeavesInheritedMaterialsAlone() {
        var row = new LinkedHashMap<String,Object>();
        RecipeDraft.patch(row, base, new Values(Mode.BOTH, base.items(), 12.5, 100), false);
        assertEquals(Map.of("craftPrice", 12.5), row);
        assertThrows(UnsupportedOperationException.class, () -> base.items().clear());
    }

    @Test void modesAndPricesRoundTripWithoutDroppingOtherFields() {
        var shop = new Values(Mode.SHOP, Map.of(), 0, 75);
        var next = source.edit("chair", row -> RecipeDraft.patch(row, base, shop, false));
        var entry = next.furniture().get("chair");
        assertTrue(entry.getConfigurationSection("cost").getKeys(false).isEmpty());
        assertTrue(entry.getBoolean("shopEnabled"));
        assertEquals(75, entry.getDouble("shopPrice"));
        assertEquals("server.rank", entry.getString("permission"));
        assertEquals(138, entry.getInt("preview.yaw"));
        assertFalse(next.furniture().get("lamp").getBoolean("enabled"));
        var craft = new Values(Mode.CRAFT, Map.of("#minecraft:planks", 6), 12.5, 75);
        var restored = next.edit("chair", row -> RecipeDraft.patch(row, shop, craft, false));
        var chair = restored.furniture().get("chair");
        assertFalse(chair.getBoolean("shopEnabled"));
        assertEquals(6, chair.getInt("cost.#minecraft:planks"));
        assertEquals(12.5, chair.getDouble("craftPrice"));
        assertTrue(restored.overrideText().startsWith("# Owner settings"));
    }

    @Test void resetClearsOnlyEditorSettings() {
        var reset = source.edit("chair", row -> RecipeDraft.patch(row, base, base, true));
        assertEquals(Set.of("model", "permission", "preview"), reset.furniture().get("chair").getKeys(false));
        var clean = reset.edit("lamp", row -> RecipeDraft.patch(row, base, base, true));
        assertFalse(clean.furniture().containsKey("lamp"));
    }

    @Test void refuseStaleOrExternallyEditedFile(@TempDir Path root) throws Exception {
        Path path = Files.writeString(root.resolve(PlayerContent.OVERRIDES), ORIGINAL);
        var next = source.edit("chair", row -> row.put("enabled", false));
        source.replaceOverrides(path, next);
        assertEquals(next.overrideText(), Files.readString(path));
        assertThrows(ConcurrentModificationException.class, () -> source.replaceOverrides(path, next));
        Files.writeString(path, "# manually edited\n");
        assertThrows(ConcurrentModificationException.class, () -> next.replaceOverrides(path, source));
        assertEquals("# manually edited\n", Files.readString(path));
        try (var files = Files.list(root)) { assertEquals(1, files.count()); }
    }
}
