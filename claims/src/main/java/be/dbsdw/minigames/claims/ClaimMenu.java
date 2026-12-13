package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimBook.Result;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * The {@code /claim} menu: your claim at a glance, a map of the chunks around you, and every action of
 * {@code /claim} one click away. With the survival pack the menu gets its drawn background (glyph {@code \ue207} in
 * {@code dbsdw:survival}); without it, it is a plain chest menu with the same items.
 */
final class ClaimMenu {
    static final Key FONT = Key.key("dbsdw", "survival");
    /** -8 px, the background, -169 px: like SurvivalUi's own titles. */
    static final String BACKGROUND = "\uf800\ue207\uf801";
    /** The "your chunks" pages: five full rows, back / previous / page / next. */
    static final String LIST_BACKGROUND = "\uf800\ue208\uf801";
    static final TextColor TITLE_COLOR = TextColor.color(0x3F2A14);
    static final long CONFIRM_MS = 10_000;

    private final Claims c;
    private final OfferService offers;
    private final ClaimCommand command;
    private final CombatListener combat;
    /** A chunk the player clicked once to give up, and when. */
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    private record Pending(String what, long at) {}

    ClaimMenu(Claims claims, OfferService offers, ClaimCommand command, CombatListener combat) {
        this.c = claims;
        this.offers = offers;
        this.command = command;
        this.combat = combat;
    }

    // ------------------------------------------------------------------ main menu

    void open(Player p) {
        OwnerId owner = c.ownerOf(p);
        long now = System.currentTimeMillis();
        Status st = c.book.status(owner);
        Set<ChunkKey> mine = c.book.chunks(owner);
        boolean leader = c.teams.isLeader(p.getUniqueId());
        TagResolver who = Placeholder.unparsed("owner", c.ownerName(owner));
        Menu m = new Menu(ClaimMenuLayout.ROWS, title(p, BACKGROUND, c.messages.get(p, "menu.title", who)));

        // information
        m.set(ClaimMenuLayout.INFO_SLOTS[0], statusItem(p, owner, st, now));
        m.set(ClaimMenuLayout.INFO_SLOTS[1], ic(p, "claim_chunks", amount(item(Material.GRASS_BLOCK, msg(p, "menu.info.chunks",
                Placeholder.unparsed("chunks", Integer.toString(mine.size()))), lines(p, "menu.info.chunks-lore",
                Placeholder.unparsed("where", where(mine)))), mine.size())));
        m.set(ClaimMenuLayout.INFO_SLOTS[2], ic(p, "claim_price", item(Material.GOLD_INGOT, msg(p, "menu.info.price",
                Placeholder.unparsed("next", offers.fmt(c.pricing.priceOfChunk(mine.size())))), lines(p, "menu.info.price-lore"))));
        m.set(ClaimMenuLayout.INFO_SLOTS[3], fightItem(p, owner, st, now));
        m.set(ClaimMenuLayout.INFO_SLOTS[4], ic(p, "claim_team", item(Material.WHITE_BANNER, msg(p, "menu.info.team", who),
                lines(p, !owner.isTeam() ? "menu.info.team-solo" : leader ? "menu.info.team-leader" : "menu.info.team-member"))));

        drawMap(m, p, owner, leader);

        // actions
        hereButton(m, p, owner, leader);
        baseButton(m, p, owner, st, leader, now);
        m.button(ClaimMenuLayout.ACTION_SLOTS[2], ic(p, "claim_borders", item(Material.ENDER_EYE, msg(p, "menu.action.borders"),
                lines(p, "menu.action.borders-lore"))), e -> {
                    p.closeInventory();
                    command.show(p);
                });
        m.button(ClaimMenuLayout.ACTION_SLOTS[3], ic(p, "claim_list", item(Material.CHEST, msg(p, "menu.action.chunks"),
                lines(p, mine.isEmpty() ? "menu.action.chunks-none" : "menu.action.chunks-lore"))), e -> {
                    if (!mine.isEmpty()) {
                        openChunks(p, 0);
                    }
                });
        if (c.claimWorld(p.getWorld().getName()) && command.nearForeignClaim(p)) {
            m.button(ClaimMenuLayout.ACTION_SLOTS[4], ic(p, "claim_escape", item(Material.ENDER_PEARL, msg(p, "menu.action.escape"),
                    lines(p, "menu.action.escape-lore"))), e -> {
                        p.closeInventory();
                        command.escape(p);
                    });
        }

        // bottom row
        m.button(ClaimMenuLayout.RULES, ic(p, "claim_rules", item(Material.BOOK, msg(p, "menu.action.rules"), lines(p, "menu.action.rules-lore"))), e -> {
            p.closeInventory();
            offers.intro(p, 1, pl -> { });
        });
        m.button(ClaimMenuLayout.CLOSE, ic(p, "claim_close", item(Material.OAK_DOOR, msg(p, "menu.close"), List.of())), e -> p.closeInventory());
        unclaimButton(m, p, owner, st, leader, now);
        m.open(p);
    }

