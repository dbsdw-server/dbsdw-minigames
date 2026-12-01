package be.dbsdw.minigames.survivalcore;

import org.bukkit.Material;

/** The vanilla menu frame for players without the pack: a brown border with green corners. */
public final class Decor {
    private Decor() {}

    public static void border(Menu menu) {
        int size = menu.getInventory().getSize();
        for (int slot = 0; slot < size; slot++) {
            int row = slot / 9;
            int col = slot % 9;
            boolean edge = row == 0 || row == size / 9 - 1 || col == 0 || col == 8;
            if (edge && menu.getInventory().getItem(slot) == null) {
                boolean corner = (row == 0 || row == size / 9 - 1) && (col == 0 || col == 8);
                menu.set(slot, Items.filler(corner ? Material.LIME_STAINED_GLASS_PANE : Material.BROWN_STAINED_GLASS_PANE));
            }
        }
    }
}
