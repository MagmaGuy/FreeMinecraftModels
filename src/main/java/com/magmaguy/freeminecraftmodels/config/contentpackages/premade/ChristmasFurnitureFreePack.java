package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

public class ChristmasFurnitureFreePack extends ContentPackageConfigFields {
    public ChristmasFurnitureFreePack() {
        super("fmm_christmas_furniture_free",
                true,
                "&fChristmas Furniture (Free)",
                List.of(
                        "&fChristmas furniture by Dali."),
                "https://nightbreak.io/content/christmas-furniture-free/",
                "fmm_christmas_furniture_free");
        setNightbreakSlug("christmas-furniture-free");
    }
}
