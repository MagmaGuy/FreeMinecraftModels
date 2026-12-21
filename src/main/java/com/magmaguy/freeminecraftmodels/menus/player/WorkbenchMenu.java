package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog.Entry;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews;
import com.magmaguy.freeminecraftmodels.workbench.MaterialCost;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.menus.NightbreakSetupIcons;
import com.magmaguy.magmacore.menus.PagedMenu;
import com.magmaguy.magmacore.menus.MenuPanel;
import com.magmaguy.magmacore.util.VersionChecker;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.*;

/** Session for a placed lathe. The shelf, bill and confirmation all belong to one inventory. */
final class WorkbenchMenu {
    private static final int COLUMNS = 6, PAGE_SIZE = COLUMNS * 5;
    private static final Comparator<Entry> ORDER = Comparator.comparing((Entry e) -> normalize(e.pack()))
            .thenComparing(e -> normalize(e.name())).thenComparing(Entry::id);

    private final PlayerMenu owner;
    private final Player player;
    private String selectedId, type = "", pack = "", lastQuery = "";
    private boolean readyOnly;
    private boolean useModels;
    private int page;

    WorkbenchMenu(PlayerMenu owner, Player player) {
        this.owner = owner;
        this.player = player;
    }

    void draw(String query, boolean packAllowed) {
        if (!query.equals(lastQuery)) {
            lastQuery = query;
            resetPage();
        }
        useModels = packAllowed && NightbreakSetupIcons.hasUsableResourcePack();
        boolean skin = useModels && !BedrockChecker.isBedrock(player)
                && !VersionChecker.serverVersionOlderThan(21, 6);
        var stock = new CraftStock(player);
        var available = FurnitureCatalog.entries().stream().filter(e -> e.craftable(player)).sorted(ORDER).toList();
        var results = available.stream().filter(e -> type.isEmpty() || type.equals(category(e)))
                .filter(e -> pack.isEmpty() || pack.equals(e.pack()))
                .filter(e -> matchesQuery(e, query))
                .filter(e -> !readyOnly || stock.ready(e)).toList();
        int pages = Math.max(1, (results.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.min(page, pages - 1);
        var shelf = results.subList(page * PAGE_SIZE, Math.min(results.size(), (page + 1) * PAGE_SIZE));
        Entry selected = shelf.stream().filter(e -> e.id().equals(selectedId)).findFirst()
                .orElse(shelf.isEmpty() ? null : shelf.getFirst());
        selectedId = selected == null ? null : selected.id();
        var quote = selected == null ? null : stock.quote(selected);
        String title = skin ? WorkbenchTitle.build(selected, selected == null ? -1 : shelf.indexOf(selected), quote, page, pages)
                : text("title", "$section", text("furniture"));

        boolean filtered = readyOnly || !pack.isEmpty() || !type.isEmpty() || !query.isEmpty();
        PagedMenu.View view;
        if (selected == null) {
            String message = text(filtered ? "resultsEmpty" : "emptyFurniture");
            String hint = text(filtered ? query.isEmpty() ? "tryFilters" : "tryAgain" : "nothingYet");
            view = MenuPanel.empty(owner, text("workbench"), icon(Material.CRAFTING_TABLE, message, hint), message, hint).build();
        } else view = owner.create(title, 6);
        for (int i = 0; i < shelf.size(); i++) {
            var entry = shelf.get(i);
            List<String> lore = entry.craftPrice() > 0 ? List.of(CraftStock.fee(entry), text("preview")) : List.of(text("preview"));
            ItemStack item = modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(), lore);
            view.button(i / COLUMNS * 9 + i % COLUMNS, item, () -> {
                selectedId = entry.id();
                owner.list();
            });
        }
        if (selected != null) detail(view, selected, quote, stock, skin);

        if (available.isEmpty() && !filtered) { show(view); return; }
        if (filtered) view.button(45, MenuNavigationIcon.CLEAR.item(text("clear")), () -> {
            type = pack = "";
            readyOnly = false;
            resetPage();
            owner.clearStationSearch();
        });
        else if (!available.isEmpty()) view.button(45, MenuNavigationIcon.TYPES.item(text("types")), () -> types(available));
        String active = readyOnly ? readyLabel(available) : !pack.isEmpty() ? pack : !type.isEmpty() ? type : text("all");
        view.button(46, MenuNavigationIcon.FILTER.item(text("filter", "$filter", active)), () -> filters(available));
        view.button(47, MenuNavigationIcon.SEARCH.item(text("search"),
                query.isEmpty() ? text("searchHint") : text("query", "$query", query)), owner::prompt);
        if (page > 0) view.button(48, MenuNavigationIcon.PREVIOUS.item(text("prev")), () -> turn(-1));
        if (!skin && selected != null)
            view.button(49, icon(Material.PAPER, text("page", "$pages", pages, "$page", page + 1)), null);
        if (page + 1 < pages) view.button(50, MenuNavigationIcon.NEXT.item(text("next")), () -> turn(1));
        show(view);
    }

    private void show(PagedMenu.View view) {
        // A declined pack must leave usable vanilla buttons, including in the picker screens.
        if (!useModels && !VersionChecker.serverVersionOlderThan(21, 4)) {
            for (ItemStack item : view.getInventory().getContents()) {
                if (item == null || !item.hasItemMeta()) continue;
                var meta = item.getItemMeta();
                if (!meta.hasItemModel()) continue;
                meta.setItemModel(null);
                item.setItemMeta(meta);
            }
        }
        view.show();
    }

    private void detail(PagedMenu.View view, Entry entry, MaterialCost.Quote quote,
                        CraftStock stock, boolean skin) {
        Runnable inspect = () -> owner.furniture(entry, 0);
        var preview = owner.furnitureIcon(entry, stock);
        if (skin && DisplayModelRegistry.hasPreview(entry.id())) {
            var meta = preview.getItemMeta();
            meta.setItemModel(NamespacedKey.fromString(FurniturePreviews.key(entry.id())));
            preview.setItemMeta(meta);
        }
        for (int row = 0; row < 3; row++) for (int col = 6; col < 9; col++) {
            int slot = row * 9 + col;
            view.button(slot, slot == 16 ? preview : null, inspect);
        }
        var lines = entry.cost().lines();
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            int slot = WorkbenchTitle.materialSlot(i, lines.size());
            var line = lines.get(i);
            var ingredient = icon(line.icon(), progress(line, quote.have().get(i)), text("details"));
            if (!skin) ingredient.setAmount(Math.min(64, line.amount()));
            view.button(slot, ingredient, inspect);
            view.button(slot - 9, null, inspect);
        }
        // A paid craft must show the full bill before a click can withdraw money.
        if (entry.requiresDetails()) {
            var details = entry.craftPrice() > 0
                    ? icon(Material.GOLD_INGOT, CraftStock.fee(entry), text("details"))
                    : icon(Material.BOOK, text("moreMaterials", "$number", lines.size()));
            view.region(6, 5, 3, 1, 52, details, inspect);
            return;
        }
        Runnable action = quote.enough() ? () -> owner.craft(view, entry, quote, owner::list) : owner::list;
        ItemStack button = icon(quote.enough() ? Material.LIME_CONCRETE : Material.BARRIER,
                text(quote.enough() ? "craft" : "missing"));
        if (skin && quote.enough()) NightbreakSetupIcons.applyItemModel(button, NightbreakSetupIcons.MODEL_CHECKMARK);
        for (int slot = 51; slot <= 53; slot++) {
            boolean show = skin ? slot == 51 && quote.enough() : slot == 52;
            view.button(slot, show ? button : null, action);
        }
    }

