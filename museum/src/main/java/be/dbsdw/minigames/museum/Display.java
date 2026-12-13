package be.dbsdw.minigames.museum;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Jukebox;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.GlowItemFrame;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Shows what is stored: glow item frames, armour stands, real blocks, jukebox records and the name signs. Every
 * method runs on the room's region thread. The entities hold copies only and carry tags, so they are found again
 * (and duplicates removed) whenever their chunk loads.
 */
final class Display {
    static final NamespacedKey EXHIBIT = new NamespacedKey("dbsdwmuseum", "exhibit");
    static final NamespacedKey STAND = new NamespacedKey("dbsdwmuseum", "stand");
    static final NamespacedKey ROOM = new NamespacedKey("dbsdwmuseum", "room");

    private final Plugin plugin;
    private final ExhibitBook book;
    private final RoomStore store;
    private final RoomIndex index;
    private World world;
    private IntFunction<int[]> origins;

    Display(Plugin plugin, ExhibitBook book, RoomStore store, RoomIndex index) {
        this.plugin = plugin;
        this.book = book;
        this.store = store;
        this.index = index;
    }

    void bind(World world, IntFunction<int[]> origins) {
        this.world = world;
        this.origins = origins;
    }

    /** Runs {@code task} on the region thread of room {@code room}. */
    void onRoom(int room, Runnable task) {
        int[] o = origins.apply(room);
        Bukkit.getRegionScheduler().run(plugin, world, o[0] >> 4, o[2] >> 4, t -> task.run());
    }

    /** After a fresh build: every exhibit, nothing to look for. */
    void spawnAll(int room) {
        for (Exhibit e : book.all()) {
            if (e.kind() != Exhibit.Kind.STAND) {
                refresh(room, e);
            }
        }
        for (String stand : book.stands().keySet()) {
            refreshStand(room, stand);
        }
    }

    /** A chunk of the museum loaded its entities: put the exhibits in it right. */
    void chunkLoaded(Chunk chunk) {
        int room = RoomGrid.roomAt(chunk.getX() << 4, chunk.getZ() << 4);
        if (room < 0 || index.ownerOf(room) == null) {
            return;
        }
        int[] o = origins.apply(room);
        for (Exhibit e : book.all()) {
            int x = o[0] + e.pos()[0];
            int z = o[2] + e.pos()[2];
            if (x >> 4 != chunk.getX() || z >> 4 != chunk.getZ()) {
                continue;
            }
            if (e.kind() == Exhibit.Kind.STAND) {
                if (e.equals(book.stand(e.stand()).getFirst())) {
                    refreshStand(room, e.stand());
                }
            } else {
                refresh(room, e);
            }
        }
    }

    private RoomData data(int room) {
        UUID owner = index.ownerOf(room);
        return owner == null ? null : store.get(owner);
    }

    static ItemStack item(RoomData.Stored stored) {
        return stored == null ? null : ItemStack.deserializeBytes(stored.item());
    }

    private Location at(int room, int[] p) {
        int[] o = origins.apply(room);
        return new Location(world, o[0] + p[0], o[1] + p[1], o[2] + p[2]);
    }

    /** Shows exhibit {@code e} of room {@code room} as stored (frame, block, jukebox, sign). Not for stand slots. */
    void refresh(int room, Exhibit e) {
        if (e.kind() == Exhibit.Kind.STAND) {
            refreshStand(room, e.stand());
            return;
        }
        RoomData data = data(room);
        RoomData.Stored stored = data == null ? null : data.get(e.id());
        ItemStack shown = item(stored);
        Location loc = at(room, e.pos());
        if (e.kind() == Exhibit.Kind.FRAME) {
            GlowItemFrame frame = frame(room, e, loc);
            if (frame != null) {
                ItemStack now = frame.getItem();
                if (shown == null ? !now.isEmpty() : !shown.isSimilar(now)) {
                    frame.setItem(shown, false);
                }
            }
        } else {
            block(loc.getBlock(), e, shown);
        }
        for (int[] hit : e.hits()) {
            Block block = at(room, hit).getBlock();
            if (block.getState() instanceof Jukebox jukebox) {
                record(jukebox, shown);
            }
        }
        if (e.sign() != null) {
            sign(at(room, e.sign()).getBlock(), e, shown != null);
        }
    }

    private GlowItemFrame frame(int room, Exhibit e, Location loc) {
        List<GlowItemFrame> found = new ArrayList<>();
        for (Entity entity : loc.getChunk().getEntities()) {
            if (entity instanceof GlowItemFrame f && e.id().equals(tag(f, EXHIBIT)) && room(f) == room) {
                found.add(f);
            }
        }
        for (int i = 1; i < found.size(); i++) {
            found.get(i).remove();
        }
        if (!found.isEmpty()) {
            return found.getFirst();
        }
        BlockFace face = BlockFace.valueOf(e.facing().toUpperCase(Locale.ROOT));
        try {
            return world.spawn(loc, GlowItemFrame.class, f -> {
                f.setFacingDirection(face, true);
                f.setFixed(true);
                f.setInvulnerable(true);
                f.setVisible(true);
                mark(f.getPersistentDataContainer(), room);
                f.getPersistentDataContainer().set(EXHIBIT, PersistentDataType.STRING, e.id());
            });
        } catch (IllegalArgumentException ex) {
            plugin.getLogger().warning("cannot place the frame of " + e.id() + " in room " + room + ": " + ex.getMessage());
            return null;
        }
    }

