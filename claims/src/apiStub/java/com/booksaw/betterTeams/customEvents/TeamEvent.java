package com.booksaw.betterTeams.customEvents;

import com.booksaw.betterTeams.Team;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;

/** Stub of BetterTeams 5.1.9. Never packaged. */
public abstract class TeamEvent extends Event implements Cancellable {
    protected TeamEvent() {
        super(false);
    }

    public Team getTeam() {
        throw new UnsupportedOperationException("stub");
    }

    @Override
    public boolean isCancelled() {
        throw new UnsupportedOperationException("stub");
    }

    @Override
    public void setCancelled(boolean cancel) {
        throw new UnsupportedOperationException("stub");
    }
}
