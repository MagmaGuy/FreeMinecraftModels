package com.magmaguy.freeminecraftmodels.menus;

import com.magmaguy.freeminecraftmodels.content.FMMPackage;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import org.bukkit.entity.Player;

import java.util.*;

public final class AdminModelListMenu extends AdminBrowser {
    /** Open from a package. */
    public AdminModelListMenu(Player player, FMMPackage pack) {
        this(player, pack.getContentPackageConfigFields().getName(),
                ModelMenuHelper.getModelsForPack(pack), ModelMenuHelper.getItemsForPack(pack));
    }

    /** Open from a folder with models only (backwards compat). */
    public AdminModelListMenu(Player player, String title, List<FileModelConverter> models) {
        this(player, title, models, Collections.emptyList());
    }

    /** Open from a folder with models + custom items. */
    public AdminModelListMenu(Player player, String title, List<FileModelConverter> models, List<String> customItemIds) {
        this(player, title, models, customItemIds, () -> new AdminContentMenu(player));
    }

    AdminModelListMenu(Player player, String title, List<FileModelConverter> models, List<String> customItemIds, Runnable back) {
        super(player, title, back);
        // Item models appear once, with the scripted item action.
        Set<String> itemIds = new HashSet<>(customItemIds);
        for (var model : models) {
            if (ModelMenuHelper.isMenuModel(model) && !itemIds.contains(ModelMenuHelper.getMenuModelId(model)))
                model(model);
        }
        customItemIds.forEach(this::item);
        draw();
    }
}
