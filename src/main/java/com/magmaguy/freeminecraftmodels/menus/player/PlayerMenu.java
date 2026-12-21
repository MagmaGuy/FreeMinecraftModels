package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.mounts.MountManager;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.pets.PetManager;
import com.magmaguy.freeminecraftmodels.pets.PetsMenu;
import com.magmaguy.freeminecraftmodels.shop.ShopMenu;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.freeminecraftmodels.workbench.*;
import com.magmaguy.magmacore.menus.MenuNavigationIcon;
import com.magmaguy.magmacore.nightbreak.SetupNavigation;
import com.magmaguy.magmacore.menus.PagedMenu;
import com.magmaguy.magmacore.util.ChatColorConverter;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;

import java.util.*;
import java.util.function.Supplier;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** One instance per browsing session. Page changes create new inventories, never repurpose live slots. */
public final class PlayerMenu {
    public enum Section {
        HOME(Material.COMPASS), FURNITURE(Material.CRAFTING_TABLE), PETS(Material.BONE),
        MOUNTS(Material.SADDLE), SHOP(Material.EMERALD);
        final Material icon;
        Section(Material icon) { this.icon = icon; }
        String label() { return text(name().toLowerCase(Locale.ROOT)); }
    }

    private record Choice(String id, String label, String pack, String keywords,
                          Supplier<ItemStack> icon, Runnable select) {}
    private record Search(PlayerMenu menu, long expiry) {}
    private record Viewer(PlayerMenu menu, PagedMenu.View view) {}
    private static final Map<UUID, Search> searches = new HashMap<>();
    private static final Map<UUID, Viewer> atBench = new HashMap<>();
    private static final Set<UUID> packFailed = new HashSet<>();
    private static PagedMenu pages;
    private static boolean ready;

    private final Player player;
    private final WorkbenchStations bench;
    private final SetupNavigation parent;
    private Section section;
    private int page;
    private String query = "";
    private String filter = "";
    private WorkbenchMenu workbench;

    private PlayerMenu(Player player, Section section, WorkbenchStations bench) {
        this.player = player;
        this.section = section;
        this.bench = bench;
        this.parent = bench == null ? SetupNavigation.current(player) : null;
    }

