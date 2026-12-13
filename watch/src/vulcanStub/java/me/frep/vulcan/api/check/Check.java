package me.frep.vulcan.api.check;

/** Stub; signatures as in Vulcan 2.9.7.29. */
public interface Check {
    String getCategory();

    String getName();

    char getType();

    char getDisplayType();

    int getMaxVl();

    int getVl();

    double getBuffer();

    double getMaxBuffer();

    boolean isExperimental();

    boolean isPunishable();

    String getDescription();

    String getDisplayName();
}