    /** The price of the next {@code n} chunks for this owner, as players read it. */
    private String priceText(Player p, OwnerId owner, int n) {
        return offers.price(p, c.pricing.priceOf(c.book.chunks(owner).size(), n));
    }

    /** "Claim this chunk": the chunk the player stands in, two clicks; or why it can't be claimed. */
    private void hereButton(Menu m, Player p, OwnerId owner, boolean leader) {
        Location l = p.getLocation();
        ChunkKey k = ChunkKey.ofBlock(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
        String why = offers.refusal(owner, k);
        int slot = ClaimMenuLayout.ACTION_SLOTS[0];
        if (why != null) {
            m.set(slot, ic(p, "claim_here", item(Material.GRASS_BLOCK, msg(p, "menu.action.here-no"),
                    lines(p, "claim.why." + why))));
            return;
        }
        TagResolver r = Placeholder.unparsed("price", priceText(p, owner, 1));
        if (!leader) {
            m.set(slot, ic(p, "claim_here", item(Material.GRASS_BLOCK, msg(p, "menu.action.here", r), lines(p, "menu.leader-only"))));
            return;
        }
        String what = "claim:" + k.encode();
        boolean armed = armed(p, what);
        ItemStack it = ic(p, "claim_here", item(Material.GRASS_BLOCK, msg(p, armed ? "menu.action.here-sure" : "menu.action.here", r),
                lines(p, armed ? "menu.action.here-sure-lore" : "menu.action.here-lore", r)));
        m.button(slot, armed ? glow(it) : it, e -> pick(p, k));
    }

    /**
     * Claimed teams: the base the server found ("your base: 4 chunks, claim all"), or "look for my base". Unclaimed
     * players get the short how-to instead: the server never looks at the bases of players who may raid.
     */
    private void baseButton(Menu m, Player p, OwnerId owner, Status st, boolean leader, long now) {
        int slot = ClaimMenuLayout.ACTION_SLOTS[1];
        if (!st.bound()) {
            m.set(slot, ic(p, "claim_rules", item(Material.PAPER, msg(p, "menu.action.howto"), lines(p, "menu.action.howto-lore",
                    Placeholder.unparsed("free", Integer.toString(c.pricing.freeChunks()))))));
            return;
        }
        List<ChunkKey> found = c.book.suggested(owner, now);
        if (found.isEmpty()) {
            m.button(slot, ic(p, "claim_request", item(Material.SPYGLASS, msg(p, "menu.action.request"),
                    lines(p, "menu.action.request-lore"))), e -> {
                        p.closeInventory();
                        command.request(p);
                    });
            return;
        }
        TagResolver r = TagResolver.resolver(Placeholder.unparsed("chunks", Integer.toString(found.size())),
                Placeholder.unparsed("where", where(Set.copyOf(found))),
                Placeholder.unparsed("price", priceText(p, owner, found.size())));
        if (!leader) {
            m.set(slot, ic(p, "claim_base", amount(item(Material.FILLED_MAP, msg(p, "menu.action.base", r),
                    lines(p, "menu.leader-only")), found.size())));
            return;
        }
        boolean armed = armed(p, "base");
        ItemStack it = ic(p, "claim_base", amount(item(Material.FILLED_MAP, msg(p, armed ? "menu.action.base-sure" : "menu.action.base", r),
                lines(p, armed ? "menu.action.base-sure-lore" : "menu.action.base-lore", r)), found.size()));
        m.button(slot, glow(it), e -> {
            if (!armed(p, "base")) {
                arm(p, "base");
                click(p);
                reopen(p);
                return;
            }
            pending.remove(p.getUniqueId());
            p.closeInventory();
            offers.claim(p, c.book.suggested(owner, System.currentTimeMillis()));
        });
    }

    /** First click on a free chunk arms it ("click again: claim for X"), the second claims it. */
    private void pick(Player p, ChunkKey k) {
        String what = "claim:" + k.encode();
        if (!armed(p, what)) {
            arm(p, what);
            click(p);
            reopen(p);
            return;
        }
        pending.remove(p.getUniqueId());
        p.closeInventory();
        offers.claim(p, List.of(k));
    }

    private ItemStack statusItem(Player p, OwnerId owner, Status st, long now) {
        TagResolver r = TagResolver.resolver(
                Placeholder.unparsed("unclaim", ClaimCommand.duration(c.book.claimedAt(owner) + ClaimBook.UNCLAIM_AFTER - now)),
                Placeholder.unparsed("ends", ClaimCommand.duration(c.book.endsAt(owner) - now)));
        return switch (st) {
            case CLAIMED -> ic(p, "claim_claimed", glow(item(Material.SHIELD, msg(p, "menu.info.claimed"), lines(p, "menu.info.claimed-lore", r))));
            case UNCLAIMING -> ic(p, "claim_ending", item(Material.SHIELD, msg(p, "menu.info.unclaiming", r), lines(p, "menu.info.unclaiming-lore", r)));
            default -> ic(p, "claim_unclaimed", item(Material.SHIELD, msg(p, "menu.info.unclaimed"), lines(p, "menu.info.unclaimed-lore")));
        };
    }

    private ItemStack fightItem(Player p, OwnerId owner, Status st, long now) {
        if (combat.inCombat(p)) {
            return ic(p, "claim_fight", glow(item(Material.IRON_SWORD, msg(p, "menu.info.combat"), lines(p, "menu.info.combat-lore"))));
        }
        long raid = Math.max(c.book.raidBlockedUntil(owner), c.book.playerRaidBlockedUntil(p.getUniqueId()));
        if (!st.bound() && raid > now) {
            return ic(p, "claim_fight", item(Material.IRON_SWORD, msg(p, "menu.info.raided"), lines(p, "menu.info.raided-lore",
                    Placeholder.unparsed("time", ClaimCommand.duration(raid - now)))));
        }
        long re = c.book.reclaimBlockedUntil(owner);
        if (!st.bound() && re > now) {
            return ic(p, "claim_fight", item(Material.IRON_SWORD, msg(p, "menu.info.reclaim"), lines(p, "menu.info.reclaim-lore",
                    Placeholder.unparsed("time", ClaimCommand.duration(re - now)))));
        }
        return ic(p, "claim_peace", item(Material.IRON_SWORD, msg(p, "menu.info.peace"),
                lines(p, st.bound() ? "menu.info.peace-claimed" : "menu.info.peace-unclaimed")));
    }

    private void unclaimButton(Menu m, Player p, OwnerId owner, Status st, boolean leader, long now) {
        if (st == Status.UNCLAIMING) {
            ItemStack keep = ic(p, "claim_keep", item(Material.LIME_DYE, msg(p, "menu.action.keep"), lines(p, leader ? "menu.action.keep-lore" : "menu.leader-only")));
            if (leader) {
                m.button(ClaimMenuLayout.UNCLAIM, keep, e -> {
                    command.unclaim(p, "cancel");
                    reopen(p);
                });
            } else {
                m.set(ClaimMenuLayout.UNCLAIM, keep);
            }
            return;
        }
        if (st != Status.CLAIMED) {
            return;
        }
        long wait = c.book.claimedAt(owner) + ClaimBook.UNCLAIM_AFTER - now;
        if (!leader) {
            m.set(ClaimMenuLayout.UNCLAIM, ic(p, "claim_unclaim", item(Material.TNT, msg(p, "menu.action.unclaim"), lines(p, "menu.leader-only"))));
            return;
        }
        if (wait > 0) {
            m.set(ClaimMenuLayout.UNCLAIM, ic(p, "claim_unclaim", item(Material.TNT, msg(p, "menu.action.unclaim"), lines(p, "menu.action.unclaim-wait",
                    Placeholder.unparsed("time", ClaimCommand.duration(wait))))));
            return;
        }
        boolean armed = armed(p, "unclaim");
        m.button(ClaimMenuLayout.UNCLAIM, armed
                ? ic(p, "claim_unclaim", glow(item(Material.TNT, msg(p, "menu.action.unclaim-sure"), lines(p, "menu.action.unclaim-sure-lore"))))
                : ic(p, "claim_unclaim", item(Material.TNT, msg(p, "menu.action.unclaim"), lines(p, "menu.action.unclaim-lore"))), e -> {
                    if (armed(p, "unclaim")) {
                        pending.remove(p.getUniqueId());
                        p.closeInventory();
                        command.unclaim(p, "confirm");
                    } else {
                        arm(p, "unclaim");
                        reopen(p);
                    }
                });
    }

    // ------------------------------------------------------------------ the chunk map

    private void drawMap(Menu m, Player p, OwnerId owner, boolean leader) {
        Location l = p.getLocation();
        String world = l.getWorld().getName();
        int cx0 = l.getBlockX() >> 4;
        int cz0 = l.getBlockZ() >> 4;
        boolean here = c.claimWorld(world);
        Regions regions = offers.regions();
        long now = System.currentTimeMillis();
        String next = priceText(p, owner, 1);
        for (int slot : ClaimMenuLayout.MAP_SLOTS) {
            int[] d = ClaimMenuLayout.offset(slot);
            ChunkKey k = new ChunkKey(world, cx0 + d[0], cz0 + d[1]);
            OwnerId o = here ? c.book.ownerOf(k) : null;
            TagResolver at = TagResolver.resolver(
                    Placeholder.unparsed("x", Integer.toString(k.x() * 16 + 8)),
                    Placeholder.unparsed("z", Integer.toString(k.z() * 16 + 8)),
                    Placeholder.unparsed("price", next),
                    Placeholder.unparsed("owner", o == null ? "-" : c.ownerName(o)));
            boolean you = d[0] == 0 && d[1] == 0;
            boolean region = here && o == null && regions.near(k, 0);
            boolean suggested = here && o == null && !region && c.book.isSuggested(owner, k, now);
            boolean picked = here && o == null && !region && armed(p, "claim:" + k.encode());
            String model;
            ItemStack it;
            if (o != null && o.equals(owner)) {
                model = (you ? "claim_you_own_" : "claim_tile_own_") + mask(k, o, regions);
                it = item(Material.LIGHT_BLUE_STAINED_GLASS_PANE, msg(p, "menu.map.own"),
                        lines(p, leader ? "menu.map.own-leader" : "menu.map.own-lore", at));
            } else if (o != null) {
                model = (you ? "claim_you_other_" : "claim_tile_other_") + mask(k, o, regions);
                it = item(Material.RED_STAINED_GLASS_PANE, msg(p, "menu.map.other", at), lines(p, "menu.map.other-lore", at));
            } else if (!here) {
                model = you ? "claim_you_free" : null;
                it = you ? item(Material.PLAYER_HEAD, msg(p, "menu.map.you"), lines(p, "menu.map.you-noworld")) : null;
            } else if (region) {
                model = (you ? "claim_you_region_" : "claim_tile_region_") + mask(k, null, regions);
                it = item(Material.YELLOW_STAINED_GLASS_PANE, msg(p, "menu.map.region"), lines(p, "menu.map.region-lore", at));
            } else if (picked) {
                model = you ? "claim_you_pick" : "claim_tile_pick";
                it = glow(item(Material.GOLD_BLOCK, msg(p, "menu.map.pick", at), lines(p, "menu.map.pick-lore", at)));
            } else if (suggested) {
                model = (you ? "claim_you_suggest_" : "claim_tile_suggest_") + suggestMask(k, owner, now);
                it = item(Material.LIME_STAINED_GLASS_PANE, msg(p, "menu.map.suggest"),
                        lines(p, leader ? "menu.map.suggest-leader" : "menu.map.suggest-lore", at));
            } else {
                model = you ? "claim_you_free" : "claim_tile_free";
                it = item(you ? Material.PLAYER_HEAD : Material.GRAY_STAINED_GLASS_PANE, msg(p, you ? "menu.map.you" : "menu.map.free"),
                        lines(p, leader ? "menu.map.free-leader" : "menu.map.free-lore", at));
            }
            if (it == null) {
                continue;
            }
            if (you) {
                // the player's own cell: their head (without the pack), "you are here" above what the chunk is
                boolean glint = it.getItemMeta().hasEnchantmentGlintOverride();
                List<Component> lore = it.lore();
                it = item(Material.PLAYER_HEAD, msg(p, "menu.map.you"), lore == null ? List.of() : lore);
                it.editMeta(SkullMeta.class, meta -> meta.setPlayerProfile(p.getPlayerProfile()));
                if (glint) {
                    glow(it);
                }
            }
            ItemStack shown = ic(p, model, it);
            boolean free = here && o == null && !region;
            if (free && leader) {
                m.button(slot, shown, e -> pick(p, k));
            } else if (o != null && o.equals(owner) && leader) {
                m.button(slot, releaseLook(p, k, shown), e -> release(p, owner, k));
            } else {
                m.set(slot, shown);
            }
        }
    }

    /** Like {@link #mask}, for the free chunks the server found as the owner's base. */
    private int suggestMask(ChunkKey k, OwnerId owner, long now) {
        int[][] sides = {{0, -1, 1}, {1, 0, 2}, {0, 1, 4}, {-1, 0, 8}};
        int mask = 0;
        for (int[] sd : sides) {
            ChunkKey n = new ChunkKey(k.world(), k.x() + sd[0], k.z() + sd[1]);
            if (c.book.ownerOf(n) == null && c.book.isSuggested(owner, n, now)) {
                mask |= sd[2];
            }
        }
        return mask;
    }

    /**
     * Which neighbours of {@code k} belong to the same area (owner {@code o}, or a server area when {@code o} is null):
     * bit 1 north, 2 east, 4 south, 8 west. The pack draws an edge only on the other sides.
     */
    private int mask(ChunkKey k, OwnerId o, Regions regions) {
        int[][] sides = {{0, -1, 1}, {1, 0, 2}, {0, 1, 4}, {-1, 0, 8}};
        int mask = 0;
        for (int[] sd : sides) {
            ChunkKey n = new ChunkKey(k.world(), k.x() + sd[0], k.z() + sd[1]);
            OwnerId no = c.book.ownerOf(n);
            boolean same = o != null ? o.equals(no) : no == null && regions.near(n, 0);
            if (same) {
                mask |= sd[2];
            }
        }
        return mask;
    }

    /** The item of an own chunk, or the "click again" look when the player clicked it once already. */
    private ItemStack releaseLook(Player p, ChunkKey k, ItemStack normal) {
        if (!armed(p, "release:" + k.encode())) {
            return normal;
        }
        return ic(p, "claim_unclaim", glow(item(Material.RED_STAINED_GLASS_PANE, msg(p, "menu.release.sure"), lines(p, "menu.release.sure-lore"))));
    }

    /** First click arms, a second click within 10 s gives the chunk up. */
    private void release(Player p, OwnerId owner, ChunkKey k) {
        String what = "release:" + k.encode();
        if (!armed(p, what)) {
            arm(p, what);
            click(p);
            reopen(p);
            return;
        }
        pending.remove(p.getUniqueId());
        if (!c.teams.isLeader(p.getUniqueId()) || !owner.equals(c.ownerOf(p))) {
            p.sendMessage(c.messages.get(p, "unclaim.leader-only"));
            return;
        }
        if (combat.inCombat(p)) {
            p.sendMessage(c.messages.get(p, "menu.release.combat"));
            return;
        }
        Result r = c.book.releaseChunk(owner, k);
        switch (r) {
            case OK -> {
                c.plugin.changed();
                TagResolver at = TagResolver.resolver(Placeholder.unparsed("player", p.getName()),
                        Placeholder.unparsed("x", Integer.toString(k.x() * 16 + 8)),
                        Placeholder.unparsed("z", Integer.toString(k.z() * 16 + 8)),
                        Placeholder.unparsed("world", OfferService.worldLabel(k.world())));
                for (UUID id : c.teams.members(owner)) {
                    Player mp = p.getServer().getPlayer(id);
                    if (mp != null) {
                        mp.sendMessage(c.messages.get(mp, "menu.release.done", at));
                    }
                }
                if (!owner.isTeam()) {
                    p.sendMessage(c.messages.get(p, "menu.release.done", at));
                }
            }
            case LAST_CHUNK -> p.sendMessage(c.messages.get(p, "menu.release.last"));
            default -> p.sendMessage(c.messages.get(p, "menu.release.gone"));
        }
        reopen(p);
    }

    // ------------------------------------------------------------------ your chunks

    void openChunks(Player p, int page) {
        OwnerId owner = c.ownerOf(p);
        boolean leader = c.teams.isLeader(p.getUniqueId());
        List<ChunkKey> all = new ArrayList<>(c.book.chunks(owner));
        all.sort(Comparator.comparing(ChunkKey::world).thenComparingInt(ChunkKey::x).thenComparingInt(ChunkKey::z));
        int pg = ClaimMenuLayout.page(page, all.size());
        int pages = ClaimMenuLayout.pages(all.size());
        Menu m = new Menu(ClaimMenuLayout.ROWS, title(p, LIST_BACKGROUND, c.messages.get(p, "menu.chunks.title",
                Placeholder.unparsed("page", Integer.toString(pg + 1)), Placeholder.unparsed("pages", Integer.toString(pages)))));
        Location l = p.getLocation();
        for (int i = 0; i < ClaimMenuLayout.PAGE && pg * ClaimMenuLayout.PAGE + i < all.size(); i++) {
            ChunkKey k = all.get(pg * ClaimMenuLayout.PAGE + i);
            int bx = k.x() * 16 + 8;
            int bz = k.z() * 16 + 8;
            boolean sameWorld = l.getWorld().getName().equals(k.world());
            TagResolver r = TagResolver.resolver(
                    Placeholder.unparsed("x", Integer.toString(bx)),
                    Placeholder.unparsed("z", Integer.toString(bz)),
                    Placeholder.unparsed("world", OfferService.worldLabel(k.world())),
                    Placeholder.unparsed("distance", sameWorld ? Long.toString(Math.round(Math.hypot(bx - l.getX(), bz - l.getZ()))) : "-"));
            Material icon = k.world().endsWith("_nether") ? Material.NETHERRACK
                    : k.world().endsWith("_the_end") ? Material.END_STONE : Material.GRASS_BLOCK;
            List<Component> lore = new ArrayList<>(lines(p, sameWorld ? "menu.chunks.lore" : "menu.chunks.lore-far", r));
            if (leader) {
                lore.addAll(lines(p, "menu.chunks.release-hint"));
            }
            String what = "release:" + k.encode();
            ItemStack it = armed(p, what)
                    ? ic(p, "claim_unclaim", glow(item(Material.RED_STAINED_GLASS_PANE, msg(p, "menu.release.sure"), lines(p, "menu.release.sure-lore"))))
                    : ic(p, icon == Material.NETHERRACK ? "claim_card_nether" : icon == Material.END_STONE ? "claim_card_end"
                            : "claim_card_overworld", item(icon, msg(p, "menu.chunks.entry", r), lore));
            int at = i;
            m.button(at, it, (InventoryClickEvent e) -> {
                if (leader && (e.isShiftClick() || armed(p, what))) {
                    if (!armed(p, what)) {
                        arm(p, what);
                        click(p);
                        openChunks(p, pg);
                        return;
                    }
                    pending.remove(p.getUniqueId());
                    if (combat.inCombat(p)) {
                        p.sendMessage(c.messages.get(p, "menu.release.combat"));
                        return;
                    }
                    Result res = c.book.releaseChunk(owner, k);
                    if (res == Result.OK) {
                        c.plugin.changed();
                        p.sendMessage(c.messages.get(p, "menu.release.done", TagResolver.resolver(r,
                                Placeholder.unparsed("player", p.getName()))));
                    } else {
                        p.sendMessage(c.messages.get(p, res == Result.LAST_CHUNK ? "menu.release.last" : "menu.release.gone"));
                    }
                    openChunks(p, pg);
                    return;
                }
                p.closeInventory();
                p.sendMessage(c.messages.get(p, sameWorld ? "menu.chunks.where" : "menu.chunks.where-far", r));
                if (sameWorld) {
                    command.show(p);
                }
            });
        }
        m.button(ClaimMenuLayout.BACK, ic(p, "claim_prev", item(Material.ARROW, msg(p, "menu.back"), List.of())), e -> open(p));
        if (pg > 0) {
            m.button(ClaimMenuLayout.PREV, ic(p, "claim_prev", item(Material.SPECTRAL_ARROW, msg(p, "menu.prev"), List.of())), e -> openChunks(p, pg - 1));
        }
        if (pg < pages - 1) {
            m.button(ClaimMenuLayout.NEXT, ic(p, "claim_next", item(Material.SPECTRAL_ARROW, msg(p, "menu.next"), List.of())), e -> openChunks(p, pg + 1));
        }
        m.button(ClaimMenuLayout.CLOSE, ic(p, "claim_close", item(Material.OAK_DOOR, msg(p, "menu.close"), List.of())), e -> p.closeInventory());
        m.open(p);
    }

    // ------------------------------------------------------------------ helpers

    private boolean armed(Player p, String what) {
        Pending x = pending.get(p.getUniqueId());
        return x != null && x.what().equals(what) && System.currentTimeMillis() - x.at() < CONFIRM_MS;
    }

    private void arm(Player p, String what) {
        pending.put(p.getUniqueId(), new Pending(what, System.currentTimeMillis()));
    }

    private void reopen(Player p) {
        open(p);
    }

    void forget(UUID player) {
        pending.remove(player);
    }

    /** Our drawn icon {@code dbsdw:<model>} for players with the survival pack; the vanilla item otherwise. */
    private static ItemStack ic(Player p, String model, ItemStack vanilla) {
        return SurvivalUi.get().icon(p, vanilla, model);
    }

    private static void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }

