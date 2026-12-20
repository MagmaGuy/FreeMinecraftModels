package com.magmaguy.freeminecraftmodels.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before creating a player mount at the rider's current position. */
public final class MountSummonEvent extends PlayerEvent implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String modelId;
    private boolean cancelled;

    public MountSummonEvent(Player player, String modelId) {
        super(player);
        this.modelId = modelId;
    }

    public String getModelId() { return modelId; }
    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean value) { cancelled = value; }
    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
