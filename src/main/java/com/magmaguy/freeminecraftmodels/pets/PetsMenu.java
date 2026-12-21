package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.util.ChatColorConverter;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;

public final class PetsMenu {
    private PetsMenu() {}

    public static void open(Player player) { PlayerMenu.open(player, PlayerMenu.Section.PETS); }

    public static boolean rideable(PetSpecies pet, PetRecord record) {
        return pet != null && pet.riding() != null && !record.baby;
    }

    public static ItemStack portrait(PetManager manager, PetRecord record) {
        PetSpecies pet = manager.species(record.species);
        ItemStack item = new ItemStack(pet == null ? Material.BARRIER : pet.icon());
        var meta = item.getItemMeta();
        if (pet != null && pet.iconItemModel() != null) meta.setItemModel(pet.iconItemModel());
        meta.setEnchantmentGlintOverride(record.equipped);
        meta.setDisplayName(ChatColorConverter.convert((record.equipped ? "&a" : "&7") + manager.displayName(record)));
        var lore = new ArrayList<String>();
        lore.add(text("species", "$value", pet == null ? record.species : pet.name()));
        var variant = pet == null ? null : pet.variant(record.model);
        if (variant != null && variant.name() != null) lore.add(text("colour", "$value", variant.name()));
        else if (pet != null && record.model != null && !record.model.equals(pet.model()))
            lore.add(text("colour", "$value", record.model));
        if (pet != null && !pet.variants().isEmpty()) lore.add(text("rarity", "$value", pet.rarityTier(record.model)));
        lore.add(text("generation", "$value", record.generationOrFirst()));
        if (record.parents != null && record.parents.size() == 2)
            lore.add(text("parents", "$value", String.join(" & ", record.parents)));
        lore.add(text(record.baby ? "baby" : "adult"));
        if (pet == null) lore.add(text("unavailablePet"));
        if (rideable(pet, record)) lore.add(text(record.saddled ? "saddled" : "saddleNeeded"));
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    public static String portraitModel(PetSpecies species, PetRecord pet) {
        if (species == null) return null;
        if (pet.baby) {
            String baby = PetSpecies.babyLook(pet.model, species.variants(), species.babyModel(), DisplayModelRegistry::hasPreview);
            if (baby != null) return baby;
        }
        return pet.model != null && DisplayModelRegistry.hasPreview(pet.model) ? pet.model : species.model();
    }
}
