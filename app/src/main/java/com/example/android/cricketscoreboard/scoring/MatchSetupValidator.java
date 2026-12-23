package com.example.android.cricketscoreboard.scoring;

import com.example.android.cricketscoreboard.platform.PlatformGovernanceService;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates match setup conditions before a match can transition to {@code READY} / {@code IN_PROGRESS}
 * (Section 6.3 &amp; Section 18).
 */
public final class MatchSetupValidator {

    public static final class MatchSetupRequest {
        public String clubId = "";
        public String formatCode = CricketRulesProfile.FORMAT_T20;
        public CricketRulesProfile ruleset;
        public String teamAName = "";
        public String teamBName = "";
        public List<String> teamASquadPlayerIds = new ArrayList<>();
        public List<String> teamBSquadPlayerIds = new ArrayList<>();
        public String teamACaptainId = "";
        public String teamBCaptainId = "";
        public String venueName = "";
        public String scheduledDate = "";
        public String assignedScorerUid = "";
        public String assignedUmpireUid = "";
        public boolean tossCompleted = false;
        public String tossWinnerTeamName = "";
        public String tossDecision = ""; // BAT or BOWL
    }

    public static final class SetupValidationResult {
        public final boolean valid;
        public final List<String> errors;

        public SetupValidationResult(List<String> errors) {
            this.errors = errors == null ? new ArrayList<>() : errors;
            this.valid = this.errors.isEmpty();
        }
    }

    private MatchSetupValidator() {
    }

    /**
     * Validates all match setup requirements including format/ruleset compatibility,
     * squad sizes, duplicate player detection, venue/schedule, and official authorization.
     */
    public static SetupValidationResult validate(
            MatchSetupRequest req,
            PlatformGovernanceService governanceOrNull) {
        List<String> errors = new ArrayList<>();
        if (req == null) {
            errors.add("Match setup request is required.");
            return new SetupValidationResult(errors);
        }

        // 1. Ruleset validity & format compatibility
        if (req.ruleset == null) {
            errors.add("A versioned cricket ruleset must be selected.");
        } else {
            errors.addAll(req.ruleset.validate());
            if (req.formatCode != null && !req.formatCode.trim().isEmpty()
                    && !CricketRulesProfile.FORMAT_CUSTOM.equalsIgnoreCase(req.ruleset.formatCode)
                    && !req.formatCode.equalsIgnoreCase(req.ruleset.formatCode)) {
                errors.add("Incompatible format (" + req.formatCode
                        + ") and ruleset (" + req.ruleset.formatCode + ").");
            }
        }

        // 2. Team validation
        if (req.teamAName == null || req.teamAName.trim().isEmpty()
                || req.teamBName == null || req.teamBName.trim().isEmpty()) {
            errors.add("Both Team A and Team B must be selected.");
        } else if (req.teamAName.trim().equalsIgnoreCase(req.teamBName.trim())) {
            errors.add("Team A and Team B cannot be the same team.");
        }

        // 3. Venue & schedule
        if (req.venueName == null || req.venueName.trim().isEmpty()) {
            errors.add("Match venue is required.");
        }
        if (req.scheduledDate == null || req.scheduledDate.trim().isEmpty()) {
            errors.add("Match date/time is required.");
        }

        // 4. Squad size & duplicate player selection validation
        int requiredPlayers = req.ruleset != null ? req.ruleset.playersPerTeam : 11;
        if (req.teamASquadPlayerIds.size() < requiredPlayers) {
            errors.add("Team A squad size (" + req.teamASquadPlayerIds.size()
                    + ") is below ruleset requirement (" + requiredPlayers + " players).");
        }
        if (req.teamBSquadPlayerIds.size() < requiredPlayers) {
            errors.add("Team B squad size (" + req.teamBSquadPlayerIds.size()
                    + ") is below ruleset requirement (" + requiredPlayers + " players).");
        }

        Set<String> seenA = new HashSet<>();
        for (String p : req.teamASquadPlayerIds) {
            if (!seenA.add(p)) {
                errors.add("Duplicate player selected in Team A squad: " + p);
            }
        }
        Set<String> seenB = new HashSet<>();
        for (String p : req.teamBSquadPlayerIds) {
            if (!seenB.add(p)) {
                errors.add("Duplicate player selected in Team B squad: " + p);
            }
            if (seenA.contains(p)) {
                errors.add("Player cannot be selected in both Team A and Team B squads: " + p);
            }
        }

        // 5. Captain requirement
        if (req.teamACaptainId != null && !req.teamACaptainId.isEmpty()
                && !seenA.contains(req.teamACaptainId)) {
            errors.add("Team A captain must belong to Team A Playing XI.");
        }
        if (req.teamBCaptainId != null && !req.teamBCaptainId.isEmpty()
                && !seenB.contains(req.teamBCaptainId)) {
            errors.add("Team B captain must belong to Team B Playing XI.");
        }

        // 6. Official authorization against club governance
        if (governanceOrNull != null && req.clubId != null && !req.clubId.isEmpty()) {
            if (req.assignedScorerUid != null && !req.assignedScorerUid.isEmpty()
                    && !governanceOrNull.hasPermission(req.assignedScorerUid, req.clubId, ClubRole.SCORER)) {
                errors.add("Assigned scorer (" + req.assignedScorerUid + ") is not authorized for club " + req.clubId + ".");
            }
            if (req.assignedUmpireUid != null && !req.assignedUmpireUid.isEmpty()
                    && !governanceOrNull.hasPermission(req.assignedUmpireUid, req.clubId, ClubRole.UMPIRE)) {
                errors.add("Assigned umpire (" + req.assignedUmpireUid + ") is not authorized for club " + req.clubId + ".");
            }
        }

        return new SetupValidationResult(errors);
    }
}
