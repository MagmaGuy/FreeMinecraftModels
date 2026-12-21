package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

public class ChristmasMountFreePack extends ContentPackageConfigFields {
    public ChristmasMountFreePack() {
        super("fmm_christmas_mount_free",
                true,
                "&fChristmas Mount (Free)",
                List.of(
                        "&fA wooden Christmas sled by Dali.",
                        "&fRide it with /fmm mount christmas_mount_free"),
                "https://nightbreak.io/content/christmas-mount-free/",
                "fmm_christmas_mount_free");
        setNightbreakSlug("christmas-mount-free");
    }
}
