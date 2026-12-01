package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * Frost's free Christmas Item Pack (2026-12-01): five vanilla-model items with scripted powers, released on
 * Nightbreak on 2026-12-03. Until the slug is published the setup menu shows it as coming soon
 * (NightbreakContentManager.isKnownUnpublished), so it needs no coming-soon mark.
 */
public class ChristmasItemPack extends ContentPackageConfigFields {
    public ChristmasItemPack() {
        super("fmm_christmas_free_item_pack",
                true,
                "&fChristmas Item Pack",
                List.of("&fFive festive items with scripted powers, straight from Santa's workshop."),
                "https://nightbreak.io/plugin/freeminecraftmodels/",
                "fmm_christmas_free_item_pack");
        setNightbreakSlug("christmas-item-pack");
    }
}
