package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

public class ChristmasMountPremiumPack extends ContentPackageConfigFields {
    public ChristmasMountPremiumPack() {
        super("fmm_christmas_mount_premium",
                true,
                "&fChristmas Mount (Premium)",
                List.of(
                        "&fSanta's sleigh with two reindeer, by Dali.",
                        "&fRide it with /fmm mount christmas_mount_premium"),
                "https://nightbreak.io/content/christmas-mount-premium/",
                "fmm_christmas_mount_premium");
        setNightbreakSlug("christmas-mount-premium");
    }
}
