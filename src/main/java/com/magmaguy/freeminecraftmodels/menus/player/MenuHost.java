package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.freeminecraftmodels.config.MenusConfig;
import com.magmaguy.magmacore.menus.*;
import com.magmaguy.magmacore.util.VersionChecker;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** Shared pack fallback and search lifecycle for FMM player and admin inventories. */
public abstract class MenuHost implements MenuPanel.Host {
    static final Set<UUID> packFailed = new HashSet<>();
    static PagedMenu pages;
    static MenuSearch searches;
    protected final Player player;

    protected MenuHost(Player player) { this.player = player; }

    protected static MenuPanel.Navigation navigation() {
        return new MenuPanel.Navigation(text("back"), text("prev"), text("next"));
    }

    protected void searchPrompt(String title, String query, Consumer<String> apply, Runnable back) {
        searches.open(player, !BedrockChecker.isBedrock(player) && !VersionChecker.serverVersionOlderThan(21, 6),
                title, text("searchHint"), query, text("search"), text("back"), apply, back, () -> {
                    TextComponent prompt = new TextComponent(text("prompt"));
                    prompt.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/fmm search "));
                    player.spigot().sendMessage(prompt);
                });
    }

    @Override public boolean skin() {
        return MenusConfig.supportedCaptions() && !packFailed.contains(player.getUniqueId())
                && NightbreakSetupIcons.hasUsableResourcePack()
                && !BedrockChecker.isBedrock(player) && !VersionChecker.serverVersionOlderThan(21, 6);
    }

    @Override public PagedMenu.View create(String title, int rows) {
        return pages.create(player, title, rows);
    }

    @Override public void show(PagedMenu.View view) {
        if (!skin() && !VersionChecker.serverVersionOlderThan(21, 4)) {
            var inv = view.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack item = inv.getItem(i);
                if (item == null || !item.hasItemMeta()) continue;
                var meta = item.getItemMeta();
                if (!meta.hasItemModel()) continue;
                meta.setItemModel(null);
                item.setItemMeta(meta);
                inv.setItem(i, item);
            }
        }
        view.show();
    }
}
