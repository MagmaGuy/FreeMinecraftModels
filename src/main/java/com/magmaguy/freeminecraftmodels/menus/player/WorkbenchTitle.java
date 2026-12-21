package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.workbench.FurnitureCatalog;
import com.magmaguy.freeminecraftmodels.workbench.MaterialCost;
import org.bukkit.ChatColor;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** Matches the pixel coordinates and glyphs of workbench-ui/default.json. */
final class WorkbenchTitle {
    private final StringBuilder title = new StringBuilder();
    // Chest titles start at (8,6). The board starts at (-8,-14), with its first slot at (15,31).
    private int x = 16;

    static String build(FurnitureCatalog.Entry entry, int selected, MaterialCost.Quote quote, int page, int pages) {
        var t = new WorkbenchTitle();
        t.stamp(0, '\uec10', 192);
        if (selected >= 0) t.stamp(15 + 18 * (selected % 6), (char) (0xec13 + selected / 6), 18);
        if (quote == null || entry.cost().lines().size() > 3) t.stamp(123, '\uec12', 54);
        else if (!quote.enough()) t.stamp(123, '\uec11', 54);
        if (quote != null) {
            var lines = entry.cost().lines();
            for (int i = 0; i < Math.min(lines.size(), 3); i++) {
                int need = lines.get(i).amount();
                t.number(132 + (materialSlot(i, lines.size()) - 42) * 18, 0xec20,
                        Integer.toString(need), quote.have().get(i) >= need ? ChatColor.WHITE : ChatColor.RED);
            }
        }
        String counter = (page + 1) + "/" + pages;
        if (counter.length() > 4) counter = Integer.toString(page + 1);
        t.number(96, 0xec30, counter, ChatColor.WHITE);
        t.caption(text("furniture"), 69, 98, ChatColor.WHITE);
        if (entry != null) t.caption(shortName(entry), 150, 48, ChatColor.GOLD);
        return t.title.toString();
    }

    // Drop an auto-generated pack abbreviation when it matches the pack's initials.
    // Authored item names and tooltips keep their original wording.
    private static String shortName(FurnitureCatalog.Entry entry) {
        String name = ChatColor.stripColor(entry.name());
        int split = name.indexOf(' ');
        if (split < 1 || !name.equals(com.magmaguy.freeminecraftmodels.utils.ModelItemFactory.formatModelName(entry.id())))
            return name;
        StringBuilder initials = new StringBuilder();
        for (String word : ChatColor.stripColor(entry.pack()).split("\\s+"))
            if (!word.isBlank()) initials.append(word.charAt(0));
        return name.substring(0, split).equalsIgnoreCase(initials.toString()) ? name.substring(split + 1) : name;
    }

    static int materialSlot(int i, int count) {
        return count == 1 ? 43 : count == 2 ? 42 + 2 * i : 42 + i;
    }

    private void move(int target) {
        int base = target < x ? 0xec08 : 0xec00;
        for (int n = Math.abs(target - x), i = 0; n > 0; n >>= 1, i++)
            if ((n & 1) != 0) title.append((char) (base + i));
        x = target;
    }

    private void stamp(int left, char glyph, int width) {
        move(left);
        title.append(ChatColor.WHITE).append(glyph);
        x += width + 1;
    }

    private void number(int center, int base, String digits, ChatColor color) {
        move(center - digits.length() * 2);
        title.append(color);
        for (char c : digits.toCharArray()) title.append((char) (base + (c == '/' ? 10 : c - '0')));
        x += 4 * digits.length();
    }

    private void caption(String source, int center, int limit, ChatColor color) {
        String value = ChatColor.stripColor(source).replaceAll("[\\p{Cntrl}\\p{Co}]", "").trim();
        int width = 0, end = 0;
        while (end < value.length()) {
            int cp = value.codePointAt(end);
            int advance = switch (cp) {
                case 'i', '!', '.', ',', ':', ';', '|' -> 2;
                case 'l', '\'' -> 3;
                case ' ', 't', 'I', '[', ']' -> 4;
                case 'f', 'k', '<', '>' -> 5;
                default -> cp > 255 ? 9 : 6;
            };
            if (width + advance > limit) break;
            width += advance;
            end += Character.charCount(cp);
        }
        move(center - width / 2);
        title.append(color).append(value, 0, end);
        x += width;
    }
}
