package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import com.magmaguy.magmacore.menus.MenuCanvas;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.menus.MenuPanel;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.*;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.modelIcon;

/** Select models or plain ingredient types. Search never borrows items from the player. */
final class RecipePicker {
    private final RecipeEditor owner;
    private final boolean ingredients;
    private final String title;
    private final Map<String, String> labels = new LinkedHashMap<>();
    private boolean allModels;
    private String query = "";
    private int page;
    String selection;

    RecipePicker(RecipeEditor owner, boolean ingredients) {
        this.owner = owner;
        this.ingredients = ingredients;
        title = text(ingredients ? "editorPick" : "furniture");
    }

    private void populate() {
        if (ingredients) {
            Arrays.stream(Material.values()).filter(m -> !m.isLegacy() && m.isItem() && !m.isAir())
                    .map(Material::name).sorted().forEach(k -> labels.put(k, ModelItemFactory.formatModelName(k)));
        } else {
            PropRecipeManager.editableModels().stream()
                    .filter(model -> allModels || PropRecipeManager.listed(model))
                    .sorted(Comparator.comparing(m -> m.id())).forEach(model -> {
                var entry = FurnitureCatalog.get(model.id());
                String label = entry == null ? ModelItemFactory.formatModelName(model.id()) : entry.name();
                labels.put(model.id(), label);
            });
        }
    }

    private ItemStack item(String id) {
        if (!ingredients)
            return modelIcon(id, Material.PAPER, labels.get(id), List.of(id, text("editorEdit")));
        var amount = owner.items().get(id);
        var item = icon(Material.valueOf(id), labels.get(id), amount == null ? text("editorAdd") : text("editorQty", "$count", amount));
        if (amount != null && amount <= 64) item.setAmount(amount);
        return item;
    }

    void draw() {
        if (!owner.allowed()) return;
        if (!ingredients) labels.clear();
        if (labels.isEmpty()) populate();
        String needle = PlayerMenu.normalize(query).replace('_', ' ');
        var ids = labels.keySet().stream().filter(k -> needle.isEmpty() || PlayerMenu.normalize(labels.get(k)).contains(needle)
                || k.toLowerCase(Locale.ROOT).replace('_', ' ').contains(needle)).toList();
        boolean compact = !ingredients && query.isEmpty() && ids.size() <= 7 && !ids.isEmpty();
        int pages = Math.max(1, (ids.size() + 44) / 45);
        page = Math.min(page, pages - 1);
        String message = text(query.isEmpty() ? "emptyAdmin" : "resultsEmpty");
        var panel = ids.isEmpty() ? MenuPanel.empty(owner, title, icon(Material.BARRIER, message), message,
                text(query.isEmpty() ? "nothingYet" : "tryAgain"))
                : new MenuPanel(owner, compact ? MenuCanvas.Board.PLAIN : MenuCanvas.Board.GRID, title);
        int start = page * 45;
        for (int i = start; i < Math.min(start + 45, ids.size()); i++) {
            String id = ids.get(i);
            panel.button(i - start + (compact ? (9 - ids.size()) / 2 : 0), item(id), () -> {
                if (!owner.allowed()) return;
                if (ingredients) owner.ingredient(id, this::draw);
                else owner.select(id);
            });
        }
        if (compact) {
            String id = ids.contains(selection) ? selection : ids.getFirst();
            var entry = FurnitureCatalog.get(id);
            panel.region(3, 1, 3, 3, 22, owner.art(item(id), id), () -> owner.select(id));
            panel.canvas.label(96, 4, 150, entry == null ? labels.get(id) : WorkbenchTitle.shortName(entry));
            if (entry != null) panel.canvas.label(113, 5, 115, entry.pack());
        } else {
            panel.nav(47, MenuNavigationIcon.SEARCH, text("search"), () -> {
                if (owner.allowed()) owner.searchPrompt(title, query, value -> { query = value; page = 0; draw(); }, this::draw);
            }, query.isEmpty() ? text("searchHint") : text("query", "$query", query));
            if (!query.isEmpty()) panel.nav(51, MenuNavigationIcon.CLEAR, text("clear"), () -> { query = ""; page = 0; draw(); });
            if (page > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> { page--; draw(); });
            if (page + 1 < pages) panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> { page++; draw(); });
            if (pages > 1) {
                panel.canvas.label(96, 5, 32, (page + 1) + "/" + pages);
                if (!panel.skin) panel.button(49, icon(Material.PAPER, text("page", "$page", page+1, "$pages", pages)), null);
            }
        }
        if (!ingredients) panel.nav(46, MenuNavigationIcon.FILTER,
                text(allModels ? "editorFurnitureOnly" : "editorAllModels"), () -> {
                    allModels = !allModels;
                    query = "";
                    page = 0;
                    draw();
                });
        panel.nav(45, MenuNavigationIcon.BACK, text("back"), ingredients ? owner::returnFromPicker : owner::exit);
        panel.show();
    }
}
