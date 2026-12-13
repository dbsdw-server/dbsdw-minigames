package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Right-clicks in a museum: on a frame, a stand, a case, a sign, a jukebox or the guide lectern. */
final class Interactions implements Listener {
    private final Rooms rooms;
    private final ExhibitBook book;
    private final RoomStore store;
    private final RoomIndex index;
    private final MuseumMenus menus;
    private final LangMessages messages;
    private final Curator curator;

    Interactions(Rooms rooms, ExhibitBook book, RoomStore store, RoomIndex index, MuseumMenus menus, Curator curator,
                 LangMessages messages) {
        this.rooms = rooms;
        this.book = book;
        this.store = store;
        this.index = index;
        this.menus = menus;
        this.curator = curator;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onEntity(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!rooms.isMuseum(entity.getWorld())) {
            return;
        }
        if (entity instanceof ItemFrame || entity instanceof ArmorStand) {
            event.setCancelled(true);
        }
        if (event.getHand() != EquipmentSlot.HAND || !(entity instanceof ItemFrame)) {
            return;
        }
        Exhibit e = book.get(String.valueOf(Display.tag(entity, Display.EXHIBIT)));
        int room = Display.room(entity);
        if (e != null && room >= 0) {
            click(event.getPlayer(), room, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onStand(PlayerInteractAtEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!rooms.isMuseum(entity.getWorld()) || !(entity instanceof ArmorStand)) {
            return;
        }
        event.setCancelled(true);
        String stand = Display.tag(entity, Display.STAND);
        int room = Display.room(entity);
        if (event.getHand() == EquipmentSlot.HAND && stand != null && room >= 0) {
            clickStand(event.getPlayer(), room, stand);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBlock(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || !rooms.isMuseum(block.getWorld())) {
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK || event.getAction() == Action.PHYSICAL) {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
        }
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        int room = rooms.roomAt(block.getLocation());
        int[] local = room < 0 ? null : rooms.local(room, block.getX(), block.getY(), block.getZ());
        if (local == null) {
            return;
        }
        Player player = event.getPlayer();
        int[] guide = rooms.template().guide;
        if (local[0] == guide[0] && local[1] == guide[1] && local[2] == guide[2]) {
            UUID owner = index.ownerOf(room);
            if (owner != null) {
                menus.list(player, owner, 0);
            }
            return;
        }
        String stand = book.standAt(local[0], local[1], local[2]);
        if (stand != null) {
            clickStand(player, room, stand);
            return;
        }
        Exhibit e = book.atBlock(local[0], local[1], local[2]);
        if (e != null) {
            click(player, room, e);
        }
    }

    private void click(Player player, int room, Exhibit e) {
        UUID owner = index.ownerOf(room);
        if (owner == null) {
            return;
        }
        boolean own = owner.equals(player.getUniqueId());
        boolean filled = store.get(owner).get(e.id()) != null;
        if (own && filled) {
            menus.owned(player, room, e);
        } else if (own) {
            if (Curator.fits(e, player.getInventory().getItemInMainHand())) {
                menus.confirm(player, room, e);
            } else {
                player.sendMessage(messages.get(player, "exhibit.hint", Placeholder.component("item", curator.name(player, e))));
            }
        } else if (filled) {
            if (Curator.isDisc(e)) {
                curator.toggleMusic(room, e);
            } else {
                menus.info(player, room, e);
            }
        } else {
            player.sendMessage(messages.get(player, "exhibit.empty", Placeholder.component("item", curator.name(player, e)),
                    Placeholder.unparsed("owner", String.valueOf(index.name(owner)))));
        }
    }

    private void clickStand(Player player, int room, String stand) {
        UUID owner = index.ownerOf(room);
        if (owner == null) {
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (owner.equals(player.getUniqueId()) && !hand.isEmpty()) {
            List<Exhibit> slots = book.stand(stand);
            RoomData data = store.get(owner);
            for (Exhibit e : slots) {
                if (Curator.fits(e, hand) && data.get(e.id()) == null) {
                    menus.confirm(player, room, e);
                    return;
                }
            }
            if (slots.stream().anyMatch(e -> Curator.fits(e, hand))) {
                player.sendMessage(messages.get(player, "exhibit.slot-taken"));
                return;
            }
        }
        menus.stand(player, room, stand);
    }
}
