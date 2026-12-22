package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.magmacore.menus.MenuCanvas;
import com.magmaguy.magmacore.menus.MenuCanvas.Board;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews.Size;
import com.magmaguy.freeminecraftmodels.pets.PetPassport;
import com.magmaguy.freeminecraftmodels.pets.PetRecord;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.config.PetsConfig;
import com.magmaguy.freeminecraftmodels.config.MenusConfig;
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
import com.magmaguy.magmacore.menus.MenuSearch;
import com.magmaguy.magmacore.menus.MenuPanel;
import com.magmaguy.magmacore.util.ChatColorConverter;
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
import java.util.function.Function;
import java.util.function.Supplier;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

/** One instance per browsing session. Page changes create new inventories, never repurpose live slots. */
public final class PlayerMenu extends MenuHost {
    public enum Section {
        HOME(Material.COMPASS), FURNITURE(Material.CRAFTING_TABLE), PETS(Material.BONE),
        MOUNTS(Material.SADDLE), SHOP(Material.EMERALD);
        final Material icon;
        Section(Material icon) { this.icon = icon; }
        String label() { return text(name().toLowerCase(Locale.ROOT)); }
    }

    private record Choice(String id, String label, String pack, String keywords, String model, String status,
                          Supplier<ItemStack> icon, Runnable select) {}
    private record Viewer(PlayerMenu menu, PagedMenu.View view) {}
    private static final Map<UUID, Viewer> atBench = new HashMap<>();
    private static boolean ready;

    private final WorkbenchStations bench;
    private final SetupNavigation parent;
    private Section section;
    private int page;
    private String query = "";
    private String filter = "";
    private WorkbenchMenu workbench;
    private String selection;
    private boolean skippedHome;

    private PlayerMenu(Player player, Section section, WorkbenchStations bench) {
        super(player);
        this.section = section;
        this.bench = bench;
        this.parent = bench == null ? SetupNavigation.current(player) : null;
    }

