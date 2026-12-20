package com.magmaguy.freeminecraftmodels.commands;

import com.magmaguy.freeminecraftmodels.mounts.MountManager;
import com.magmaguy.freeminecraftmodels.mounts.MountRegistry;
import com.magmaguy.magmacore.command.*;
import com.magmaguy.magmacore.command.arguments.ListStringCommandArgument;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import java.util.List;
import java.util.Locale;

public final class RideCommand extends AdvancedCommand {
    public RideCommand() {
        super(List.of("ride"));
        setUsage("/fmm ride <mount>");
        setPermission("freeminecraftmodels.mounts");
        setSenderType(SenderType.PLAYER);
        setDescription("Summon a mount. Sneak to dismount.");
        addArgument("mount", new ListStringCommandArgument("<mount>") {
            @Override public List<String> getSuggestions(CommandSender sender, String input) {
                if (!(sender instanceof Player player)) return List.of();
                return MountRegistry.availableTo(player).stream().map(MountRegistry.Mount::id)
                        .filter(id -> id.startsWith(input.toLowerCase(Locale.ROOT))).toList();
            }
        });
    }

    @Override public void execute(CommandData data) {
        MountManager.summon(data.getPlayerSender(), MountRegistry.find(data.getStringArgument("mount")));
    }
}
