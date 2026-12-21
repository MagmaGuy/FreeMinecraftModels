package com.magmaguy.freeminecraftmodels.menus;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.BowStateDetector;
import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.config.props.PropScriptConfigFields;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeConfig;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import com.magmaguy.freeminecraftmodels.workbench.WorkbenchRecipe;
import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import com.magmaguy.freeminecraftmodels.content.FMMPackage;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.ItemStackGenerator;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Model identity and display helpers for the admin browsers.
 */
public final class ModelMenuHelper {

    private ModelMenuHelper() {
        // utility class
    }

    // ---------------------------------------------------------------
    // Data helpers
    // ---------------------------------------------------------------

    /**
     * Returns all loaded {@link FileModelConverter}s whose source file belongs
     * to the given content pack, sorted alphabetically by model ID.
     */
    public static List<FileModelConverter> getModelsForPack(FMMPackage pack) {
        String folderName = pack.getContentPackageConfigFields().getFolderName();

        File modelsRoot = ModelsFolder.resolveModelsFolder();

        // Sorted by the unique model id before the menu-id merge, so the registry's iteration order does not matter.
        return FileModelConverter.liveModels().stream()
                .filter(converter -> {
                    File source = converter.getSourceFile();
                    if (source == null) return false;
                    File parent = source.getParentFile();
                    while (parent != null && !parent.equals(modelsRoot)) {
                        if (parent.getName().equals(folderName)) return true;
                        parent = parent.getParentFile();
                    }
                    return false;
                })
                .filter(ModelMenuHelper::isMenuModel)
                .sorted(Comparator.comparing(FileModelConverter::getID))
                .collect(Collectors.collectingAndThen(
                        Collectors.toMap(ModelMenuHelper::getMenuModelId, converter -> converter,
                                (first, second) -> first, LinkedHashMap::new),
                        map -> new ArrayList<>(map.values())));
    }

    /**
     * Returns all custom item IDs whose source file belongs to the given
     * content pack, sorted alphabetically.
     */
    public static List<String> getItemsForPack(FMMPackage pack) {
        String folderName = pack.getContentPackageConfigFields().getFolderName();

        File modelsRoot = ModelsFolder.resolveModelsFolder();

        return com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager.getItemSourceFiles().entrySet().stream()
                .filter(entry -> {
                    File source = entry.getValue();
                    if (source == null) return false;
                    File parent = source.getParentFile();
                    while (parent != null && !parent.equals(modelsRoot)) {
                        if (parent.getName().equals(folderName)) return true;
                        parent = parent.getParentFile();
                    }
                    return false;
                })
                .map(Map.Entry::getKey)
                .sorted()
                .collect(Collectors.toList());
    }

    static Map<String, List<FileModelConverter>> modelsByFolder(Collection<FileModelConverter> models) {
        Map<String, LinkedHashMap<String, FileModelConverter>> grouped = new HashMap<>();
        File modelsRoot = ModelsFolder.resolveModelsFolder();
        models.stream().filter(ModelMenuHelper::isMenuModel).sorted(Comparator.comparing(FileModelConverter::getID))
                .forEach(model -> {
                    if (model.getSourceFile() == null) return;
                    for (File parent = model.getSourceFile().getParentFile(); parent != null && !parent.equals(modelsRoot);
                         parent = parent.getParentFile())
                        grouped.computeIfAbsent(parent.getName(), ignored -> new LinkedHashMap<>())
                                .putIfAbsent(getMenuModelId(model), model);
                });
        Map<String, List<FileModelConverter>> result = new HashMap<>();
        grouped.forEach((name, members) -> result.put(name, List.copyOf(members.values())));
        return result;
    }

    static Map<String, List<String>> itemsByFolder(Map<String, File> items) {
        Map<String, Set<String>> grouped = new HashMap<>();
        File modelsRoot = ModelsFolder.resolveModelsFolder();
        items.forEach((id, source) -> {
            if (source == null) return;
            for (File parent = source.getParentFile(); parent != null && !parent.equals(modelsRoot);
                 parent = parent.getParentFile())
                grouped.computeIfAbsent(parent.getName(), ignored -> new TreeSet<>()).add(id);
        });
        Map<String, List<String>> result = new HashMap<>();
        grouped.forEach((name, members) -> result.put(name, List.copyOf(members)));
        return result;
    }

