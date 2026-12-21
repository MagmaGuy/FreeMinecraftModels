package com.magmaguy.freeminecraftmodels.menus;

import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.menus.player.MenuHost;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.magmacore.menus.MenuCanvas;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.menus.MenuPanel;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** A dense 45-slot browser. Back retains the exact parent page, search and filter. */
abstract class AdminBrowser extends MenuHost {
    enum Kind {
        PACK("adminPacks", Material.CHEST), FOLDER("adminFolders", Material.BARREL),
        MODEL("adminModels", Material.PAPER), ITEM("adminItems", Material.ITEM_FRAME);
        final String key;
        final Material icon;
        Kind(String key, Material icon) { this.key = key; this.icon = icon; }
    }

    private record Row(Kind kind, String name, int count, Supplier<ItemStack> icon, Runnable select) {}
    private final List<Row> entries = new ArrayList<>();
    private final String title;
    private final Runnable back;
    private Kind filter;
    private String query = "";
    private int page;

    AdminBrowser(Player player, String title, Runnable back) {
        super(player);
        this.title = ChatColorConverter.convert(title);
        this.back = back;
    }

    void add(Kind kind, String name, int count, Supplier<ItemStack> icon, Runnable select) {
        entries.add(new Row(kind, ChatColor.stripColor(ChatColorConverter.convert(name)), count, icon, select));
    }

    void model(FileModelConverter model) {
        String id = ModelMenuHelper.getMenuModelId(model);
        add(Kind.MODEL, id + " " + ModelItemFactory.formatModelName(id), 1, () -> ModelMenuHelper.buildModelItem(model, true),
                () -> player.getInventory().addItem(ModelItemFactory.createModelItem(id, Material.PAPER)));
    }

    void item(String id) {
        var definition = ItemScriptManager.getItemDefinitions().get(id);
        String label = definition == null ? "" : definition.getItemName();
        add(Kind.ITEM, id + " " + label + " " + ModelItemFactory.formatModelName(id), 1,
                () -> ModelMenuHelper.buildCustomItemDisplayItem(id), () -> {
            var config = ItemScriptManager.getItemDefinitions().get(id);
            if (config == null) return;
            try {
                player.getInventory().addItem(ModelItemFactory.createCustomItem(id, config));
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                Logger.sendMessage(player, "&cCannot create " + id + ": " + invalid.getMessage());
            }
        });
    }

    private boolean allowed() {
        if (player.isOnline() && player.hasPermission("freeminecraftmodels.admin")) return true;
        player.closeInventory();
        return false;
    }

    void draw() {
        if (!allowed()) return;
        var counts = new EnumMap<Kind, Integer>(Kind.class);
        var visible = new ArrayList<Row>();
        for (var entry : entries) {
            counts.putIfAbsent(entry.kind, 0);
            if (!query.isEmpty() && !entry.name.toLowerCase(Locale.ROOT).contains(query)) continue;
            counts.merge(entry.kind, 1, Integer::sum);
            if (filter == null || entry.kind == filter) visible.add(entry);
        }
        boolean grouped = visible.stream().allMatch(row -> row.kind == Kind.PACK || row.kind == Kind.FOLDER);
        int capacity = grouped ? 5 : 45;
        int pages = Math.max(1, (visible.size() + capacity - 1) / capacity);
        page = Math.min(page, pages - 1);
        boolean filtered = filter != null || !query.isEmpty();
        String message = text(filtered ? "resultsEmpty" : "emptyAdmin");
        String hint = text(filter != null ? "tryFilters" : filtered ? "tryAgain" : "nothingYet");
        var panel = visible.isEmpty() ? MenuPanel.empty(this, title, MenuNavigationIcon.SEARCH.item(message, hint), message, hint)
                : new MenuPanel(this, grouped ? MenuCanvas.Board.PICKER : MenuCanvas.Board.GRID, title);
        int start = page * capacity;
        for (int i = start; i < Math.min(start + capacity, visible.size()); i++) {
            var entry = visible.get(i);
            Runnable select = () -> { if (allowed()) entry.select.run(); };
            if (grouped) {
                String label = entry.kind == Kind.FOLDER && entry.name.startsWith("fmm_default_")
                        ? ModelItemFactory.formatModelName(entry.name.substring(4)) : entry.name;
                panel.row(i - start, label, entry.count, false, entry.icon.get(), select);
            } else panel.button(i - start, entry.icon.get(), select);
        }
        if (back != null) panel.nav(45, MenuNavigationIcon.BACK, text("back"), back);
        extraNavigation(panel);
        if (counts.size() > 1)
            panel.nav(46, MenuNavigationIcon.FILTER, text("filter", "$filter", text(filter == null ? "all" : filter.key)),
                    () -> choose(counts));
        if (!entries.isEmpty()) panel.nav(47, MenuNavigationIcon.SEARCH, text("search"), () -> {
            if (allowed()) searchPrompt(title, query, value -> {
                query = value.toLowerCase(Locale.ROOT);
                page = 0;
                draw();
            }, this::draw);
        }, query.isEmpty() ? text("searchHint") : text("query", "$query", query));
        if (filtered) panel.nav(51, MenuNavigationIcon.CLEAR, text("clear"), () -> { query = ""; select(null); });
        if (page > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> { page--; draw(); });
        if (page + 1 < pages) panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> { page++; draw(); });
        if (!visible.isEmpty()) {
            panel.canvas.label(96, 5, 28, (page + 1) + "/" + pages);
            if (!panel.skin) panel.button(49, PlayerMenu.icon(Material.PAPER, text("page", "$page", page + 1, "$pages", pages)), null);
        }
        panel.show();
    }

    void extraNavigation(MenuPanel panel) {}

    private void choose(EnumMap<Kind, Integer> counts) {
        if (!allowed()) return;
        var options = new ArrayList<MenuPanel.Option>();
        options.add(new MenuPanel.Option(text("all"), counts.values().stream().mapToInt(Integer::intValue).sum(),
                filter == null, () -> MenuNavigationIcon.CLEAR.item(text("all")), () -> select(null)));
        counts.forEach((kind, count) -> options.add(new MenuPanel.Option(text(kind.key), count, kind == filter,
                () -> PlayerMenu.icon(kind.icon, text(kind.key)), () -> select(kind))));
        MenuPanel.picker(this, text("filters"), options, navigation(), this::draw);
    }

    private void select(Kind kind) {
        filter = kind;
        page = 0;
        draw();
    }
}
