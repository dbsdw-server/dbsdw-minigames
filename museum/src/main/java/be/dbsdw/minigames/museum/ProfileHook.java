package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProfileSection;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.survivalcore.Items;
import java.util.List;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** The "My museum" button in /profile. Its own class: it only loads when DbsdwProgress is there. */
final class ProfileHook {
    private ProfileHook() {}

    static void add(Plugin plugin, LangMessages messages, ExhibitBook book, RoomStore store, Travel travel) {
        ProgressService.get().addProfileSection(new ProfileSection() {
            @Override
            public ItemStack icon(Player viewer) {
                RoomData data = store.get(viewer.getUniqueId());
                return Items.item(Material.LODESTONE, messages.get(viewer, "profile.button"),
                        List.of(messages.get(viewer, "profile.button-lore",
                                        Placeholder.unparsed("filled", Integer.toString(data.filled(book))),
                                        Placeholder.unparsed("total", Integer.toString(book.all().size())),
                                        Placeholder.unparsed("score", Integer.toString(data.score(book)))),
                                messages.get(viewer, "profile.button-hint")));
            }

            @Override
            public void click(Player viewer) {
                viewer.closeInventory();
                travel.visit(viewer, viewer.getUniqueId());
            }
        });
        plugin.getLogger().info("Added the museum button to /profile");
    }
}
