# Minigames players in the survival TAB list

Approved by the owner on 2026-12-02 ("Make it").

**Why:** survival players should see who is on the minigames server. There is no proxy, so the TAB plugin's
global player list cannot be used.

**What:** survival only (one way). Below the survival players the TAB list shows each minigames player with their
skin and a `[Minigames]` tag. Bots (`PaintBot`, `PaintBot2`) and vanished players are left out.

**How**
- MinigameCore serves `<pack.public-url>/players`. The pack port is public, so a request needs a timestamp and
  an HMAC made with the shared `ticket-secret`; anything else gets 403.
- DbsdwBridge polls it every 5 s (`tab-list.url`; server 4 has no `queue-notify.status-url`) and sends player-info packets
  through packetevents. Three failed polls in a row clear the entries.
- The entries carry the player's real UUID, so an entry is removed as soon as that player logs in on survival,
  and is never removed while they are online there (that would drop their real entry).
- Entries are in spectator mode: the TAB plugin's health column would otherwise show 0 for them.

**Approaches:** player-info packets (picked: real entries with heads); names in the TAB footer (simple, no heads,
messy with many players); a Velocity proxy (replaces the whole transfer setup).

**Non-goals:** survival players in the minigames list; the live server before the cutover.