    private static void mark(PersistentDataContainer pdc, int room) {
        pdc.set(ROOM, PersistentDataType.INTEGER, room);
    }

    static String tag(Entity entity, NamespacedKey key) {
        return entity.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    static int room(Entity entity) {
        Integer room = entity.getPersistentDataContainer().get(ROOM, PersistentDataType.INTEGER);
        return room == null ? -1 : room;
    }

    private static void block(Block block, Exhibit e, ItemStack shown) {
        Material want = Material.AIR;
        if (shown != null && shown.getType().isBlock()) {
            want = shown.getType() == Material.COPPER_BLOCK ? Material.WAXED_COPPER_BLOCK : shown.getType();
        }
        if (block.getType() == want) {
            return;
        }
        BlockData data = want.createBlockData();
        if (data instanceof Rotatable rotatable && e.facing() != null) {
            rotatable.setRotation(BlockFace.valueOf(e.facing().toUpperCase(Locale.ROOT)));
        }
        block.setBlockData(data, false);
    }

    private static void record(Jukebox jukebox, ItemStack shown) {
        ItemStack now = jukebox.getRecord();
        if (shown == null ? now.isEmpty() : shown.isSimilar(now)) {
            return;
        }
        jukebox.setRecord(shown);
        jukebox.update(true, false);
        if (jukebox.getBlock().getState() instanceof Jukebox live && live.isPlaying()) {
            live.stopPlaying();
        }
    }

    private static void sign(Block block, Exhibit e, boolean filled) {
        if (!(block.getState() instanceof Sign sign)) {
            return;
        }
        SignSide front = sign.getSide(Side.FRONT);
        String material = Accepts.firstItem(e.accepts());
        Component name = material == null ? Component.text(e.shortName())
                : Component.translatable(Material.valueOf(material).translationKey());
        front.line(0, e.label() == null ? Component.empty()
                : Component.translatable("entity.minecraft." + e.label(), NamedTextColor.DARK_GRAY));
        front.line(1, name.color(filled ? NamedTextColor.GOLD : NamedTextColor.GRAY));
        front.line(2, filled ? Component.text("✔", NamedTextColor.DARK_GREEN) : Component.text("?", NamedTextColor.GRAY));
        front.line(3, Component.empty());
        sign.setWaxed(true);
        sign.update(true, false);
    }

    /** The armour stand of {@code stand} in room {@code room}, wearing what its six slots hold. */
    void refreshStand(int room, String stand) {
        List<Exhibit> slots = book.stand(stand);
        if (slots.isEmpty()) {
            return;
        }
        Exhibit first = slots.getFirst();
        int[] p = first.pos();
        int[] o = origins.apply(room);
        Location loc = new Location(world, o[0] + p[0] + 0.5, o[1] + p[1] + 0.5, o[2] + p[2] + 0.5, first.yaw(), 0f);
        List<ArmorStand> found = new ArrayList<>();
        for (Entity entity : loc.getChunk().getEntities()) {
            if (entity instanceof ArmorStand a && stand.equals(tag(a, STAND)) && room(a) == room) {
                found.add(a);
            }
        }
        for (int i = 1; i < found.size(); i++) {
            found.get(i).remove();
        }
        ArmorStand armorStand = found.isEmpty() ? world.spawn(loc, ArmorStand.class, a -> {
            a.setArms(true);
            a.setBasePlate(false);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setCanMove(false);
            a.setDisabledSlots(EquipmentSlot.values());
            a.setPersistent(true);
            mark(a.getPersistentDataContainer(), room);
            a.getPersistentDataContainer().set(STAND, PersistentDataType.STRING, stand);
        }) : found.getFirst();
        RoomData data = data(room);
        for (Exhibit slot : slots) {
            ItemStack shown = item(data == null ? null : data.get(slot.id()));
            EquipmentSlot equipment = switch (slot.slot()) {
                case "head" -> EquipmentSlot.HEAD;
                case "chest" -> EquipmentSlot.CHEST;
                case "legs" -> EquipmentSlot.LEGS;
                case "feet" -> EquipmentSlot.FEET;
                case "offhand" -> EquipmentSlot.OFF_HAND;
                default -> EquipmentSlot.HAND;
            };
            ItemStack now = armorStand.getEquipment().getItem(equipment);
            if (shown == null ? !now.isEmpty() : !shown.isSimilar(now)) {
                armorStand.getEquipment().setItem(equipment, shown, true);
            }
        }
    }
}