    public static void initialize() {
        pages = new PagedMenu(MetadataHandler.PLUGIN);
        searches = new MenuSearch(MetadataHandler.PLUGIN);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
            public void teleport(PlayerTeleportEvent event) {
                UUID id = event.getPlayer().getUniqueId();
                searches.dismiss(event.getPlayer());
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
                atBench.remove(id);
                packFailed.remove(id);
            }
        }, MetadataHandler.PLUGIN);
        Bukkit.getScheduler().runTaskTimer(MetadataHandler.PLUGIN, () -> {
            MountManager.tick();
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
        if (searches != null) searches.clear();
        atBench.clear();
        if (pages != null) pages.closeViews();
    }

    public static void shutdown() {
        clear();
        packFailed.clear();
        if (pages != null) pages.close();
        if (searches != null) searches.close();
        searches = null;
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

    /** Orders by pack, then name. Each order remembers its normalized text, so create one per sort. */
    static <T> Comparator<T> packOrder(Function<T, String> pack, Function<T, String> name) {
        var normalized = new HashMap<String, String>();
        return Comparator.comparing((T entry) -> normalized.computeIfAbsent(pack.apply(entry), PlayerMenu::normalize))
                .thenComparing(entry -> normalized.computeIfAbsent(name.apply(entry), PlayerMenu::normalize));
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

    private List<Choice> choices(Section target, CraftStock stock) {
        List<Choice> result = new ArrayList<>();
        if (!allowed(target)) return result;
        switch (target) {
            case HOME -> {}
            case MOUNTS -> {
                for (var mount : MountRegistry.availableTo(player)) {
                    result.add(new Choice(mount.id(), mount.name(), mount.pack(), "", mount.id(),
                            text(MountManager.riding(player, mount.id()) ? "riding" : "ready"), () ->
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
                            PetsMenu.portraitModel(species, record), text(record.equipped ? "withYou" : "atHome"),
                            () -> PetsMenu.portrait(manager, record), () -> pet(id, false)));
                }
            }
            case FURNITURE, SHOP -> {
                for (var entry : FurnitureCatalog.entries()) {
                    if (!eligible(entry, target)) continue;
                    result.add(new Choice(entry.id(), entry.name(), entry.pack(), entry.category(), entry.id(), "",
                            () -> furnitureIcon(entry, stock), () -> furniture(entry, 0)));
                }
            }
        }
        return result;
    }

    private void navigate(Section target) {
        if (target != section && !hub()) return;
        if (target == Section.HOME) skippedHome = false;
        section = target;
        selection = null;
        query = filter = "";
        page = 0;
        list();
    }

    @Override public PagedMenu.View create(String title, int rows) {
        var view = super.create(title, rows);
        if (bench != null) atBench.put(player.getUniqueId(), new Viewer(this, view));
        return view;
    }

    private void leave() {
        player.closeInventory();
        if (parent != null) parent.back().run();
    }

    private void returnHome() {
        if (skippedHome || !hub()) leave();
        else navigate(Section.HOME);
    }

    private boolean hasBack() {
        return parent != null || !skippedHome && hub();
    }

    private record Destination(Section target, String label, String model, ItemStack icon, Runnable open) {}

    /** Category art never changes which entries a player can browse or use. */
    private String homePortrait(Section target) {
        return switch (target) {
            case MOUNTS -> FurniturePreviews.SLEIGH;
            case SHOP -> FurniturePreviews.KIOSK;
            case FURNITURE -> FurnitureCatalog.entries().stream().filter(e -> eligible(e, target))
                    .map(FurnitureCatalog.Entry::id).filter(DisplayModelRegistry::hasPreview)
                    .min(String::compareTo).orElse(null);
            case PETS -> {
                var manager = PetManager.get();
                yield manager.collection(player).pets().stream()
                        .map(pet -> PetsMenu.portraitModel(manager.species(pet.species), pet))
                        .filter(Objects::nonNull).filter(DisplayModelRegistry::hasPreview)
                        .min(String::compareTo).orElse(null);
            }
            case HOME -> null;
        };
    }

    private void home() {
        List<Destination> cards = new ArrayList<>(), links = new ArrayList<>();
        boolean recipes = canUseWorkbench() && FurnitureCatalog.entries().stream().anyMatch(e -> e.craftable(player));
        if (recipes) links.add(new Destination(null, text("guide"), null, guideIcon(), () -> workbenchGuide(this::list)));
        for (Section target : List.of(Section.FURNITURE, Section.PETS, Section.MOUNTS, Section.SHOP)) {
            // A sale-only catalogue already has a destination in Shop.
            if (!allowed(target) || target == Section.FURNITURE && !recipes) continue;
            int count = count(target);
            if (count == 0) {
                if (target == Section.PETS) {
                    var guides = PetGuide.in(player.getWorld());
                    if (!guides.isEmpty()) cards.add(new Destination(target, text("findPets"), guides.getFirst().example().model(),
                            icon(Material.BOOK, text("findPets"), text("wildHint")), () -> navigate(target)));
                }
                continue;
            }
            String art = homePortrait(target);
            var button = icon(target == Section.FURNITURE ? Material.OAK_STAIRS : target.icon, target.label(),
                    text("count", "$number", count), text(target.name().toLowerCase(Locale.ROOT) + "Hint"));
            (target == Section.SHOP ? links : cards).add(new Destination(target, target.label(), art, button, () -> navigate(target)));
        }
        if (cards.isEmpty()) {
            cards.addAll(links);
            links.clear();
        }
        if (cards.isEmpty()) { welcome(); return; }
        if (cards.size() == 1 && links.isEmpty()) {
            skippedHome = true;
            cards.getFirst().open.run();
            return;
        }
        drawHome(cards, links);
    }

    private boolean setupAccess() { return player.hasPermission("freeminecraftmodels.*"); }

    private void setup() {
        if (!check() || !setupAccess()) return;
        player.closeInventory();
        player.performCommand("fmm setup");
    }

    private void welcome() {
        boolean guide = canUseWorkbench(), setup = setupAccess();
        if (!guide) {
            var empty = empty(false);
            if (parent != null) empty.nav(45, MenuNavigationIcon.BACK, text("back"), this::leave);
            if (setup) empty.button(53, icon(Material.CHEST, text("setup")), this::setup);
            empty.show();
            return;
        }
        var panel = new PlayerPanel(this, Board.GUIDE, Section.HOME.label());
        Runnable open = () -> workbenchGuide(this::list);
        String hint = text(setup ? "addPacks" : "learnBench");
        panel.canvas.sprite(72, PlayerPanel.TOP).label(96, 7, 152, text("welcome"), ChatColor.GOLD)
                .label(96, 3, 152, text("emptyHome")).label(96, 4, 152, hint);
        panel.region(3, 0, 3, 3, 13, panel.skin ? null : icon(Material.CRAFTING_TABLE, text("guide"),
                text("emptyHome"), hint), open);
        panel.action(0, 5, 3, 1, text(parent == null ? "close" : "back"), Material.OAK_DOOR, this::leave);
        if (setup) panel.action(6, 5, 3, 1, text("setup"), Material.CHEST, this::setup);
        else panel.action(6, 5, 3, 1, text("guideShort"), Material.BOOK, open);
        panel.show();
    }

    private void drawHome(List<Destination> cards, List<Destination> links) {
        if (cards.size() == 1) {
            cards.addAll(links);
            links.clear();
        }
        boolean two = cards.size() == 2;
        Board layout = switch (links.size()) {
            case 2 -> two ? Board.SPLIT2 : Board.SPLIT3;
            case 1 -> two ? Board.WIDE2 : Board.WIDE3;
            default -> parent != null ? (two ? Board.GALLERY2 : Board.GALLERY3) : (two ? Board.SHORT2 : Board.SHORT3);
        };
        var panel = new PlayerPanel(this, layout, Section.HOME.label());
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            int x = i * (two ? 5 : 3), w = two ? 4 : 3;
            int center = 15 + x * 18 + w * 9;
            panel.canvas.caption(center, w * 18 - 2, card.label);
            var item = panel.art(card.icon, card.model, two ? Size.PAIR : Size.STANDARD);
            if (card.target == null && panel.skin) {
                panel.canvas.sprite(center - 24, PlayerPanel.TOP);
                item = null;
            }
            panel.region(x, 0, w, 4, 10 + x, item, card.open);
        }
        for (int i = 0; i < links.size(); i++) {
            var link = links.get(i);
            boolean split = links.size() == 2;
            int x = i == 0 ? 0 : 5, w = split ? (i == 0 ? 5 : 4) : 9;
            ItemStack item = link.icon;
            if (link.target == null) {
                if (panel.skin) {
                    panel.canvas.sprite(split ? 18 : 34, PlayerPanel.SMALL);
                    item = null;
                }
                if (split) panel.canvas.label(75, 10, 56, text("workbench"), ChatColor.GOLD)
                        .label(75, 5, 54, text("guideShort"));
                else panel.canvas.label(112, 6, 108, text("workbenchGuide"), ChatColor.GOLD);
            } else {
                item = panel.art(item, link.model, Size.BADGE);
                panel.canvas.label(157, parent == null ? 6 : 4, 37, link.label, ChatColor.GOLD);
            }
            panel.region(x, 4, w, 2, 36 + x, item, link.open);
        }
        // The narrow two-button footer leaves its last slot clear of the shop picture.
        if (parent != null) panel.nav(links.size() == 2 ? 53 : 45, MenuNavigationIcon.BACK, text("back"), this::leave);
        panel.show();
    }

    void clearStationSearch() {
        query = "";
        list();
    }

    void list() {
        if (!check()) return;
        if (bench != null && section == Section.FURNITURE) {
            if (workbench == null) workbench = new WorkbenchMenu(this, player);
            workbench.draw(query);
            return;
        }
        if (section == Section.HOME) { home(); return; }
        var stock = section == Section.FURNITURE
                ? new CraftStock(player) : null;
        List<Choice> entries = choices(section, stock);
        var guides = section == Section.PETS && !PetManager.get().atOwnedCap(player)
                ? PetGuide.in(player.getWorld()) : List.<PetGuide>of();
        if (!guides.isEmpty() && entries.isEmpty() && query.isEmpty() && filter.isEmpty()) {
            guides.getFirst().show(this, 0, guides.size(), this::returnHome, this::discovery);
            return;
        }
        var filters = new LinkedHashMap<String, String>();
        filters.put("", text("all"));
        if (section == Section.PETS) {
            filters.put("withYou", text("withYou"));
            filters.put("rideable", text("rideable"));
        }
        if (section == Section.FURNITURE) {
            boolean fees = entries.stream().anyMatch(c -> FurnitureCatalog.get(c.id).craftPrice() > 0);
            filters.put("affordable", text(fees ? "craftReady" : "affordable"));
        }
        entries.stream().map(Choice::pack).filter(pack -> !pack.isBlank()).distinct().sorted()
                .forEach(pack -> filters.put("pack:" + pack, groupName("packFilter", pack)));
        boolean shelf = section == Section.SHOP || section == Section.FURNITURE;
        if (shelf) entries.stream().map(Choice::keywords).filter(type -> !type.isBlank()).distinct().sorted()
                .forEach(type -> filters.put("type:" + type, groupName("typeFilter", type)));
        if (!filters.containsKey(filter)) filter = "";
        entries.removeIf(choice -> !query.isEmpty() && !normalize(choice.id + " " + choice.label + " "
                + choice.pack + " " + choice.keywords).contains(query));
        var results = entries.stream().filter(choice -> matches(choice, stock, filter))
                .sorted(packOrder(Choice::pack, Choice::label)).toList();
        boolean filtered = !query.isEmpty() || !filter.isEmpty();
        Runnable clear = () -> { query = filter = ""; page = 0; list(); };
        int size = shelf ? 30 : 3;
        int count = Math.max(1, (results.size() + size - 1) / size);
        page = Math.min(page, count - 1);
        var visible = results.subList(page * size, Math.min((page + 1) * size, results.size()));
        MenuPanel panel = visible.isEmpty() ? empty(filtered) : shelf ? shelf(visible, stock) : gallery(visible);
        if (hasBack()) panel.nav(45, MenuNavigationIcon.BACK, text("back"), this::returnHome);
        if (filters.size() > 1 && (filtered || !visible.isEmpty()))
            panel.nav(46, MenuNavigationIcon.FILTER, text("filter", "$filter", filters.get(filter)),
                    () -> chooseFilter(filters, entries, stock));
        if (filtered || !visible.isEmpty()) panel.nav(47, MenuNavigationIcon.SEARCH, text("search"), this::prompt,
                query.isEmpty() ? text("searchHint") : text("query", "$query", query));
        if (filtered) panel.nav(shelf && !visible.isEmpty() ? 44 : 51, MenuNavigationIcon.CLEAR, text("clear"), clear);
        if (page > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> { page--; list(); });
        if (page + 1 < count) panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> { page++; list(); });
        if (!guides.isEmpty())
            panel.button(53, icon(Material.BOOK, text("findPets"), text("wildHint")), () -> discovery(0));
        if (visible.isEmpty()) {
            if (!filtered && section == Section.SHOP && hub() && count(Section.FURNITURE) > 0)
                panel.button(53, icon(Material.CRAFTING_TABLE, text("viewRecipes")), () -> navigate(Section.FURNITURE));
            if (section == Section.FURNITURE && canUseWorkbench())
                panel.button(53, guideIcon(), () -> workbenchGuide(this::list));
            panel.show();
            return;
        }
        String number = (page + 1) + "/" + count;
        panel.canvas.label(96, 5, 20, MenuCanvas.fits(number, 20) ? number : Integer.toString(page + 1));
        if (!panel.skin) panel.button(49, icon(Material.PAPER, text("page", "$pages", count, "$page", page + 1)), null);
        if (section == Section.MOUNTS && MountManager.active(player))
            panel.button(53, icon(Material.LEAD, text("dismiss")), () -> { MountManager.dismiss(player); list(); });
        panel.show();
    }

    private static String groupName(String label, String name) {
        String full = text(label, "$value", name);
        return MenuCanvas.fits(full, 109) ? full : name;
    }

    private void discovery(int index) {
        if (!check() || section != Section.PETS) return;
        var guides = PetGuide.in(player.getWorld());
        if (guides.isEmpty() || PetManager.get().atOwnedCap(player)) { list(); return; }
        int current = Math.min(index, guides.size() - 1);
        boolean empty = PetManager.get().collection(player).pets().isEmpty();
        guides.get(current).show(this, current, guides.size(),
                empty ? this::returnHome : this::list, this::discovery);
    }

    String recipeHint() {
        if (allowed(Section.SHOP) && count(Section.SHOP) > 0) return text("shopInstead");
        return text(setupAccess() ? "addPacks" : "askRecipes");
    }

    private String emptyHint() {
        return switch (section) {
            case HOME -> text(setupAccess() ? "addPacks" : "askStaff");
            case FURNITURE -> canUseWorkbench() ? text("openGuide") : recipeHint();
            case SHOP -> text(hub() && count(Section.FURNITURE) > 0 ? "openFurniture" : "stockHint");
            case MOUNTS -> text(!MountRegistry.hasMounts() ? "askMounts"
                    : MountRegistry.disabledHere(player) ? "otherWorld" : "mountAccess");
            case PETS -> text(Bukkit.getWorlds().stream().anyMatch(world -> !PetGuide.in(world).isEmpty())
                    ? "petWorld" : "petGrant");
        };
    }

    private MenuPanel empty(boolean filtered) {
        String message = text(filtered ? "resultsEmpty" : switch (section) {
            case FURNITURE -> "emptyFurniture";
            case MOUNTS -> MountRegistry.hasMounts() && MountRegistry.disabledHere(player) ? "mountWorld" : "emptyMounts";
            case PETS -> "emptyPets";
            case SHOP -> "emptyShop";
            case HOME -> "emptyHome";
        });
        String hint = filtered ? text(filter.isEmpty() ? "tryAgain" : "tryFilters") : emptyHint();
        ItemStack item = filtered ? MenuNavigationIcon.SEARCH.item(message, hint) : icon(section.icon, message, hint);
        if (!filtered && section == Section.PETS && PetsConfig.hasCustomNoPetsMessage())
            item = icon(section.icon, message, hint, PetsConfig.noPetsMessage);
        return MenuPanel.empty(this, section.label(), item, message, hint);
    }

    private void chooseFilter(Map<String, String> labels, List<Choice> entries, CraftStock stock) {
        if (!check()) return;
        var counts = new HashMap<String, Integer>();
        var art = new HashMap<String, Supplier<ItemStack>>();
        for (var entry : entries) {
            for (String key : List.of("pack:" + entry.pack, "type:" + entry.keywords)) {
                if (!labels.containsKey(key)) continue;
                counts.merge(key, 1, Integer::sum);
                art.putIfAbsent(key, () -> modelIcon(entry.id, section.icon, labels.get(key), List.of()));
            }
        }
        var options = new ArrayList<MenuPanel.Option>();
        labels.forEach((key, name) -> {
            boolean group = key.startsWith("pack:") || key.startsWith("type:");
            int count = group ? counts.getOrDefault(key, 0)
                    : (int) entries.stream().filter(c -> matches(c, stock, key)).count();
            Supplier<ItemStack> fallback = () -> switch (key) {
                case "" -> MenuNavigationIcon.CLEAR.item(name);
                case "affordable" -> icon(Material.CRAFTING_TABLE, name);
                case "rideable" -> icon(Material.SADDLE, name);
                case "withYou" -> icon(Material.LEAD, name);
                default -> icon(Material.CHEST, name);
            };
            options.add(new MenuPanel.Option(name, count, filter.equals(key), art.getOrDefault(key, fallback), () -> {
                filter = key;
                page = 0;
                list();
            }));
        });
        MenuPanel.picker(this, text("filters"), options, navigation(), this::list);
    }

    private PlayerPanel gallery(List<Choice> visible) {
        Board board = switch (visible.size()) {
            case 1 -> Board.GALLERY1;
            case 2 -> Board.GALLERY2;
            case 3 -> Board.GALLERY3;
            default -> Board.PLAIN;
        };
        String heading = section == Section.PETS ? ChatColorConverter.convert(PetsConfig.menuTitle) : section.label();
        var panel = new PlayerPanel(this, board, heading);
        for (int i = 0; i < visible.size(); i++) {
            Choice choice = visible.get(i);
            boolean two = visible.size() == 2;
            int x = visible.size() == 1 ? 3 : i * (two ? 5 : 3), w = two ? 4 : 3;
            int center = 15 + x * 18 + w * 9;
            var portrait = panel.art(choice.icon.get(), choice.model, two ? Size.PAIR : Size.STANDARD);
            panel.canvas.caption(center, 18 * w - 3, choice.label)
                    .label(center, 4, 18 * w - 2, choice.status, ChatColor.GOLD);
            panel.region(x, 0, w, 5, 10 + x, portrait, choice.select);
        }
        return panel;
    }

    private PlayerPanel shelf(List<Choice> visible, CraftStock stock) {
        var entries = visible.stream().map(choice -> FurnitureCatalog.get(choice.id)).toList();
        return ShopPanel.shelf(this, entries, stock, selection, !filter.isEmpty() || !query.isEmpty(), id -> {
            selection = id;
            list();
        }, entry -> {
            if (section == Section.FURNITURE) { furniture(entry, 0); return; }
            confirmPurchase(entry, this::list);
        });
    }

    private void confirmPurchase(FurnitureCatalog.Entry entry, Runnable back) {
        if (!check() || !entry.buyable(player)) { list(); return; }
        ShopPanel.confirm(this, entry, back, () -> {
            if (!check() || !entry.buyable(player)) { list(); return; }
            ShopMenu.buy(player, entry);
            back.run();
        });
    }

    private boolean matches(Choice choice, CraftStock stock, String filter) {
        if (filter.startsWith("type:")) return choice.keywords.equals(filter.substring(5));
        if (filter.startsWith("pack:")) return choice.pack.equals(filter.substring(5));
        if (filter.equals("rideable") || filter.equals("withYou")) {
            var manager = PetManager.get();
            var pet = manager.collection(player).find(UUID.fromString(choice.id));
            return pet != null && (filter.equals("withYou") ? pet.equipped : PetsMenu.rideable(manager.species(pet.species), pet));
        }
        if (filter.equals("affordable")) {
            var entry = FurnitureCatalog.get(choice.id);
            return entry != null && entry.craftable(player) && stock.ready(entry);
        }
        return true;
    }

    void prompt() {
        if (!check()) return;
        searchPrompt(section.label(), query, words -> {
            query = words.toLowerCase(Locale.ROOT);
            page = 0;
            list();
        }, this::list);
    }

    public static void search(Player player, String words) {
        if (searches == null || !searches.submit(player, words)) player.sendMessage(text("expired"));
    }

    private PetRecord owned(UUID id) {
        return allowed(Section.PETS) ? PetManager.get().collection(player).find(id) : null;
    }

    private void pet(UUID id, boolean release) {
        if (!check()) return;
        PetRecord pet = owned(id);
        if (pet == null) { list(); return; }
        var manager = PetManager.get();
        var species = manager.species(pet.species);
        String name = manager.displayName(pet);
        String model = PetsMenu.portraitModel(species, pet);
        var portrait = PetsMenu.portrait(manager, pet);
        if (release) {
            var confirm = new PlayerPanel(this, Board.CONFIRM, text("confirmRelease"));
            confirm.button(13, confirm.art(portrait, model, Size.STANDARD), null);
            confirm.canvas.label(96, 7, 152, name).label(96, 8, 152, text("releaseWarning"), ChatColor.GOLD);
            confirm.action(0, 5, 3, 1, text("cancel"), Material.OAK_DOOR, () -> pet(id, false));
            long until = System.nanoTime() + 5_000_000_000L;
            Runnable remove = () -> {
                if (owned(id) == pet && System.nanoTime() <= until) manager.release(player, pet);
                list();
            };
            if (confirm.skin) confirm.action(3, 4, 3, 1, text("release"), Material.RED_CONCRETE, remove);
            else confirm.button(40, icon(Material.RED_CONCRETE, text("releaseConfirm", "$name", name), text("permanent")), remove);
            confirm.show();
            return;
        }
        var panel = new PlayerPanel(this, species == null ? Board.PLAIN : Board.PROFILE_ACTIONS, name);
        panel.button(10, panel.art(portrait, model, Size.PROFILE), null);
        panel.back(this::list);
        if (species != null) {
            boolean equipped = pet.equipped;
            panel.canvas.label(51, 4, 68, ChatColorConverter.convert(species.name()), ChatColor.GOLD)
                    .label(132, 0, 86, text(equipped ? "withYou" : "atHome"));
            panel.action(4, 1, 5, 2, text(equipped ? "sendHome" : "bring"), Material.LEAD, () -> {
                if (owned(id) == pet && pet.equipped == equipped) {
                    if (equipped) manager.unequip(player, pet);
                    else manager.equip(player, pet);
                }
                list();
            });
            panel.canvas.label(140, 3, 70, text("book"));
            panel.region(4, 3, 5, 1, 31, icon(Material.WRITTEN_BOOK, text("passport")), () -> passport(id));
        } else panel.canvas.label(132, 1, 86, text("unavailablePet"));
        panel.action(6, 5, 3, 1, text("release"), Material.BARRIER, () -> pet(id, true));
        panel.show();
    }

    private void passport(UUID id) {
        PetRecord pet = owned(id);
        if (pet == null) { list(); return; }
        var manager = PetManager.get();
        var species = manager.species(pet.species);
        if (species == null) { list(); return; }
        var panel = new PlayerPanel(this, Board.SUMMARY, text("passportTitle"));
        panel.button(10, panel.art(PetsMenu.portrait(manager, pet), PetsMenu.portraitModel(species, pet), Size.STANDARD), null);
        panel.canvas.label(123, 0, 103, manager.displayName(pet), ChatColor.GOLD)
                .label(123, 1, 103, ChatColorConverter.convert(species.name()))
                .label(123, 2, 103, text("generation", "$value", pet.generationOrFirst()));
        panel.back(() -> pet(id, false));
        panel.action(5, 3, 4, 1, text("fullBook"), Material.WRITTEN_BOOK, () -> {
            if (owned(id) != pet) { list(); return; }
            player.closeInventory();
            PetPassport.open(manager, player, pet);
        });
        panel.show();
    }

    private void mount(MountRegistry.Mount mount) {
        if (!check() || !mount.allowed(player)) return;
        var panel = new PlayerPanel(this, Board.PROFILE, mount.name());
        panel.button(10, panel.art(modelIcon(mount.id(), mount.icon(), mount.name(), List.of(mount.pack(), text("summonHint"))),
                mount.id(), Size.PROFILE), null);
        panel.back(this::list);
        panel.canvas.label(51, 4, 68, text("mount"), ChatColor.GOLD)
                .label(132, 0, 86, text(MountManager.riding(player, mount.id()) ? "riding" : "ready"))
                .label(132, 3, 86, text("sneak")).label(132, 4, 86, text("dismount"));
        int wait = MountManager.remaining(player);
        if (MountManager.active(player))
            panel.action(4, 1, 5, 2, text("dismiss"), Material.LEAD, () -> { MountManager.dismiss(player); list(); });
        else panel.action(4, 1, 5, 2, wait == 0 ? text("ride") : text("cooldown", "$seconds", wait),
                wait == 0 ? Material.SADDLE : Material.CLOCK, () -> {
                    if (!check() || !mount.allowed(player)) return;
                    player.closeInventory();
                    MountManager.summon(player, mount);
                });
        panel.show();
    }

    static String ingredient(MaterialCost.Line line) {
        if (line.name().equals("#minecraft:planks")) return text("planks");
        return line.tag() ? line.name() : ModelItemFactory.formatModelName(line.name());
    }

    static String progress(MaterialCost.Line line, int have) {
        return (have >= line.amount() ? ChatColor.GREEN : ChatColor.RED)
                + text("line", "$name", ingredient(line), "$have", have, "$need", line.amount());
    }

    ItemStack furnitureIcon(FurnitureCatalog.Entry entry, CraftStock stock) {
        List<String> lore = new ArrayList<>();
        if (!entry.pack().isBlank()) lore.add(entry.pack());
        if (entry.craftable(player)) {
            var quote = stock.quote(entry);
            var lines = entry.cost().lines();
            for (int i = 0; i < Math.min(5, lines.size()); i++) lore.add(progress(lines.get(i), quote.have().get(i)));
            if (entry.craftPrice() > 0) lore.add(CraftStock.fee(entry));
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
        if (!craftable) {
            confirmPurchase(entry, this::list);
            return;
        }
        var stock = new CraftStock(player);
        var panel = new PlayerPanel(this, Board.MATERIALS, WorkbenchTitle.shortName(entry));
        panel.button(10, panel.art(furnitureIcon(entry, stock), entry.id(), Size.STANDARD), null);
        panel.canvas.caption(42, 51, WorkbenchTitle.shortName(entry));
        boolean paid = entry.craftPrice() > 0;
        String fee = paid ? CraftStock.fee(entry) : "";
        boolean priceShown = !paid || panel.skin && panel.canvas.tryCaption(123, 0, 104, fee, ChatColor.GOLD);
        if (!paid) panel.canvas.label(123, 0, 100, text("materials"), ChatColor.GOLD);
        else if (!priceShown) panel.button(5, icon(Material.GOLD_INGOT, fee), null);
        panel.nav(45, MenuNavigationIcon.BACK, text("back"), this::list);
        var quote = stock.quote(entry);
        var lines = entry.cost().lines();
        int start = 18 * costPage;
        for (int i = start; i < Math.min(lines.size(), start + 18); i++) {
            var line = lines.get(i);
            List<String> lore = new ArrayList<>();
            if (line.tag()) {
                quote.allocation().get(i).forEach((material, amount) ->
                        lore.add(text("split", "$amount", amount, "$name", ModelItemFactory.formatModelName(material.name()))));
            }
            var item = icon(line.icon(), progress(line, quote.have().get(i)), lore.toArray(String[]::new));
            int index = i - start;
            if (panel.skin && lines.size() <= 3) {
                int have = quote.have().get(i);
                String count = have + "/" + line.amount();
                int width = MenuCanvas.fits(count, 31) ? 31 : 54;
                panel.canvas.label(87 + (88 - width) / 2, 1 + index, 87 - width, ingredient(line))
                        .label(176 - width / 2, 1 + index, width, count,
                                have >= line.amount() ? ChatColor.GREEN : ChatColor.RED);
                panel.button(12 + index * 9, item, null);
            } else {
                if (line.amount() <= 64) item.setAmount(line.amount());
                panel.button(12 + index / 6 * 9 + index % 6, item, null);
            }
        }
        int pageCount = (lines.size() + 17) / 18;
        if (costPage > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> furniture(entry, costPage - 1));
        if (costPage + 1 < pageCount)
            panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> furniture(entry, costPage + 1));
        if (pageCount > 1) {
            panel.canvas.label(96, 5, 28, (costPage + 1) + "/" + pageCount);
            if (!panel.skin) panel.button(49, icon(Material.PAPER, text("page", "$page", costPage + 1, "$pages", pageCount)), null);
        }
        if (bench == null && canUseWorkbench())
            panel.action(0, 4, 4, 1, text("guide"), Material.CRAFTING_TABLE,
                    () -> workbenchGuide(() -> furniture(entry, costPage)));
        else if (bench == null)
            panel.button(38, icon(Material.CRAFTING_TABLE, text("craftDisabled")), null);
        else if (!quote.enough() || !stock.canPay(entry))
            panel.action(0, 4, 4, 1, stock.state(entry, quote), Material.RED_CONCRETE, () -> furniture(entry, costPage));
        else if (priceShown) panel.canvas.label(51, 4, 69, text("craft"), ChatColor.GREEN);
        if (PropRecipeManager.getCraftableRecipe(entry.id()) != null)
            panel.button(40, icon(Material.KNOWLEDGE_BOOK, text("shape")), () -> grid(entry, costPage));
        if (!sale && bench == null) {
            panel.canvas.label(141, 4, 68, stock.state(entry, quote),
                    quote.enough() && stock.canPay(entry) ? ChatColor.GREEN : ChatColor.RED);
        }
        if (sale) {
            String price = VaultEconomyHook.formatAmount(entry.price());
            var offer = icon(Material.EMERALD, text("buy", "$price", price));
            if (panel.skin && panel.canvas.tryCaption(141, 4, 68, text("buy", "$price", price), ChatColor.GOLD))
                offer = null;
            panel.region(5, 4, 4, 1, 42, offer, () -> confirmPurchase(entry, () -> furniture(entry, costPage)));
        }
        var view = panel.build();
        if (bench != null && quote.enough() && stock.canPay(entry)) {
            Runnable craft = () -> craft(view, entry, quote, () -> furniture(entry, costPage));
            if (!priceShown) view.button(38, icon(Material.LIME_CONCRETE, text("craft"), fee), craft);
            else view.region(0, 4, 4, 1, 38, panel.skin ? null : icon(Material.LIME_CONCRETE, text("craft")), craft);
        }
        show(view);
    }

    private void workbenchGuide(Runnable back) {
        if (!check() || !canUseWorkbench()) return;
        ShapedRecipe recipe = WorkbenchRecipe.current();
        if (recipe == null) { benchUse(back); return; }
        var panel = new PlayerPanel(this, Board.RECIPE, text("guide"));
        panel.canvas.label(60, 0, 68, text("recipe"), ChatColor.GOLD)
                .label(132, 0, 86, text("workbench"), ChatColor.GOLD)
                .sprite(108, PlayerPanel.RESULT)
                .label(60, 4, 68, text("atTable")).label(132, 4, 86, text("benchWidth"));
        panel.back(back);
        panel.action(4, 5, 5, 1, text("howToUse"), Material.BOOK, () -> benchUse(() -> workbenchGuide(back)));
        var view = panel.build();
        List<String> lore = new ArrayList<>();
        lore.add(text("table"));
        lore.addAll(drawRecipe(view, recipe, 10));
        if (!panel.skin) view.button(24, icon(Material.CRAFTING_TABLE, text("benchMake"), lore.toArray(String[]::new)), null);
        show(view);
    }

    private void benchUse(Runnable back) {
        if (!check() || !canUseWorkbench()) return;
        boolean supplied = WorkbenchRecipe.current() == null;
        var panel = new PlayerPanel(this, Board.GUIDE, text("guide"));
        panel.canvas.sprite(72, PlayerPanel.TOP)
                .label(96, 7, 152, text(supplied ? "benchProvided" : "placeBench"), ChatColor.GOLD)
                .label(96, 3, 152, text("clearRow")).label(96, 4, 152, text("openBench"));
        if (!panel.skin) panel.button(13, icon(Material.CRAFTING_TABLE, text("station"),
                text(supplied ? "benchProvided" : "benchPlace"), text("benchRoom"), text("benchOpen"),
                text("benchChoose"), text("benchConfirm", "$craft", text("craft"))), null);
        panel.back(back);
        if (hub() && bench == null)
            panel.action(6, 5, 3, 1, text("homeShort"), Material.COMPASS, () -> navigate(Section.HOME));
        panel.show();
    }

    private void grid(FurnitureCatalog.Entry entry, int costPage) {
        if (!check() || !entry.craftable(player) || PropRecipeManager.getCraftableRecipe(entry.id()) == null) return;
        NamespacedKey key = new NamespacedKey(MetadataHandler.PLUGIN, "prop_recipe_" + entry.id());
        if (!(Bukkit.getRecipe(key) instanceof ShapedRecipe recipe)) return;
        var panel = new PlayerPanel(this, Board.RECIPE, entry.name());
        panel.canvas.label(60, 0, 68, text("recipe"), ChatColor.GOLD)
                .label(132, 0, 86, WorkbenchTitle.shortName(entry), ChatColor.GOLD)
                .label(60, 4, 68, text("atTable"));
        panel.button(24, panel.art(recipe.getResult(), entry.id(), Size.STANDARD), null);
        panel.back(() -> furniture(entry, costPage));
        var view = panel.build();
        drawRecipe(view, recipe, 10);
        show(view);
    }

    private static List<String> drawRecipe(PagedMenu.View view, ShapedRecipe recipe, int origin) {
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
            view.button(origin + 9 * (top + y) + x, icon(type, name, lore), null);
            totals.merge(new Ingredient(name, materials), 1, Integer::sum);
        }
        return totals.entrySet().stream().map(e -> text("benchIngredient",
                "$name", e.getKey().name(), "$amount", e.getValue())).toList();
    }
}
