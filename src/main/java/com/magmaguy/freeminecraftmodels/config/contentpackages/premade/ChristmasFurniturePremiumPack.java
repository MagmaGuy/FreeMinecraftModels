package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

public class ChristmasFurniturePremiumPack extends ContentPackageConfigFields {
    public ChristmasFurniturePremiumPack() {
        super("fmm_christmas_furniture_premium",
                true,
                "&fChristmas Furniture (Premium)",
                List.of(
                        "&fChristmas furniture by Dali."),
                "https://nightbreak.io/content/christmas-furniture-premium/",
                "fmm_christmas_furniture_premium");
        setNightbreakSlug("christmas-furniture-premium");
    }
}
