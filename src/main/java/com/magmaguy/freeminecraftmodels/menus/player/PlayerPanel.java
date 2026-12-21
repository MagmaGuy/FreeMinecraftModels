package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews;
import com.magmaguy.magmacore.menus.MenuCanvas;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.menus.PagedMenu;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;

/** One inventory per render. Capture all clicks before opening, even for captions with no item. */
public final class PlayerPanel {
    private static final String BENCH = "freeminecraftmodels:gui/bench.png";
    static final MenuCanvas.Sprite TOP = new MenuCanvas.Sprite('\uec60', BENCH, 48, 34, 49);
    static final MenuCanvas.Sprite RESULT = new MenuCanvas.Sprite('\uec61', BENCH, 48, 52, 49);
    static final MenuCanvas.Sprite SMALL = new MenuCanvas.Sprite('\uec62', BENCH, 28, 107, 29);

    public static void install(Path assets) throws IOException {
        MenuCanvas.install(assets, List.of(TOP, RESULT, SMALL));
    }

    private final PlayerMenu owner;
    private final String heading;
    private final int rows;
    private final MenuCanvas.Board board;
    private final List<Consumer<PagedMenu.View>> buttons = new ArrayList<>();
    final boolean skin;
    final MenuCanvas canvas;

    PlayerPanel(PlayerMenu owner, MenuCanvas.Board board, String heading) {
        this.owner = owner;
        this.board = board;
        this.heading = heading;
        this.rows = board.rows();
        this.skin = owner.skin();
        this.canvas = new MenuCanvas(board);
    }

    void button(int slot, ItemStack item, Runnable click) {
        buttons.add(view -> view.button(slot, item, click));
    }

    void region(int x, int y, int w, int h, int slot, ItemStack item, Runnable click) {
        buttons.add(view -> view.region(x, y, w, h, slot, item, click));
    }

    void action(int x, int y, int w, int h, String label, Material fallback, Runnable click) {
        boolean highlighted = switch (board) {
            case CONFIRM -> x == 0;
            case RECIPE, GUIDE, SUMMARY -> x > 0;
            case PROFILE, PROFILE_ACTIONS -> h == 2;
            default -> false;
        };
        canvas.label(15 + x * 18 + w * 9, h == 2 ? 9 : y, w * 18 - 3, label,
                highlighted ? ChatColor.BLACK : ChatColor.WHITE);
        region(x, y, w, h, y * 9 + x + w / 2, skin ? null : icon(fallback, label), click);
    }

    void back(Runnable action) {
        canvas.label(50, rows - 1, 33, text("back"));
        region(0, rows - 1, 3, 1, (rows - 1) * 9, MenuNavigationIcon.BACK.item(text("back")), action);
    }

    void nav(int slot, MenuNavigationIcon icon, String label, Runnable click, String... lore) {
        button(slot, icon.item(label, lore), click);
    }

    ItemStack art(ItemStack item, String id, FurniturePreviews.Size size) {
        if (skin && id != null && DisplayModelRegistry.hasPreview(id)) {
            var meta = item.getItemMeta();
            meta.setItemModel(NamespacedKey.fromString(size.key(id)));
            item.setItemMeta(meta);
        }
        return item;
    }

    PagedMenu.View build() {
        var view = owner.create(skin ? canvas.title(heading) : heading, rows);
        buttons.forEach(button -> button.accept(view));
        return view;
    }

    void show() {
        owner.show(build());
    }
}
