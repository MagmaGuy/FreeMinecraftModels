package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * The premium Penguin Colours Pack: seven more colours that join the Penguin Pet Pack's species. Until the slug is
 * published on Nightbreak the setup menu shows it as coming soon (NightbreakContentManager.isKnownUnpublished), so it
 * needs no coming-soon mark.
 */
public class PenguinColoursPack extends ContentPackageConfigFields {
    public PenguinColoursPack() {
        super("penguin_colours_pack",
                true,
                "&bPenguin Colours Pack",
                List.of("&f7 more penguin colours, each with its own baby, from the emperor and rockhopper to the very",
                        "&frare albino, lutino and melanistic. Needs the Penguin Pet Pack."),
                "https://nightbreak.io/plugin/freeminecraftmodels/",
                "fmm_penguin_colours");
        setNightbreakSlug("penguin-colours-pack");
    }
}
