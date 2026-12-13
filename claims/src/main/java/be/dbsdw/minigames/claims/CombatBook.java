package be.dbsdw.minigames.claims;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Fights between owners (teams, or players without a team). A fight starts only when both sides have hit each other
 * within the window ("if someone hits you and you hit back you are in combat") and lasts {@code window} after the
 * last hit between them. A claimed owner may hit an owner that hit it within the window, or one it is fighting.
 * In memory only: a restart ends every fight, so no base stays open by accident.
 */
public final class CombatBook {
    private static final class Pair {
        long lastAB = Long.MIN_VALUE;
        long lastBA = Long.MIN_VALUE;
        long until = Long.MIN_VALUE;
    }

    private final long window;
    /** Keyed by the two owner ids in sorted order: a is the smaller. */
    private final Map<String, Pair> pairs = new HashMap<>();
    private final Map<String, OwnerId[]> sides = new HashMap<>();
    private long lastPrune;

    public CombatBook(long windowMillis) {
        this.window = windowMillis;
    }

    private static String key(OwnerId x, OwnerId y) {
        return x.id().compareTo(y.id()) < 0 ? x.id() + "|" + y.id() : y.id() + "|" + x.id();
    }

    private static boolean first(OwnerId x, OwnerId y) {
        return x.id().compareTo(y.id()) < 0;
    }

    /** {@code attacker} hit {@code victim} (the listener only calls this for hits it allowed). */
    public synchronized void hit(OwnerId attacker, OwnerId victim, long now) {
        if (attacker.equals(victim)) {
            return;
        }
        prune(now);
        String k = key(attacker, victim);
        Pair p = pairs.computeIfAbsent(k, x -> new Pair());
        sides.putIfAbsent(k, first(attacker, victim) ? new OwnerId[] {attacker, victim} : new OwnerId[] {victim, attacker});
        long otherWay = first(attacker, victim) ? p.lastBA : p.lastAB;
        boolean active = now < p.until;
        if (active || (otherWay != Long.MIN_VALUE && now - otherWay <= window)) {
            p.until = now + window;
        }
        if (first(attacker, victim)) {
            p.lastAB = now;
        } else {
            p.lastBA = now;
        }
    }

    public synchronized boolean inCombat(OwnerId x, OwnerId y, long now) {
        Pair p = pairs.get(key(x, y));
        return p != null && now < p.until;
    }

    public synchronized boolean mayHit(OwnerId attacker, Status attackerStatus, OwnerId victim, long now) {
        if (!attackerStatus.bound()) {
            return true;
        }
        Pair p = pairs.get(key(attacker, victim));
        if (p == null) {
            return false;
        }
        if (now < p.until) {
            return true;
        }
        long hitByVictim = first(attacker, victim) ? p.lastBA : p.lastAB;
        return hitByVictim != Long.MIN_VALUE && now - hitByVictim <= window;
    }

    public synchronized Set<OwnerId> enemiesOf(OwnerId owner, long now) {
        Set<OwnerId> out = new HashSet<>();
        pairs.forEach((k, p) -> {
            if (now < p.until) {
                OwnerId[] s = sides.get(k);
                if (s[0].equals(owner)) {
                    out.add(s[1]);
                } else if (s[1].equals(owner)) {
                    out.add(s[0]);
                }
            }
        });
        return out;
    }

    public synchronized boolean anyCombat(OwnerId owner, long now) {
        return !enemiesOf(owner, now).isEmpty();
    }

    /** Milliseconds until the owner's last fight ends (0 when none). */
    public synchronized long combatLeft(OwnerId owner, long now) {
        long best = 0;
        for (Map.Entry<String, Pair> e : pairs.entrySet()) {
            OwnerId[] s = sides.get(e.getKey());
            if ((s[0].equals(owner) || s[1].equals(owner)) && now < e.getValue().until) {
                best = Math.max(best, e.getValue().until - now);
            }
        }
        return best;
    }

    /** A player of this owner died: all of its fights end (killing the owner never keeps a base open). */
    public synchronized void died(OwnerId owner) {
        clear(owner);
    }

    /** Ends every fight and every pending hit-back of the owner. */
    public synchronized void clear(OwnerId owner) {
        Iterator<Map.Entry<String, OwnerId[]>> it = sides.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, OwnerId[]> e = it.next();
            if (e.getValue()[0].equals(owner) || e.getValue()[1].equals(owner)) {
                pairs.remove(e.getKey());
                it.remove();
            }
        }
    }

    private void prune(long now) {
        if (now - lastPrune < 10_000) {
            return;
        }
        lastPrune = now;
        Iterator<Map.Entry<String, Pair>> it = pairs.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Pair> e = it.next();
            Pair p = e.getValue();
            long last = Math.max(p.until, Math.max(p.lastAB, p.lastBA) + window);
            if (now > last) {
                it.remove();
                sides.remove(e.getKey());
            }
        }
    }
}
