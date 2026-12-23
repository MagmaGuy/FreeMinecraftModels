package com.magmaguy.freeminecraftmodels;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.freeminecraftmodels.commands.*;
import com.magmaguy.freeminecraftmodels.config.contentpackages.ContentPackageConfig;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.config.ModelsFolder;
import com.magmaguy.freeminecraftmodels.config.OutputFolder;
import com.magmaguy.freeminecraftmodels.config.ShopConfig;
import com.magmaguy.freeminecraftmodels.config.props.PropScriptLuaConfig;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.config.MenusConfig;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.workbench.FurniturePreviews;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.freeminecraftmodels.mounts.MountManager;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.freeminecraftmodels.workbench.BundledWorkbenchContent;
import com.magmaguy.freeminecraftmodels.workbench.WorkbenchRecipe;
import com.magmaguy.freeminecraftmodels.shop.VaultEconomyHook;
import com.magmaguy.freeminecraftmodels.content.FMMPackage;
import com.magmaguy.freeminecraftmodels.content.FMMPackageRefresher;
import com.magmaguy.freeminecraftmodels.customentity.*;
import com.magmaguy.freeminecraftmodels.customentity.core.OBBHitDetection;
import com.magmaguy.freeminecraftmodels.customentity.core.components.InteractionComponent;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.menus.ModelMenuHelper;
import com.magmaguy.freeminecraftmodels.listeners.ArmorStandListener;
import com.magmaguy.freeminecraftmodels.listeners.EntityTeleportEvent;
import com.magmaguy.freeminecraftmodels.listeners.CraftifyListener;
import com.magmaguy.freeminecraftmodels.listeners.DisguiseListeners;
import com.magmaguy.magmacore.nightbreak.NightbreakSetup;
import com.magmaguy.freeminecraftmodels.listeners.ModelItemListener;
import com.magmaguy.freeminecraftmodels.listeners.MountDismountListener;
import com.magmaguy.freeminecraftmodels.magic.BundledMagicContent;
import com.magmaguy.freeminecraftmodels.magic.MagicEnchantmentCatalog;
import com.magmaguy.freeminecraftmodels.magic.MagicWeaponRuntime;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.PropInventoryListener;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import com.magmaguy.freeminecraftmodels.menus.FreeMinecraftModelsSetupMenu;
import com.magmaguy.freeminecraftmodels.utils.ConfigurationLocation;
import com.magmaguy.magmacore.MagmaCore;
import com.magmaguy.magmacore.command.CommandManager;
import com.magmaguy.magmacore.enchantments.EnchantmentCatalog;
import com.magmaguy.magmacore.initialization.PluginInitializationConfig;
import com.magmaguy.magmacore.initialization.PluginInitializationContext;
import com.magmaguy.magmacore.initialization.PluginInitializationState;
import com.magmaguy.magmacore.nightbreak.NightbreakFirstTimeSetupSpec;
import com.magmaguy.magmacore.nightbreak.NightbreakPluginBootstrap;
import com.magmaguy.magmacore.nightbreak.NightbreakPluginHooks;
import com.magmaguy.magmacore.nightbreak.NightbreakPluginSpec;
import org.bstats.bukkit.Metrics;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FreeMinecraftModels extends JavaPlugin {
    private final ContentReloadRequests reloadRequests = new ContentReloadRequests();
    private MagicWeaponRuntime magicWeaponRuntime;
    private MagicEnchantmentCatalog magicEnchantmentCatalog;
    private volatile ItemScriptManager.ItemCatalog pendingItemCatalog;
    private volatile PlayerContent pendingContent;
    private volatile EnchantmentCatalog pendingEnchantmentCatalog;
    private volatile java.util.Map<String, com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeConfig> pendingRecipes;
    private static final String STARTUP_RECIPES_REJECTED = "FreeMinecraftModels continues with no prop recipes or "
            + "furniture shop entries until the file is fixed and /fmm reload is run.";
    public static final NightbreakPluginSpec NIGHTBREAK_PLUGIN_SPEC = new NightbreakPluginSpec(
            "FreeMinecraftModels",
            "freeminecraftmodels",
            "freeminecraftmodels.*",
            "freeminecraftmodels.*",
            "freeminecraftmodels.*",
            "https://nightbreak.io/plugin/freeminecraftmodels/",
            "Reloaded!",
            true, false, true);
    public static final NightbreakFirstTimeSetupSpec FIRST_TIME_SETUP_SPEC = new NightbreakFirstTimeSetupSpec(
            "FreeMinecraftModels",
            "freeminecraftmodels.*",
            "/fmm initialize",
            "/fmm setup",
            "/fmm downloadall",
            "https://nightbreak.io/plugin/freeminecraftmodels/",
            "",
            List.of(),
            List.of());

    @Override
    public void onEnable() {
        Bukkit.getLogger().info(" _______ __                               ___ __   _______           __         __        ");
        Bukkit.getLogger().info("|   |   |__|.-----.-----.----.----.---.-.'  _|  |_|   |   |.-----.--|  |.-----.|  |.-----.");
        Bukkit.getLogger().info("|       |  ||     |  -__|  __|   _|  _  |   _|   _|       ||  _  |  _  ||  -__||  ||__ --|");
        Bukkit.getLogger().info("|__|_|__|__||__|__|_____|____|__| |___._|__| |____|__|_|__||_____|_____||_____||__||_____|");
        Bukkit.getLogger().info("Version " + this.getDescription().getVersion());
        MetadataHandler.PLUGIN = this;
        MagmaCore.exportSharedAssets(this);
        MagmaCore.checkVersionUpdate("111660", "https://nightbreak.io/plugin/freeminecraftmodels/");
        NightbreakPluginBootstrap.startInitialization(this,
                new PluginInitializationConfig("FreeMinecraftModels", "freeminecraftmodels.*", 12),
                NIGHTBREAK_PLUGIN_SPEC,
                new NightbreakPluginHooks() {
                    @Override
                    public void asyncInitialization(PluginInitializationContext initializationContext) {
                        FreeMinecraftModels.this.asyncInitialization(initializationContext);
                    }

                    @Override
                    public void syncInitialization(PluginInitializationContext initializationContext) {
                        FreeMinecraftModels.this.syncInitialization(initializationContext);
                    }

                    @Override
                    public void onInitializationSuccess() {
                        Bukkit.getLogger().info("[FreeMinecraftModels] Fully initialized!");
                        notifyResourcePackManager();
                        // A tick later the worlds are loaded on a first start; see ColdPathWarmup.
                        Bukkit.getScheduler().runTask(FreeMinecraftModels.this,
                                com.magmaguy.freeminecraftmodels.customentity.ColdPathWarmup::run);
                        // Notify consumers (EliteMobs, BetterStructures, etc.) that FMM finished
                        // initializing. On reload, they'll need to re-attach custom models to
                        // their surviving underlying entities (NPCs/bosses/etc.); on first
                        // startup the consumers' entity registries are still empty so the event
                        // is a harmless no-op for them.
                        Bukkit.getScheduler().runTaskLater(FreeMinecraftModels.this, () ->
                                Bukkit.getPluginManager().callEvent(new com.magmaguy.freeminecraftmodels.api.FmmReloadedEvent()), 40L);
                        endContentLoad();
                    }

                    @Override
                    public void onInitializationFailure(Throwable throwable) {
                        pendingItemCatalog = null;
                        pendingEnchantmentCatalog = null;
                        pendingRecipes = null;
                        if (magicEnchantmentCatalog != null) magicEnchantmentCatalog.close();
                        magicEnchantmentCatalog = null;
                        reloadRequests.abandon();
                        throwable.printStackTrace();
                    }
                });
    }

    @Override
    public void onLoad() {
        MagmaCore.createInstance(this);
    }

    private volatile Metrics metrics;

    @Override
    public void onDisable() {
        // bStats runs its own scheduler thread; without this every reload leaves one
        // reporting for, and holding on to, the previous instance.
        if (metrics != null) {
            metrics.shutdown();
            metrics = null;
        }
        boolean shutdownDuringInitialization =
                MagmaCore.getInitializationState(this.getName())
                        == PluginInitializationState.INITIALIZING;
        boolean hadPublishedCatalog = magicEnchantmentCatalog != null;
        MagmaCore.requestInitializationShutdown(this);
        PlayerMenu.shutdown();
        PropRecipeManager.shutdown();
        MountManager.shutdown();
        if (magicWeaponRuntime != null) magicWeaponRuntime.close();
        magicWeaponRuntime = null;
        if (magicEnchantmentCatalog != null) magicEnchantmentCatalog.close();
        magicEnchantmentCatalog = null;
        // Before the pets stop: the Mind host they share still runs, so each mob gets its own AI back cleanly.
        com.magmaguy.freeminecraftmodels.mobbehaviors.MobBehaviors.stop();
        com.magmaguy.freeminecraftmodels.pets.PetManager.stop();
        com.magmaguy.freeminecraftmodels.pets.PetVariantMenu.shutdown();
        com.magmaguy.freeminecraftmodels.seasonal.HatWearers.shutdown();
        ModeledEntitiesClock.shutdown();
        OBBHitDetection.shutdown();
        Bukkit.getServer().getScheduler().cancelTasks(MetadataHandler.PLUGIN);
        if (shutdownDuringInitialization && !hadPublishedCatalog) {
            MagmaCore.shutdown(this);
            return;
        }
        // Plugin shutdown logic
        MagmaCore.shutdown(this);
        FileModelConverter.shutdown();
        DisplayModelRegistry.shutdown();
        ModelMenuHelper.shutdown();
        FMMPackage.shutdown();
        FMMPackageRefresher.reset();
        PropInventoryListener.shutdown();
        ModelItemListener.shutdown();
        PropScriptManager.shutdown();
        ItemScriptManager.shutdown();
        DisguiseManager.shutdown();
        ModeledEntity.shutdown();
        PropEntity.shutdown();
        DynamicEntity.shutdown();
        // Only here: /fmm reload rebuilds props on the same armor stands, and they stay hidden from the same players.
        com.magmaguy.freeminecraftmodels.customentity.core.SkeletonWatchers.clearHiddenPlayers();
        ConfigurationLocation.shutdown();
        HandlerList.unregisterAll(MetadataHandler.PLUGIN);
    }

    private void asyncInitialization(PluginInitializationContext initializationContext) {
        initializationContext.step("Default Config");
        new DefaultConfig();
        initializationContext.step("Shop Config");
        new ShopConfig();
        new MenusConfig();
        initializationContext.step("Pets Config");
        new com.magmaguy.freeminecraftmodels.config.PetsConfig();
        initializationContext.step("Content Importer");
        MagmaCore.initializeImporter(this);
        initializationContext.step("Output Folder");
        OutputFolder.initializeConfig();
        initializationContext.step("Bundled Magic Content");
        BundledMagicContent.installDefaults(this);
        BundledWorkbenchContent.install(this);
        com.magmaguy.freeminecraftmodels.seasonal.ChristmasHats.installDefault(this);
        if (pendingContent == null) {
            try { pendingContent = PlayerContent.prepare(this); }
            catch (IllegalArgumentException invalid) {
                getLogger().severe("Mount and furniture access disabled. Correct the owner settings and reload: " + invalid.getMessage());
            }
        }
        if (pendingEnchantmentCatalog == null) {
            try {
                pendingEnchantmentCatalog = MagicEnchantmentCatalog.prepareStartup(this);
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Invalid FMM enchantment catalog", failure);
            }
        }
        initializationContext.step("Models Folder");
        ItemScriptManager.ItemCatalog candidate = pendingItemCatalog;
        pendingItemCatalog = null;
        if (candidate == null) ModelsFolder.initializeConfig();
        else ModelsFolder.initializeConfig(candidate);
        // Reloads validate recipes before teardown; here no catalog exists to keep, so a bad
        // recipe file must reject only the recipes instead of failing FMM initialization.
        if (pendingRecipes == null) {
            try {
                pendingRecipes = PropRecipeManager.prepareStartupCatalog();
            } catch (RuntimeException failure) {
                PropRecipeManager.logRejectedCatalog(failure, STARTUP_RECIPES_REJECTED);
                pendingRecipes = java.util.Map.of();
            }
        }
        initializationContext.step("Content Packages");
        new ContentPackageConfig();
        initializationContext.step("Resource Pack Zip");
        FurniturePreviews.generate(pendingContent, pendingRecipes.keySet());
        OutputFolder.zipResourcePack();
    }

    private void syncInitialization(PluginInitializationContext initializationContext) {
        initializationContext.step("Authored Items and Enchantments");
        magicEnchantmentCatalog = new MagicEnchantmentCatalog(this,
                java.util.Objects.requireNonNull(pendingEnchantmentCatalog, "prepared enchantment catalog"),
                request -> magicWeaponRuntime != null && magicWeaponRuntime.applyEnchantmentDamage(request));
        pendingEnchantmentCatalog = null;
        initializationContext.step("Event Listeners");
        Bukkit.getPluginManager().registerEvents(new OBBHitDetection(), this);
        Bukkit.getPluginManager().registerEvents(new PropEntity.PropEntityEvents(), this);
        Bukkit.getPluginManager().registerEvents(new EntityTeleportEvent(), this);
        Bukkit.getPluginManager().registerEvents(new ArmorStandListener(), this);
        Bukkit.getPluginManager().registerEvents(new DynamicEntity.ModeledEntityEvents(), this);
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.commands.MountCommand.MountHorseEvents(), this);
        com.magmaguy.freeminecraftmodels.commands.MountCommand.removeLoadedOrphans();
        Bukkit.getPluginManager().registerEvents(new InteractionComponent.InteractionComponentEvents(), this);
        Bukkit.getPluginManager().registerEvents(new ModelItemListener(), this);
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.listeners.ItemModelUpgradeListener(), this);
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.listeners.ChristmasItemDrops(), this);
        Bukkit.getPluginManager().registerEvents(new CraftifyListener(), this);
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.customentity.DisguiseEffectListener(), this);
        PlayerMenu.initialize();
        Bukkit.getPluginManager().registerEvents(new MountManager(), this);
        Bukkit.getPluginManager().registerEvents(new WorkbenchRecipe(), this);
        Bukkit.getPluginManager().registerEvents(new MountDismountListener(), this);
        Bukkit.getPluginManager().registerEvents(new DisguiseListeners(), this);
        NightbreakSetup.contribute(DefaultConfig::isSetupDone, ignored -> DefaultConfig.toggleSetupDone(true));
        NightbreakSetup.notice("Model pack missing",
                "The generated resource pack is missing. Players may see ordinary items instead of models. Reload FreeMinecraftModels to rebuild it.",
                "Open model setup", player -> player.hasPermission("freeminecraftmodels.*")
                        && !FMMPackage.getFmmPackages().isEmpty()
                        && !new java.io.File(getDataFolder(), "output/FreeMinecraftModels.zip").isFile(),
                player -> player.performCommand("fmm setup"));

        initializationContext.step("Magic Weapons");
        magicWeaponRuntime = new MagicWeaponRuntime(this);
        magicWeaponRuntime.start();

        initializationContext.step("NMS Adapter");
        NMSManager.initializeAdapter(this);

        initializationContext.step("Commands");
        CommandManager manager = new CommandManager(this, "freeminecraftmodels");
        manager.registerCommand(new MountCommand());
        manager.registerCommand(new HitboxDebugCommand());
        manager.registerCommand(new BedrockDebugCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.PacketDebugCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.LocationDebugCommand());
        manager.registerCommand(new FilmicModeCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.BoneGlideCommand());
        manager.registerCommand(new DeleteAllCommand());
        manager.registerCommand(new ReloadCommand());
        manager.registerCommand(new SpawnCommand());
        manager.registerCommand(new StatsCommand());
        manager.registerCommand(new VersionCommand());
        manager.registerCommand(new FreeMinecraftModelsCommand());
        manager.registerCommand(new FreeMinecraftModelsCommand(true));
        manager.registerCommand(new MountsCommand());
        manager.registerCommand(new RideCommand());
        manager.registerCommand(new SearchCommand());
        manager.registerCommand(new DisguiseCommand());
        manager.registerCommand(new UndisguiseCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.DisguiseListCommand());
        manager.registerCommand(new ItemifyCommand());
        manager.registerCommand(new CraftifyCommand());
        manager.registerCommand(new AdminCommand());
        manager.registerCommand(new GiveItemCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.PetsCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.PetAdminCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.PetMigrateCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.GivePetCommand());
        manager.registerCommand(new com.magmaguy.freeminecraftmodels.commands.MobBehaviorCommand());

        VaultEconomyHook.initialize();
        if (ShopConfig.isEnabled() && VaultEconomyHook.isEnabled()) {
            manager.registerCommand(new ShopCommand());
        }

        NightbreakPluginBootstrap.registerStandardCommands(this,
                manager,
                NIGHTBREAK_PLUGIN_SPEC,
                FreeMinecraftModelsSetupMenu::createMenu,
                NightbreakSetup::open,
                () -> new java.util.ArrayList<>(FMMPackage.getFmmPackages().values()),
                ReloadCommand::reloadPlugin);
        NightbreakSetup.contentReload(this, this::reloadImportedContent);

        initializationContext.step("Runtime Tasks");
        ModeledEntitiesClock.start();
        OBBHitDetection.startProjectileDetection();

        initializationContext.step("Prop Scripting");
        new PropScriptLuaConfig(new File(getDataFolder(), "scripts"));
        PropScriptManager.initialize();
        com.magmaguy.freeminecraftmodels.scripting.LuaEntityEnricher.register();
        com.magmaguy.freeminecraftmodels.scripting.LuaWorldEnricher.register();
        com.magmaguy.magmacore.location.LocationQueryRegistry.initializeBuiltInProtectionProviders();

        // Scan existing props AFTER script manager is initialized so scripts bind correctly
        PropEntity.onStartup();

        initializationContext.step("Pets");
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.pets.PetListeners(), this);
        Bukkit.getPluginManager().registerEvents(new com.magmaguy.freeminecraftmodels.pets.PetVariantMenu.Events(), this);
        com.magmaguy.freeminecraftmodels.pets.PetManager.start(this);
        initializationContext.step("Prop Recipes");
        activatePlayerContent();

        initializationContext.step("Mob Behaviors");
        com.magmaguy.freeminecraftmodels.mobbehaviors.MobBehaviors.start(this);

        initializationContext.step("Christmas Hats");
        com.magmaguy.freeminecraftmodels.seasonal.HatWearers.start(this);

        initializationContext.step("Metrics");
        metrics = new Metrics(this, 19337);
    }

    private void activatePlayerContent() {
        PlayerContent settings = pendingContent;
        if (settings == null) {
            pendingRecipes = null;
            PlayerMenu.activate();
            return;
        }
        pendingContent = null;
        var models = PlayerModel.loaded();
        MountRegistry.load(models, settings);
        MountManager.initialize(settings);
        PropRecipeManager.configure(settings, models);
        try {
            PropRecipeManager.activateCatalog(java.util.Objects.requireNonNull(pendingRecipes, "prepared recipes"));
        } catch (RuntimeException failure) {
            // Models may already have changed. Never sell from the previous generation.
            PropRecipeManager.shutdown();
            PropRecipeManager.logRejectedCatalog(failure, STARTUP_RECIPES_REJECTED);
        }
        pendingRecipes = null;
        PlayerMenu.activate();
    }

    public void reloadImportedContent(CommandSender sender) {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(this, () -> reloadImportedContent(sender));
            return;
        }
        if (beginContentReload(false, sender)) startImportedContentReload(sender);
    }

    private void startImportedContentReload(CommandSender sender) {
        AtomicBoolean registriesCleared = new AtomicBoolean(false);
        // Use the same tracked lifecycle as startup: consumers must observe INITIALIZING
        // before this method returns, and shutdown must await the model worker.
        MagmaCore.startInitialization(this,
                new PluginInitializationConfig("FreeMinecraftModels", "freeminecraftmodels.*", 4, List.of()),
                context -> {
                    try {
                        context.step("Validate Imported Content");
                        MagmaCore.initializeImporter(this);
                        BundledMagicContent.installDefaults(this);
                        BundledWorkbenchContent.install(this);
                        com.magmaguy.freeminecraftmodels.seasonal.ChristmasHats.installDefault(this);
                        ItemScriptManager.ItemCatalog candidate = ItemScriptManager.prepareCatalog(ModelsFolder.resolveModelsFolder());
                        EnchantmentCatalog enchantments = MagicEnchantmentCatalog.prepare(this);
                        var settings = PlayerContent.prepare(this);
                        var recipes = PropRecipeManager.prepareCatalog();
                        if (context.isShutdownRequested()) return;
                        Bukkit.getScheduler().callSyncMethod(this, () -> {
                            if (context.isShutdownRequested()) return null;
                            registriesCleared.set(true);
                            clearContentRegistries();
                            pendingEnchantmentCatalog = enchantments;
                            pendingContent = settings;
                            pendingRecipes = recipes;
                            return null;
                        }).get();
                        if (context.isShutdownRequested()) return;
                        context.step("Rebuild Models");
                        OutputFolder.initializeConfig();
                        ModelsFolder.initializeConfig(candidate);
                        if (context.isShutdownRequested()) return;
                        new ContentPackageConfig();
                        FMMPackageRefresher.reset();
                        context.step("Resource Pack Zip");
                        FurniturePreviews.generate(settings, recipes.keySet());
                        OutputFolder.zipResourcePack();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Imported-content reload interrupted", interrupted);
                    } catch (Exception failure) {
                        throw new IllegalStateException("Imported-content reload failed: " + failure.getMessage(), failure);
                    }
                },
                context -> {
                    context.step("Activate Imported Content");
                    magicEnchantmentCatalog.reload(java.util.Objects.requireNonNull(
                            pendingEnchantmentCatalog, "prepared enchantment catalog"));
                    pendingEnchantmentCatalog = null;
                    PropScriptManager.initialize();
                    if (magicWeaponRuntime != null) magicWeaponRuntime.resumeAfterContentReload();
                    PropEntity.onStartup();
                    ModeledEntitiesClock.start();
                    OBBHitDetection.startProjectileDetection();
                    com.magmaguy.freeminecraftmodels.pets.PetManager.initialize();
                    activatePlayerContent();
                    com.magmaguy.freeminecraftmodels.seasonal.HatWearers.start(this);
                },
                () -> {
                    notifyResourcePackManager();
                    Bukkit.getPluginManager().callEvent(new com.magmaguy.freeminecraftmodels.api.FmmReloadedEvent());
                    if (sender != null) com.magmaguy.magmacore.util.Logger.sendMessage(sender, "Reloaded!");
                    endContentLoad();
                },
                failure -> {
                    pendingEnchantmentCatalog = null;
                    pendingContent = null;
                    pendingRecipes = null;
                    if (registriesCleared.get()) failImportedContentReload(sender, failure);
                    else rejectContentReload(sender, failure);
                });
    }

    /** Validates item content before the public full plugin reload clears its live state. */
    public void reloadPlugin(CommandSender sender) {
        if (!Bukkit.isPrimaryThread()) {
            Bukkit.getScheduler().runTask(this, () -> reloadPlugin(sender));
            return;
        }
        if (beginContentReload(true, sender)) startFullReload(sender);
    }

    private void startFullReload(CommandSender sender) {
        MagmaCore.startInitialization(this,
                new PluginInitializationConfig("FreeMinecraftModels", "freeminecraftmodels.*", 4, List.of()),
                context -> {
                    context.step("Validate Full Reload");
                    MagmaCore.initializeImporter(this);
                    if (context.isShutdownRequested()) return;
                    BundledMagicContent.installDefaults(this);
                    BundledWorkbenchContent.install(this);
                    com.magmaguy.freeminecraftmodels.seasonal.ChristmasHats.installDefault(this);
                    if (context.isShutdownRequested()) return;
                    var items = ItemScriptManager.prepareCatalog(ModelsFolder.resolveModelsFolder());
                    EnchantmentCatalog enchantments;
                    try { enchantments = MagicEnchantmentCatalog.prepare(this); }
                    catch (java.io.IOException failure) { throw new IllegalStateException("Invalid enchantment catalog", failure); }
                    var settings = PlayerContent.prepare(this);
                    var recipes = PropRecipeManager.prepareCatalog();
                    if (context.isShutdownRequested()) return;
                    pendingItemCatalog = items;
                    pendingEnchantmentCatalog = enchantments;
                    pendingContent = settings;
                    pendingRecipes = recipes;
                }, context -> {},
                () -> Bukkit.getScheduler().runTask(this, () -> {
                    if (isEnabled() && !MagmaCore.isShutdownRequested(this) && reloadRequests.busy())
                        NightbreakPluginBootstrap.reloadPlugin(this, sender);
                }),
                failure -> {
                    pendingItemCatalog = null;
                    pendingContent = null;
                    pendingEnchantmentCatalog = null;
                    pendingRecipes = null;
                    rejectContentReload(sender, failure);
                });
    }

    public boolean contentReloading() {
        return reloadRequests.busy()
                || MagmaCore.getInitializationState(getName()) == PluginInitializationState.INITIALIZING;
    }

    /** Whether the reload may start now. Otherwise it is remembered, and {@link #endContentLoad()} answers it. */
    private boolean beginContentReload(boolean full, CommandSender sender) {
        if (!isEnabled()) return false;
        if (reloadRequests.start(new ContentReloadRequests.Request(full, sender),
                MagmaCore.getInitializationState(getName()) == PluginInitializationState.INITIALIZING)) return true;
        if (sender != null) com.magmaguy.magmacore.util.Logger.sendMessage(sender,
                "&eStill loading. The content reloads once more right after, so your change is included.");
        return false;
    }

    /**
     * Ends a content load and starts the one reload that answers every request made during it. It starts a tick
     * later, because the state of the ending load is published only after its callback.
     */
    private void endContentLoad() {
        ContentReloadRequests.Request next = reloadRequests.end();
        if (next == null) return;
        Bukkit.getScheduler().runTask(this, () -> {
            if (next.full()) startFullReload(next.sender());
            else startImportedContentReload(next.sender());
        });
    }

    private void rejectContentReload(CommandSender sender, Throwable failure) {
        getLogger().warning("Content reload rejected; the current catalog remains active: " + failure.getMessage());
        if (sender != null) com.magmaguy.magmacore.util.Logger.sendMessage(sender,
                "&cContent reload rejected; the current catalog remains active. " + failure.getMessage() + " Check the console.");
        // A waiting request may have brought the missing piece.
        endContentLoad();
    }

    private void clearContentRegistries() {
        PlayerMenu.clear();
        PropRecipeManager.suspend();
        MountManager.shutdown();
        // Stop every task that can observe the live entity/model registries
        // before clearing them. In particular, the one-tick model clock is
        // asynchronous and otherwise races this teardown.
        if (magicWeaponRuntime != null) magicWeaponRuntime.pauseForContentReload();
        // Pets go before the models they wear; they come back once the new models are active.
        com.magmaguy.freeminecraftmodels.pets.PetManager.shutdown();
        com.magmaguy.freeminecraftmodels.pets.PetVariantMenu.shutdown();
        // Before the models reload, which fits the vanilla heads and writes the hat item anew.
        com.magmaguy.freeminecraftmodels.seasonal.HatWearers.shutdown();
        ModeledEntitiesClock.shutdown();
        OBBHitDetection.pauseProjectileDetection();
        ModelMenuHelper.shutdown();
        ModelItemListener.shutdown();
        DisguiseManager.shutdown();
        PropInventoryListener.shutdown();
        ModeledEntity.shutdown();
        PropEntity.shutdown();
        DynamicEntity.shutdown();
        PropScriptManager.shutdown();
        ItemScriptManager.shutdown();
        FileModelConverter.shutdown();
        FMMPackage.shutdown();
        ConfigurationLocation.shutdown();

    }

    private void failImportedContentReload(
            CommandSender sender,
            Throwable throwable) {
        reloadRequests.abandon();
        Bukkit.getLogger().severe(
                "[FreeMinecraftModels] Imported-content reload failed; "
                        + "disabling the plugin rather than running with empty "
                        + "or partial model registries.");
        throwable.printStackTrace();
        if (sender != null) {
            com.magmaguy.magmacore.util.Logger.sendMessage(
                    sender,
                    "&cFailed to reload FreeMinecraftModels. Check the console.");
        }
        Bukkit.getPluginManager().disablePlugin(this);
    }

    private static void notifyResourcePackManager() {
        if (!Bukkit.getPluginManager().isPluginEnabled("ResourcePackManager")) return;
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "resourcepackmanager reload");
        } catch (Exception e) {
            Bukkit.getLogger().warning("[FreeMinecraftModels] Failed to notify ResourcePackManager to reload: " + e.getMessage());
        }
    }

}
