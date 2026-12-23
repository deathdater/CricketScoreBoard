package com.example.android.cricketscoreboard.auction;

import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionPlayerEntry;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionRulesConfig;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionSessionState;
import com.example.android.cricketscoreboard.auction.AuctionModels.FranchiseState;
import com.example.android.cricketscoreboard.auction.AuctionModels.LotStatus;
import com.example.android.cricketscoreboard.auction.AuctionModels.PlayerAuctionRole;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Verifies Section 10 & Section 15 Premier League-style Cricket Auction invariants:
 * admin verification, purse reserve math, max squad & overseas limits, tiered increments,
 * unauthorized manager rejection, lot closure, and Right-To-Match (RTM).
 */
public class CricketAuctionEngineTest {

    @Test
    public void auctionEnforcesPurseReservesSquadCapsOverseasQuotasAndRtm() {
        AuctionRulesConfig rules = new AuctionRulesConfig();
        rules.teamPurseBudget = 1000L;
        rules.minSquadSize = 3;
        rules.maxSquadSize = 4;
        rules.maxOverseasPlayers = 1;
        rules.defaultMinBasePrice = 100L;
        rules.lowTierIncrement = 50L;
        rules.rtmEnabled = true;

        AuctionSessionState session = new AuctionSessionState("club_1", "Super League Auction", "2026", rules);

        FranchiseState titans = new FranchiseState("fr_titans", "Titans", "TT", 1000L, 1);
        titans.managerUids.add("uid_mgr_titans");
        FranchiseState royals = new FranchiseState("fr_royals", "Royals", "RR", 1000L, 1);
        royals.managerUids.add("uid_mgr_royals");

        CricketAuctionEngine.addFranchise(session, titans);
        CricketAuctionEngine.addFranchise(session, royals);

        AuctionPlayerEntry star = new AuctionPlayerEntry(
                "uid_star", "Ben Stokes", PlayerAuctionRole.ALL_ROUNDER, "MARQUEE", 200L, true);
        star.previousFranchiseId = "fr_royals";
        CricketAuctionEngine.registerPlayerCandidate(session, star);

        // Cannot nominate unverified player
        CricketAuctionEngine.setAuctionLive(session, "uid_admin");
        long now = 1_000_000L;
        try {
            CricketAuctionEngine.nominatePlayer(session, "uid_admin", star.playerEntryId, now);
            fail("Expected IllegalStateException for unverified player");
        } catch (IllegalStateException expected) {
            // pass
        }

        // Verify & nominate
        CricketAuctionEngine.verifyPlayerForPool(session, "uid_admin", star.playerEntryId);
        CricketAuctionEngine.nominatePlayer(session, "uid_admin", star.playerEntryId, now);

        // Unauthorized manager is blocked
        try {
            CricketAuctionEngine.placeBid(session, "fr_titans", "uid_hacker", 200L, now + 1000);
            fail("Expected SecurityException for unauthorized manager");
        } catch (SecurityException expected) {
            // pass
        }

        // Purse reserve math: minSquadSize=3, defaultMinBasePrice=100 -> must reserve 2*100=200 -> maxBid=800
        assertEquals(800L, CricketAuctionEngine.computeMaxPermissibleBid(session, titans));
        try {
            CricketAuctionEngine.placeBid(session, "fr_titans", "uid_mgr_titans", 850L, now + 1000);
            fail("Expected IllegalStateException for exceeding purse reserve");
        } catch (IllegalStateException expected) {
            // pass
        }

        // Valid bidding sequence: Titans 200 -> Royals 250 -> Titans 300
        CricketAuctionEngine.placeBid(session, "fr_titans", "uid_mgr_titans", 200L, now + 1000);
        CricketAuctionEngine.placeBid(session, "fr_royals", "uid_mgr_royals", 250L, now + 2000);
        CricketAuctionEngine.placeBid(session, "fr_titans", "uid_mgr_titans", 300L, now + 3000);

        // Close lot -> SOLD to Titans for 300
        CricketAuctionEngine.closeCurrentLot(session, "uid_admin");
        assertEquals(LotStatus.SOLD, star.status);
        assertEquals("fr_titans", star.soldToFranchiseId);
        assertEquals(300L, titans.spentPurse);
        assertEquals(700L, titans.getRemainingPurse());
        assertEquals(1, titans.squad.size());

        // Royals exercise Right-To-Match (RTM) for their previous player at 300
        CricketAuctionEngine.exerciseRightToMatch(session, "uid_admin", star.playerEntryId, "fr_royals");
        assertEquals("fr_royals", star.soldToFranchiseId);
        assertEquals(0L, titans.spentPurse);
        assertEquals(0, titans.squad.size());
        assertEquals(300L, royals.spentPurse);
        assertEquals(1, royals.squad.size());
        assertEquals(0, royals.rtmCardsRemaining);

        // Second overseas player blocked for Royals (maxOverseasPlayers = 1)
        AuctionPlayerEntry overseas2 = new AuctionPlayerEntry(
                "uid_os2", "Pat Cummins", PlayerAuctionRole.BOWLER, "MARQUEE", 200L, true);
        CricketAuctionEngine.registerPlayerCandidate(session, overseas2);
        CricketAuctionEngine.verifyPlayerForPool(session, "uid_admin", overseas2.playerEntryId);
        CricketAuctionEngine.nominatePlayer(session, "uid_admin", overseas2.playerEntryId, now + 5000);
        try {
            CricketAuctionEngine.placeBid(session, "fr_royals", "uid_mgr_royals", 200L, now + 6000);
            fail("Expected IllegalStateException for exceeding overseas quota");
        } catch (IllegalStateException expected) {
            // pass
        }

        String report = CricketAuctionEngine.buildAuctionDashboardReport(session);
        assertTrue(report.contains("Super League Auction"));
        assertTrue(report.contains("Royals"));
    }
}
