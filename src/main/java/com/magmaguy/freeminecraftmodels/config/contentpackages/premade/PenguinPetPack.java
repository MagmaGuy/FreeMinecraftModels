package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * The free Penguin Pet Pack: the plain penguin, its baby and the species file. Until the slug is published on
 * Nightbreak the setup menu shows it as coming soon (NightbreakContentManager.isKnownUnpublished), so it needs no
 * coming-soon mark.
 */
public class PenguinPetPack extends ContentPackageConfigFields {
    public PenguinPetPack() {
        super("penguin_pet_pack",
                true,
                "&bPenguin Pet Pack",
                List.of("&fPenguin pets that waddle, swim and peck: tame them with fish, breed them, and saddle a",
                        "&fgrown one to slide across snow and ice. The Penguin Colours Pack adds 7 more colours."),
                "https://nightbreak.io/plugin/freeminecraftmodels/",
                "fmm_penguin");
        setNightbreakSlug("penguin-pet-pack");
    }
}
