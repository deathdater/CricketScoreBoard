package com.example.android.cricketscoreboard.scoring;

import com.example.android.cricketscoreboard.platform.PlatformGovernanceService;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.UserProfile;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;
import com.example.android.cricketscoreboard.scoring.MatchLifecycleStateMachine.LifecycleStage;
import com.example.android.cricketscoreboard.scoring.MatchSetupValidator.MatchSetupRequest;
import com.example.android.cricketscoreboard.scoring.MatchSetupValidator.SetupValidationResult;
import com.example.android.cricketscoreboard.scoring.MatchState.BatterInningsStat;
import com.example.android.cricketscoreboard.scoring.MatchState.InningsScorecard;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;
import com.example.android.cricketscoreboard.tournament.TournamentEngine;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.FixtureItem;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentConfig;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentStructure;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Automated Compliance Matrix covering all Section 18 Mandatory Cricket Rules Test Matrix scenarios
 * plus property-based scoring invariant verification.
 */
public class CricketRulesComplianceMatrixTest {

    @Test
    public void matchSetupValidationBlocksIncompatibleFormatInvalidSquadDuplicatesAndUnauthorizedOfficial() {
        PlatformGovernanceService gov = new PlatformGovernanceService("super@platform.org");
        gov.bootstrapSuperAdmin("uid_sa", "super@platform.org", true);
        gov.registerUser(new UserProfile("uid_owner", "Owner", "owner@club.org"));
        ClubApplication app = gov.submitClubApplication(new ClubApplication("uid_owner", "Owner", "Metro CC"));
        ClubProfile club = gov.reviewClubApplication("uid_sa", app.applicationId, ClubApplicationStatus.APPROVED, "OK");

        MatchSetupRequest req = new MatchSetupRequest();
        req.clubId = club.clubId;
        req.formatCode = CricketRulesProfile.FORMAT_ODI;
        req.ruleset = CricketRulesProfile.createStandardT20(); // Incompatible format vs ruleset
        req.teamAName = "Titans";
        req.teamBName = "Royals";
        req.venueName = "Central Oval";
        req.scheduledDate = "2026-12-25";
        req.teamASquadPlayerIds.addAll(Arrays.asList("P1", "P1", "P2")); // Too small + duplicate
        req.teamBSquadPlayerIds.addAll(Arrays.asList("P2", "P4")); // Cross-team duplicate + too small
        req.assignedScorerUid = "uid_unauthorized_random";

        SetupValidationResult result = MatchSetupValidator.validate(req, gov);
        assertFalse(result.valid);
        String combined = String.join(" | ", result.errors);
        assertTrue(combined.contains("Incompatible format"));
        assertTrue(combined.contains("below ruleset requirement"));
        assertTrue(combined.contains("Duplicate player"));
        assertTrue(combined.contains("both Team A and Team B"));
        assertTrue(combined.contains("not authorized"));
    }

    @Test
    public void consecutiveOverRestrictionPowerplayFieldingAndPenaltyRunsAreEnforced() {
        CricketRulesProfile t20 = CricketRulesProfile.createStandardT20();
        MatchState state = new MatchState("m-rules", t20, 1, "A", 2, "B", MatchLifecycleStatus.PROVISIONAL);

        // Powerplay fielding restriction check (max 2 outside circle in overs 0..5)
        assertTrue(CricketScoringEngine.validateFieldingRestrictions(state, 2).valid);
        assertFalse(CricketScoringEngine.validateFieldingRestrictions(state, 3).valid);

        // Penalty runs (+5) do not increment legal balls
        DeliveryEvent penalty = new DeliveryEvent.Builder()
                .setMatchUuid("m-rules").setInningsNumber(1).setSequenceNumber(1)
                .setExtraType(ExtraType.PENALTY).setExtraRuns(5).build();
        state = CricketScoringEngine.appendDeliveryOrThrow(state, penalty);
        assertEquals(5, state.getCurrentInnings().totalRuns);
        assertEquals(0, state.getCurrentInnings().totalLegalBalls);

        // Complete Over 1 with Bowler 101
        for (int i = 1; i <= 6; i++) {
            state = CricketScoringEngine.appendDeliveryOrThrow(state,
                    new DeliveryEvent.Builder()
                            .setMatchUuid("m-rules").setInningsNumber(1).setSequenceNumber(i + 1)
                            .setBowler(101, "Bumrah").setRunsOffBat(0).build());
        }
        assertEquals(1, state.getCurrentInnings().completedOvers);

        // Attempting to bowl Over 2 consecutively with the SAME Bowler 101 is blocked
        DeliveryEvent consecutiveAttempt = new DeliveryEvent.Builder()
                .setMatchUuid("m-rules").setInningsNumber(1).setSequenceNumber(8)
                .setBowler(101, "Bumrah").setRunsOffBat(1).build();
        assertFalse(CricketScoringEngine.validateDelivery(state, consecutiveAttempt).valid);
    }

