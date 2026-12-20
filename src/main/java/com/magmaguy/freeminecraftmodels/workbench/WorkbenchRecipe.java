package com.magmaguy.freeminecraftmodels.workbench;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DefaultConfig;
import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.config.recipes.PropRecipeManager;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.*;

import java.util.*;

public final class WorkbenchRecipe implements Listener {
    public static final String USE = "freeminecraftmodels.workbench.use";
    public static final NamespacedKey KEY = new NamespacedKey(MetadataHandler.PLUGIN, "workbench");

    public static boolean stationReady() {
        var model = FileModelConverter.getModel(PlayerModel.BENCH);
        if (model == null) return false;
        var settings = ItemScriptManager.getPropDefinition(PropScriptManager.resolveSiblingYml(model));
        var box = model.getSkeletonBlueprint().getHitbox();
        return settings != null && settings.isEnabled() && !settings.isCustomItem()
                && settings.getUnavailableReason() == null && settings.isVoxelize() && settings.isSolidify()
                && box != null && Math.round(box.getWidthX()) == 3 && Math.round(box.getWidthZ()) == 1
                && Math.round(box.getHeight()) == 1;
    }

    public static ShapedRecipe build(ConfigurationSection config) {
        if (!DefaultConfig.registerCraftingRecipes || !PlayerContent.flag(config, "recipe.enabled", true)) return null;
        if (!stationReady()) throw new IllegalArgumentException("Restore the fmm_workbench model, its 3x1 hitbox and voxelized settings");
        var shape = config.getStringList("recipe.shape");
        MaterialCost.validateShape(shape);
        ItemStack output = ModelItemFactory.createModelItem(PlayerModel.BENCH, Material.PAPER);
        var recipe = new ShapedRecipe(KEY, output).shape(shape.toArray(String[]::new));
        Set<Character> seen = new HashSet<>();
        for (String row : shape) for (char c : row.toCharArray()) {
            if (c == ' ' || !seen.add(c)) continue;
            var line = MaterialCost.ingredient(config.getString("recipe.ingredients." + c, ""), 1);
            recipe.setIngredient(c, new RecipeChoice.MaterialChoice(new ArrayList<>(line.allowed())));
        }
        return recipe;
    }

    public static boolean owned(NamespacedKey key) {
        return KEY.equals(key) || KEY.getNamespace().equals(key.getNamespace()) && key.getKey().startsWith("prop_recipe_");
    }

    public static ShapedRecipe current() {
        return PropRecipeManager.active() && Bukkit.getRecipe(KEY) instanceof ShapedRecipe recipe ? recipe : null;
    }

    public static void discover(Player player) {
        boolean allowed = current() != null && player.hasPermission(USE);
        if (allowed && !player.hasDiscoveredRecipe(KEY)) player.discoverRecipe(KEY);
        else if (!allowed && player.hasDiscoveredRecipe(KEY)) player.undiscoverRecipe(KEY);
    }

    @EventHandler public void join(PlayerJoinEvent event) { discover(event.getPlayer()); }

    private boolean deny(Recipe recipe, org.bukkit.entity.HumanEntity who, CraftingInventory inventory) {
        if (!(recipe instanceof Keyed keyed) || !owned(keyed.getKey())) return false;
        if (!PropRecipeManager.active() || !DefaultConfig.registerCraftingRecipes || !who.hasPermission(USE)
                || Bukkit.getRecipe(keyed.getKey()) == null) return true;
        for (ItemStack stack : inventory.getMatrix())
            if (stack != null && !stack.getType().isAir() && !MaterialCost.plain(stack)) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepare(PrepareItemCraftEvent event) {
        if (deny(event.getRecipe(), event.getView().getPlayer(), event.getInventory())) event.getInventory().setResult(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void craft(CraftItemEvent event) {
        if (deny(event.getRecipe(), event.getWhoClicked(), event.getInventory())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void automate(CrafterCraftEvent event) {
        if (owned(event.getRecipe().getKey())) event.setCancelled(true);
    }
}
