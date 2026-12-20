package com.magmaguy.freeminecraftmodels.commands;

import com.magmaguy.freeminecraftmodels.menus.player.PlayerMenu;
import com.magmaguy.magmacore.command.*;
import com.magmaguy.magmacore.command.arguments.ListStringCommandArgument;
import java.util.List;

public final class SearchCommand extends AdvancedCommand {
    public SearchCommand() {
        super(List.of("search"));
        setUsage("/fmm search <words...>");
        setSenderType(SenderType.PLAYER);
        setDescription("Search the section you just opened.");
        addVarargsArgument("words", new ListStringCommandArgument("<words...>"));
    }

    @Override public void execute(CommandData data) {
        PlayerMenu.search(data.getPlayerSender(), data.getStringSequenceArgument("words"));
    }
}
