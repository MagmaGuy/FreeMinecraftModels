package com.magmaguy.freeminecraftmodels.menus.player;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.magmacore.menus.NightbreakSetupIcons;
import com.magmaguy.magmacore.util.VersionChecker;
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

    private record Choice(String id, String label, String pack, String keywords, String model, String status,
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
    private String shopSelection;
    private boolean skippedHome;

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
        shopSelection = null;
        query = filter = "";
        page = 0;
        list();
    }

    boolean skin() {
        return MenusConfig.supportedCaptions() && !packFailed.contains(player.getUniqueId())
                && NightbreakSetupIcons.hasUsableResourcePack()
                && !BedrockChecker.isBedrock(player) && !VersionChecker.serverVersionOlderThan(21, 6);
    }

    PagedMenu.View create(String title, int rows) {
        var view = pages.create(player, title, rows);
        if (bench != null) atBench.put(player.getUniqueId(), new Viewer(this, view));
        return view;
    }

    void show(PagedMenu.View view) {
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

    /** Keep the existing furniture browser and detail navigation. */
    private PagedMenu.View frame(boolean detail) {
        var view = create(text("title", "$section", section.label()), 6);
        for (Section target : Section.values()) {
            if (!hub() && target != section || !allowed(target)) continue;
            int count = target == section ? 0 : count(target);
            boolean instructions = target == Section.FURNITURE && canUseWorkbench();
            if (target != Section.HOME && target != section && count == 0 && !instructions) continue;
            String hint = target == section ? text("active") : target == Section.HOME ? text("back") : text("count", "$number", count);
            view.button(target.ordinal(), icon(target.icon, target.label(), hint), () -> navigate(target));
        }
        if (detail) view.button(48, MenuNavigationIcon.BACK.item(text("back")), this::list);
        else if (hasBack()) view.button(48, MenuNavigationIcon.BACK.item(text("back")), this::returnHome);
        return view;
    }

    private record Destination(Section target, String label, String model, ItemStack icon, Runnable open) {}

    /** Home needs only eligible model ids. Do not construct every listing or bill just to pick a picture. */
    private List<String> featuredModels(Section target) {
        return switch (target) {
            case FURNITURE, SHOP -> FurnitureCatalog.entries().stream().filter(e -> eligible(e, target))
                    .map(FurnitureCatalog.Entry::id).toList();
            case MOUNTS -> MountRegistry.availableTo(player).stream().map(MountRegistry.Mount::id).toList();
            case PETS -> {
                var manager = PetManager.get();
                yield manager.collection(player).pets().stream()
                        .map(pet -> PetsMenu.portraitModel(manager.species(pet.species), pet)).toList();
            }
            case HOME -> List.of();
        };
    }

    private void home() {
        List<Destination> cards = new ArrayList<>(), links = new ArrayList<>();
        boolean guide = canUseWorkbench();
        if (guide) links.add(new Destination(null, text("guide"), null, guideIcon(), () -> workbenchGuide(this::list)));
        Set<String> featured = new HashSet<>();
        for (Section target : List.of(Section.FURNITURE, Section.PETS, Section.MOUNTS, Section.SHOP)) {
            if (!allowed(target)) continue;
            var options = featuredModels(target);
            if (options.isEmpty() && !(target == Section.FURNITURE && guide)) continue;
            String art = options.stream().filter(Objects::nonNull)
                    .filter(DisplayModelRegistry::hasPreview)
                    .min(Comparator.<String, Boolean>comparing(featured::contains).thenComparing(String::compareTo))
                    .orElse(null);
            if (art != null) featured.add(art);
            var button = icon(target == Section.FURNITURE ? Material.OAK_STAIRS : target.icon, target.label(),
                    text("count", "$number", options.size()), text(target.name().toLowerCase(Locale.ROOT) + "Hint"));
            (target == Section.SHOP ? links : cards).add(new Destination(target, target.label(), art, button, () -> navigate(target)));
        }
        if (cards.isEmpty()) {
            var view = create(Section.HOME.label(), 6);
            view.button(22, icon(Material.BARRIER, text("empty")), null);
            if (parent != null) view.button(48, MenuNavigationIcon.BACK.item(text("back")), this::leave);
            show(view);
            return;
        }
        if (cards.size() == 1 && links.isEmpty()) {
            skippedHome = true;
            cards.getFirst().open.run();
            return;
        }
        drawHome(cards, links);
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
        if (section == Section.HOME) { home(); return; }
        var stock = section == Section.FURNITURE
                ? new MaterialCost.Stock(player.getInventory().getStorageContents()) : null;
        List<Choice> entries = choices(section, stock);
        var filters = new ArrayList<String>();
        filters.add("");
        if (section == Section.PETS) filters.add("rideable");
        if (section == Section.FURNITURE) filters.add("affordable");
        entries.stream().map(Choice::pack).filter(pack -> !pack.isBlank()).distinct().sorted()
                .forEach(pack -> filters.add("pack:" + pack));
        if (!filters.contains(filter)) filter = "";
        entries.removeIf(choice -> !matches(choice, stock));
        entries.sort(Comparator.comparing((Choice c) -> normalize(c.pack())).thenComparing(c -> normalize(c.label())));
        boolean filtered = !query.isEmpty() || !filter.isEmpty();
        String message = filtered ? text("noMatches") : section == Section.PETS
                ? ChatColorConverter.convert(PetsConfig.noPetsMessage) : text("empty");
        String label = filter.startsWith("pack:") ? filter.substring(5) : text(filter.isEmpty() ? "all" : filter);
        Runnable cycle = () -> {
            filter = filters.get((filters.indexOf(filter) + 1) % filters.size());
            page = 0;
            list();
        };
        Runnable clear = () -> { query = filter = ""; page = 0; list(); };
        if (section == Section.FURNITURE) {
            var view = frame(false);
            if (filters.size() > 1)
                view.button(7, MenuNavigationIcon.FILTER.item(text("filter", "$filter", label)), cycle);
            view.button(8, MenuNavigationIcon.SEARCH.item(text("search"),
                    query.isEmpty() ? text("searchHint") : text("query", "$query", query)), this::prompt);
            if (filtered) view.button(50, MenuNavigationIcon.CLEAR.item(text("clear")), clear);
            int count = PagedMenu.pages(entries.size());
            page = Math.min(page, count - 1);
            view.entries(entries, page, (slot, choice) -> view.button(slot, choice.icon.get(), choice.select));
            if (entries.isEmpty()) view.button(22, icon(Material.BARRIER, message), null);
            navigation(view, page, count, next -> { page = next; list(); });
            if (canUseWorkbench()) view.button(47, guideIcon(), () -> workbenchGuide(this::list));
            show(view);
            return;
        }

        boolean shop = section == Section.SHOP;
        int size = shop ? 30 : 3;
        int count = Math.max(1, (entries.size() + size - 1) / size);
        page = Math.min(page, count - 1);
        var visible = entries.subList(page * size, Math.min((page + 1) * size, entries.size()));
        var panel = shop ? shelf(visible) : gallery(visible);
        if (visible.isEmpty()) panel.button(22, icon(Material.BARRIER, message), null);
        if (hasBack()) panel.nav(45, MenuNavigationIcon.BACK, text("back"), this::returnHome);
        if (filters.size() > 1)
            panel.nav(46, MenuNavigationIcon.FILTER, text("filter", "$filter", label), cycle);
        panel.nav(47, MenuNavigationIcon.SEARCH, text("search"), this::prompt,
                query.isEmpty() ? text("searchHint") : text("query", "$query", query));
        if (filtered) panel.nav(shop ? 44 : 51, MenuNavigationIcon.CLEAR, text("clear"), clear);
        if (page > 0) panel.nav(48, MenuNavigationIcon.PREVIOUS, text("prev"), () -> { page--; list(); });
        if (page + 1 < count) panel.nav(50, MenuNavigationIcon.NEXT, text("next"), () -> { page++; list(); });
        String number = (page + 1) + "/" + count;
        panel.canvas.label(96, 5, 20, MenuCanvas.fits(number, 20) ? number : Integer.toString(page + 1));
        if (!panel.skin) panel.button(49, icon(Material.PAPER, text("page", "$pages", count, "$page", page + 1)), null);
        if (section == Section.MOUNTS && MountManager.active(player))
            panel.button(53, icon(Material.LEAD, text("dismiss")), () -> { MountManager.dismiss(player); list(); });
        panel.show();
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

    private PlayerPanel shelf(List<Choice> visible) {
        var entries = visible.stream().map(choice -> FurnitureCatalog.get(choice.id)).toList();
        return ShopPanel.shelf(this, entries, shopSelection, !filter.isEmpty() || !query.isEmpty(), id -> {
            shopSelection = id;
            list();
        }, entry -> {
            if (!check() || !entry.buyable(player)) { list(); return; }
            ShopPanel.confirm(this, entry, this::list, () -> {
                if (!check() || !entry.buyable(player)) return;
                ShopMenu.buy(player, entry);
                list();
            });
        });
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
        show(view);
    }

    private void workbenchGuide(Runnable back) {
        if (!check() || !canUseWorkbench()) return;
        ShapedRecipe recipe = WorkbenchRecipe.current();
        if (recipe == null) { benchUse(back); return; }
        var panel = new PlayerPanel(this, Board.RECIPE, text("guide"));
        panel.canvas.label(51, 0, 68, text("recipe"), ChatColor.GOLD)
                .label(132, 0, 86, text("workbench"), ChatColor.GOLD)
                .sprite(108, PlayerPanel.RESULT)
                .label(51, 4, 68, text("atTable")).label(132, 4, 86, text("benchWidth"));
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

    private void grid(FurnitureCatalog.Entry entry) {
        if (!check() || !entry.craftable(player) || PropRecipeManager.getCraftableRecipe(entry.id()) == null) return;
        NamespacedKey key = new NamespacedKey(MetadataHandler.PLUGIN, "prop_recipe_" + entry.id());
        if (!(Bukkit.getRecipe(key) instanceof ShapedRecipe recipe)) return;
        var view = frame(true);
        drawRecipe(view, recipe, 19);
        view.button(33, recipe.getResult(), null);
        view.button(24, icon(Material.CRAFTING_TABLE, text("table")), null);
        view.button(48, MenuNavigationIcon.BACK.item(text("back")), () -> furniture(entry, 0));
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
