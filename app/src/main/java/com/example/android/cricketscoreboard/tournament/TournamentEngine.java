package com.example.android.cricketscoreboard.tournament;

import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.PointsTableCalculator;
import com.example.android.cricketscoreboard.scoring.PointsTableCalculator.TeamStanding;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Configurable Tournament &amp; League Management Engine (Section 9):
 * generates Round-Robin / Knockout fixtures, validates duplicate pairings and venue/date conflicts,
 * and computes competition standings with NRR and bonus/penalty points.
 */
public final class TournamentEngine {

    public enum TournamentStructure {
        ROUND_ROBIN,
        DOUBLE_ROUND_ROBIN,
        KNOCKOUT,
        LEAGUE_PLUS_PLAYOFFS
    }

    public static final class FixtureItem {
        public final String fixtureId;
        public final int roundNumber;
        public final String teamA;
        public final String teamB;
        public final String scheduledDate;
        public final String venue;

        public FixtureItem(int roundNumber, String teamA, String teamB, String scheduledDate, String venue) {
            this.fixtureId = "fix_" + UUID.randomUUID().toString().substring(0, 8);
            this.roundNumber = roundNumber;
            this.teamA = teamA;
            this.teamB = teamB;
            this.scheduledDate = scheduledDate == null ? "" : scheduledDate;
            this.venue = venue == null ? "" : venue;
        }
    }

    public static final class TournamentConfig {
        public final String tournamentId;
        public String name;
        public TournamentStructure structure;
        public CricketRulesProfile ruleset;
        public final List<String> teams = new ArrayList<>();
        public final List<FixtureItem> fixtures = new ArrayList<>();
        public final List<MatchState> completedMatches = new ArrayList<>();

        public TournamentConfig(String name, TournamentStructure structure, CricketRulesProfile ruleset) {
            this.tournamentId = "trn_" + UUID.randomUUID().toString().substring(0, 8);
            this.name = name;
            this.structure = structure == null ? TournamentStructure.ROUND_ROBIN : structure;
            this.ruleset = ruleset == null ? CricketRulesProfile.createStandardT20() : ruleset;
        }
    }

    private TournamentEngine() {
    }

    /**
     * Generates Round-Robin (single or double) or Knockout round-1 fixtures for participating teams.
     */
    public static List<FixtureItem> generateFixtures(TournamentConfig config, String defaultVenue) {
        if (config == null || config.teams.size() < 2) {
            throw new IllegalArgumentException("At least 2 teams are required to generate fixtures.");
        }
        List<FixtureItem> generated = new ArrayList<>();
        List<String> teams = config.teams;
        int n = teams.size();
        int matchDay = 1;

        if (config.structure == TournamentStructure.KNOCKOUT) {
            for (int i = 0; i + 1 < n; i += 2) {
                generated.add(new FixtureItem(1, teams.get(i), teams.get(i + 1),
                        "Day " + matchDay++, defaultVenue));
            }
        } else {
            int legs = (config.structure == TournamentStructure.DOUBLE_ROUND_ROBIN) ? 2 : 1;
            for (int leg = 1; leg <= legs; leg++) {
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        String home = leg == 1 ? teams.get(i) : teams.get(j);
                        String away = leg == 1 ? teams.get(j) : teams.get(i);
                        generated.add(new FixtureItem(leg, home, away, "Day " + matchDay++, defaultVenue));
                    }
                }
            }
        }
        config.fixtures.clear();
        config.fixtures.addAll(generated);
        return generated;
    }

    /**
     * Validates a fixture list for same-team pairings, duplicate pairings within a round,
     * and venue/date scheduling conflicts.
     */
    public static List<String> validateFixtures(List<FixtureItem> fixtures) {
        List<String> errors = new ArrayList<>();
        if (fixtures == null) {
            return errors;
        }
        Set<String> seenRoundPairings = new HashSet<>();
        Set<String> seenVenueDates = new HashSet<>();

        for (FixtureItem f : fixtures) {
            if (f.teamA == null || f.teamB == null || f.teamA.trim().isEmpty() || f.teamB.trim().isEmpty()) {
                errors.add("Fixture " + f.fixtureId + " is missing team names.");
                continue;
            }
            if (f.teamA.trim().equalsIgnoreCase(f.teamB.trim())) {
                errors.add("Invalid fixture: team cannot play itself (" + f.teamA + ").");
            }
            String a = f.teamA.trim().toLowerCase(Locale.ROOT);
            String b = f.teamB.trim().toLowerCase(Locale.ROOT);
            String canonicalPair = f.roundNumber + ":" + (a.compareTo(b) <= 0 ? (a + "|" + b) : (b + "|" + a));
            if (!seenRoundPairings.add(canonicalPair)) {
                errors.add("Duplicate pairing in round " + f.roundNumber + ": " + f.teamA + " vs " + f.teamB);
            }
            if (!f.venue.isEmpty() && !f.scheduledDate.isEmpty()) {
                String venueSlot = f.venue.trim().toLowerCase(Locale.ROOT) + "@" + f.scheduledDate.trim().toLowerCase(Locale.ROOT);
                if (!seenVenueDates.add(venueSlot)) {
                    errors.add("Venue conflict at " + f.venue + " on " + f.scheduledDate);
                }
            }
        }
        return errors;
    }

    public static List<TeamStanding> computeStandings(TournamentConfig config) {
        return PointsTableCalculator.computeStandings(config.completedMatches, config.ruleset);
    }
}
