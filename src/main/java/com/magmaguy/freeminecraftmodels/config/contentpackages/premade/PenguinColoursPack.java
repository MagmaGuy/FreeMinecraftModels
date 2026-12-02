package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * Penguins Premium: seven more colours that join the species Penguins Free defines. Until the slug is published on
 * Nightbreak the setup menu shows it as coming soon (NightbreakContentManager.isKnownUnpublished), so it needs no
 * coming-soon mark. It was listed as the Penguin Colours Pack from 2.15.0 to 2.18.0; the slug, file and folder keep
 * that name.
 */
public class PenguinColoursPack extends ContentPackageConfigFields {
    public PenguinColoursPack() {
        super("penguin_colours_pack",
                true,
                "&bPenguins Premium",
                List.of("&f7 more penguin colours, each with its own baby, from the emperor and rockhopper to the very",
                        "&frare albino, lutino and melanistic. Needs Penguins Free."),
                "https://nightbreak.io/plugin/freeminecraftmodels/",
                "fmm_penguin_colours");
        setNightbreakSlug("penguin-colours-pack");
        setFormerName("&bPenguin Colours Pack");
        setFormerDescription(List.of("&f7 more penguin colours, each with its own baby, from the emperor and rockhopper to the very",
                "&frare albino, lutino and melanistic. Needs the Penguin Pet Pack."));
    }
}
