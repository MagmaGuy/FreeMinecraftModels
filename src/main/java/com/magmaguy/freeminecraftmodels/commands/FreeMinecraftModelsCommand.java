package com.magmaguy.freeminecraftmodels.commands;

import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.command.AdvancedCommand;
import com.magmaguy.magmacore.command.CommandData;
import com.magmaguy.magmacore.command.SenderType;

import java.util.List;

public class FreeMinecraftModelsCommand extends AdvancedCommand {

    public FreeMinecraftModelsCommand() {
        this(false);
    }

    public FreeMinecraftModelsCommand(boolean alias) {
        super(alias ? List.of("menu") : List.of());
        setPermission("freeminecraftmodels.menu");
        setDescription("Browse furniture, pets, mounts and the shop.");
        setUsage(alias ? "/fmm menu" : "/fmm");
        setSenderType(SenderType.PLAYER);
    }

    @Override public void execute(CommandData data) {
        PlayerMenu.open(data.getPlayerSender(), PlayerMenu.Section.HOME);
    }
}