    @Test
    public void testMatchDeclarationFollowOnEligibilityAndDrawWorkCorrectly() {
        CricketRulesProfile testRules = CricketRulesProfile.createStandardTest();
        MatchState testMatch = new MatchState("m-test", testRules, 1, "India", 2, "Australia", MatchLifecycleStatus.PROVISIONAL);

        // Innings 1: India score 250 (via penalty + runs) and declare
        testMatch = CricketScoringEngine.appendDeliveryOrThrow(testMatch,
                new DeliveryEvent.Builder().setInningsNumber(1).setSequenceNumber(1)
                        .setExtraType(ExtraType.PENALTY).setExtraRuns(250).build());
        CricketScoringEngine.declareInnings(testMatch, "uid_captain_ind");
        assertTrue(testMatch.getCurrentInnings().declared);
        assertEquals(LifecycleStage.INNINGS_BREAK, testMatch.lifecycleStage);

        // Transition to Innings 2: Australia score 30 and declare (trail by 220 >= 200 -> Follow-on eligible!)
        CricketScoringEngine.startNextInnings(testMatch);
        testMatch.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                testMatch.lifecycleStage, LifecycleStage.IN_PROGRESS);
        testMatch = CricketScoringEngine.appendDeliveryOrThrow(testMatch,
                new DeliveryEvent.Builder().setInningsNumber(2).setSequenceNumber(2)
                        .setExtraType(ExtraType.PENALTY).setExtraRuns(30).build());
        CricketScoringEngine.declareInnings(testMatch, "uid_captain_aus");

        assertTrue(CricketScoringEngine.isFollowOnEligible(testMatch));

