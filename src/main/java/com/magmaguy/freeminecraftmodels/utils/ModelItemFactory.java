package com.magmaguy.freeminecraftmodels.utils;

import com.magmaguy.freeminecraftmodels.MetadataHandler;
import com.magmaguy.freeminecraftmodels.config.DisplayModelRegistry;
import com.magmaguy.freeminecraftmodels.config.props.PropScriptConfigFields;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.enchantments.EnchantmentDefinitions;
import com.magmaguy.magmacore.enchantments.EnchantmentItems;
import com.magmaguy.magmacore.enchantments.EnchantmentItemProfile;
import com.magmaguy.magmacore.enchantments.EnchantmentDefinition;
import com.magmaguy.magmacore.enchantments.ItemSets;
import com.magmaguy.freeminecraftmodels.dataconverter.FileModelConverter;
import com.magmaguy.freeminecraftmodels.scripting.ItemScriptManager;
import com.magmaguy.freeminecraftmodels.scripting.PropScriptManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Map;

public final class ModelItemFactory {
    public static final String ITEM_SET_PLACEHOLDER = "$itemSet";

    private ModelItemFactory() {}

    /**
     * Creates a model placement item. If server is 1.21.4+ and a display model
     * JSON exists for this model, sets the item_model component for custom 3D rendering.
     */
    public static ItemStack createModelItem(String modelId, Material material) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        // The model's sibling .yml can replace the default name and lore.
        PropScriptConfigFields settings = propSettings(modelId);
        String configuredName = settings == null ? "" : settings.getItemName();
        meta.setDisplayName(ChatColorConverter.convert(configuredName == null || configuredName.isEmpty()
                ? "&e\u2726 &6" + formatModelName(modelId) + " &e\u2726"
                : configuredName));
        if (settings != null && settings.isLoreConfigured()) {
            meta.setLore(ChatColorConverter.convert(settings.getLore()));
        } else {
            meta.setLore(ChatColorConverter.convert(defaultLore(modelId,
                    settings == null ? List.of() : settings.getScripts())));
        }

