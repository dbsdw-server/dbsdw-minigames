package me.frep.vulcan.api.event;

import me.frep.vulcan.api.check.Check;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Stub; fired asynchronously after Vulcan counted a flag (Vulcan 2.9.7.29). */
public class VulcanPostFlagEvent extends Event implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final Check check;
    private final String info;
    private final long timestamp = System.currentTimeMillis();
    private boolean cancelled;

    public VulcanPostFlagEvent(Player player, Check check, String info) {
        super(true);
        this.player = player;
        this.check = check;
        this.info = info;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        cancelled = cancel;
    }

    public Player getPlayer() {
        return player;
    }

    public Check getCheck() {
        return check;
    }

    public String getInfo() {
        return info;
    }

    public long getTimestamp() {
        return timestamp;
    }
}
