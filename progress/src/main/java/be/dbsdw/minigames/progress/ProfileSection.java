package be.dbsdw.minigames.progress;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A button another plugin adds to the profile menu (Quests: "your quests", Collections later). */
public interface ProfileSection {
    /** The button for this viewer, built on the viewer's thread. */
    ItemStack icon(Player viewer);

    void click(Player viewer);
}
