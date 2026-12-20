package com.magmaguy.freeminecraftmodels.commands;

import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.command.*;
import java.util.List;

public final class MountsCommand extends AdvancedCommand {
    public MountsCommand() {
        super(List.of("mounts"));
        setUsage("/fmm mounts");
        setPermission("freeminecraftmodels.mounts");
        setSenderType(SenderType.PLAYER);
        setDescription("Browse mounts you can ride.");
    }

    @Override public void execute(CommandData data) {
        PlayerMenu.open(data.getPlayerSender(), PlayerMenu.Section.MOUNTS);
    }
}
