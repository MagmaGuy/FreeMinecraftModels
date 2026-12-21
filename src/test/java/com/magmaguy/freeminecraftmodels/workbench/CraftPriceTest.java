package com.magmaguy.freeminecraftmodels.workbench;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CraftPriceTest {
    private final YamlConfiguration bench = new YamlConfiguration();
    private final YamlConfiguration legacy = new YamlConfiguration();
    private final YamlConfiguration model = new YamlConfiguration();
    private final YamlConfiguration owner = new YamlConfiguration();

    private double price() { return FurnitureCatalog.craftPrice(owner, model, legacy, bench); }

    @Test void defaultsAndOverridesAreIndependentOfMaterialsAndShopPrice() {
        assertEquals(0, FurnitureCatalog.craftPrice(null, null, null, bench));
        bench.set("defaultCraftPrice", 3);
        assertEquals(3, price());
        legacy.set("craftPrice", 7);
        owner.set("shopPrice", 100);
        owner.set("cost.STONE", 5);
        assertEquals(7, price());
        model.set("craftPrice", 12.5);
        assertEquals(12.5, price());
        owner.set("craftPrice", 0);
        assertEquals(0, price());
    }

    @Test void invalidAmountsCannotBecomeFreeRecipes() {
        for (Object bad : new Object[] {-1, Double.NaN, Double.POSITIVE_INFINITY, "1.5", true}) {
            owner.set("craftPrice", bad);
            assertThrows(IllegalArgumentException.class, this::price);
        }
        owner.set("craftPrice", null);
        bench.set("defaultCraftPrice", -1);
        assertThrows(IllegalArgumentException.class, this::price);
    }

    @Test void paidRecipeRequiresReviewAndNeverRegistersAsAFreeShape() {
        var paid = new FurnitureCatalog.Entry("chair", "Chair", "", "", "", null, "test", true, 12.5, true, 75);
        assertTrue(paid.requiresDetails());
        assertFalse(paid.legacyShape());
        assertEquals(75, paid.price());
        assertEquals(12.5, paid.craftPrice());
        var free = new FurnitureCatalog.Entry("chair", "Chair", "", "", "", null, "test", true, 0, true, 75);
        assertTrue(free.legacyShape());
    }
}
