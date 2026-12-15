package be.dbsdw.minigames.claims;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every owner's claim status, chunks, dates and open offers, plus raid marks. The rules of the spec live here, free of
 * Bukkit: every mutator takes the time, so tests drive the clock. Mutators are synchronized; {@link #ownerOf} is
 * lock-free because protection events ask it constantly from every region thread.
 */
public final class ClaimBook {
    static final long HOUR = 3_600_000L;
    static final long DAY = 24 * HOUR;
    /** Earliest unclaim after claiming. */
    static final long UNCLAIM_AFTER = 7 * DAY;
    /** Protection still runs this long after an unclaim request. */
    static final long UNCLAIM_DELAY = 24 * HOUR;
    /** No new claim this long after protection ended. */
    static final long RECLAIM_AFTER = 7 * DAY;
    /** No claim this long after a raid. */
    static final long RAID_COOLDOWN = 24 * HOUR;
    /** Offers nobody answered are dropped after this. */
    static final long OFFER_LIFETIME = 7 * DAY;

    public enum Result { OK, RAID_COOLDOWN, RECLAIM_COOLDOWN, TAKEN, TOO_EARLY, STATUS_MISMATCH, NEEDS_ACCEPT, NOT_CLAIMED, UNCLAIMING, LAST_CHUNK }

    public record Offer(String id, OwnerId owner, List<ChunkKey> chunks, boolean expansion, long createdAt) {
        public Offer {
            chunks = List.copyOf(chunks);
        }
    }

    private static final class Rec {
        Status status = Status.UNCLAIMED;
        long claimedAt;
        long endsAt;
        long endedAt;
        long raidAt = Long.MIN_VALUE;
        boolean tutorialSeen;
        final Set<ChunkKey> chunks = new LinkedHashSet<>();

        boolean empty() {
            return status == Status.UNCLAIMED && endedAt == 0 && raidAt == Long.MIN_VALUE && !tutorialSeen && chunks.isEmpty();
        }
    }

    private final Map<OwnerId, Rec> owners = new HashMap<>();
    private final ConcurrentHashMap<ChunkKey, OwnerId> chunkOwners = new ConcurrentHashMap<>();
    private final Map<UUID, Long> playerRaids = new HashMap<>();
    private final Map<String, Offer> offers = new LinkedHashMap<>();
    private final Map<String, Base> bases = new LinkedHashMap<>();
    /** Players who saw the claim explanation (it opens by itself on their first /claim). */
    private final Set<UUID> introSeen = new LinkedHashSet<>();

    // ------------------------------------------------------------------ reads

    /** The owner of a chunk, or null. Lock-free. */
    public OwnerId ownerOf(ChunkKey chunk) {
        return chunkOwners.get(chunk);
    }

    public synchronized Status status(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null ? Status.UNCLAIMED : r.status;
    }

    public synchronized Set<ChunkKey> chunks(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null ? Set.of() : Set.copyOf(r.chunks);
    }

    public synchronized long claimedAt(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null ? 0 : r.claimedAt;
    }

    /** When an unclaim countdown ends (0 when none runs). */
    public synchronized long endsAt(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null || r.status != Status.UNCLAIMING ? 0 : r.endsAt;
    }

    /** Until when the owner may not (re)claim because protection ended (0 when free). */
    public synchronized long reclaimBlockedUntil(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null || r.endedAt == 0 ? 0 : r.endedAt + RECLAIM_AFTER;
    }

    /** Until when the owner may not claim because of a raid (0 when never raided). */
    public synchronized long raidBlockedUntil(OwnerId owner) {
        Rec r = owners.get(owner);
        return r == null || r.raidAt == Long.MIN_VALUE ? 0 : r.raidAt + RAID_COOLDOWN;
    }

    public synchronized long playerRaidBlockedUntil(UUID player) {
        Long at = playerRaids.get(player);
        return at == null ? 0 : at + RAID_COOLDOWN;
    }

    /** All owners that are Claimed or Unclaiming (for the decider state push). */
    public synchronized Map<OwnerId, Status> boundOwners() {
        Map<OwnerId, Status> out = new LinkedHashMap<>();
        owners.forEach((id, r) -> {
            if (r.status.bound()) {
                out.put(id, r.status);
            }
        });
        return out;
    }

    public synchronized boolean tutorialSeen(OwnerId owner) {
        Rec r = owners.get(owner);
        return r != null && r.tutorialSeen;
    }

    public synchronized void setTutorialSeen(OwnerId owner) {
        rec(owner).tutorialSeen = true;
    }

    public synchronized boolean introSeen(UUID player) {
        return introSeen.contains(player);
    }

    /** Marks the explanation as seen; true when this is the first time. */
    public synchronized boolean markIntro(UUID player) {
        return introSeen.add(player);
    }

    // ------------------------------------------------------------------ claiming

    /** Claim chunks (none = status only). Becoming Claimed checks the raid and re-claim cooldowns. */
    public synchronized Result claim(OwnerId owner, Collection<ChunkKey> chunks, long now) {
        Rec r = owners.get(owner);
        Status status = r == null ? Status.UNCLAIMED : r.status;
        if (status == Status.UNCLAIMING) {
            return Result.UNCLAIMING;
        }
        if (status == Status.UNCLAIMED) {
            if (r != null && r.raidAt != Long.MIN_VALUE && now < r.raidAt + RAID_COOLDOWN) {
                return Result.RAID_COOLDOWN;
            }
            if (r != null && r.endedAt != 0 && now < r.endedAt + RECLAIM_AFTER) {
                return Result.RECLAIM_COOLDOWN;
            }
        }
        for (ChunkKey c : chunks) {
            OwnerId o = chunkOwners.get(c);
            if (o != null && !o.equals(owner)) {
                return Result.TAKEN;
            }
        }
        r = rec(owner);
        if (r.status == Status.UNCLAIMED) {
            r.status = Status.CLAIMED;
            r.claimedAt = now;
            r.endedAt = 0;
        }
        for (ChunkKey c : chunks) {
            r.chunks.add(c);
            chunkOwners.put(c, owner);
        }
        return Result.OK;
    }

    /** Staff: give chunks without any check except that another owner holds them. */
    public synchronized Result forceClaim(OwnerId owner, Collection<ChunkKey> chunks, long now) {
        for (ChunkKey c : chunks) {
            OwnerId o = chunkOwners.get(c);
            if (o != null && !o.equals(owner)) {
                return Result.TAKEN;
            }
        }
        Rec r = rec(owner);
        if (r.status == Status.UNCLAIMED) {
            r.status = Status.CLAIMED;
            r.claimedAt = now;
            r.endedAt = 0;
        }
        for (ChunkKey c : chunks) {
            r.chunks.add(c);
            chunkOwners.put(c, owner);
        }
        return Result.OK;
    }

    /**
     * The owner gives up one chunk of their claim. The last chunk cannot go this way: ending a claim is
     * {@link #requestUnclaim}, with its 7 days and 24 hours.
     */
    public synchronized Result releaseChunk(OwnerId owner, ChunkKey chunk) {
        Rec r = owners.get(owner);
        if (r == null || !owner.equals(chunkOwners.get(chunk))) {
            return Result.NOT_CLAIMED;
        }
        if (r.chunks.size() <= 1) {
            return Result.LAST_CHUNK;
        }
        chunkOwners.remove(chunk);
        r.chunks.remove(chunk);
        return Result.OK;
    }

    /** Staff: drop one chunk from whoever owns it; returns the former owner or null. */
    public synchronized OwnerId removeChunk(ChunkKey chunk) {
        OwnerId o = chunkOwners.remove(chunk);
        if (o != null) {
            Rec r = owners.get(o);
            if (r != null) {
                r.chunks.remove(chunk);
            }
        }
        return o;
    }

    /** Staff: set a status directly. Unclaimed frees all chunks and leaves no cooldown. */
    public synchronized void adminStatus(OwnerId owner, Status status, long now) {
        Rec r = rec(owner);
        if (status == Status.UNCLAIMED) {
            r.chunks.forEach(chunkOwners::remove);
            r.chunks.clear();
            r.status = Status.UNCLAIMED;
            r.endedAt = 0;
            r.endsAt = 0;
        } else if (status == Status.CLAIMED) {
            if (r.status == Status.UNCLAIMED) {
                r.claimedAt = now;
            }
            r.status = Status.CLAIMED;
            r.endsAt = 0;
            r.endedAt = 0;
        } else {
            r.status = Status.UNCLAIMING;
            r.endsAt = now + UNCLAIM_DELAY;
        }
        r.raidAt = Long.MIN_VALUE;
        prune(owner);
    }

    public synchronized Result requestUnclaim(OwnerId owner, long now) {
        Rec r = owners.get(owner);
        if (r == null || r.status != Status.CLAIMED) {
            return r != null && r.status == Status.UNCLAIMING ? Result.UNCLAIMING : Result.NOT_CLAIMED;
        }
        if (now < r.claimedAt + UNCLAIM_AFTER) {
            return Result.TOO_EARLY;
        }
        r.status = Status.UNCLAIMING;
        r.endsAt = now + UNCLAIM_DELAY;
        return Result.OK;
    }

    public synchronized Result cancelUnclaim(OwnerId owner) {
        Rec r = owners.get(owner);
        if (r == null || r.status != Status.UNCLAIMING) {
            return Result.NOT_CLAIMED;
        }
        r.status = Status.CLAIMED;
        r.endsAt = 0;
        return Result.OK;
    }

    /** Finishes due unclaims; returns the owners whose protection just ended. */
    public synchronized List<OwnerId> tick(long now) {
        List<OwnerId> done = new ArrayList<>();
        owners.forEach((id, r) -> {
            if (r.status == Status.UNCLAIMING && now >= r.endsAt) {
                r.chunks.forEach(chunkOwners::remove);
                r.chunks.clear();
                r.status = Status.UNCLAIMED;
                r.endedAt = now;
                r.endsAt = 0;
                done.add(id);
            }
        });
        offers.values().removeIf(o -> now >= o.createdAt() + OFFER_LIFETIME);
        return done;
    }

    // ------------------------------------------------------------------ raids

    /** An unclaimed owner (through one of its players) raided: no claim for 24 h, also for that player elsewhere. */
    public synchronized void markRaid(OwnerId owner, UUID player, long now) {
        rec(owner).raidAt = now;
        playerRaids.put(player, now);
    }

    // ------------------------------------------------------------------ teams

    /**
     * Whether a player may join a team, without changing anything (BetterTeams' pre-join event; it may still be
     * cancelled after us). {@code accepted}: the player clicked "become Claimed" for this team.
     */
    public synchronized Result checkJoin(UUID player, OwnerId team, boolean accepted, long now) {
        OwnerId personal = OwnerId.player(player);
        Status p = status(personal);
        Status t = status(team);
        if (p.bound() && !t.bound()) {
            return Result.STATUS_MISMATCH;
        }
        if (!p.bound() && t.bound()) {
            if (!accepted) {
                return Result.NEEDS_ACCEPT;
            }
            Long raid = playerRaids.get(player);
            if (raid != null && now < raid + RAID_COOLDOWN) {
                return Result.RAID_COOLDOWN;
            }
            Rec r = owners.get(personal);
            if (r != null && r.raidAt != Long.MIN_VALUE && now < r.raidAt + RAID_COOLDOWN) {
                return Result.RAID_COOLDOWN;
            }
            if (r != null && r.endedAt != 0 && now < r.endedAt + RECLAIM_AFTER) {
                return Result.RECLAIM_COOLDOWN;
            }
        }
        return Result.OK;
    }

    /** The join happened: a claimed player's own status and chunks move into the team. */
    public synchronized void applyJoin(UUID player, OwnerId team) {
        OwnerId personal = OwnerId.player(player);
        if (status(personal).bound()) {
            mergeInto(personal, team);
        }
    }

    /** A player asks to join a team (check and apply in one step). */
    public synchronized Result joinTeam(UUID player, OwnerId team, long now) {
        Result r = checkJoin(player, team, false, now);
        if (r == Result.OK) {
            applyJoin(player, team);
        }
        return r;
    }

    /** An unclaimed player accepted becoming Claimed by joining a claimed team. */
    public synchronized Result acceptJoin(UUID player, OwnerId team, long now) {
        Result r = checkJoin(player, team, true, now);
        if (r == Result.OK) {
            applyJoin(player, team);
        }
        return r;
    }

    /** A player left (or was kicked from) a team: they keep the team's status personally. */
    public synchronized void leaveTeam(UUID player, OwnerId team) {
        Rec t = owners.get(team);
        if (t == null || !t.status.bound()) {
            return;
        }
        Rec p = rec(OwnerId.player(player));
        p.status = t.status;
        p.claimedAt = t.claimedAt;
        p.endsAt = t.endsAt;
        p.endedAt = 0;
    }

    /** A team was created by a player: a claimed creator brings status and chunks along. */
    public synchronized void createTeam(UUID creator, OwnerId team) {
        OwnerId personal = OwnerId.player(creator);
        if (status(personal).bound()) {
            mergeInto(personal, team);
        }
    }

    /** A team was disbanded: the leader keeps the chunks, every member keeps the status. */
    public synchronized void disband(OwnerId team, UUID leader, Collection<UUID> members) {
        Rec t = owners.get(team);
        if (t == null) {
            return;
        }
        if (t.status.bound()) {
            for (UUID m : members) {
                leaveTeam(m, team);
            }
            leaveTeam(leader, team);
            Rec l = rec(OwnerId.player(leader));
            OwnerId lid = OwnerId.player(leader);
            for (ChunkKey c : t.chunks) {
                l.chunks.add(c);
                chunkOwners.put(c, lid);
            }
            l.tutorialSeen |= t.tutorialSeen;
        }
        owners.remove(team);
        offers.values().removeIf(o -> o.owner().equals(team));
    }

    private void mergeInto(OwnerId from, OwnerId into) {
        Rec f = owners.remove(from);
        if (f == null) {
            return;
        }
        Rec t = rec(into);
        if (!t.status.bound()) {
            t.status = f.status;
            t.claimedAt = f.claimedAt;
            t.endsAt = f.endsAt;
            t.endedAt = 0;
        }
        for (ChunkKey c : f.chunks) {
            t.chunks.add(c);
            chunkOwners.put(c, into);
        }
        t.tutorialSeen |= f.tutorialSeen;
    }

    // ------------------------------------------------------------------ offers

    public synchronized Offer addOffer(String id, OwnerId owner, List<ChunkKey> chunks, boolean expansion, long now) {
        Offer o = new Offer(id, owner, chunks, expansion, now);
        offers.put(id, o);
        return o;
    }

    public synchronized List<Offer> offers(OwnerId owner, long now) {
        offers.values().removeIf(o -> now >= o.createdAt() + OFFER_LIFETIME);
        List<Offer> out = new ArrayList<>();
        for (Offer o : offers.values()) {
            if (o.owner().equals(owner)) {
                out.add(o);
            }
        }
        return out;
    }

    public synchronized Offer offer(String id) {
        return offers.get(id);
    }

    public synchronized Offer takeOffer(String id) {
        return offers.remove(id);
    }

    // ------------------------------------------------------------------ protected bases

    /** A base of a player (or team) that did not claim, confirmed by staff: claimed players may not raid it. */
    public record Base(String id, OwnerId owner, List<ChunkKey> chunks) {
        public Base {
            chunks = List.copyOf(chunks);
        }
    }

    /** Sets a base by its detection id (staff added or took off chunks); no chunks removes it (staff reopened it). */
    public synchronized void addBase(String id, OwnerId owner, List<ChunkKey> chunks) {
        if (chunks.isEmpty()) {
            bases.remove(id);
        } else {
            bases.put(id, new Base(id, owner, chunks));
        }
    }

    /** The chunks of the owner's protected bases. */
    public synchronized Set<ChunkKey> baseChunks(OwnerId owner) {
        Set<ChunkKey> out = new LinkedHashSet<>();
        for (Base b : bases.values()) {
            if (b.owner().equals(owner)) {
                out.addAll(b.chunks());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ storage

    private Rec rec(OwnerId owner) {
        return owners.computeIfAbsent(owner, k -> new Rec());
    }

    private void prune(OwnerId owner) {
        Rec r = owners.get(owner);
        if (r != null && r.empty()) {
            owners.remove(owner);
        }
    }

    public synchronized JsonObject toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        JsonObject os = new JsonObject();
        owners.forEach((id, r) -> {
            JsonObject o = new JsonObject();
            o.addProperty("status", r.status.name());
            o.addProperty("claimedAt", r.claimedAt);
            o.addProperty("endsAt", r.endsAt);
            o.addProperty("endedAt", r.endedAt);
            if (r.raidAt != Long.MIN_VALUE) {
                o.addProperty("raidAt", r.raidAt);
            }
            o.addProperty("tutorialSeen", r.tutorialSeen);
            JsonArray cs = new JsonArray();
            r.chunks.forEach(c -> cs.add(c.encode()));
            o.add("chunks", cs);
            os.add(id.id(), o);
        });
        root.add("owners", os);
        JsonObject raids = new JsonObject();
        playerRaids.forEach((p, at) -> raids.addProperty(p.toString(), at));
        root.add("playerRaids", raids);
        JsonArray of = new JsonArray();
        for (Offer o : offers.values()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", o.id());
            j.addProperty("owner", o.owner().id());
            j.addProperty("expansion", o.expansion());
            j.addProperty("createdAt", o.createdAt());
            JsonArray cs = new JsonArray();
            o.chunks().forEach(c -> cs.add(c.encode()));
            j.add("chunks", cs);
            of.add(j);
        }
        root.add("offers", of);
        JsonArray bs = new JsonArray();
        for (Base b : bases.values()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", b.id());
            j.addProperty("owner", b.owner().id());
            JsonArray cs = new JsonArray();
            b.chunks().forEach(c -> cs.add(c.encode()));
            j.add("chunks", cs);
            bs.add(j);
        }
        root.add("bases", bs);
        JsonArray intro = new JsonArray();
        introSeen.forEach(u -> intro.add(u.toString()));
        root.add("introSeen", intro);
        return root;
    }

    public static ClaimBook fromJson(JsonObject root) {
        ClaimBook b = new ClaimBook();
        JsonObject os = root.has("owners") ? root.getAsJsonObject("owners") : new JsonObject();
        for (Map.Entry<String, JsonElement> e : os.entrySet()) {
            OwnerId id = OwnerId.parse(e.getKey());
            JsonObject o = e.getValue().getAsJsonObject();
            Rec r = b.rec(id);
            r.status = Status.valueOf(o.get("status").getAsString());
            r.claimedAt = o.get("claimedAt").getAsLong();
            r.endsAt = o.get("endsAt").getAsLong();
            r.endedAt = o.get("endedAt").getAsLong();
            r.raidAt = o.has("raidAt") ? o.get("raidAt").getAsLong() : Long.MIN_VALUE;
            r.tutorialSeen = o.has("tutorialSeen") && o.get("tutorialSeen").getAsBoolean();
            for (JsonElement c : o.getAsJsonArray("chunks")) {
                ChunkKey k = ChunkKey.decode(c.getAsString());
                r.chunks.add(k);
                b.chunkOwners.put(k, id);
            }
        }
        if (root.has("playerRaids")) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("playerRaids").entrySet()) {
                b.playerRaids.put(UUID.fromString(e.getKey()), e.getValue().getAsLong());
            }
        }
        if (root.has("offers")) {
            for (JsonElement el : root.getAsJsonArray("offers")) {
                JsonObject j = el.getAsJsonObject();
                List<ChunkKey> cs = new ArrayList<>();
                j.getAsJsonArray("chunks").forEach(c -> cs.add(ChunkKey.decode(c.getAsString())));
                b.offers.put(j.get("id").getAsString(), new Offer(j.get("id").getAsString(),
                        OwnerId.parse(j.get("owner").getAsString()), cs, j.get("expansion").getAsBoolean(),
                        j.get("createdAt").getAsLong()));
            }
        }
        if (root.has("bases")) {
            for (JsonElement el : root.getAsJsonArray("bases")) {
                JsonObject j = el.getAsJsonObject();
                List<ChunkKey> cs = new ArrayList<>();
                j.getAsJsonArray("chunks").forEach(c -> cs.add(ChunkKey.decode(c.getAsString())));
                b.addBase(j.get("id").getAsString(), OwnerId.parse(j.get("owner").getAsString()), cs);
            }
        }
        if (root.has("introSeen")) {
            for (JsonElement e : root.getAsJsonArray("introSeen")) {
                b.introSeen.add(UUID.fromString(e.getAsString()));
            }
        }
        return b;
    }
}