    public static void initialize() {
        pages = new PagedMenu(MetadataHandler.PLUGIN);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
            public void teleport(PlayerTeleportEvent event) {
                UUID id = event.getPlayer().getUniqueId();
                Search search = searches.get(id);
                if (search != null && search.menu.bench != null) searches.remove(id);
                Viewer viewer = atBench.remove(id);
                if (viewer != null) viewer.view.dismiss();
            }

            @EventHandler public void pack(org.bukkit.event.player.PlayerResourcePackStatusEvent event) {
                var id = event.getPlayer().getUniqueId();
                switch (event.getStatus().name()) {
                    case "SUCCESSFULLY_LOADED" -> packFailed.remove(id);
                    case "FAILED_DOWNLOAD", "FAILED_RELOAD", "INVALID_URL", "DECLINED", "DISCARDED" -> packFailed.add(id);
                }
            }

            @EventHandler public void quit(PlayerQuitEvent event) {
                UUID id = event.getPlayer().getUniqueId();
                searches.remove(id);
                atBench.remove(id);
                packFailed.remove(id);
            }
        }, MetadataHandler.PLUGIN);
        Bukkit.getScheduler().runTaskTimer(MetadataHandler.PLUGIN, () -> {
            MountManager.tick();
            searches.values().removeIf(search -> search.expiry <= System.nanoTime());
            for (var entry : List.copyOf(atBench.entrySet())) {
                Viewer viewer = entry.getValue();
                if (viewer.view.current() && viewer.menu.bench.valid(viewer.menu.player)) continue;
                viewer.view.dismiss();
                atBench.remove(entry.getKey(), viewer);
            }
        }, 5, 5);
        Bukkit.getScheduler().runTaskTimer(MetadataHandler.PLUGIN, () -> {
            if (ready) Bukkit.getOnlinePlayers().forEach(WorkbenchRecipe::discover);
        }, 100, 100);
    }

    public static void activate() {
        ready = true;
        Bukkit.getOnlinePlayers().forEach(WorkbenchRecipe::discover);
    }

    public static void clear() {
        ready = false;
        searches.clear();
        atBench.clear();
        if (pages != null) pages.closeViews();
    }

    public static void shutdown() {
        clear();
        packFailed.clear();
        if (pages != null) pages.close();
        pages = null;
    }

    public static void open(Player player, Section section) {
        new PlayerMenu(player, section, null).list();
    }

    public static void openStation(Player player, WorkbenchStations bench) {
        new PlayerMenu(player, Section.FURNITURE, bench).list();
    }

    private boolean hub() { return player.hasPermission("freeminecraftmodels.menu"); }

    private boolean allowed(Section target) {
        if (!ready || !player.isOnline() || bench != null && !bench.valid(player)) return false;
        return switch (target) {
            case HOME -> hub();
            case FURNITURE -> bench != null || hub();
            case SHOP -> ShopConfig.isEnabled() && VaultEconomyHook.isEnabled() && player.hasPermission("freeminecraftmodels.shop");
            case PETS -> PetManager.get() != null && player.hasPermission("freeminecraftmodels.pets");
            case MOUNTS -> player.hasPermission("freeminecraftmodels.mounts");
        };
    }

    private boolean check() {
        if (allowed(section)) return true;
        player.sendMessage(text("unavailable"));
        return false;
    }

    private boolean canUseWorkbench() {
        return DefaultConfig.registerCraftingRecipes && PropRecipeManager.active()
                && player.hasPermission(WorkbenchRecipe.USE) && WorkbenchRecipe.stationReady();
    }

    private ItemStack guideIcon() {
        boolean recipe = WorkbenchRecipe.current() != null;
        return modelIcon(PlayerModel.BENCH, Material.CRAFTING_TABLE, text("station"),
                List.of(text("benchPurpose"), text(recipe ? "benchIntro" : "benchProvided"),
                        text(recipe ? "gridHint" : "benchGuide")));
    }

    public static ItemStack icon(Material type, String title, String... lore) {
        ItemStack item = new ItemStack(type);
        var meta = item.getItemMeta();
        meta.setDisplayName(title);
        meta.setLore(Arrays.asList(lore));
        item.setItemMeta(meta);
        return item;
    }

    static ItemStack modelIcon(String id, Material type, String title, List<String> lore) {
        ItemStack item = icon(type, title, lore.toArray(String[]::new));
        if (DisplayModelRegistry.hasDisplayModel(id)) {
            var meta = item.getItemMeta();
            meta.setItemModel(NamespacedKey.fromString("freeminecraftmodels:display/" + id));
            item.setItemMeta(meta);
        }
        return item;
    }

    static String normalize(String value) {
        return ChatColor.stripColor(ChatColorConverter.convert(value)).toLowerCase(Locale.ROOT);
    }

    private boolean eligible(FurnitureCatalog.Entry entry, Section target) {
        return entry.buyable(player) || target == Section.FURNITURE && entry.craftable(player);
    }

    private int count(Section target) {
        return switch (target) {
            case HOME -> 0;
            case MOUNTS -> MountRegistry.availableTo(player).size();
            case PETS -> PetManager.get().collection(player).pets().size();
            case FURNITURE, SHOP -> (int) FurnitureCatalog.entries().stream().filter(e -> eligible(e, target)).count();
        };
    }

    private List<Choice> choices(Section target, MaterialCost.Stock stock) {
        List<Choice> result = new ArrayList<>();
        if (!allowed(target)) return result;
        switch (target) {
            case HOME -> {}
            case MOUNTS -> {
                for (var mount : MountRegistry.availableTo(player)) {
                    result.add(new Choice(mount.id(), mount.name(), mount.pack(), "", () ->
                            modelIcon(mount.id(), mount.icon(), mount.name(), List.of(mount.pack(), text("details"))),
                            () -> mount(mount)));
                }
            }
            case PETS -> {
                var manager = PetManager.get();
                for (var record : manager.collection(player).pets()) {
                    var species = manager.species(record.species);
                    var variant = species == null ? null : species.variant(record.model);
                    String terms = record.species + " " + record.model + " " + (species == null ? "" : species.name())
                            + " " + (variant == null ? "" : variant.name());
                    UUID id = record.uuid();
                    result.add(new Choice(record.id, manager.displayName(record), "", terms,
                            () -> PetsMenu.portrait(manager, record), () -> pet(id, false)));
                }
            }
            case FURNITURE, SHOP -> {
                for (var entry : FurnitureCatalog.entries()) {
                    if (!eligible(entry, target)) continue;
                    result.add(new Choice(entry.id(), entry.name(), entry.pack(), entry.category(),
                            () -> furnitureIcon(entry, stock), () -> furniture(entry, 0)));
                }
            }
        }
        return result;
    }

    private void navigate(Section target) {
        if (target != section && !hub()) return;
        section = target;
        query = filter = "";
        page = 0;
        list();
    }

    private PagedMenu.View frame(boolean detail) {
        String title = switch (section) {
            case HOME -> section.label();
            case PETS -> ChatColorConverter.convert(PetsConfig.menuTitle);
            case SHOP -> ShopConfig.getMenuTitle();
            default -> text("title", "$section", section.label());
        };
        return frame(detail, title);
    }

    private PagedMenu.View frame(boolean detail, String title) {
        var view = pages.create(player, title);
        boolean home = section == Section.HOME && !detail;
        List<Runnable> homeActions = new ArrayList<>();
        List<ItemStack> homeIcons = new ArrayList<>();
        if (home && canUseWorkbench()) {
            homeIcons.add(guideIcon());
            homeActions.add(() -> workbenchGuide(this::list));
        }
        for (Section target : Section.values()) {
            if (!hub() && target != section || !allowed(target)) continue;
            int count = target == section ? 0 : count(target);
            boolean instructions = target == Section.FURNITURE && canUseWorkbench();
            if (target != Section.HOME && target != section && count == 0 && !instructions) continue;
            String hint = target == section ? text("active") : target == Section.HOME ? text("back") : text("count", "$number", count);
            var button = icon(target.icon, target.label(), hint);
            Runnable go = () -> navigate(target);
            view.button(target.ordinal(), button, go);
            if (home && target != Section.HOME) {
                String action = text(target.name().toLowerCase(Locale.ROOT) + "Hint");
                homeIcons.add(icon(target == Section.FURNITURE ? Material.OAK_STAIRS : target.icon,
                        target.label(), hint, action));
                homeActions.add(go);
            }
        }
        if (home) {
            if (homeIcons.isEmpty()) view.button(22, icon(Material.BARRIER, text("empty")), null);
            for (int i = 0; i < homeIcons.size(); i++)
                view.button(23 - homeIcons.size() + 2 * i, homeIcons.get(i), homeActions.get(i));
        }
        if (detail) view.button(48, MenuNavigationIcon.BACK.item(text("back")), this::list);
        else if (section != Section.HOME && hub())
            view.button(48, MenuNavigationIcon.BACK.item(text("back")),
                    parent == null ? () -> open(player, Section.HOME) : () -> navigate(Section.HOME));
        else if (home && parent != null)
            view.button(48, MenuNavigationIcon.BACK.item(text("back")), () -> {
                view.dismiss();
                parent.back().run();
            });
        if (bench != null) atBench.put(player.getUniqueId(), new Viewer(this, view));
        return view;
    }

    PagedMenu.View stationView(String title) {
        var view = pages.create(player, title);
        atBench.put(player.getUniqueId(), new Viewer(this, view));
        return view;
    }

    void clearStationSearch() {
        query = "";
        list();
    }

    void list() {
        if (!check()) return;
        searches.remove(player.getUniqueId());
        if (bench != null && section == Section.FURNITURE) {
            if (workbench == null) workbench = new WorkbenchMenu(this, player);
            workbench.draw(query, !packFailed.contains(player.getUniqueId()));
            return;
        }
        var view = frame(false);
        if (section == Section.HOME) { view.show(); return; }
        var stock = section == Section.FURNITURE || section == Section.SHOP
                ? new MaterialCost.Stock(player.getInventory().getStorageContents()) : null;
        List<Choice> entries = choices(section, stock);
        var filters = new ArrayList<String>();
        filters.add("");
        if (section == Section.PETS) filters.add("rideable");
        if (section == Section.FURNITURE) filters.add("affordable");
        entries.stream().map(Choice::pack).filter(pack -> !pack.isBlank()).distinct().sorted()
                .forEach(pack -> filters.add("pack:" + pack));
        if (!filters.contains(filter)) filter = "";
        if (filters.size() > 1) {
            String label = filter.startsWith("pack:") ? filter.substring(5) : text(filter.isEmpty() ? "all" : filter);
            view.button(7, MenuNavigationIcon.FILTER.item(text("filter", "$filter", label)), () -> {
                filter = filters.get((filters.indexOf(filter) + 1) % filters.size());
                page = 0;
                list();
            });
        }
        view.button(8, MenuNavigationIcon.SEARCH.item(text("search"),
                query.isEmpty() ? text("searchHint") : text("query", "$query", query)), this::prompt);
        if (!query.isEmpty() || !filter.isEmpty())
            view.button(50, MenuNavigationIcon.CLEAR.item(text("clear")), () -> { query = filter = ""; page = 0; list(); });
        entries.removeIf(choice -> !matches(choice, stock));
        entries.sort(Comparator.comparing((Choice c) -> normalize(c.pack())).thenComparing(c -> normalize(c.label()))
                .thenComparing(Choice::id));
        int count = PagedMenu.pages(entries.size());
        page = Math.min(page, count - 1);
        view.entries(entries, page, (slot, choice) -> view.button(slot, choice.icon.get(), choice.select));
        if (entries.isEmpty()) {
            String message = !query.isEmpty() || !filter.isEmpty() ? text("noMatches")
                    : section == Section.PETS ? ChatColorConverter.convert(PetsConfig.noPetsMessage) : text("empty");
            view.button(22, icon(Material.BARRIER, message), null);
        }
        navigation(view, page, count, next -> { page = next; list(); });
        if (section == Section.FURNITURE && canUseWorkbench())
            view.button(47, guideIcon(), () -> workbenchGuide(this::list));
        if (section == Section.MOUNTS && MountManager.active(player))
            view.button(47, icon(Material.LEAD, text("dismiss")), () -> { MountManager.dismiss(player); list(); });
        view.show();
    }

    private boolean matches(Choice choice, MaterialCost.Stock stock) {
        if (!query.isEmpty() && !normalize(choice.id + " " + choice.label + " " + choice.pack + " " + choice.keywords)
                .contains(query)) return false;
        if (filter.startsWith("pack:")) return choice.pack.equals(filter.substring(5));
        if (filter.equals("rideable")) {
            var manager = PetManager.get();
            var pet = manager.collection(player).find(UUID.fromString(choice.id));
            return pet != null && PetsMenu.rideable(manager.species(pet.species), pet);
        }
        if (filter.equals("affordable")) {
            var entry = FurnitureCatalog.get(choice.id);
            return entry != null && entry.craftable(player) && entry.cost().quote(stock).enough();
        }
        return true;
    }

    static void navigation(PagedMenu.View view, int index, int count, java.util.function.IntConsumer change) {
        if (index > 0) view.button(45, MenuNavigationIcon.PREVIOUS.item(text("prev")), () -> change.accept(index - 1));
        view.button(49, icon(Material.PAPER, text("page", "$pages", count, "$page", index + 1)), null);
        if (index + 1 < count) view.button(53, MenuNavigationIcon.NEXT.item(text("next")), () -> change.accept(index + 1));
    }

    void prompt() {
        if (!check()) return;
        searches.put(player.getUniqueId(), new Search(this, System.nanoTime() + 30_000_000_000L));
        player.closeInventory();
        TextComponent prompt = new TextComponent(text("prompt"));
        prompt.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/fmm search "));
        player.spigot().sendMessage(prompt);
    }

    public static void search(Player player, String words) {
        Search search = searches.remove(player.getUniqueId());
        if (search == null || search.expiry < System.nanoTime() || words == null || words.length() > 64
                || search.menu.player != player) {
            player.sendMessage(text("expired"));
            return;
        }
        search.menu.query = words.trim().toLowerCase(Locale.ROOT);
        search.menu.page = 0;
        search.menu.list();
    }

    private void pet(UUID id, boolean release) {
        if (!check()) return;
        var view = frame(true);
        if (PetsMenu.detail(player, id, view, this::list, () -> pet(id, true), release)) view.show();
        else list();
    }

    private void mount(MountRegistry.Mount mount) {
        if (!check() || !mount.allowed(player)) return;
        var view = frame(true);
        view.button(13, modelIcon(mount.id(), mount.icon(), mount.name(), List.of(mount.pack(), text("summonHint"))), null);
        int wait = MountManager.remaining(player);
        if (MountManager.active(player))
            view.button(31, icon(Material.LEAD, text("dismiss")), () -> { MountManager.dismiss(player); list(); });
        else view.button(31, icon(wait == 0 ? Material.SADDLE : Material.CLOCK,
                wait == 0 ? text("ride") : text("cooldown", "$seconds", wait)), () -> {
            view.dismiss();
            MountManager.summon(player, mount);
        });
        view.show();
    }

    private static String ingredient(MaterialCost.Line line) {
        if (line.name().equals("#minecraft:planks")) return text("planks");
        return line.tag() ? line.name() : ModelItemFactory.formatModelName(line.name());
    }

    static String progress(MaterialCost.Line line, int have) {
        return (have >= line.amount() ? ChatColor.GREEN : ChatColor.RED)
                + text("line", "$name", ingredient(line), "$have", have, "$need", line.amount());
    }

    ItemStack furnitureIcon(FurnitureCatalog.Entry entry, MaterialCost.Stock stock) {
        List<String> lore = new ArrayList<>();
        if (!entry.pack().isBlank()) lore.add(entry.pack());
        if (entry.craftable(player)) {
            var quote = entry.cost().quote(stock);
            var lines = entry.cost().lines();
            for (int i = 0; i < Math.min(5, lines.size()); i++) lore.add(progress(lines.get(i), quote.have().get(i)));
            if (player.hasPermission("freeminecraftmodels.admin")) lore.add(text("source", "$source", entry.source()));
        }
        if (entry.buyable(player)) lore.add(ShopConfig.getPriceLoreFormat().replace("{price}", VaultEconomyHook.formatAmount(entry.price())));
        lore.add(text("details"));
        return modelIcon(entry.id(), Material.OAK_STAIRS, entry.name(), lore);
    }

    void craft(PagedMenu.View view, FurnitureCatalog.Entry entry, MaterialCost.Quote quote, Runnable refresh) {
        boolean crafted = CraftAction.confirm(player, bench, entry, quote);
        if (crafted && bench.station().hasAnimation("craft")) {
            view.dismiss();
            // Layer the extra turns over the spinning lathe so the wheel never snaps back to zero.
            bench.station().playAnimation("craft", true, false);
        } else if (view.current()) refresh.run();
    }

    void furniture(FurnitureCatalog.Entry entry, int costPage) {
        if (!check()) return;
        boolean craftable = entry.craftable(player);
        boolean sale = entry.buyable(player);
        if (!sale && (!craftable || section == Section.SHOP)) { list(); return; }
        var view = frame(true);
        var stock = new MaterialCost.Stock(player.getInventory().getStorageContents());
        view.button(13, furnitureIcon(entry, stock), null);
        if (craftable) {
            var quote = entry.cost().quote(stock);
            var lines = entry.cost().lines();
            int start = 18 * costPage;
            for (int i = start; i < Math.min(lines.size(), start + 18); i++) {
                var line = lines.get(i);
                List<String> lore = new ArrayList<>();
                if (line.tag()) {
                    quote.allocation().get(i).forEach((material, amount) ->
                            lore.add(text("split", "$amount", amount, "$name", ModelItemFactory.formatModelName(material.name()))));
                }
                view.button(18 + i - start, icon(line.icon(), progress(line, quote.have().get(i)), lore.toArray(String[]::new)), null);
            }
            if (lines.size() > 18) navigation(view, costPage, (lines.size() + 17) / 18, n -> furniture(entry, n));
            if (bench == null) {
                if (canUseWorkbench())
                    view.button(38, icon(Material.CRAFTING_TABLE, text("needBench"), text("benchPurpose"),
                            text(WorkbenchRecipe.current() == null ? "benchGuide" : "gridHint")),
                            () -> workbenchGuide(() -> furniture(entry, costPage)));
                else view.button(38, icon(Material.BARRIER, text("craftDisabled")), null);
            } else if (quote.enough()) {
                view.button(38, icon(Material.LIME_CONCRETE, text("craft")),
                        () -> craft(view, entry, quote, () -> furniture(entry, costPage)));
            } else view.button(38, icon(Material.BARRIER, text("missing")), () -> furniture(entry, costPage));
            if (PropRecipeManager.getCraftableRecipe(entry.id()) != null)
                view.button(40, icon(Material.KNOWLEDGE_BOOK, text("shape")), () -> grid(entry));
        }
        if (sale) view.button(42, icon(Material.EMERALD, text("buy", "$price", VaultEconomyHook.formatAmount(entry.price()))), () -> {
            if (!check() || !entry.buyable(player)) return;
            ShopMenu.buy(player, entry);
            if (view.current()) furniture(entry, costPage);
        });
        view.show();
    }

    private void workbenchGuide(Runnable back) {
        if (!check() || !canUseWorkbench()) return;
        ShapedRecipe recipe = WorkbenchRecipe.current();
        var view = frame(true, text("title", "$section", text("station")));
        if (recipe != null) {
            List<String> lore = new ArrayList<>();
            lore.add(text("table"));
            lore.addAll(drawRecipe(view, recipe));
            view.button(24, icon(Material.CRAFTING_TABLE, text("benchMake"), lore.toArray(String[]::new)), null);
        }
        List<String> use = new ArrayList<>();
        if (recipe == null) use.add(text("benchProvided"));
        use.add(text("benchRoom"));
        use.add(text("benchOpen"));
        view.button(recipe == null ? 20 : 33, modelIcon(PlayerModel.BENCH, Material.CRAFTING_TABLE,
                text(recipe == null ? "station" : "benchPlace"), use), null);
        List<String> build = new ArrayList<>();
        build.add(text("benchPurpose"));
        build.add(text("benchChoose"));
        build.add(text("benchConfirm", "$craft", text("craft")));
        boolean browse = allowed(Section.FURNITURE);
        if (browse) build.add(text("benchPreview"));
        view.button(recipe == null ? 24 : 42, icon(Material.OAK_STAIRS,
                text(recipe == null ? "furniture" : "benchBuild"), build.toArray(String[]::new)),
                browse ? () -> navigate(Section.FURNITURE) : null);
        view.button(48, MenuNavigationIcon.BACK.item(text("back")), back);
        view.show();
    }

    private void grid(FurnitureCatalog.Entry entry) {
        if (!check() || !entry.craftable(player) || PropRecipeManager.getCraftableRecipe(entry.id()) == null) return;
        NamespacedKey key = new NamespacedKey(MetadataHandler.PLUGIN, "prop_recipe_" + entry.id());
        if (!(Bukkit.getRecipe(key) instanceof ShapedRecipe recipe)) return;
        var view = frame(true);
        drawRecipe(view, recipe);
        view.button(33, recipe.getResult(), null);
        view.button(24, icon(Material.CRAFTING_TABLE, text("table")), null);
        view.button(48, MenuNavigationIcon.BACK.item(text("back")), () -> furniture(entry, 0));
        view.show();
    }

    private static List<String> drawRecipe(PagedMenu.View view, ShapedRecipe recipe) {
        // Different tags can share the same translated label. Count the choices in each cell.
        record Ingredient(String name, List<Material> materials) {}
        Map<Ingredient, Integer> totals = new LinkedHashMap<>();
        String[] rows = recipe.getShape();
        int top = WorkbenchRecipe.KEY.equals(recipe.getKey()) ? PropRecipeManager.workbenchTopMargin(rows) : 0;
        var choices = recipe.getChoiceMap();
        for (int y = 0; y < rows.length; y++) for (int x = 0; x < rows[y].length(); x++) {
            var choice = choices.get(rows[y].charAt(x));
            if (!(choice instanceof RecipeChoice.MaterialChoice options)) continue;
            var materials = options.getChoices();
            boolean planks = materials.size() > 1 && Tag.PLANKS.getValues().equals(Set.copyOf(materials));
            Material type = planks ? Material.OAK_PLANKS : materials.getFirst();
            String name = materials.size() == 1 ? ModelItemFactory.formatModelName(type.name())
                    : planks ? text("planks")
                    : text("alternatives", "$number", materials.size());
            String[] lore = materials.size() == 1 || planks ? new String[0]
                    : materials.stream().map(m -> ModelItemFactory.formatModelName(m.name())).toArray(String[]::new);
            view.button(19 + 9 * (top + y) + x, icon(type, name, lore), null);
            totals.merge(new Ingredient(name, materials), 1, Integer::sum);
        }
        return totals.entrySet().stream().map(e -> text("benchIngredient",
                "$name", e.getKey().name(), "$amount", e.getValue())).toList();
    }
}
