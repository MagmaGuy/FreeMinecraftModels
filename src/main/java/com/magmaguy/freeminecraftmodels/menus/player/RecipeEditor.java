package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.MenusConfig;
import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews;
import com.magmaguy.freeminecraftmodels.workbench.MaterialCost;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft.Mode;
import com.magmaguy.freeminecraftmodels.workbench.RecipeDraft.Values;
import com.magmaguy.magmacore.menus.*;
import com.magmaguy.magmacore.menus.MenuCanvas.Board;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.logging.Level;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.modelIcon;

/** A read-only inventory over a detached recipe. Only Save publishes a change. */
public final class RecipeEditor extends MenuHost {
    private final Runnable parent;
    private final RecipePicker models;
    private RecipeDraft draft;
    private int materialPage;

    private RecipeEditor(Player player, Runnable parent) {
        super(player);
        this.parent = parent;
        this.models = new RecipePicker(this, false);
    }

    public static void open(Player player, String id, Runnable parent) {
        var editor = new RecipeEditor(player, parent);
        if (!editor.allowed()) return;
        if (id == null) editor.models.draw();
        else editor.select(id.toLowerCase(Locale.ROOT));
    }

    @Override public boolean skin() {
        return MenusConfig.editorCaptions() && super.skin();
    }

    boolean allowed() {
        if (player.isOnline() && player.hasPermission("freeminecraftmodels.*") && PropRecipeManager.canEdit()) return true;
        player.closeInventory();
        player.sendMessage(text("unavailable"));
        return false;
    }

    @Override public void show(PagedMenu.View view) {
        if (allowed()) super.show(view);
    }

    void select(String id) {
        if (!allowed()) return;
        try {
            draft = PropRecipeManager.draft(id);
        } catch (IllegalArgumentException | NoSuchElementException invalid) {
            player.sendMessage(text("editorNoModel"));
            return;
        }
        materialPage = 0;
        models.selection = id;
        main();
    }

    void exit() {
        if (parent == null) player.closeInventory();
        else if (allowed()) parent.run();
    }

    private void save() {
        if (!allowed()) return;
        var values = draft.values();
        if (values.mode().crafts() && values.items().isEmpty()) {
            player.sendMessage(text("editorNoItems"));
            return;
        }
        try {
            PropRecipeManager.save(draft);
        } catch (ConcurrentModificationException stale) {
            player.sendMessage(text("editorStale"));
            return;
        } catch (RuntimeException | IOException failure) {
            MetadataHandler.PLUGIN.getLogger().log(Level.SEVERE, "Could not save " + draft.model().id(), failure);
            player.sendMessage(text("editorFailed"));
            return;
        }
        player.sendMessage(text("editorSaved", "$name", draft.subject().name()));
        if (values.mode().crafts() && !DefaultConfig.registerCraftingRecipes) player.sendMessage(text("editorCraftOff"));
        if (values.mode().crafts() && values.fee() > 0 && !VaultEconomyHook.isEnabled()) player.sendMessage(text("editorVaultOff"));
        if (values.mode().sells() && (!ShopConfig.isEnabled() || !VaultEconomyHook.isEnabled()))
            player.sendMessage(text("editorShopOff"));
        models.draw();
    }

    private static String modeName(Mode mode) {
        return text(switch (mode) {
            case BOTH -> "editorBoth";
            case CRAFT -> "editorCraft";
            case SHOP -> "editorShop";
            case DISABLED -> "editorDisabled";
        });
    }

    private static String amount(double value) {
        var n = BigDecimal.valueOf(value).stripTrailingZeros();
        return n.scale() == 1 ? n.setScale(2).toPlainString() : n.toPlainString();
    }

    private final class Panel extends MenuPanel {
        Panel(Board board, String heading) { super(RecipeEditor.this, board, heading); }

        void action(int x, int row, int width, String label, Material material, Runnable click, ChatColor color) {
            canvas.label(15 + x * 18 + width * 9, row, width * 18 - 3, label, color);
            region(x, row, width, 1, row * 9 + x + width / 2, skin ? null : icon(material, label), click);
        }

