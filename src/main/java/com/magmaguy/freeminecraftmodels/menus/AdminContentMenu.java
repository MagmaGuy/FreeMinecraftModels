package com.magmaguy.freeminecraftmodels.menus;

import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.content.FMMPackage;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.freeminecraftmodels.menus.player.RecipeEditor;
import com.magmaguy.magmacore.menus.MenuPanel;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.ItemStackGenerator;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

public final class AdminContentMenu extends AdminBrowser {
    public AdminContentMenu(Player player) {
        super(player, text("adminTitle"), null);
        buildEntries();
        draw();
    }

    @Override void extraNavigation(MenuPanel panel) {
        if (player.hasPermission("freeminecraftmodels.*"))
            panel.button(53, PlayerMenu.icon(Material.CRAFTING_TABLE, text("editRecipe")),
                    () -> RecipeEditor.open(player, null, this::draw));
    }

    // Bundled items can originate outside the models directory. They have no folder within it.
    static String folderName(File parent, File root) {
        var base = root.toPath().toAbsolutePath().normalize();
        var path = parent.toPath().toAbsolutePath().normalize();
        return path.startsWith(base) && !path.equals(base) ? base.relativize(path).getName(0).toString() : "";
    }

    private void buildEntries() {
        Collection<FileModelConverter> modelSnapshot = FileModelConverter.getConvertedFileModels().values();
        Map<String, File> itemSnapshot = new LinkedHashMap<>(ItemScriptManager.getItemSourceFiles());
        Map<String, List<FileModelConverter>> packageModels = ModelMenuHelper.modelsByFolder(modelSnapshot);
        Map<String, List<String>> packageItems = ModelMenuHelper.itemsByFolder(itemSnapshot);

        // 1. Collect all models and items claimed by packages
        Set<String> claimedModelIds = new HashSet<>();
        Set<String> claimedItemIds = new HashSet<>();
        List<FMMPackage> enabledPacks = FMMPackage.getFmmPackages().values().stream()
                .filter(pack -> pack.getContentPackageConfigFields().isEnabled())
                .sorted(Comparator.comparing(pack ->
                        ChatColor.stripColor(ChatColorConverter.convert(pack.getDisplayName()))))
                .collect(Collectors.toList());

        for (FMMPackage pack : enabledPacks) {
            String folder = pack.getContentPackageConfigFields().getFolderName();
            List<FileModelConverter> packModels = packageModels.getOrDefault(folder, List.of());
            List<String> packItems = packageItems.getOrDefault(folder, List.of());
            if (packModels.isEmpty() && packItems.isEmpty()) {
                continue;
            }

            for (FileModelConverter model : packModels) {
                claimedModelIds.add(model.getID());
            }
            claimedItemIds.addAll(packItems);
            String name = pack.getContentPackageConfigFields().getName();
            var itemIds = new HashSet<>(packItems);
            int size = packItems.size() + (int) packModels.stream()
                    .filter(model -> !itemIds.contains(ModelMenuHelper.getMenuModelId(model))).count();
            add(Kind.PACK, name, size, () -> ModelMenuHelper.buildPackItem(pack, packModels, packItems),
                    () -> new AdminModelListMenu(player, name, packModels, packItems, this::draw));
        }

        // Set of model IDs that are also custom items — these will only appear in the items section
        Set<String> itemModelIds = ItemScriptManager.getItemDefinitions().keySet();

        // 2. Find unclaimed models and group by parent folder (excluding models that are custom items)
        File modelsRoot = ModelsFolder.resolveModelsFolder();
        Map<String, List<FileModelConverter>> folderGroups = new LinkedHashMap<>();
        List<FileModelConverter> rootModels = new ArrayList<>();

        for (FileModelConverter converter : modelSnapshot) {
            if (claimedModelIds.contains(converter.getID())) continue;
            if (converter.getSourceFile() == null) continue;
            if (!ModelMenuHelper.isMenuModel(converter) || itemModelIds.contains(ModelMenuHelper.getMenuModelId(converter))) continue;

            File parent = converter.getSourceFile().getParentFile();
            if (parent != null && parent.equals(modelsRoot)) {
                rootModels.add(converter);
            } else if (parent != null) {
                folderGroups.computeIfAbsent(folderName(parent, modelsRoot), k -> new ArrayList<>()).add(converter);
            }
        }

        // 3. Include unclaimed custom items in folder groups and root
        Map<String, List<String>> itemFolderGroups = new LinkedHashMap<>();
        List<String> rootItems = new ArrayList<>();

        for (Map.Entry<String, File> entry : itemSnapshot.entrySet()) {
            String itemId = entry.getKey();
            if (claimedItemIds.contains(itemId)) continue;
            File sourceFile = entry.getValue();
            File parent = sourceFile.getParentFile();

            if (parent != null && parent.equals(modelsRoot)) {
                rootItems.add(itemId);
            } else if (parent != null) {
                itemFolderGroups.computeIfAbsent(folderName(parent, modelsRoot), k -> new ArrayList<>()).add(itemId);
            }
        }

        // Merge model folder groups and item folder groups into combined entries
        Set<String> allFolderNames = new TreeSet<>();
        allFolderNames.addAll(folderGroups.keySet());
        allFolderNames.addAll(itemFolderGroups.keySet());

        for (String folderName : allFolderNames) {
            List<FileModelConverter> models = folderGroups.getOrDefault(folderName, Collections.emptyList());
            models.sort(Comparator.comparing(FileModelConverter::getID));
            List<String> items = itemFolderGroups.getOrDefault(folderName, Collections.emptyList());
            Collections.sort(items);
            String label = folderName.isBlank() ? text("adminOther") : folderName;
            add(Kind.FOLDER, label, models.size() + items.size(), () -> ItemStackGenerator.generateItemStack(Material.BARREL,
                    "&e" + label, List.of("&7" + text("adminModels") + "  &f" + models.size(),
                            "&7" + text("adminItems") + "  &f" + items.size())),
                    () -> new AdminModelListMenu(player, label, models, items, this::draw));
        }
        rootModels.stream().sorted(Comparator.comparing(FileModelConverter::getID)).forEach(this::model);
        rootItems.stream().sorted().forEach(this::item);
    }
}
