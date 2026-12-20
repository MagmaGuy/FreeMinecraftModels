package com.magmaguy.freeminecraftmodels.pets;

import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.menus.PagedMenu;
import com.magmaguy.magmacore.util.ChatColorConverter;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.UUID;

import static com.magmaguy.freeminecraftmodels.config.MenusConfig.text;
import static com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu.icon;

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

    private static PetRecord owned(Player player, UUID id) {
        PetManager manager = PetManager.get();
        return manager == null || !player.hasPermission("freeminecraftmodels.pets") ? null : manager.collection(player).find(id);
    }

    public static boolean detail(Player player, UUID id, PagedMenu.View view, Runnable back, Runnable confirm, boolean releasing) {
        PetRecord pet = owned(player, id);
        if (pet == null) return false;
        PetManager manager = PetManager.get();
        view.button(13, portrait(manager, pet), null);
        if (releasing) {
            long until = System.nanoTime() + 5_000_000_000L;
            view.button(32, icon(Material.RED_CONCRETE, text("releaseConfirm", "$name", manager.displayName(pet)),
                    text("permanent")), () -> {
                PetRecord current = owned(player, id);
                if (current == pet && System.nanoTime() <= until) manager.release(player, current);
                back.run();
            });
            return true;
        }
        if (manager.species(pet.species) != null) {
            boolean equipped = pet.equipped;
            view.button(29, icon(Material.LEAD, text(equipped ? "sendHome" : "bring")), () -> {
                PetRecord current = owned(player, id);
                if (current == pet && current.equipped == equipped) {
                    if (equipped) manager.unequip(player, current);
                    else manager.equip(player, current);
                }
                back.run();
            });
            view.button(31, icon(Material.WRITTEN_BOOK, text("passport")), () -> {
                PetRecord current = owned(player, id);
                view.dismiss();
                if (current == pet) PetPassport.open(manager, player, current);
            });
        }
        view.button(35, icon(Material.BARRIER, text("release"), text("permanent")), confirm);
        return true;
    }
}