    /**
     * Reads the prepared sibling {@code .yml} settings for a model and returns
     * the list of attached script filenames, or an empty list if none.
     */
    public static List<String> getScriptsForModel(FileModelConverter converter) {
        PropScriptConfigFields fields = ItemScriptManager.getPropDefinition(PropScriptManager.resolveSiblingYml(converter));
        if (fields == null || !fields.isEnabled() || fields.getUnavailableReason() != null)
            return Collections.emptyList();
        return fields.getScripts() != null ? fields.getScripts() : Collections.emptyList();
    }

    // ---------------------------------------------------------------
    // ItemStack builders
    // ---------------------------------------------------------------

    /**
     * Builds a display {@link ItemStack} representing a model in the menu.
     *
     * @param converter the model converter
     * @param adminMode if true, adds "Click to get item" hint and stores model_id in PDC
     * @return the display item
     */
    public static ItemStack buildModelItem(FileModelConverter converter, boolean adminMode) {
        String modelId = getMenuModelId(converter);
        String formattedName = ModelItemFactory.formatModelName(modelId);
        String displayName = "&e\u2726 &6" + formattedName + " &e\u2726";

        List<String> lore = new ArrayList<>();
        lore.add("");

        // Scripts section (admin only — players don't need to see this)
        if (adminMode) {
            List<String> scripts = getScriptsForModel(converter);
            lore.add("&7Scripts:");
            if (scripts.isEmpty()) {
                lore.add("  &8None");
            } else {
                for (String script : scripts) {
                    lore.add("  &f- &7" + script);
                }
            }
            lore.add("");
        }

        var furniture = FurnitureCatalog.get(modelId);
        if (PlayerModel.BENCH.equals(modelId)) {
            lore.add(text(WorkbenchRecipe.current() != null ? "how" : "station"));
        } else if (furniture != null) {
            lore.add(text("furniture"));
            if (furniture.cost() != null && DefaultConfig.registerCraftingRecipes) {
                for (var line : furniture.cost().lines())
                    lore.add(text("split", "$amount", line.amount(), "$name", line.name()));
                if (furniture.craftPrice() > 0) lore.add(text("craftFee", "$price",
                        com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook.formatAmount(furniture.craftPrice())));
                lore.add(text("source", "$source", furniture.source()));
                if (!furniture.permission().isBlank()) lore.add("&8" + furniture.permission());
            } else lore.add(text("craftDisabled"));
        } else if (MountRegistry.declared(modelId)) {
            lore.add(text(MountRegistry.find(modelId) != null ? "mounts" : "unavailable"));
        } else if (adminMode) lore.add(text("unlisted"));

        // An optional vanilla shape is separate from the workbench bill.
        PropRecipeConfig recipe = PropRecipeManager.getCraftableRecipe(modelId);
        if (recipe != null) {
            lore.add("&7Craftable: &aYes");
            lore.add("");
            // Render the 3x3 recipe grid
            List<String> shape = recipe.getShapeList();
            Map<Character, Material> ingredients = recipe.getParsedIngredients();
            lore.add("&7Recipe:");
            for (String row : shape) {
                StringBuilder rowDisplay = new StringBuilder("  ");
                for (int i = 0; i < row.length(); i++) {
                    char c = row.charAt(i);
                    if (i > 0) rowDisplay.append(" &8| ");
                    Material mat = ingredients.get(c);
                    if (mat != null) {
                        rowDisplay.append("&f").append(formatMaterialName(mat));
                    } else {
                        rowDisplay.append("&8Empty");
                    }
                }
                lore.add(rowDisplay.toString());
            }
        }

        if (adminMode) {
            lore.add("");
            lore.add("&eClick to get item");
        }

        lore.add("");
        lore.add("&8ID: " + modelId);

        ItemStack item = ItemStackGenerator.generateItemStack(Material.PAPER, displayName, lore);

        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            // Set custom display model if available (1.21.4+)
            if (com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry.hasDisplayModel(modelId)) {
                meta.setItemModel(NamespacedKey.fromString("freeminecraftmodels:display/" + modelId));
            }

            if (adminMode) {
                NamespacedKey key = new NamespacedKey(MetadataHandler.PLUGIN, "model_id");
                meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, modelId);
            }

