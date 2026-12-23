package com.example.android.cricketscoreboard.auction;

import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionBidRecord;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionPlayerEntry;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionRulesConfig;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionSessionState;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionStatus;
import com.example.android.cricketscoreboard.auction.AuctionModels.FranchiseState;
import com.example.android.cricketscoreboard.auction.AuctionModels.LotStatus;

import java.util.Locale;

/**
 * Deterministic, server-parity Cricket Auction State Machine.
 *
 * <p>Enforces every constraint validated by the {@code placeAuctionBid} Cloud Function:
 * administrator verification before entering the pool, purse reserve math for remaining squad slots,
 * maximum squad size, overseas player caps, tiered bid increments, server-timestamp countdowns,
 * Right-To-Match (RTM) when enabled, and complete audit logging.
 */
public final class CricketAuctionEngine {

    private CricketAuctionEngine() {
    }

    public static void addFranchise(AuctionSessionState session, FranchiseState franchise) {
        if (session == null || franchise == null) {
            throw new IllegalArgumentException("Session and franchise are required.");
        }
        session.franchises.put(franchise.franchiseId, franchise);
        session.auditTrail.add("FRANCHISE_ADDED: " + franchise.franchiseName
                + " (Purse=" + session.rules.currencySymbol + franchise.totalPurse + ")");
    }

    /**
     * Registers a player for the auction in {@link LotStatus#PENDING_VERIFICATION} state.
     */
    public static void registerPlayerCandidate(AuctionSessionState session, AuctionPlayerEntry entry) {
        if (session == null || entry == null) {
            throw new IllegalArgumentException("Session and player entry are required.");
        }
        entry.status = LotStatus.PENDING_VERIFICATION;
        session.playerPool.put(entry.playerEntryId, entry);
        session.auditTrail.add("PLAYER_REGISTERED: " + entry.playerName + " (Pending Admin Verification)");
    }

    /**
     * Administrator verifies a player before adding them to the official auction pool.
     */
    public static void verifyPlayerForPool(AuctionSessionState session, String adminUid, String playerEntryId) {
        AuctionPlayerEntry entry = requirePlayer(session, playerEntryId);
        entry.status = LotStatus.AVAILABLE;
        session.auditTrail.add("PLAYER_VERIFIED by " + adminUid + ": " + entry.playerName
                + " (Base=" + session.rules.currencySymbol + entry.basePrice + ")");
    }

    /**
     * Starts or resumes the live auction.
     */
    public static void setAuctionLive(AuctionSessionState session, String adminUid) {
        if (session.franchises.size() < 2) {
            throw new IllegalStateException("At least 2 franchises are required to start an auction.");
        }
        session.status = AuctionStatus.LIVE;
        session.auditTrail.add("AUCTION_LIVE by " + adminUid);
    }

    public static void pauseAuction(AuctionSessionState session, String adminUid) {
        session.status = AuctionStatus.PAUSED;
        session.auditTrail.add("AUCTION_PAUSED by " + adminUid);
    }

    /**
     * Nominates an available player onto the live auction block.
     */
    public static void nominatePlayer(
            AuctionSessionState session,
            String adminUid,
            String playerEntryId,
            long serverNowMillis) {
        if (session.status != AuctionStatus.LIVE) {
            throw new IllegalStateException("Auction must be LIVE to nominate a player.");
        }
        if (session.currentPlayerEntryId != null && !session.currentPlayerEntryId.isEmpty()) {
            throw new IllegalStateException("Finalize current nominated lot before nominating another player.");
        }
        AuctionPlayerEntry entry = requirePlayer(session, playerEntryId);
        if (entry.status != LotStatus.AVAILABLE && entry.status != LotStatus.UNSOLD) {
            throw new IllegalStateException("Player is not eligible for nomination: " + entry.status);
        }
        entry.status = LotStatus.NOMINATED;
        session.currentPlayerEntryId = entry.playerEntryId;
        session.currentHighestBid = 0L;
        session.currentHighestFranchiseId = "";
        session.currentLotExpiresAtMillis = serverNowMillis + (session.rules.bidTimerSeconds * 1000L);
        session.auditTrail.add("LOT_NOMINATED by " + adminUid + ": " + entry.playerName);
    }

    /**
     * Computes the maximum permissible bid a franchise can make while keeping enough purse
     * to fill its remaining minimum squad slots at {@code defaultMinBasePrice}.
     */
    public static long computeMaxPermissibleBid(AuctionSessionState session, FranchiseState franchise) {
        AuctionRulesConfig r = session.rules;
        int slotsRemainingAfterThis = Math.max(0, r.minSquadSize - (franchise.squad.size() + 1));
        long reservedPurse = slotsRemainingAfterThis * r.defaultMinBasePrice;
        return Math.max(0L, franchise.getRemainingPurse() - reservedPurse);
    }