    // Loose models and older packs may have no category. Keep them accessible by name.
    private static String category(Entry entry) {
        return entry.category().isBlank() ? entry.name() : entry.category();
    }

    private void types(List<Entry> available) {
        var groups = new LinkedHashMap<String, List<Entry>>();
        for (var entry : available) groups.computeIfAbsent(category(entry), key -> new ArrayList<>()).add(entry);
        var options = new ArrayList<MenuPanel.Option>();
        groups.forEach((name, entries) -> options.add(new MenuPanel.Option(name, entries.size(), name.equals(type),
                () -> modelIcon(entries.getFirst().id(), Material.OAK_STAIRS, name, List.of()), () -> {
            type = name;
            refresh();
        })));
        MenuPanel.picker(owner, text("types"), options, MenuHost.navigation(), owner::list);
    }

    private static String readyLabel(List<Entry> entries) {
        return text(entries.stream().anyMatch(entry -> entry.craftPrice() > 0) ? "craftReady" : "affordable");
    }

    private void filters(List<Entry> available) {
        var stock = new CraftStock(player);
        var options = new ArrayList<MenuPanel.Option>();
        var candidates = available.stream().filter(e -> type.isEmpty() || type.equals(category(e)))
                .filter(e -> matchesQuery(e, lastQuery)).toList();
        options.add(new MenuPanel.Option(text("all"), candidates.size(), !readyOnly && pack.isEmpty(),
                () -> MenuNavigationIcon.CLEAR.item(text("all")), () -> {
            pack = "";
            readyOnly = false;
            refresh();
        }));
        int ready = (int) candidates.stream().filter(e -> stock.ready(e)).count();
        options.add(new MenuPanel.Option(readyLabel(available), ready, readyOnly,
                () -> icon(Material.CRAFTING_TABLE, readyLabel(available)), () -> {
            readyOnly = true;
            pack = "";
            refresh();
        }));
        var counts = new LinkedHashMap<String, Integer>();
        for (var entry : candidates) if (!entry.pack().isBlank()) counts.merge(entry.pack(), 1, Integer::sum);
        counts.forEach((name, count) -> options.add(new MenuPanel.Option(name, count, name.equals(pack),
                () -> icon(Material.CHEST, name), () -> {
            pack = name;
            readyOnly = false;
            refresh();
        })));
        MenuPanel.picker(owner, text("filters"), options, MenuHost.navigation(), owner::list);
    }

    private static boolean matchesQuery(Entry entry, String query) {
        return query.isEmpty() || normalize(entry.id() + " " + entry.name() + " " + entry.pack() + " "
                + entry.category()).contains(query);
    }

    private void refresh() {
        resetPage();
        owner.list();
    }

    private void resetPage() {
        page = 0;
        selectedId = null;
    }

    private void turn(int by) {
        page += by;
        selectedId = null;
        owner.list();
    }
}
