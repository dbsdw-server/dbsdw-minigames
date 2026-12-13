package be.dbsdw.minigames.tips;

import be.dbsdw.minigames.tips.Tip.Kind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every survival tip, in the order {@code /tips} shows them; ladder tips come in this order too. */
public final class Tips {
    public static final List<Tip> ALL = List.of(
            new Tip("student", Kind.LADDER, "KNOWLEDGE_BOOK", List.of(), null),
            new Tip("sethome", Kind.MOMENT, "RED_BED", List.of("sethome", "createhome"), "sethome"),
            new Tip("home", Kind.MOMENT, "OAK_DOOR", List.of("home", "homes"), "home"),
            new Tip("back", Kind.MOMENT, "RECOVERY_COMPASS", List.of("back", "return"), "back"),
            new Tip("tpa", Kind.MOMENT, "ENDER_PEARL", List.of("tpa", "tpahere", "tpaccept", "call"), "tpa"),
            new Tip("shop", Kind.MOMENT, "EMERALD", List.of("shop", "winkel", "bazaar", "markt"), "shop"),
            new Tip("sell", Kind.MOMENT, "GOLD_INGOT", List.of("sell", "verkoop", "sellgui"), "sell"),
            new Tip("worth", Kind.MOMENT, "NAME_TAG", List.of("worth", "waarde", "worthtoggle", "waardetoggle", "worthlore"), "worth"),
            new Tip("ah", Kind.MOMENT, "BELL", List.of("ah", "auction", "auctionhouse", "veiling", "veilinghuis"), "ah"),
            new Tip("order", Kind.LADDER, "WRITABLE_BOOK", List.of("order", "orders", "bestelling"), "order"),
            new Tip("bounty", Kind.MOMENT, "IRON_SWORD", List.of("bounty", "bounties", "premie"), "bounty"),
            new Tip("daily", Kind.MOMENT, "CLOCK", List.of(), "quests"),
            new Tip("track", Kind.MOMENT, "COMPASS", List.of(), "quests"),
            new Tip("profile", Kind.MOMENT, "PLAYER_HEAD", List.of("profile", "progress"), "profile"),
            new Tip("team", Kind.LADDER, "WHITE_BANNER", List.of("team create", "team join", "team accept"), "team"),
            new Tip("claim", Kind.LADDER, "SHIELD", List.of("claim", "claims"), "claim"),
            new Tip("chunkloader", Kind.LADDER, "LODESTONE", List.of("chunkloader", "chunkloaders", "cl"), "chunkloader"),
            new Tip("stats", Kind.LADDER, "BOOK", List.of("stats", "statistieken"), "stats"),
            new Tip("voice", Kind.LADDER, "NOTE_BLOCK", List.of(), null),
            new Tip("king", Kind.LADDER, "GOLDEN_HELMET", List.of(), null),
            new Tip("museum", Kind.LADDER, "ITEM_FRAME", List.of(), null),
            new Tip("language", Kind.MOMENT, "FILLED_MAP", List.of("language", "taal"), "language"),
            new Tip("name", Kind.LADDER, "PAPER", List.of(), null));

    /** Tips with a picture card from DbsdwClaims' font ({@link Cards#claimCard}): tip id -> card. */
    public static final Map<String, Integer> CLAIM_CARDS = Map.of("claim", 1);

    private static final Map<String, Tip> BY_ID = new LinkedHashMap<>();

    static {
        for (Tip tip : ALL) {
            if (BY_ID.put(tip.id(), tip) != null) {
                throw new IllegalStateException("duplicate tip " + tip.id());
            }
        }
    }

    private Tips() {}

    /** The tip with this id, or null. */
    public static Tip get(String id) {
        return BY_ID.get(id);
    }
}
