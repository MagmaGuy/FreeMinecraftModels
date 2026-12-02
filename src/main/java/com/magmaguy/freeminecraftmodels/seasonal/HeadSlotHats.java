package com.magmaguy.freeminecraftmodels.seasonal;

import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.internal.PacketHeadHat;
import com.magmaguy.easyminecraftgoals.thirdparty.BedrockChecker;
import com.magmaguy.freeminecraftmodels.MetadataHandler;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;

import java.util.HashMap;
import java.util.Map;

/**
 * The hat worn in the head slot of humanoid mobs, the ones whose head the Java client draws a helmet on: zombies,
 * skeletons, illagers, villagers, piglins and the copper golem. Grown ones only: the client draws the head slot item
 * at a grown head's size on a baby too, so babies wear the hat on an item display ({@link DisplayHats}) instead.
 *
 * <p>The server never equips the hat. The packet hook of {@link PacketHeadHat} shows the hat item,
 * {@value HatItemModels#ITEM_MODEL}, in place of the mob's empty head slot in the equipment Java viewers get, and
 * after its spawn for viewers who start seeing it later; a real helmet stays on top. So the mob still burns in
 * daylight and drops nothing. Putting the hat on or off resends the mob's real head item to each Java viewer, which
 * the hook turns into the hat while the mob wears one. Bedrock viewers never get the hat this way.
 *
 * <p>While it wears the hat the mob carries {@link HatWearers#HAT_RISE_METADATA}, how far the hat stands above its
 * head, so a plugin that draws a nameplate above the mob can lift it clear (EliteMobs does, for its NPCs).
 */
final class HeadSlotHats implements HatWearers.Style {
    /** Worn hats by entity id, so stopping takes off any hat its wearer list missed. */
    private final Map<Integer, LivingEntity> worn = new HashMap<>();

    @Override
    public boolean start() {
        // Without the item in the pack, Java clients would draw the bare paper it is made from.
        if (!HatItemModels.written() || NMSManager.getAdapter() == null) return false;
        PacketHeadHat.setHat(hatItem());
        return true;
    }

    @Override
    public boolean dresses(HatWearers.Wearer wearer) {
        for (VanillaHeads.Head head : wearer.heads()) if (head.headSlot()) return true;
        return false;
    }

    @Override
    public void wear(HatWearers.Wearer wearer) {
        PacketHeadHat.wear(wearer.entityId());
        worn.put(wearer.entityId(), wearer.entity());
        wearer.entity().setMetadata(HatWearers.HAT_RISE_METADATA,
                new FixedMetadataValue(MetadataHandler.PLUGIN, HatItemModels.headSlotRise()));
        resendHead(wearer.entity());
    }

    @Override
    public void unwear(HatWearers.Wearer wearer) {
        // Off the list first, so the resent head reaches viewers as it is.
        PacketHeadHat.unwear(wearer.entityId());
        worn.remove(wearer.entityId());
        wearer.entity().removeMetadata(HatWearers.HAT_RISE_METADATA, MetadataHandler.PLUGIN);
        resendHead(wearer.entity());
    }

    @Override
    public void stop() {
        for (Map.Entry<Integer, LivingEntity> entry : worn.entrySet()) {
            PacketHeadHat.unwear(entry.getKey());
            entry.getValue().removeMetadata(HatWearers.HAT_RISE_METADATA, MetadataHandler.PLUGIN);
            resendHead(entry.getValue());
        }
        worn.clear();
        // The hat goes but the Bedrock viewers the packet hook skips stay known, as they are only learned on join.
        PacketHeadHat.setHat(null);
    }

    /** The hat as an item: paper drawn with the hat's item model. */
    private static ItemStack hatItem() {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setItemModel(NamespacedKey.fromString(HatItemModels.ITEM_MODEL));
            item.setItemMeta(meta);
        }
        return item;
    }

    /**
     * Sends each Java viewer the mob's real head item, never the hat itself: the packet hook shows the hat in its
     * place while the mob wears one.
     */
    private static void resendHead(LivingEntity entity) {
        if (entity.getTrackedBy().isEmpty()) return;
        EntityEquipment equipment = entity.getEquipment();
        ItemStack helmet = equipment == null ? null : equipment.getHelmet();
        ItemStack real = helmet == null ? new ItemStack(Material.AIR) : helmet;
        for (Player viewer : entity.getTrackedBy()) {
            if (BedrockChecker.isBedrock(viewer)) continue;
            viewer.sendEquipmentChange(entity, EquipmentSlot.HEAD, real);
        }
    }
}
