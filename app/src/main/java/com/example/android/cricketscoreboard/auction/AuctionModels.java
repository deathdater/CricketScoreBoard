package com.example.android.cricketscoreboard.auction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Domain models for the reusable, configurable Premier League-style Cricket Auction &
 * Franchise Management system.
 */
public final class AuctionModels {

    private AuctionModels() {
    }

    public enum AuctionStatus {
        SETUP,
        LIVE,
        PAUSED,
        COMPLETED
    }

    public enum LotStatus {
        PENDING_VERIFICATION,
        AVAILABLE,
        NOMINATED,
        SOLD,
        UNSOLD,
        WITHDRAWN
    }

    public enum PlayerAuctionRole {
        BATSMAN,
        BOWLER,
        ALL_ROUNDER,
        WICKET_KEEPER
    }

    /**
     * Configurable auction rule profile (reusable across leagues and club competitions).
     */
    public static final class AuctionRulesConfig {
        public String templateId = "CLUB_PREMIER_AUCTION";
        public String currencySymbol = "$";
        public long teamPurseBudget = 10000L;
        public int minSquadSize = 11;
        public int maxSquadSize = 18;
        public int maxOverseasPlayers = 4;
        public long defaultMinBasePrice = 100L;
        public long lowTierIncrement = 50L;
        public long midTierThreshold = 1000L;
        public long midTierIncrement = 100L;
        public long highTierThreshold = 3000L;
        public long highTierIncrement = 250L;
        public int bidTimerSeconds = 30;
        public int antiSnipeExtensionSeconds = 15;
        public boolean rtmEnabled = true;
        public int maxRetentionsPerFranchise = 3;

        public long computeNextMinimumBid(long currentHighestBid, long basePrice) {
            if (currentHighestBid <= 0L) {
                return Math.max(defaultMinBasePrice, basePrice);
            }
            if (currentHighestBid >= highTierThreshold) {
                return currentHighestBid + highTierIncrement;
            }
            if (currentHighestBid >= midTierThreshold) {
                return currentHighestBid + midTierIncrement;
            }
            return currentHighestBid + lowTierIncrement;
        }
    }

    public static final class FranchiseState {
        public final String franchiseId;
        public String franchiseName;
        public String shortCode;
        public final Set<String> managerUids = new LinkedHashSet<>();
        public long totalPurse;
        public long spentPurse;
        public int rtmCardsRemaining;
        public final List<AuctionPlayerEntry> squad = new ArrayList<>();

        public FranchiseState(String franchiseId, String franchiseName, String shortCode, long totalPurse, int rtmCards) {
            this.franchiseId = (franchiseId == null || franchiseId.isEmpty())
                    ? "fr_" + UUID.randomUUID().toString().substring(0, 6) : franchiseId;
            this.franchiseName = franchiseName;
            this.shortCode = shortCode == null ? "" : shortCode.toUpperCase();
            this.totalPurse = totalPurse;
            this.spentPurse = 0L;
            this.rtmCardsRemaining = Math.max(0, rtmCards);
        }

        public long getRemainingPurse() {
            return Math.max(0L, totalPurse - spentPurse);
        }

        public int getOverseasCount() {
            int count = 0;
            for (AuctionPlayerEntry p : squad) {
                if (p.overseas) {
                    count++;
                }
            }
            return count;
        }

        public Map<PlayerAuctionRole, Integer> getRoleBreakdown() {
            Map<PlayerAuctionRole, Integer> map = new LinkedHashMap<>();
            for (PlayerAuctionRole r : PlayerAuctionRole.values()) {
                map.put(r, 0);
            }
            for (AuctionPlayerEntry p : squad) {
                map.put(p.role, map.getOrDefault(p.role, 0) + 1);
            }
            return map;
        }
    }

    public static final class AuctionPlayerEntry {
        public final String playerEntryId;
        public final String globalPlayerUid;
        public String playerName;
        public PlayerAuctionRole role;
        public String categoryPool; // e.g., "MARQUEE", "CAPPED", "UNCAPPED"
        public long basePrice;
        public boolean overseas;
        public String previousFranchiseId;
        public LotStatus status;
        public long soldPrice;
        public String soldToFranchiseId;
        public boolean retained;

        public AuctionPlayerEntry(
                String globalPlayerUid,
                String playerName,
                PlayerAuctionRole role,
                String categoryPool,
                long basePrice,
                boolean overseas) {
            this.playerEntryId = "lot_" + UUID.randomUUID().toString().substring(0, 8);
            this.globalPlayerUid = globalPlayerUid == null ? UUID.randomUUID().toString() : globalPlayerUid;
            this.playerName = playerName;
            this.role = role == null ? PlayerAuctionRole.ALL_ROUNDER : role;
            this.categoryPool = categoryPool == null ? "POOL_A" : categoryPool;
            this.basePrice = Math.max(0L, basePrice);
            this.overseas = overseas;
            this.status = LotStatus.PENDING_VERIFICATION;
            this.soldPrice = 0L;
            this.soldToFranchiseId = "";
        }
    }

    public static final class AuctionBidRecord {
        public final String bidId;
        public final String playerEntryId;
        public final String franchiseId;
        public final String actorUid;
        public final long bidAmount;
        public final long serverTimestampMillis;

        public AuctionBidRecord(String playerEntryId, String franchiseId, String actorUid, long bidAmount, long now) {
            this.bidId = "bid_" + UUID.randomUUID().toString().substring(0, 8);
            this.playerEntryId = playerEntryId;
            this.franchiseId = franchiseId;
            this.actorUid = actorUid;
            this.bidAmount = bidAmount;
            this.serverTimestampMillis = now;
        }
    }

    public static final class AuctionSessionState {
        public final String auctionId;
        public final String clubId;
        public String auctionName;
        public String seasonName;
        public AuctionStatus status;
        public final AuctionRulesConfig rules;
        public final Map<String, FranchiseState> franchises = new LinkedHashMap<>();
        public final Map<String, AuctionPlayerEntry> playerPool = new LinkedHashMap<>();
        public final List<AuctionBidRecord> bidHistory = new ArrayList<>();
        public final List<String> auditTrail = new ArrayList<>();

        public String currentPlayerEntryId = "";
        public long currentHighestBid = 0L;
        public String currentHighestFranchiseId = "";
        public long currentLotExpiresAtMillis = 0L;

        public AuctionSessionState(String clubId, String auctionName, String seasonName, AuctionRulesConfig rules) {
            this.auctionId = "auc_" + UUID.randomUUID().toString().substring(0, 8);
            this.clubId = clubId;
            this.auctionName = auctionName;
            this.seasonName = seasonName;
            this.status = AuctionStatus.SETUP;
            this.rules = rules == null ? new AuctionRulesConfig() : rules;
        }
    }
}
