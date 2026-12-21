package com.magmaguy.freeminecraftmodels.config;

import com.magmaguy.magmacore.config.ConfigurationEngine;
import com.magmaguy.magmacore.config.ConfigurationFile;
import com.magmaguy.magmacore.menus.MenuCanvas;

import java.util.*;

public final class MenusConfig extends ConfigurationFile {
    private static volatile Map<String, String> messages = Map.of();

    private static boolean supportedCaptions;
    private static boolean editorCaptions;
    public static boolean editorCaptions() { return editorCaptions; }

    public static boolean supportedCaptions() { return supportedCaptions; }

    public MenusConfig() { super("menus.yml"); }

    @Override public void initializeValues() {
        Map<String, String> loaded = new HashMap<>();
        label(loaded, "home", "&6&lFreeMinecraftModels");
        label(loaded, "furniture", "&6Furniture");
        label(loaded, "christmasSled", "Christmas Sled");
        label(loaded, "christmasSleigh", "Christmas Sleigh");
        label(loaded, "mounts", "&bMounts");
        label(loaded, "pets", "&aPets");
        label(loaded, "shop", "&eShop");
        label(loaded, "title", "&8FMM   /   $section");
        label(loaded, "active", "&fCurrent page");
        label(loaded, "count", "&7$number available");
        label(loaded, "furnitureHint", "&7Check materials and workbench recipes.");
        label(loaded, "mountsHint", "&7Choose a mount to ride.");
        label(loaded, "petsHint", "&7Manage your pets and read their passports.");
        label(loaded, "shopHint", "&7Buy furniture with your balance.");
        label(loaded, "empty", "&7Nothing available here yet.");
        label(loaded, "noMatches", "&7No results. Try clearing filters.");
        label(loaded, "unavailable", "&cThat option is unavailable.");
        label(loaded, "details", "&eOpen details");
        label(loaded, "prev", "&ePrevious page");
        label(loaded, "next", "&eNext page");
        label(loaded, "page", "&fPage $page of $pages");
        label(loaded, "back", "&eBack");
        label(loaded, "clear", "&eClear filters");
        label(loaded, "planks", "Any planks");
        label(loaded, "alternatives", "Any of these $number items");
        label(loaded, "searchHint", "&7Search this section by name.");
        label(loaded, "search", "&bSearch");
        label(loaded, "query", "&7Search for $query");
        label(loaded, "prompt", "&eSearch within 30 seconds with /fmm search <words>");
        label(loaded, "expired", "&cOpen Search again and use up to 64 characters.");
        label(loaded, "filter", "&bFilter   &f$filter");
        label(loaded, "filters", "Filters");
        label(loaded, "packFilter", "Pack - $value");
        label(loaded, "typeFilter", "Type - $value");
        label(loaded, "resultsEmpty", "No matches");
        label(loaded, "tryFilters", "Clear filters to see all");
        label(loaded, "tryAgain", "Try a different search");
        label(loaded, "emptyPets", "No pets yet");
        label(loaded, "emptyMounts", "No mounts available");
        label(loaded, "emptyFurniture", "No furniture available");
        label(loaded, "emptyShop", "No items for sale");
        label(loaded, "emptyAdmin", "No content available");
        label(loaded, "emptyHome", "No collections available");
        label(loaded, "welcome", "Welcome to FMM");
        label(loaded, "setup", "Setup");
        label(loaded, "addPacks", "Add a pack in setup");
        label(loaded, "close", "Close");
        label(loaded, "learnBench", "See how the workbench works");
        label(loaded, "askStaff", "Ask staff about content packs");
        label(loaded, "mountAccess", "Ask staff for mount access");
        label(loaded, "mountWorld", "Riding is off in this world");
        label(loaded, "otherWorld", "Try another world");
        label(loaded, "petGrant", "Ask staff how to get a pet");
        label(loaded, "petWorld", "Look for pets in other worlds");
        label(loaded, "findPets", "Find pets");
        label(loaded, "wildPets", "Wild pets");
        label(loaded, "wildHint", "&7Learn where to look and what to feed them.");
        label(loaded, "feedAdult", "Feed adults $food");
        label(loaded, "feedEither", "Feed adults $first or $second");
        label(loaded, "petHabitat", "Look in $biome");
        label(loaded, "petLand", "Look on land");
        label(loaded, "petWater", "Look underwater");
        label(loaded, "petSurface", "Look at the water surface");
        label(loaded, "petAir", "Look above the ground");
        label(loaded, "petDay", "During the day");
        label(loaded, "petNight", "At night");
        label(loaded, "petFood", "&7Taming food  &f$food");
        label(loaded, "petBiome", "&7Habitat  &f$biome");
        label(loaded, "petTry", "&7You may need to feed it several times.");
        label(loaded, "noRecipes", "No recipes available");
        label(loaded, "askRecipes", "Ask staff about recipes");
        label(loaded, "shopInstead", "Browse /fmm shop");
        label(loaded, "stockHint", "Ask staff about shop offers");
        label(loaded, "openFurniture", "Browse furniture recipes");
        label(loaded, "viewRecipes", "Recipes");
        label(loaded, "askMounts", "Ask staff about mounts");
        label(loaded, "nothingYet", "Check back later");
        label(loaded, "openGuide", "Open the bench guide");
        label(loaded, "inspect", "Details");
        label(loaded, "materials", "Materials");
        label(loaded, "buyOnly", "Shop only");
        label(loaded, "readyNow", "Ready");
        label(loaded, "missingShort", "Missing");
        label(loaded, "adminTitle", "Admin - Content");
        label(loaded, "adminOther", "Other content");
        label(loaded, "adminPacks", "Packs");
        label(loaded, "adminFolders", "Folders");
        label(loaded, "adminItems", "Items");
        label(loaded, "adminModels", "Models");
        label(loaded, "types", "&eFurniture types");
        label(loaded, "preview", "&eSelect to preview");
        label(loaded, "moreMaterials", "&eShow all $number materials");
        label(loaded, "all", "All");
        label(loaded, "rideable", "Rideable");
        label(loaded, "affordable", "Materials ready");
        label(loaded, "pack", "&7$pack");
        label(loaded, "ride", "&aRide");
        label(loaded, "dismiss", "&eDismiss mount");
        label(loaded, "mountBlocked", "&cYou need open ground and enough space to ride here.");
        label(loaded, "alreadyRiding", "&eDismount before calling another mount.");
        label(loaded, "cooldown", "&eRide again in $seconds seconds.");
        label(loaded, "unavailablePet", "&7This species is unavailable.");
        label(loaded, "passport", "&fRead passport");
        label(loaded, "bring", "&aBring along");
        label(loaded, "sendHome", "&eSend home");
        label(loaded, "release", "&cRelease");
        label(loaded, "releaseConfirm", "&cConfirm release of $name");
        label(loaded, "permanent", "&7Permanent. Confirm within five seconds.");
        label(loaded, "saddled", "&7Use an empty hand to ride your pet.");
        label(loaded, "saddleNeeded", "&7Saddle this adult to ride it.");
        label(loaded, "species", "&7Species   &f$value");
        label(loaded, "colour", "&7Colour   &f$value");
        label(loaded, "rarity", "&7Rarity   &f$value");
        label(loaded, "generation", "&7Generation   &f$value");
        label(loaded, "parents", "&7Parents   &f$value");
        label(loaded, "baby", "&7Baby");
        label(loaded, "adult", "&7Adult");
        label(loaded, "withYou", "With you");
        label(loaded, "atHome", "At home");
        label(loaded, "riding", "Riding");
        label(loaded, "ready", "Ready");
        label(loaded, "mount", "Mount");
        label(loaded, "sneak", "Sneak to");
        label(loaded, "dismount", "dismount");
        label(loaded, "guide", "Bench guide");
        label(loaded, "workbenchGuide", "Workbench guide");
        label(loaded, "homeShort", "Home");
        label(loaded, "workbench", "Workbench");
        label(loaded, "guideShort", "guide");
        label(loaded, "recipe", "Recipe");
        label(loaded, "atTable", "At a table");
        label(loaded, "benchWidth", "3 blocks wide");
        label(loaded, "howToUse", "How to use");
        label(loaded, "placeBench", "Place on level ground");
        label(loaded, "clearRow", "Leave 3 blocks in a row");
        label(loaded, "openBench", "Right-click to craft");
        label(loaded, "cancel", "Cancel");
        label(loaded, "purchase", "Buy");
        label(loaded, "confirmPurchase", "Confirm purchase");
        label(loaded, "confirmRelease", "Release pet?");
        label(loaded, "releaseWarning", "Permanent! 5 seconds");
        label(loaded, "passportTitle", "Pet passport");
        label(loaded, "fullBook", "Open book");
        label(loaded, "book", "Passport");
        label(loaded, "fullPrice", "See price");
        label(loaded, "how", "&eHow to make a workbench");
        label(loaded, "station", "&6Furniture workbench");
        label(loaded, "benchPurpose", "&7Craft all your furniture at this workbench.");
        label(loaded, "benchIntro", "&7Make one at a crafting table, then place it.");
        label(loaded, "benchProvided", "&7This server supplies the workbench.");
        label(loaded, "benchGuide", "&eSee how to use the workbench.");
        label(loaded, "benchMake", "&61. Make a furniture workbench");
        label(loaded, "benchIngredient", "&f$name  &ex$amount");
        label(loaded, "benchPlace", "&62. Place the workbench");
        label(loaded, "benchRoom", "&7Leave three clear blocks in a row.");
        label(loaded, "benchOpen", "&7Right-click it to browse furniture.");
        label(loaded, "benchBuild", "&63. Craft furniture");
        label(loaded, "benchChoose", "&7Choose a piece and bring the listed materials.");
        label(loaded, "benchConfirm", "&7Select $craft &7to spend them.");
        label(loaded, "benchPreview", "&eBrowse furniture and check costs");
        label(loaded, "table", "&7Arrange these at a crafting table.");
        label(loaded, "shape", "&eView crafting table recipe");
        label(loaded, "craft", "&aCraft one");
        label(loaded, "missing", "&cMore materials needed");
        label(loaded, "needBench", "&eUse a workbench to craft");
        label(loaded, "buy", "&aBuy for $price");
        label(loaded, "line", "$name   $have / $need");
        label(loaded, "split", "&7Uses $amount $name");
        label(loaded, "changed", "&eYour materials changed. Check the cost again.");
        label(loaded, "needSpace", "&cMake space in your inventory first.");
        label(loaded, "crafted", "&aCrafted $name.");
        label(loaded, "craftFee", "&6Fee  $price");
        label(loaded, "craftPaid", "&aCrafted $name for $price.");
        label(loaded, "craftFunds", "&cYou need $price to craft this piece.");
        label(loaded, "craftEconomy", "&cCrafting payments are unavailable.");
        label(loaded, "craftRejected", "&cPayment declined. Nothing was crafted.");
        label(loaded, "craftRefund", "&eCrafting cancelled. Your $price was refunded.");
        label(loaded, "craftReview", "&cPayment needs review. Please contact an administrator.");
        label(loaded, "needFunds", "Need funds");
        label(loaded, "noEconomy", "No economy");
        label(loaded, "craftReady", "Can craft now");
        label(loaded, "craftError", "&cCrafting failed. Please contact an administrator.");
        label(loaded, "benchSpace", "&cThis workbench needs three clear, loaded blocks.");
        label(loaded, "refunded", "&cDelivery failed. The undelivered amount was refunded.");
        label(loaded, "refundPending", "&cThe shop has stopped. Contact an administrator about your payment.");
        label(loaded, "plainOnly", "&cUse plain materials in this recipe.");
        label(loaded, "saveConsumes", "&eSaving consumes the items in the grid.");
        label(loaded, "legacyEditor", "&eCrafting table recipes are off. Set the cost in workbench_overrides.yml under models for $name.");
        label(loaded, "source", "&8Cost from $source");
        label(loaded, "craftDisabled", "&7Material crafting is unavailable.");
        label(loaded, "unlisted", "&8Outside the furniture and mount catalogs.");
        label(loaded, "estimate", "workbench.yml (estimated volume)");
        label(loaded, "summonHint", "&7Sneak to dismount.");
        label(loaded, "gridHint", "&7Click for the workbench recipe.");
        label(loaded, "editRecipe", "Recipe editor");
        label(loaded, "editorModes", "Availability");
        label(loaded, "editorBoth", "Craft + Shop");
        label(loaded, "editorCraft", "Craft only");
        label(loaded, "editorShop", "Shop only");
        label(loaded, "editorDisabled", "Disabled");
        label(loaded, "editorAll", "All $count items");
        label(loaded, "editorAdd", "+ Add");
        label(loaded, "editorAddMaterial", "+ Add material");
        label(loaded, "editorPick", "Add material");
        label(loaded, "editorChange", "&eChange quantity or remove");
        label(loaded, "editorMaterial", "+ Material");
        label(loaded, "editorNoCost", "No materials");
        label(loaded, "editorHidden", "Hidden");
        label(loaded, "editorNoAccess", "No player access");
        label(loaded, "editorCraftLabel", "Craft");
        label(loaded, "editorFee", "Craft fee");
        label(loaded, "editorPrice", "Shop price");
        label(loaded, "editorFree", "Free");
        label(loaded, "editorOff", "Off");
        label(loaded, "editorSave", "Save");
        label(loaded, "editorReset", "Reset");
        label(loaded, "editorRestore", "Restore defaults?");
        label(loaded, "editorDiscard", "Discard");
        label(loaded, "editorLeave", "Leave editor?");
        label(loaded, "editorUnsaved", "Unsaved changes");
        label(loaded, "editorRemove", "Remove");
        label(loaded, "editorRemoving", "Remove material?");
        label(loaded, "editorKeep", "Keep other materials");
        label(loaded, "editorLast", "Move recipe to Shop?");
        label(loaded, "editorApply", "Apply");
        label(loaded, "editorClear", "Clear");
        label(loaded, "editorDelete", "Del");
        label(loaded, "editorAmount", "&cEnter a valid amount up to $max.");
        label(loaded, "editorBadCost", "&cInvalid material cost. Check quantities and overlapping tags.");
        label(loaded, "editorNoItems", "&cAdd a material or choose Shop only.");
        label(loaded, "editorSaved", "&aSaved the recipe for $name.");
        label(loaded, "editorStale", "&eSettings changed. Reopen the editor. Reload FMM if the file changed on disk.");
        label(loaded, "editorFailed", "&cCould not save this recipe. Check the console.");
        label(loaded, "editorShopOff", "&eThis listing requires Shop and a Vault economy to be enabled.");
        label(loaded, "editorCraftOff", "&eCrafting is disabled by the server configuration.");
        label(loaded, "editorVaultOff", "&ePaid recipes require an active Vault economy.");
        label(loaded, "editorNoModel", "&cThat model is unavailable for furniture recipes.");
        label(loaded, "editorAllModels", "&eShow loose models");
        label(loaded, "editorFurnitureOnly", "&eShow furniture only");
        label(loaded, "editorQty", "x$count");
        label(loaded, "editorEdit", "&eEdit recipe");
        label(loaded, "editorMax", "&7Maximum $max");
        label(loaded, "editorResetDisabled", "Disabled by pack");
        label(loaded, "editorSelect", "Choose availability");
        messages = Map.copyOf(loaded);
        editorCaptions = loaded.entrySet().stream().filter(e -> e.getKey().startsWith("editor"))
                .allMatch(e -> MenuCanvas.fits(e.getValue(), Integer.MAX_VALUE));
        // Keep translated controls readable with the client's native font when the atlas lacks a script.
        supportedCaptions = List.of("furniture", "pets", "mounts", "shop", "guide", "workbenchGuide", "workbench",
                "guideShort", "back", "withYou", "atHome", "book", "fullBook", "bring", "sendHome", "release",
                "cancel", "releaseWarning", "ride", "dismiss", "ready", "riding", "mount", "sneak", "dismount",
                "purchase", "fullPrice", "recipe", "atTable", "benchWidth", "howToUse", "placeBench", "clearRow",
                "openBench", "homeShort", "generation", "cooldown", "benchProvided", "unavailablePet",
                "all", "rideable", "affordable", "filters", "typeFilter", "packFilter", "resultsEmpty", "tryAgain", "tryFilters",
                "emptyPets", "emptyMounts", "emptyFurniture", "emptyShop", "emptyHome", "emptyAdmin", "nothingYet",
                "welcome", "setup", "addPacks", "close", "learnBench", "askStaff",
                "mountAccess", "mountWorld", "otherWorld", "petGrant", "petWorld", "findPets",
                "wildPets", "wildHint", "feedAdult", "feedEither", "petHabitat", "petLand", "petWater",
                "petSurface", "petAir", "petDay", "petNight", "petFood", "petBiome",
                "petTry", "noRecipes", "askRecipes", "shopInstead", "stockHint", "openFurniture",
                "viewRecipes", "askMounts",
                "openGuide", "inspect", "materials", "buyOnly", "readyNow", "missingShort", "adminModels", "adminItems",
                "adminPacks", "adminFolders", "adminOther", "craftFee", "craftReady", "needFunds", "noEconomy").stream()
                .allMatch(key -> MenuCanvas.fits(text(key), Integer.MAX_VALUE));
    }

    private void label(Map<String, String> loaded, String key, String fallback) {
        var parameters = Arrays.stream(fallback.split(" ")).filter(s -> s.contains("$")).toList();
        List<String> comments = parameters.isEmpty() ? List.of() : List.of("Variables: " + String.join(", ", parameters));
        loaded.put(key, ConfigurationEngine.setString(comments, fileConfiguration, key, fallback));
    }

    public static String text(String key, Object... replacements) {
        String value = messages.getOrDefault(key, key);
        for (int i = 0; i < replacements.length; i += 2)
            value = value.replace(replacements[i].toString(), String.valueOf(replacements[i + 1]));
        return value;
    }
}