        // Store model ID in persistent data
        NamespacedKey key = new NamespacedKey(MetadataHandler.PLUGIN, "model_id");
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, modelId);

        // Set custom item model if available and server supports it (1.21.4+)
        if (DisplayModelRegistry.hasDisplayModel(modelId)) {
            meta.setItemModel(NamespacedKey.fromString("freeminecraftmodels:display/" + modelId));
        }

        item.setItemMeta(meta);
        return item;
    }

    /** Only the premade pickup script gives the item back. Punching any other prop apart leaves nothing. */
    static List<String> defaultLore(String modelId, List<String> scripts) {
        List<String> lore = new java.util.ArrayList<>(List.of("", "&7Right-click on a block to place"));
        if (scripts.stream().anyMatch(script -> script.equalsIgnoreCase("pickupable.lua") || script.equalsIgnoreCase("pickupable")))
            lore.add("&7Punch to pick back up");
        lore.addAll(List.of("", "&8Model: " + modelId));
        return lore;
    }

    /** The model's loaded sibling .yml settings, or null when it has none or they are unavailable. */
    private static PropScriptConfigFields propSettings(String modelId) {
        PropScriptConfigFields settings = ItemScriptManager.getPropDefinition(
                PropScriptManager.resolveSiblingYml(FileModelConverter.getModel(modelId)));
        if (settings == null || !settings.isEnabled() || settings.getUnavailableReason() != null) return null;
        return settings;
    }

    /**
     * Creates a custom item from a model config that has item fields (material, enchantments, etc.).
     * Uses the display model for rendering, stores fmm_item_id PDC (not model_id).
     */
    public static ItemStack createCustomItem(String itemId, PropScriptConfigFields config) {
        Material material = config.getParsedMaterial();
        if (material == null) throw new IllegalArgumentException("Item has no material: " + itemId);

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) throw new IllegalArgumentException("Item does not support metadata: " + itemId);

        if (config.getLeatherColor() != null && meta instanceof LeatherArmorMeta leatherMeta) {
            leatherMeta.setColor(config.getLeatherColor());
        }

        // Name — use config name if set, otherwise generate from ID
        String name = config.getItemName();
        if (name != null && !name.isEmpty()) {
            meta.setDisplayName(ChatColorConverter.convert(name));
        } else {
            meta.setDisplayName(ChatColorConverter.convert(
                    "&e\u2726 &6" + formatModelName(itemId) + " &e\u2726"));
        }

        // Lore
        List<String> lore = config.getLore();
        if (lore != null && !lore.isEmpty()) {
            meta.setLore(ChatColorConverter.convert(lore));
        }

        // PDC — custom item ID (not model_id, so ModelItemListener won't try to place it)
        NamespacedKey itemKey = new NamespacedKey(MetadataHandler.PLUGIN, "fmm_item_id");
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, itemId);

        // Display model (1.21.4+)
        if (DisplayModelRegistry.hasDisplayModel(itemId)) {
            meta.setItemModel(NamespacedKey.fromString("freeminecraftmodels:display/" + itemId));
        }
        wearIn(meta, config.getEquipSlot());

        item.setItemMeta(meta);
        if (config.getParsedEnchantments().isEmpty())
            return lore != null && lore.stream().anyMatch(line -> line.contains(ITEM_SET_PLACEHOLDER))
                    ? ItemSets.placePresentation(item, ITEM_SET_PLACEHOLDER, EnchantmentDefinitions::resolve) : item;
        EnchantmentItems enchantments = new EnchantmentItems(EnchantmentDefinitions::resolve, ModelItemFactory::enchantmentProfile);
        ItemStack enchanted = enchantments.previewAuthored(item, config.getParsedEnchantments()).apply(item);
        // Item set pieces show their set where the lore says $itemSet, or after the lore.
        return ItemSets.placePresentation(enchanted, ITEM_SET_PLACEHOLDER, EnchantmentDefinitions::resolve);
    }

    /**
     * Makes the item wearable in a slot, drawing its own item model there rather than an armor layer: right-clicking
     * it puts it on, and a hat on the head shows the model's head display. Equippable items need 1.21.2. Like armor,
     * a worn item does not stack: a right-click would otherwise put the whole stack on.
     */
    private static void wearIn(ItemMeta meta, org.bukkit.inventory.EquipmentSlot slot) {
        if (slot == null) return;
        meta.setMaxStackSize(1);
        if (com.magmaguy.magmacore.util.VersionChecker.serverVersionOlderThan(21, 2)) return;
        org.bukkit.inventory.meta.components.EquippableComponent equippable = meta.getEquippable();
        equippable.setSlot(slot);
        equippable.setModel(null);
        meta.setEquippable(equippable);
    }

    public static EnchantmentItemProfile enchantmentProfile(ItemStack item) {
        String id = item.hasItemMeta() ? item.getItemMeta().getPersistentDataContainer()
                .get(ItemScriptManager.ITEM_ID_KEY, PersistentDataType.STRING) : null;
        if (id == null) return EnchantmentItemProfile.vanilla(item);
        var definition = ItemScriptManager.getItemDefinitions().get(id);
        if (definition == null || !definition.isEnabled() || definition.getParsedMaterial() != item.getType())
            throw new IllegalArgumentException("FMM item definition is unavailable or its material changed: " + id);
        var worn = definition.getEquipSlot();
        if (worn != null) return wornProfile(worn);
        var weapon = definition.getWeapon();
        if (weapon == null) return EnchantmentItemProfile.vanilla(item);
        return new EnchantmentItemProfile(EnchantmentDefinition.ItemType.valueOf(weapon.kind().name()),
                java.util.Set.of(EnchantmentDefinition.Slot.MAINHAND),
                weapon.basePowers().keySet().stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    /** A worn item counts as the armor piece of its slot, so enchantments for that slot apply to it. */
    private static EnchantmentItemProfile wornProfile(org.bukkit.inventory.EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> new EnchantmentItemProfile(EnchantmentDefinition.ItemType.HELMET,
                    java.util.Set.of(EnchantmentDefinition.Slot.HEAD), java.util.Set.of());
            case CHEST -> new EnchantmentItemProfile(EnchantmentDefinition.ItemType.CHESTPLATE,
                    java.util.Set.of(EnchantmentDefinition.Slot.CHEST), java.util.Set.of());
            case LEGS -> new EnchantmentItemProfile(EnchantmentDefinition.ItemType.LEGGINGS,
                    java.util.Set.of(EnchantmentDefinition.Slot.LEGS), java.util.Set.of());
            case FEET -> new EnchantmentItemProfile(EnchantmentDefinition.ItemType.BOOTS,
                    java.util.Set.of(EnchantmentDefinition.Slot.FEET), java.util.Set.of());
            default -> throw new IllegalArgumentException("Not an armor slot: " + slot);
        };
    }

    /**
     * Formats a model ID into a human-readable name.
     * Strips leading number prefixes (e.g. "01_em_"), replaces underscores
     * with spaces, and capitalizes each word.
     */
    public static String formatModelName(String modelId) {
        String name = modelId.replaceFirst("^\\d+_(?:em_)?", "");
        String[] words = name.split("_");
        StringBuilder sb = new StringBuilder();
        for (String word : words) {
            if (!word.isEmpty()) {
                if (!sb.isEmpty()) sb.append(" ");
                sb.append(Character.toUpperCase(word.charAt(0)));
                if (word.length() > 1) sb.append(word.substring(1).toLowerCase());
            }
        }
        return sb.toString();
    }
}