    private Component title(Player p, String background, Component text) {
        if (!SurvivalUi.get().hasPack(p)) {
            return text;
        }
        return Component.text()
                .append(Component.text(background).font(FONT).color(NamedTextColor.WHITE))
                .append(text.colorIfAbsent(TITLE_COLOR))
                .build();
    }

    private Component msg(Player p, String key, TagResolver... r) {
        return c.messages.get(p, key, r).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** A multi-line text: one lore line per line of the message. */
    private List<Component> lines(Player p, String key, TagResolver... r) {
        String raw = c.messages.raw(p, key);
        List<Component> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String line : raw.split("\n")) {
            out.add(MiniMessage.miniMessage().deserialize(line, r)
                    .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        return out;
    }

    private static String where(Set<ChunkKey> chunks) {
        Map<String, Integer> per = new java.util.TreeMap<>();
        chunks.forEach(k -> per.merge(OfferService.worldLabel(k.world()), 1, Integer::sum));
        StringBuilder sb = new StringBuilder();
        per.forEach((w, n) -> sb.append(sb.isEmpty() ? "" : ", ").append(n).append(" × ").append(w));
        return sb.isEmpty() ? "-" : sb.toString();
    }

    /**
     * The survival server's BoscoWorth plugin adds a "worth · via /ah" lore line to every item a
     * player sees, except items tagged {@code bazaar:act}. Menu buttons carry that tag with the
     * value {@code none}, which the bazaar's own click handler ignores.
     */
    static final NamespacedKey NO_WORTH = new NamespacedKey("bazaar", "act");

    static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(material);
        it.editMeta(meta -> {
            meta.displayName(name);
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.values());
            meta.getPersistentDataContainer().set(NO_WORTH, PersistentDataType.STRING, "none");
        });
        return it;
    }

    private static ItemStack amount(ItemStack it, int n) {
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private static ItemStack glow(ItemStack it) {
        it.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        return it;
    }
}
