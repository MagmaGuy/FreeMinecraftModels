package com.magmaguy.freeminecraftmodels.config.contentpackages.premade;

import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfigFields;

import java.util.List;

/**
 * Frost's premium Christmas Item Pack (2026-12-01), with Dali's models: released on Nightbreak on 2026-12-04, the
 * day after the free pack. Until the slug is published the setup menu shows it as coming soon
 * (NightbreakContentManager.isKnownUnpublished), so it needs no coming-soon mark.
 */
public class ChristmasItemPackPremium extends ContentPackageConfigFields {
    public ChristmasItemPackPremium() {
        super("fmm_christmas_premium_item_pack",
                true,
                "&fChristmas Item Pack (Premium)",
                List.of("&fFive powerful Christmas items with custom models and scripted powers."),
                "https://nightbreak.io/plugin/freeminecraftmodels/",
                "fmm_christmas_premium_item_pack");
        setNightbreakSlug("christmas-item-pack-premium");
    }
}
