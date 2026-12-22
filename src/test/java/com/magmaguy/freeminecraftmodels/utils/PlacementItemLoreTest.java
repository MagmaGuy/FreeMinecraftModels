package com.magmaguy.freeminecraftmodels.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A placement item promises a pickup only for props that give the item back. */
class PlacementItemLoreTest {
    @Test
    void onlyAPropWithThePickupScriptPromisesAPickup() {
        // Word for word what these items always said, so new ones still stack with them.
        List<String> pickup = List.of("", "&7Right-click on a block to place", "&7Punch to pick back up", "", "&8Model: chair");
        assertEquals(pickup, ModelItemFactory.defaultLore("chair", List.of("storage_single.lua", "pickupable.lua")));
        assertEquals(pickup, ModelItemFactory.defaultLore("chair", List.of("pickupable")));
        List<String> plain = List.of("", "&7Right-click on a block to place", "", "&8Model: chair");
        assertEquals(plain, ModelItemFactory.defaultLore("chair", List.of()));
        assertEquals(plain, ModelItemFactory.defaultLore("chair", List.of("storage_single.lua")));
    }
}
