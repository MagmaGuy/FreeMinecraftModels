package com.magmaguy.freeminecraftmodels.mounts;

import com.magmaguy.freeminecraftmodels.config.PlayerContent;
import com.magmaguy.freeminecraftmodels.config.MenusConfig;
import com.magmaguy.freeminecraftmodels.content.PlayerModel;
import com.magmaguy.freeminecraftmodels.utils.ModelItemFactory;
import com.magmaguy.magmacore.util.ChatColorConverter;
import com.magmaguy.magmacore.util.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.util.*;

public final class MountRegistry {
    private MountRegistry() {}

    public record Mount(String id, String name, Material icon, String pack,
                        double scale, double speed, double jump, Double seatHeight) {
        public String permission() { return "freeminecraftmodels.mount." + id; }
        public boolean allowed(Player player) {
            return mounts.get(id) == this && player.hasPermission("freeminecraftmodels.mounts")
                    && !disabledHere(player) && player.hasPermission(permission());
        }
    }

    private static final Map<String, Mount> mounts = new TreeMap<>();
    private static final List<Permission> owned = new ArrayList<>();
    private static Set<String> disabledWorlds = Set.of();
    private static final Set<String> declared = new HashSet<>();

    public static boolean declared(String id) { return declared.contains(id); }

    public static boolean disabledHere(Player player) { return disabledWorlds.contains(player.getWorld().getName()); }
    public static boolean hasMounts() { return !mounts.isEmpty(); }

    public static List<Mount> availableTo(Player player) {
        return mounts.values().stream().filter(mount -> mount.allowed(player)).toList();
    }

    public static Mount find(String id) { return mounts.get(id.toLowerCase(Locale.ROOT)); }

    public static void clear() {
        mounts.clear();
        declared.clear();
        disabledWorlds = Set.of();
        for (Permission node : owned)
            if (Bukkit.getPluginManager().getPermission(node.getName()) == node)
                Bukkit.getPluginManager().removePermission(node);
        owned.clear();
    }

    /** Pack generation runs before permissions and live mounts are registered. */
    public static boolean candidate(PlayerModel model, PlayerContent content) {
        return content.mounts().containsKey(model.id()) || christmasMount(model)
                || model.settings() != null && model.settings().getFileConfiguration().contains("mount");
    }

    public static void load(List<PlayerModel> models, PlayerContent content) {
        clear();
        disabledWorlds = content.disabledWorlds();
        for (PlayerModel model : models) {
            if (!candidate(model, content)) continue;
            String id = model.id();
            var yaml = model.settings() == null ? null : model.settings().getFileConfiguration();
            var owner = content.mounts().get(id);
            boolean explicit = yaml != null && yaml.contains("mount");
            boolean christmas = christmasMount(model);
            declared.add(id);
            try {
                ConfigurationSection pack = explicit ? yaml.getConfigurationSection("mount") : null;
                if (explicit && pack == null) throw new IllegalArgumentException("mount must be a section");
                if (!PlayerContent.flag(owner, "enabled", PlayerContent.flag(pack, "enabled", explicit || christmas))) continue;
                if (!id.matches("[a-z0-9._-]+")) throw new IllegalArgumentException("invalid mount id");
                boolean everyone = PlayerContent.flag(owner, "permissionDefault", PlayerContent.flag(pack, "permissionDefault", true));
                var options = new Options(owner, pack);
                String fallback = christmas ? MenusConfig.text(id.endsWith("_free") ? "christmasSled" : "christmasSleigh")
                        : ModelItemFactory.formatModelName(id);
                String name = options.text("name", fallback);
                Material icon = Material.matchMaterial(options.text("icon", christmas ? "OAK_BOAT" : "SADDLE"));
                if (icon == null || !icon.isItem() || icon.isAir()) throw new IllegalArgumentException("invalid mount icon");
                for (var section : new ConfigurationSection[]{owner, pack}) {
                    if (section == null || !section.contains("riding")) continue;
                    if (!section.isConfigurationSection("riding")) throw new IllegalArgumentException("invalid riding section");
                    for (String key : section.getConfigurationSection("riding").getKeys(false))
                        if (!Set.of("speed", "jump", "seatHeight").contains(key))
                            throw new IllegalArgumentException("unsupported riding option " + key);
                }
                Mount mount = new Mount(id, ChatColorConverter.convert(name), icon, model.packName(),
                        options.number("scale", 1, 0.0625, 16), options.number("riding.speed", 0.3, 0, 1),
                        options.number("riding.jump", 0.7, 0, 2),
                        options.get("riding.seatHeight") == null ? null : options.number("riding.seatHeight", 10, 1, 256));
                Permission node = new Permission(mount.permission(), everyone ? PermissionDefault.TRUE : PermissionDefault.FALSE);
                Bukkit.getPluginManager().addPermission(node);
                owned.add(node);
                mounts.put(id, mount);
            } catch (IllegalArgumentException ex) {
                Logger.warn("Skipping mount " + id + " (" + model.model().getSourceFile() + " or mounts.yml): " + ex.getMessage());
            }
        }
    }

    private static boolean christmasMount(PlayerModel model) {
        String id = model.id();
        if (!id.equals("christmas_mount_free") && !id.equals("christmas_mount_premium")) return false;
        String folder = "fmm_" + id;
        return model.pack() != null && id.replace('_', '-').equals(model.pack().getNightbreakSlug())
                && folder.equals(model.pack().getFolderName())
                && folder.equals(model.model().getSourceFile().getParentFile().getName());
    }

    private record Options(ConfigurationSection owner, ConfigurationSection pack) {
        Object get(String key) {
            if (owner != null && owner.contains(key)) return owner.get(key);
            return pack == null ? null : pack.get(key);
        }

        String text(String key, String fallback) {
            Object value = get(key);
            if (value == null) return fallback;
            if (value instanceof String text && !text.isBlank()) return text;
            throw new IllegalArgumentException("Invalid " + key);
        }

        double number(String key, double fallback, double min, double max) {
            Object value = get(key);
            if (value == null) return fallback;
            if (value instanceof Number n && n.doubleValue() >= min && n.doubleValue() <= max) return n.doubleValue();
            throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        }
    }
}
