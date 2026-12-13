package me.frep.vulcan.api.data;

/** Stub; signatures as in Vulcan 2.9.7.29. */
public interface IPlayerData {
    int getTotalViolations();

    int getCombatViolations();

    int getMovementViolations();

    int getPlayerViolations();

    long getJoinTime();

    int getJoinTicks();

    String getClientBrand();
}