            item.setItemMeta(meta);
        }

        return item;
    }

    /**
     * Builds a display {@link ItemStack} representing a content pack in the menu.
     */
    public static ItemStack buildPackItem(FMMPackage pack) {
        return buildPackItem(pack, getModelsForPack(pack), getItemsForPack(pack));
    }

    static ItemStack buildPackItem(FMMPackage pack, List<FileModelConverter> packModels, List<String> packItems) {
        String packName = pack.getContentPackageConfigFields().getName();
        String name = "<gradient:#FFD700:#FFA500>" + packName + "</gradient>";

        List<String> lore = new ArrayList<>();
        List<String> description = pack.getContentPackageConfigFields().getDescription();
        if (description != null) {
            for (String line : description) {
                lore.add("&7" + line);
            }
        }
        lore.add("");
        Set<String> packItemIds = new HashSet<>(packItems);
        int itemCount = packItems.size();
        int propCount = (int) packModels.stream()
                .filter(m -> !packItemIds.contains(m.getID())).count();
        if (propCount > 0) lore.add("&7Props: &f" + propCount);
        if (itemCount > 0) lore.add("&7Items: &f" + itemCount);
        if (propCount == 0 && itemCount == 0) lore.add("&7Models: &f0");
        lore.add("");
        lore.add("&eClick to browse");

        return ItemStackGenerator.generateItemStack(Material.CHEST, name, lore);
    }

    public static void shutdown() {
        com.magmaguy.freeminecraftmodels.listeners.CraftifyListener.shutdown();
    }

    /**
     * Builds a display item for a custom scriptable item in the admin menu.
     */
    public static ItemStack buildCustomItemDisplayItem(String itemId) {
        com.magmaguy.freeminecraftmodels.config.props.PropScriptConfigFields config =
                com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager.getItemDefinitions().get(itemId);

        String formattedName = ModelItemFactory.formatModelName(itemId);
        String displayName = config != null && !config.getItemName().isEmpty()
                ? config.getItemName()
                : "&d\u2726 &5" + formattedName + " &d\u2726";

        Material material = (config != null && config.getParsedMaterial() != null) ? config.getParsedMaterial() : Material.PAPER;

        List<String> lore = new ArrayList<>();
        lore.add("&8Custom Item");
        lore.add("");

        if (config != null) {
            // Scripts
            List<String> scripts = config.getScripts();
            lore.add("&7Scripts:");
            if (scripts == null || scripts.isEmpty()) {
                lore.add("  &8None");
            } else {
                for (String script : scripts) {
                    lore.add("  &f- &7" + script);
                }
            }
            lore.add("");

            // Enchantments
            if (!config.getEnchantments().isEmpty()) {
                lore.add("&7Enchantments:");
                for (String ench : config.getEnchantments()) {
                    lore.add("  &b" + ench);
                }
                lore.add("");
            }
        }

        lore.add("&eClick to get item");
        lore.add("");
        lore.add("&8ID: " + itemId);

        ItemStack item = ItemStackGenerator.generateItemStack(material, displayName, lore);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            if (config != null && config.getLeatherColor() != null && meta instanceof LeatherArmorMeta leatherMeta) {
                leatherMeta.setColor(config.getLeatherColor());
            }
            if (com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry.hasDisplayModel(itemId)) {
                meta.setItemModel(NamespacedKey.fromString("freeminecraftmodels:display/" + itemId));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    // ---------------------------------------------------------------
    // Internal helpers
    // ---------------------------------------------------------------

    /**
     * Converts a {@link Material} enum name like {@code DARK_OAK_PLANKS} into
     * a human-readable form like {@code "Dark Oak Planks"}.
     */
    private static String formatMaterialName(Material material) {
        String[] words = material.name().split("_");
        StringBuilder sb = new StringBuilder();
        for (String word : words) {
            if (!word.isEmpty()) {
                if (!sb.isEmpty()) sb.append(" ");
                sb.append(Character.toUpperCase(word.charAt(0)));
                if (word.length() > 1) sb.append(word.substring(1).toLowerCase());
            }
        }
        return sb.toString();
    }

    public static boolean isMenuModel(FileModelConverter converter) {
        String modelId = converter.getID();
        if (!BowStateDetector.isDrawStateSuffix(modelId)) return true;
        String baseId = BowStateDetector.stripStateSuffix(modelId);
        if (!com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry.hasDisplayModel(baseId)) return true;
        return modelId.equals(baseId + "_idle");
    }

    public static String getMenuModelId(FileModelConverter converter) {
        String modelId = converter.getID();
        String baseId = BowStateDetector.stripStateSuffix(modelId);
        if (!modelId.equals(baseId)
                && com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry.hasDisplayModel(baseId)) {
            return baseId;
        }
        return modelId;
    }
}
