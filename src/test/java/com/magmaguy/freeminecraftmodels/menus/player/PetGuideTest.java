package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.pets.PetSpecies;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PetGuideTest {
    private static final NamespacedKey BEACH = NamespacedKey.minecraft("snowy_beach");
    private static final NamespacedKey RIVER = NamespacedKey.minecraft("frozen_river");
    private static final NamespacedKey PLAINS = NamespacedKey.minecraft("plains");

    private static PetSpecies.Variant colour(String model, double weight, NamespacedKey... biomes) {
        return new PetSpecies.Variant(model, weight, null, null, null, Set.of(biomes), 1);
    }

    @Test void variantHabitatsAreStableWhenSpeciesHasNoBiomeRestriction() {
        var guide = PetGuide.example("base", Set.of(), List.of(colour("penguin", 10, BEACH, RIVER, new NamespacedKey("iris", "coast"))));
        assertEquals(new PetGuide.Example("penguin", List.of(RIVER, BEACH, new NamespacedKey("iris", "coast"))), guide);
    }

    @Test void ignoreZeroWeightAndShowOnlyThePicturedVariantsIntersection() {
        var guide = PetGuide.example("base", Set.of(BEACH, PLAINS), List.of(
                colour("gift", 0), colour("river", 1, RIVER), colour("coast", 2, BEACH, RIVER)));
        assertEquals(new PetGuide.Example("coast", List.of(BEACH)), guide);
    }

    @Test void neverSuggestIncompatibleHabitats() {
        assertNull(PetGuide.example("base", Set.of(PLAINS), List.of(colour("penguin", 1, RIVER))));
    }

    @Test void noWeightedVariantUsesTheSpeciesModelAndItsHabitat() {
        assertEquals(new PetGuide.Example("base", List.of(RIVER, BEACH)),
                PetGuide.example("base", Set.of(BEACH, RIVER), List.of(colour("gift", 0, PLAINS))));
        assertEquals(new PetGuide.Example("base", List.of()), PetGuide.example("base", Set.of(), List.of()));
        assertEquals(new PetGuide.Example("all", List.of(BEACH)),
                PetGuide.example("base", Set.of(BEACH), List.of(colour("all", 1))));
    }
}