        void confirm(String label, Runnable apply) {
            action(5, 5, 4, label, Material.LIME_CONCRETE, apply, ChatColor.BLACK);
        }

        void back(Runnable action) { nav(45, MenuNavigationIcon.BACK, text("back"), action); }

        void portrait() {
            var entry = draft.subject();
            button(10, art(modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(), List.of(entry.id())), entry.id()), null);
            canvas.caption(42, 51, WorkbenchTitle.shortName(entry));
        }

        void ingredientRow(String key, int n, int x, int row, Runnable click) {
            var line = MaterialCost.ingredient(key, n);
            String name = PlayerMenu.ingredient(line);
            String count = text("editorQty", "$count", n);
            int right = MenuCanvas.fits(count, 20) ? 20 : 32;
            int left = 37 + 18 * x;
            canvas.label((left + 175 - right) / 2, row, 172 - left - right, name)
                    .label(175 - right / 2, row, right, count, ChatColor.GOLD);
            var item = click == null ? icon(line.icon(), name + " " + count, key)
                    : icon(line.icon(), name + " " + count, key, text("editorChange"));
            region(x, row, 9 - x, 1, row * 9 + x, item, click);
        }

        void price(boolean fee, boolean active, double value) {
            int x = fee ? 0 : 5, w = fee ? 5 : 4;
            String name = text(fee ? "editorCraftLabel" : "shop");
            if (!active) {
                action(x, 4, w, name + " " + text("editorOff"), Material.GRAY_DYE, null, ChatColor.GRAY);
                return;
            }
            String label = text(fee ? "editorFee" : "editorPrice");
            String price = fee && value == 0 ? text("editorFree") : amount(value);
            int width = (w - 1) * 18;
            int start = 15 + (x + 1) * 18;
            int space = width - 6;
            if (MenuCanvas.fits(name, 29) && MenuCanvas.fits(price, width - 34)) {
                canvas.label(start + 16, 4, 29, name);
                space = width - 34;
            }
            if (!canvas.tryCaption(start + width - 3 - space / 2, 4, space, price, ChatColor.GOLD))
                canvas.label(start + width / 2, 4, width - 3, text("fullPrice"), ChatColor.GOLD);
            region(x, 4, w, 1, 36 + x, icon(fee ? Material.GOLD_INGOT : Material.EMERALD, label + " " + price),
                    board == Board.REVIEW ? null : () -> number(null, fee, RecipeEditor.this::main));
        }
    }

    ItemStack art(ItemStack item, String id) {
        return PlayerPanel.art(item, id, FurniturePreviews.Size.STANDARD, skin());
    }

    private void main() {
        var values = draft.values();
        boolean crafts = values.mode().crafts();
        var panel = new Panel(crafts ? Board.EDITOR : Board.EDITOR_INACTIVE, text("editRecipe"));
        panel.portrait();
        if (crafts) {
            int size = values.items().size();
            String label = size > 2 ? text("editorAll", "$count", size) : text("materials");
            Runnable showAll = () -> { materialPage = 0; materials(); };
            if (size > 2 && panel.skin) {
                panel.action(3, 0, 3, label, Material.BOOK, showAll, ChatColor.GOLD);
                panel.nav(6, MenuNavigationIcon.NEXT, label, showAll);
            } else panel.action(3, 0, 4, label, Material.BOOK, showAll, ChatColor.GOLD);
            panel.action(7, 0, 2, text("editorAdd"), Material.SLIME_BALL, this::add, ChatColor.WHITE);
            int row = 1;
            for (var item : values.items().entrySet()) {
                if (row > 2) break;
                panel.ingredientRow(item.getKey(), item.getValue(), 3, row++, () -> number(item.getKey(), false, this::main));
            }
            while (row <= 2)
                panel.action(3, row++, 6, text("editorMaterial"), Material.PAPER, this::add, ChatColor.GRAY);
        } else {
            boolean shop = values.mode().sells();
            panel.button(14, icon(shop ? Material.EMERALD : Material.BARRIER, text(shop ? "editorNoCost" : "editorHidden")), null);
            panel.canvas.label(123, 2, 103, text(shop ? "editorNoCost" : "editorNoAccess"), ChatColor.GOLD);
        }
        String mode = modeName(values.mode());
        panel.canvas.label(123, 3, 68, mode);
        panel.region(3, 3, 6, 1, 30, MenuNavigationIcon.TYPES.item(mode, text("editorModes")), this::modes);
        panel.nav(35, MenuNavigationIcon.NEXT, text("editorModes"), this::modes);
        panel.price(true, crafts, values.fee());
        panel.price(false, values.mode().sells(), values.price());
        panel.back(() -> {
            if (!draft.dirty()) models.draw();
            else question(text("editorLeave"), modelIcon(draft.subject().id(), Material.PAPER, draft.subject().name(), List.of()),
                    text("editorUnsaved"), draft.subject().name(), text("editorDiscard"), models::draw, this::main);
        });
        panel.action(1, 5, 3, text("editorReset"), Material.WATER_BUCKET, this::reset, ChatColor.WHITE);
        panel.confirm(text("editorSave"), this::save);
        panel.show();
    }

    private void modes() {
        var panel = new Panel(Board.CHOICES, text("editorModes"));
        panel.portrait();
        for (Mode mode : Mode.values()) {
            int row = mode.ordinal();
            boolean same = mode == draft.values().mode();
            String name = modeName(mode);
            var item = icon(same ? Material.LIME_DYE : Material.PAPER, name);
            if (same && panel.skin) NightbreakSetupIcons.applyItemModel(item, NightbreakSetupIcons.MODEL_CHECKMARK);
            panel.canvas.label(126, row, 86, name, same ? ChatColor.GOLD : ChatColor.WHITE);
            panel.region(3, row, 6, 1, row * 9 + 3, same || !panel.skin ? item : null, () -> {
                draft.mode(mode);
                main();
            });
        }
        panel.canvas.label(105, 5, 136, text("editorSelect"), ChatColor.GOLD);
        panel.back(this::main);
        panel.show();
    }

    private void materials() {
        var items = new ArrayList<>(draft.values().items().entrySet());
        int pages = Math.max(1, (items.size() + 3) / 4);
        materialPage = Math.min(materialPage, pages - 1);
        var panel = new Panel(Board.ROWS, text("materials"));
        int start = materialPage * 4;
        for (int i = start; i < Math.min(start + 4, items.size()); i++) {
            var item = items.get(i);
            panel.ingredientRow(item.getKey(), item.getValue(), 0, i - start, () -> number(item.getKey(), false, this::materials));
        }
        panel.action(0, 4, 9, text("editorAddMaterial"), Material.SLIME_BALL, this::add, ChatColor.GOLD);
        panel.back(this::main);
        if (materialPage > 0) panel.nav(47, MenuNavigationIcon.PREVIOUS, text("prev"), () -> { materialPage--; materials(); });
        if (materialPage + 1 < pages) panel.nav(51, MenuNavigationIcon.NEXT, text("next"), () -> { materialPage++; materials(); });
        if (pages > 1) panel.canvas.label(96, 5, 36, (materialPage + 1) + "/" + pages);
        panel.show();
    }

    private void add() { new RecipePicker(this, true).draw(); }

    Map<String, Integer> items() { return draft.values().items(); }
    void returnFromPicker() { if (items().size() > 2) materials(); else main(); }
    void ingredient(String key, Runnable back) { number(key, false, back); }

    private void number(String key, boolean fee, Runnable back) {
        boolean quantity = key != null;
        var line = quantity ? MaterialCost.ingredient(key, 1) : null;
        double value = quantity ? items().getOrDefault(key, 1) : fee ? draft.values().fee() : draft.values().price();
        int max = quantity ? 36 * line.allowed().stream().mapToInt(Material::getMaxStackSize).max().orElseThrow() : 99999999;
        var input = new MenuNumberInput(BigDecimal.valueOf(value), BigDecimal.valueOf(max), quantity ? 0 : 2);
        keypad(input, line, fee, max, back);
    }

    private void keypad(MenuNumberInput input, MaterialCost.Line line, boolean fee, int max, Runnable back) {
        boolean quantity = line != null;
        boolean existing = quantity && items().containsKey(line.name());
        String label = quantity ? PlayerMenu.ingredient(line) : text(fee ? "editorFee" : "editorPrice");
        var panel = new Panel(quantity && !existing ? Board.KEYPAD_ADD : Board.KEYPAD, label);
        Material type = quantity ? line.icon() : fee ? Material.GOLD_INGOT : Material.EMERALD;
        panel.button(10, icon(type, label, input.display(), text("editorMax", "$max", max)), null);
        Runnable redraw = () -> keypad(input, line, fee, max, back);
        Runnable rejected = () -> player.sendMessage(text("editorAmount", "$max", max));
        input.draw(panel, text("editorClear"), text("editorDelete"), redraw, rejected);
        panel.back(back);
        if (existing) {
            boolean last = items().size() == 1;
            panel.action(1, 5, 3, text("editorRemove"), Material.BARRIER, () ->
                    question(text("editorRemoving"), icon(type, label), label, text(last ? "editorLast" : "editorKeep"),
                            text(last ? "editorShop" : "editorRemove"), () -> {
                                draft.remove(line.name());
                                returnFromPicker();
                            }, redraw), ChatColor.RED);
        }
        panel.confirm(text("editorApply"), () -> {
            if (quantity) {
                if (input.amount().signum() == 0) { rejected.run(); return; }
                try { draft.quantity(line.name(), input.amount().intValueExact()); }
                catch (IllegalArgumentException invalid) { player.sendMessage(text("editorBadCost")); return; }
                materialPage = new ArrayList<>(items().keySet()).indexOf(line.name()) / 4;
                returnFromPicker();
            } else {
                draft.money(fee, input.amount().doubleValue());
                main();
            }
        });
        panel.show();
    }

    private void question(String title, ItemStack icon, String name, String detail, String yes,
                          Runnable accept, Runnable cancel) {
        var panel = new Panel(Board.DECISION, title);
        var meta = icon.getItemMeta();
        meta.setLore(List.of(name, detail));
        icon.setItemMeta(meta);
        panel.button(13, icon, null);
        panel.canvas.label(96, 2, 150, name).label(96, 3, 150, detail, ChatColor.GOLD);
        panel.action(0, 5, 4, text("cancel"), Material.OAK_DOOR, cancel, ChatColor.WHITE);
        panel.confirm(yes, accept);
        panel.show();
    }

    private void reset() {
        Values values = draft.defaults();
        var panel = new Panel(Board.REVIEW, text("editorRestore"));
        panel.portrait();
        var lore = new ArrayList<String>();
        int row = 1;
        for (var item : values.items().entrySet()) {
            var line = MaterialCost.ingredient(item.getKey(), item.getValue());
            lore.add(PlayerMenu.ingredient(line) + " x" + item.getValue());
            if (row <= 3) panel.ingredientRow(item.getKey(), item.getValue(), 3, row++, null);
        }
        var mode = values.mode();
        String title = mode == Mode.DISABLED ? text("editorResetDisabled") : modeName(mode);
        panel.canvas.label(132, 0, 86, title, ChatColor.GOLD);
        if (!panel.skin || values.items().size() > 3) panel.button(3, icon(Material.BOOK, title, lore.toArray(String[]::new)), null);
        panel.price(true, mode.crafts(), values.fee());
        panel.price(false, mode.sells(), values.price());
        panel.action(0, 5, 4, text("cancel"), Material.OAK_DOOR, this::main, ChatColor.WHITE);
        panel.confirm(text("editorReset"), () -> { draft.reset(); main(); });
        panel.show();
    }
}
