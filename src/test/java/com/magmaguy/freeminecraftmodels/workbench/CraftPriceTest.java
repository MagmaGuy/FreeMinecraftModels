package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.content.PlayerModel;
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

    private FurnitureCatalog.Entry listing(String yaml) throws Exception {
        owner.loadFromString("enabled: true\ncost: {}\n" + yaml);
        return FurnitureCatalog.resolve(new PlayerModel("chair", null, null, null), owner, null, null, bench);
    }

    @Test void moneyOnlyIsASingleShopPriceWithoutACraftingRoute() throws Exception {
        var entry = listing("craftPrice: 12.5");
        assertTrue(entry.sale());
        assertEquals(12.5, entry.price());
        assertEquals(0, entry.craftPrice());
        assertNull(entry.cost());
        assertFalse(entry.legacyShape());
        var explicit = listing("shopPrice: 42");
        assertTrue(explicit.sale());
        assertEquals(42, explicit.price());
        assertEquals(42, listing("shopPrice: 42\ncraftPrice: 12.5").price());
        assertFalse(listing("shopEnabled: false\ncraftPrice: 12.5").sale());
        assertFalse(listing("craftPrice: 0").sale());
        bench.set("defaultCraftPrice", 7);
        assertEquals(7, listing("").price());
        assertFalse(listing("craftPrice: 0").sale());
    }

    @Test void anOwnersBlankPermissionOpensThePieceToEveryone() throws Exception {
        assertEquals("server.vip", listing("shopPrice: 42\npermission: server.vip").permission());
        assertEquals("", listing("shopPrice: 42\npermission: ''").permission());
        assertThrows(IllegalArgumentException.class, () -> listing("shopPrice: 42\npermission: 5"));
    }

    @Test void missingOrInvalidCostsDoNotOptOutOfMaterials() throws Exception {
        assertFalse(FurnitureCatalog.noMaterials(null, null));
        legacy.loadFromString("shape: []\ningredients: {}");
        assertTrue(FurnitureCatalog.noMaterials(null, legacy));
        legacy.set("shape", java.util.List.of("A"));
        assertFalse(FurnitureCatalog.noMaterials(null, legacy));
        model.loadFromString("cost: {}");
        assertTrue(FurnitureCatalog.noMaterials(model, legacy));
        model.set("cost", "invalid");
        assertFalse(FurnitureCatalog.noMaterials(model, legacy));
        owner.set("cost.STONE", 0);
        assertFalse(FurnitureCatalog.noMaterials(owner, null));
    }
}