    /**
     * Validates and records a live franchise bid synchronously (mirroring the Cloud Function transaction).
     */
    public static synchronized AuctionBidRecord placeBid(
            AuctionSessionState session,
            String franchiseId,
            String actorUid,
            long bidAmount,
            long serverNowMillis) {
        if (session.status != AuctionStatus.LIVE) {
            throw new IllegalStateException("Auction is not LIVE.");
        }
        if (session.currentPlayerEntryId == null || session.currentPlayerEntryId.isEmpty()) {
            throw new IllegalStateException("No player is currently nominated.");
        }
        if (session.currentLotExpiresAtMillis > 0 && serverNowMillis > session.currentLotExpiresAtMillis) {
            throw new IllegalStateException("Bidding timer for this lot has expired.");
        }

        AuctionPlayerEntry player = requirePlayer(session, session.currentPlayerEntryId);
        FranchiseState franchise = session.franchises.get(franchiseId);
        if (franchise == null) {
            throw new IllegalArgumentException("Franchise not found: " + franchiseId);
        }
        if (!franchise.managerUids.isEmpty() && !franchise.managerUids.contains(actorUid)) {
            throw new SecurityException("Actor " + actorUid + " is not an authorized manager for " + franchise.franchiseName);
        }
        if (franchise.squad.size() >= session.rules.maxSquadSize) {
            throw new IllegalStateException(franchise.franchiseName + " has reached maximum squad size ("
                    + session.rules.maxSquadSize + ").");
        }
        if (player.overseas && franchise.getOverseasCount() >= session.rules.maxOverseasPlayers) {
            throw new IllegalStateException(franchise.franchiseName + " has reached maximum overseas player quota ("
                    + session.rules.maxOverseasPlayers + ").");
        }

        long maxPermissible = computeMaxPermissibleBid(session, franchise);
        if (bidAmount > maxPermissible) {
            throw new IllegalStateException("Bid " + session.rules.currencySymbol + bidAmount
                    + " exceeds max permissible purse " + session.rules.currencySymbol + maxPermissible
                    + " after reserving for minimum squad slots.");
        }

        long minNext = session.rules.computeNextMinimumBid(session.currentHighestBid, player.basePrice);
        if (bidAmount < minNext) {
            throw new IllegalArgumentException("Bid must be at least " + session.rules.currencySymbol + minNext);
        }

        AuctionBidRecord record = new AuctionBidRecord(
                player.playerEntryId, franchiseId, actorUid, bidAmount, serverNowMillis);
        session.bidHistory.add(record);
        session.currentHighestBid = bidAmount;
        session.currentHighestFranchiseId = franchiseId;

        long extensionMs = session.rules.antiSnipeExtensionSeconds * 1000L;
        session.currentLotExpiresAtMillis = Math.max(session.currentLotExpiresAtMillis, serverNowMillis + extensionMs);
        session.auditTrail.add("BID_ACCEPTED: " + franchise.franchiseName + " bid "
                + session.rules.currencySymbol + bidAmount + " for " + player.playerName);
        return record;
    }

    /**
     * Closes the current nominated lot: marks SOLD to the highest bidder (deducting purse and adding
     * to squad) or UNSOLD if no bids were placed.
     */
    public static void closeCurrentLot(AuctionSessionState session, String adminUid) {
        if (session.currentPlayerEntryId == null || session.currentPlayerEntryId.isEmpty()) {
            throw new IllegalStateException("No active lot to close.");
        }
        AuctionPlayerEntry player = requirePlayer(session, session.currentPlayerEntryId);
        if (session.currentHighestBid > 0L && !session.currentHighestFranchiseId.isEmpty()) {
            FranchiseState winner = session.franchises.get(session.currentHighestFranchiseId);
            if (winner == null) {
                throw new IllegalStateException("Winning franchise missing.");
            }
            player.status = LotStatus.SOLD;
            player.soldPrice = session.currentHighestBid;
            player.soldToFranchiseId = winner.franchiseId;
            winner.spentPurse += session.currentHighestBid;
            winner.squad.add(player);
            session.auditTrail.add("LOT_SOLD by " + adminUid + ": " + player.playerName
                    + " -> " + winner.franchiseName + " for " + session.rules.currencySymbol + player.soldPrice);
        } else {
            player.status = LotStatus.UNSOLD;
            session.auditTrail.add("LOT_UNSOLD by " + adminUid + ": " + player.playerName);
        }
        session.currentPlayerEntryId = "";
        session.currentHighestBid = 0L;
        session.currentHighestFranchiseId = "";
        session.currentLotExpiresAtMillis = 0L;
    }