        // Declare match Drawn -> terminal stage COMPLETED
        testMatch.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                testMatch.lifecycleStage, LifecycleStage.IN_PROGRESS);
        CricketScoringEngine.declareDraw(testMatch, "Day 5 time expired");
        assertTrue(testMatch.isDrawn);
        assertTrue(testMatch.matchCompleted);
        assertEquals(LifecycleStage.COMPLETED, testMatch.lifecycleStage);
        // Idempotent completion check
        assertEquals(LifecycleStage.COMPLETED,
                MatchLifecycleStateMachine.transitionOrThrow(testMatch.lifecycleStage, LifecycleStage.COMPLETED));
    }

    @Test
    public void rainInterruptionRevisedTargetSuperOverAbandonmentAndAuditableCorrectionWork() {
        CricketRulesProfile t20 = CricketRulesProfile.createStandardT20().toBuilder()
                .setMaxOversPerInnings(1).build();
        MatchState match = new MatchState("m-rain", t20, 1, "Alpha", 2, "Beta", MatchLifecycleStatus.PROVISIONAL);

        // Score 4 runs on Ball 1, then correct it auditably to 6 runs
        DeliveryEvent ball1 = new DeliveryEvent.Builder()
                .setEventUuid("ev-orig-1").setInningsNumber(1).setSequenceNumber(1).setRunsOffBat(4).build();
        match = CricketScoringEngine.appendDeliveryOrThrow(match, ball1);
        assertEquals(4, match.getCurrentInnings().totalRuns);

        DeliveryEvent correctedBall1 = new DeliveryEvent.Builder()
                .setEventUuid("ev-corr-1").setInningsNumber(1).setSequenceNumber(1).setRunsOffBat(6).build();
        match = CricketScoringEngine.correctDeliveryEvent(match, "ev-orig-1", correctedBall1, "uid_scorer", "Umpire signalled 6");
        assertEquals(6, match.getCurrentInnings().totalRuns);
        assertEquals(1, match.correctionAuditTrail.size());

        // Rain interruption -> Resume with authorized revised target
        CricketScoringEngine.interruptMatch(match, "Heavy Rain");
        assertEquals(LifecycleStage.INTERRUPTED, match.lifecycleStage);
        // Scoring blocked while interrupted
        assertFalse(CricketScoringEngine.validateDelivery(match,
                new DeliveryEvent.Builder().setInningsNumber(1).setSequenceNumber(2).setRunsOffBat(1).build()).valid);

        CricketScoringEngine.resumeWithRevisedConditions(match, 1, 10);
        assertEquals(LifecycleStage.RESUMED, match.lifecycleStage);
        assertEquals(10, match.getCurrentInnings().targetRuns);

        // Tie + Super Over verification
        MatchState tiedMatch = new MatchState("m-tie", t20, 1, "Alpha", 2, "Beta", MatchLifecycleStatus.PROVISIONAL);
        tiedMatch.isTied = true;
        tiedMatch.matchCompleted = true;
        CricketScoringEngine.recordSuperOverOutcome(tiedMatch, 14, 11);
        assertTrue(tiedMatch.superOverPlayed);
        assertEquals(1, tiedMatch.winnerTeamId);
        assertTrue(tiedMatch.resultText.contains("Super Over"));

        // Abandonment & No Result transitions
        MatchState rainOut = new MatchState("m-nr", t20, 1, "Alpha", 2, "Beta", MatchLifecycleStatus.PROVISIONAL);
        CricketScoringEngine.interruptMatch(rainOut, "Wet outfield");
        CricketScoringEngine.abandonMatch(rainOut, "Play abandoned");
        assertTrue(rainOut.isAbandoned);
        assertTrue(MatchLifecycleStateMachine.isTerminal(rainOut.lifecycleStage));
        try {
            MatchLifecycleStateMachine.transitionOrThrow(rainOut.lifecycleStage, LifecycleStage.IN_PROGRESS);
            fail("Terminal ABANDONED state must not reopen to IN_PROGRESS");
        } catch (IllegalStateException expected) {
            // pass
        }
    }

    @Test
    public void tournamentFixtureGenerationAndConflictValidationWork() {
        TournamentConfig cfg = new TournamentConfig("Champions Cup", TournamentStructure.ROUND_ROBIN,
                CricketRulesProfile.createStandardT20());
        cfg.teams.addAll(Arrays.asList("Titans", "Royals", "Warriors", "Knights"));
        List<FixtureItem> fixtures = TournamentEngine.generateFixtures(cfg, "Central Ground");
        assertEquals(6, fixtures.size()); // 4 choose 2 = 6 matches
        assertTrue(TournamentEngine.validateFixtures(fixtures).isEmpty());

        // Inject duplicate pairing + venue conflict + self-match
        fixtures.add(new FixtureItem(1, "Titans", "Royals", "Day 1", "Central Ground"));
        fixtures.add(new FixtureItem(1, "Titans", "Titans", "Day 9", "Ground B"));
        List<String> errors = TournamentEngine.validateFixtures(fixtures);
        assertFalse(errors.isEmpty());
        String joined = String.join(" | ", errors);
        assertTrue(joined.contains("Duplicate pairing"));
        assertTrue(joined.contains("Venue conflict"));
        assertTrue(joined.contains("cannot play itself"));
    }

    @Test
    public void propertyBasedInvariant_teamRunsAlwaysEqualSumOfBatterRunsPlusExtras() {
        CricketRulesProfile t20 = CricketRulesProfile.createStandardT20().toBuilder()
                .setAllowConsecutiveOvers(true).setMaxOversPerBowler(20).build();
        Random rng = new Random(20261223L);

        for (int trial = 0; trial < 15; trial++) {
            MatchState state = new MatchState("prop-" + trial, t20, 1, "A", 2, "B", MatchLifecycleStatus.PROVISIONAL);
            for (int seq = 1; seq <= 40 && !state.getCurrentInnings().inningsClosed; seq++) {
                InningsScorecard inn = state.getCurrentInnings();
                int kind = rng.nextInt(6);
                DeliveryEvent.Builder b = new DeliveryEvent.Builder()
                        .setMatchUuid("prop-" + trial)
                        .setInningsNumber(1)
                        .setSequenceNumber(seq)
                        .setStriker(inn.currentStrikerId, inn.currentStrikerName)
                        .setNonStriker(inn.currentNonStrikerId, inn.currentNonStrikerName)
                        .setBowler(101 + (inn.completedOvers % 3), "Bowler" + (inn.completedOvers % 3));
                if (kind == 0) {
                    b.setExtraType(ExtraType.WIDE).setExtraRuns(rng.nextInt(3));
                } else if (kind == 1) {
                    b.setExtraType(ExtraType.NO_BALL).setRunsOffBat(rng.nextInt(5));
                } else if (kind == 2) {
                    b.setExtraType(ExtraType.BYE).setExtraRuns(1 + rng.nextInt(4));
                } else if (kind == 3) {
                    b.setExtraType(ExtraType.LEG_BYE).setExtraRuns(1 + rng.nextInt(4));
                } else if (kind == 4 && !inn.freeHitArmed) {
                    b.setDismissal(DismissalType.BOWLED, inn.currentStrikerId, inn.currentStrikerName, "", 0, "");
                } else {
                    b.setRunsOffBat(rng.nextInt(7));
                }
                DeliveryEvent ev = b.build();
                if (CricketScoringEngine.validateDelivery(state, ev).valid) {
                    state = CricketScoringEngine.appendDeliveryOrThrow(state, ev);
                }
            }

            InningsScorecard finalInn = state.getCurrentInnings();
            int sumBatterRuns = 0;
            for (BatterInningsStat bs : finalInn.batterStats.values()) {
                sumBatterRuns += bs.runs;
            }
            assertEquals("Team total must always equal sum(batter runs) + totalExtras",
                    finalInn.totalRuns, sumBatterRuns + finalInn.getTotalExtras());
        }
    }
}
