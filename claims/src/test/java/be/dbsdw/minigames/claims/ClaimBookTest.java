package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import be.dbsdw.minigames.claims.ClaimBook.Result;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClaimBookTest {
    static final long H = 3_600_000L;
    static final long D = 24 * H;
    final UUID teamUuid = UUID.randomUUID();
    final OwnerId team = OwnerId.team(teamUuid);
    final OwnerId other = OwnerId.team(UUID.randomUUID());
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final ChunkKey c1 = new ChunkKey("world", 1, 1);
    final ChunkKey c2 = new ChunkKey("world", 1, 2);
    final ClaimBook book = new ClaimBook();

    @Test
    void claimSetsStatusAndChunks() {
        assertEquals(Status.UNCLAIMED, book.status(team));
        assertEquals(Result.OK, book.claim(team, List.of(c1, c2), 0));
        assertEquals(Status.CLAIMED, book.status(team));
        assertEquals(Set.of(c1, c2), book.chunks(team));
        assertEquals(team, book.ownerOf(c1));
        assertNull(book.ownerOf(new ChunkKey("world", 9, 9)));
    }

    @Test
    void releaseOneChunkKeepsTheRest() {
        book.claim(team, List.of(c1, c2), 0);
        assertEquals(Result.NOT_CLAIMED, book.releaseChunk(other, c1));
        assertEquals(Result.OK, book.releaseChunk(team, c1));
        assertNull(book.ownerOf(c1));
        assertEquals(Set.of(c2), book.chunks(team));
        assertEquals(Status.CLAIMED, book.status(team));
        // the last chunk is never given up this way: that is /claim unclaim, with its waiting times
        assertEquals(Result.LAST_CHUNK, book.releaseChunk(team, c2));
        assertEquals(team, book.ownerOf(c2));
        assertEquals(Result.NOT_CLAIMED, book.releaseChunk(team, c1));
    }

    @Test
    void chunkOfOtherOwnerIsTaken() {
        book.claim(other, List.of(c1), 0);
        assertEquals(Result.TAKEN, book.claim(team, List.of(c1, c2), 0));
        assertEquals(Status.UNCLAIMED, book.status(team));
        assertNull(book.ownerOf(c2));
    }

    @Test
    void raidCooldownBlocksClaimFor24h() {
        book.markRaid(team, alice, 0);
        assertEquals(Result.RAID_COOLDOWN, book.claim(team, List.of(c1), D - 1));
        assertEquals(D, book.raidBlockedUntil(team));
        assertEquals(Result.OK, book.claim(team, List.of(c1), D));
    }

    @Test
    void unclaimTooEarly() {
        book.claim(team, List.of(c1), 0);
        assertEquals(Result.TOO_EARLY, book.requestUnclaim(team, 7 * D - 1));
        assertEquals(Result.NOT_CLAIMED, book.requestUnclaim(other, 7 * D));
    }

    @Test
    void unclaimCountdownSurvivesReload() {
        book.claim(team, List.of(c1), 0);
        assertEquals(Result.OK, book.requestUnclaim(team, 7 * D));
        ClaimBook again = ClaimBook.fromJson(book.toJson());
        assertEquals(Status.UNCLAIMING, again.status(team));
        assertEquals(List.of(), again.tick(7 * D + 24 * H - 1));
        assertEquals(Status.UNCLAIMING, again.status(team));
        assertEquals(team, again.ownerOf(c1));
        assertEquals(List.of(team), again.tick(7 * D + 24 * H));
        assertEquals(Status.UNCLAIMED, again.status(team));
        assertTrue(again.chunks(team).isEmpty());
        assertNull(again.ownerOf(c1));
    }

    @Test
    void unclaimingCanBeCancelledButNotExtended() {
        book.claim(team, List.of(c1), 0);
        book.requestUnclaim(team, 7 * D);
        assertEquals(Result.UNCLAIMING, book.claim(team, List.of(c2), 7 * D + H));
        assertEquals(Result.OK, book.cancelUnclaim(team));
        assertEquals(Status.CLAIMED, book.status(team));
    }

    @Test
    void reclaimCooldown7Days() {
        book.claim(team, List.of(c1), 0);
        book.requestUnclaim(team, 7 * D);
        book.tick(8 * D);
        assertEquals(Result.RECLAIM_COOLDOWN, book.claim(team, List.of(c1), 15 * D - 1));
        assertEquals(Result.OK, book.claim(team, List.of(c1), 15 * D));
    }

    @Test
    void leaverStaysClaimed() {
        book.claim(team, List.of(c1), 5);
        book.leaveTeam(alice, team);
        OwnerId personal = OwnerId.player(alice);
        assertEquals(Status.CLAIMED, book.status(personal));
        assertEquals(Result.TOO_EARLY, book.requestUnclaim(personal, 7 * D));
        assertEquals(Result.OK, book.requestUnclaim(personal, 7 * D + 5));
        assertEquals(Set.of(c1), book.chunks(team));
    }

    @Test
    void leaverOfUnclaimingTeamKeepsCountdown() {
        book.claim(team, List.of(c1), 0);
        book.requestUnclaim(team, 7 * D);
        book.leaveTeam(alice, team);
        assertEquals(Status.UNCLAIMING, book.status(OwnerId.player(alice)));
        book.tick(8 * D);
        assertEquals(Status.UNCLAIMED, book.status(OwnerId.player(alice)));
    }

    @Test
    void claimedPlayerCantJoinUnclaimedTeam() {
        book.claim(OwnerId.player(alice), List.of(), 0);
        assertEquals(Result.STATUS_MISMATCH, book.joinTeam(alice, team, 0));
    }

    @Test
    void unclaimedJoinerMustAccept() {
        book.claim(team, List.of(c1), 0);
        assertEquals(Result.NEEDS_ACCEPT, book.joinTeam(bob, team, H));
        book.markRaid(OwnerId.player(bob), bob, H);
        assertEquals(Result.RAID_COOLDOWN, book.acceptJoin(bob, team, 2 * H));
        assertEquals(Result.OK, book.acceptJoin(bob, team, H + D));
    }

    @Test
    void raidMarkFollowsThePlayerIntoANewTeam() {
        book.claim(team, List.of(c1), 0);
        book.markRaid(other, bob, H);
        assertEquals(Result.RAID_COOLDOWN, book.acceptJoin(bob, team, 2 * H));
    }

    @Test
    void claimedSoloJoiningClaimedTeamMergesChunks() {
        book.claim(team, List.of(c1), 0);
        book.claim(OwnerId.player(alice), List.of(c2), 0);
        assertEquals(Result.OK, book.joinTeam(alice, team, H));
        assertEquals(Set.of(c1, c2), book.chunks(team));
        assertEquals(Status.UNCLAIMED, book.status(OwnerId.player(alice)));
    }

    @Test
    void newTeamOfClaimedPlayerIsClaimed() {
        book.claim(OwnerId.player(alice), List.of(c2), 3);
        book.createTeam(alice, team);
        assertEquals(Status.CLAIMED, book.status(team));
        assertEquals(team, book.ownerOf(c2));
        assertEquals(Result.TOO_EARLY, book.requestUnclaim(team, 7 * D + 2));
    }

    @Test
    void disbandMovesChunksToLeader() {
        book.claim(team, List.of(c1, c2), 0);
        book.disband(team, alice, List.of(alice, bob));
        assertEquals(Set.of(c1, c2), book.chunks(OwnerId.player(alice)));
        assertEquals(Status.CLAIMED, book.status(OwnerId.player(bob)));
        assertEquals(Status.UNCLAIMED, book.status(team));
        assertTrue(book.chunks(team).isEmpty());
    }

    @Test
    void offersExpireAfter7Days() {
        book.addOffer("o1", team, List.of(c1), false, 0);
        assertEquals(1, book.offers(team, 7 * D - 1).size());
        assertEquals(0, book.offers(team, 7 * D).size());
        assertNull(book.takeOffer("o1"));
    }

    @Test
    void offerFollowsTeamRename() {
        book.addOffer("o2", team, List.of(c1, c2), true, 0);
        // a rename changes BetterTeams' display name only; the team UUID (and so the owner id) stays
        assertEquals("o2", book.offers(OwnerId.team(teamUuid), 1).getFirst().id());
        assertEquals(List.of(c1, c2), book.takeOffer("o2").chunks());
    }

    @Test
    void offersSurviveReload() {
        book.addOffer("o3", team, List.of(c1), true, 10);
        ClaimBook again = ClaimBook.fromJson(book.toJson());
        var offer = again.offers(team, 11).getFirst();
        assertEquals(true, offer.expansion());
        assertEquals(10, offer.createdAt());
    }

    @Test
    void adminStatusUnclaimedFreesChunksWithoutCooldown() {
        book.claim(team, List.of(c1), 0);
        book.adminStatus(team, Status.UNCLAIMED, H);
        assertNull(book.ownerOf(c1));
        assertEquals(Result.OK, book.claim(team, List.of(c1), 2 * H));
    }

    @Test
    void removeChunk() {
        book.claim(team, List.of(c1, c2), 0);
        assertEquals(team, book.removeChunk(c1));
        assertEquals(Set.of(c2), book.chunks(team));
        assertEquals(Status.CLAIMED, book.status(team));
    }

    @Test
    void tutorialFlag() {
        assertEquals(false, book.tutorialSeen(team));
        book.setTutorialSeen(team);
        assertEquals(true, ClaimBook.fromJson(book.toJson()).tutorialSeen(team));
    }
    @Test
    void protectedBasesPerOwnerSurviveSaving() {
        ChunkKey c3 = new ChunkKey("world_nether", 0, 0);
        book.addBase("d1", team, List.of(c1, c2));
        book.addBase("d2", team, List.of(c3));
        book.addBase("x", other, List.of(new ChunkKey("world", 5, 5)));
        assertEquals(Set.of(c1, c2, c3), book.baseChunks(team));
        ClaimBook copy = ClaimBook.fromJson(book.toJson());
        assertEquals(Set.of(c1, c2, c3), copy.baseChunks(team));
        assertEquals(Set.of(new ChunkKey("world", 5, 5)), copy.baseChunks(other));
        assertEquals(Set.of(), copy.baseChunks(OwnerId.player(bob)));
    }

    @Test
    void protectedBaseIsReplacedByIdAndRemovedWithoutChunks() {
        book.addBase("d1", team, List.of(c1, c2));
        book.addBase("d1", team, List.of(c2));
        assertEquals(Set.of(c2), book.baseChunks(team));
        book.addBase("d1", team, List.of());
        assertEquals(Set.of(), book.baseChunks(team));
        assertEquals(Set.of(), ClaimBook.fromJson(book.toJson()).baseChunks(team));
    }

    @Test
    void introIsSeenOncePerPlayerAndSurvivesSaving() {
        assertEquals(false, book.introSeen(alice));
        assertTrue(book.markIntro(alice));
        assertEquals(false, book.markIntro(alice));
        ClaimBook copy = ClaimBook.fromJson(book.toJson());
        assertTrue(copy.introSeen(alice));
        assertEquals(false, copy.introSeen(bob));
    }
}