    /**
     * Exercises a Right-To-Match (RTM) card when enabled by auction rules, transferring the
     * just-sold player to their previous franchise at the matched winning bid price.
     */
    public static void exerciseRightToMatch(
            AuctionSessionState session,
            String adminUid,
            String playerEntryId,
            String rtmFranchiseId) {
        if (!session.rules.rtmEnabled) {
            throw new IllegalStateException("Right-To-Match (RTM) is disabled for this auction.");
        }
        AuctionPlayerEntry player = requirePlayer(session, playerEntryId);
        if (player.status != LotStatus.SOLD || player.soldToFranchiseId.isEmpty()) {
            throw new IllegalStateException("RTM can only be exercised on a SOLD player.");
        }
        if (player.previousFranchiseId == null || !player.previousFranchiseId.equals(rtmFranchiseId)) {
            throw new IllegalStateException("Franchise is not eligible for RTM on this player.");
        }
        FranchiseState rtmFranchise = session.franchises.get(rtmFranchiseId);
        FranchiseState originalWinner = session.franchises.get(player.soldToFranchiseId);
        if (rtmFranchise == null || originalWinner == null) {
            throw new IllegalArgumentException("Franchise not found.");
        }
        if (rtmFranchise.rtmCardsRemaining <= 0) {
            throw new IllegalStateException("No RTM cards remaining for " + rtmFranchise.franchiseName);
        }
        if (player.soldPrice > computeMaxPermissibleBid(session, rtmFranchise)) {
            throw new IllegalStateException("Insufficient remaining purse to match bid via RTM.");
        }

        // Reverse original winner allocation and assign to RTM franchise
        originalWinner.squad.remove(player);
        originalWinner.spentPurse -= player.soldPrice;

        rtmFranchise.squad.add(player);
        rtmFranchise.spentPurse += player.soldPrice;
        rtmFranchise.rtmCardsRemaining -= 1;
        player.soldToFranchiseId = rtmFranchise.franchiseId;

        session.auditTrail.add("RTM_EXERCISED by " + adminUid + ": " + rtmFranchise.franchiseName
                + " matched " + session.rules.currencySymbol + player.soldPrice + " for " + player.playerName);
    }

    /**
     * Builds a complete formatted Auction Dashboard & Franchise Expenditure Report.
     */
    public static String buildAuctionDashboardReport(AuctionSessionState session) {
        if (session == null) {
            return "No active auction session.";
        }
        String c = session.rules.currencySymbol;
        StringBuilder sb = new StringBuilder();
        sb.append("AUCTION: ").append(session.auctionName)
                .append(" (").append(session.seasonName).append(") — [").append(session.status).append("]\n");
        sb.append("Rules: Purse=").append(c).append(session.rules.teamPurseBudget)
                .append(" • Squad=").append(session.rules.minSquadSize).append("-").append(session.rules.maxSquadSize)
                .append(" • Max Overseas=").append(session.rules.maxOverseasPlayers)
                .append(" • RTM=").append(session.rules.rtmEnabled ? "ON" : "OFF").append("\n\n");

        sb.append("FRANCHISE STANDINGS & REMAINING PURSE:\n");
        for (FranchiseState f : session.franchises.values()) {
            sb.append(String.format(Locale.US,
                    "• %-16s (%s) | Squad: %2d/%d (OS:%d) | Spent: %s%d | Left: %s%d | MaxBid: %s%d\n",
                    f.franchiseName, f.shortCode, f.squad.size(), session.rules.maxSquadSize,
                    f.getOverseasCount(), c, f.spentPurse, c, f.getRemainingPurse(),
                    c, computeMaxPermissibleBid(session, f)));
        }

        int sold = 0, unsold = 0, available = 0;
        for (AuctionPlayerEntry p : session.playerPool.values()) {
            if (p.status == LotStatus.SOLD) sold++;
            else if (p.status == LotStatus.UNSOLD) unsold++;
            else if (p.status == LotStatus.AVAILABLE || p.status == LotStatus.NOMINATED) available++;
        }
        sb.append(String.format(Locale.US, "\nPOOL PROGRESS: Sold=%d  •  Unsold=%d  •  Remaining=%d  •  Total Bids=%d\n",
                sold, unsold, available, session.bidHistory.size()));
        return sb.toString();
    }

    private static AuctionPlayerEntry requirePlayer(AuctionSessionState session, String playerEntryId) {
        AuctionPlayerEntry entry = session.playerPool.get(playerEntryId);
        if (entry == null) {
            throw new IllegalArgumentException("Auction player entry not found: " + playerEntryId);
        }
        return entry;
    }
}
