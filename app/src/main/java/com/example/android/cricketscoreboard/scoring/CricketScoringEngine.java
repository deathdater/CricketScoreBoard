package com.example.android.cricketscoreboard.scoring;

import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;
import com.example.android.cricketscoreboard.scoring.MatchState.BatterInningsStat;
import com.example.android.cricketscoreboard.scoring.MatchState.BowlerSpellStat;
import com.example.android.cricketscoreboard.scoring.MatchState.FallOfWicket;
import com.example.android.cricketscoreboard.scoring.MatchState.InningsScorecard;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;
import com.example.android.cricketscoreboard.scoring.MatchState.OverSummary;
import com.example.android.cricketscoreboard.scoring.MatchState.Partnership;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure, deterministic, event-sourced cricket scoring engine independent of Android UI and cloud storage.
 *
 * <p>All totals, batting/bowling scorecards, partnerships, fall of wickets, over summaries, and
 * match results are derived reproducibly from an immutable {@link CricketRulesProfile} and an
 * ordered list of {@link DeliveryEvent} objects.
 */
public final class CricketScoringEngine {

    public static final class ValidationResult {
        public final boolean valid;
        public final String errorMessage;

        private ValidationResult(boolean valid, String errorMessage) {
            this.valid = valid;
            this.errorMessage = errorMessage;
        }

        public static ValidationResult ok() {
            return new ValidationResult(true, "");
        }

        public static ValidationResult error(String message) {
            return new ValidationResult(false, message);
        }
    }

    private CricketScoringEngine() {
    }

    /**
     * Validates a candidate {@link DeliveryEvent} against the current {@link MatchState}
     * and active {@link CricketRulesProfile}.
     */
    public static ValidationResult validateDelivery(MatchState state, DeliveryEvent event) {
        if (state == null || event == null) {
            return ValidationResult.error("Match state and delivery event are required.");
        }
        if (state.lifecycleStatus == MatchLifecycleStatus.FINALIZED
                || MatchLifecycleStateMachine.isTerminal(state.lifecycleStage)) {
            return ValidationResult.error("Match is finalized/terminal (" + state.lifecycleStage + ") and locked against further scoring.");
        }
        if (!MatchLifecycleStateMachine.canAcceptDeliveries(state.lifecycleStage)) {
            return ValidationResult.error("Match cannot accept deliveries in stage " + state.lifecycleStage + ".");
        }
        if (state.matchCompleted) {
            return ValidationResult.error("Match is already completed (" + state.resultText + ").");
        }
        InningsScorecard innings = state.getOrCreateInnings(event.inningsNumber);
        if (innings.inningsClosed) {
            return ValidationResult.error("Innings " + event.inningsNumber + " is already closed (" + innings.closureReason + ").");
        }

        CricketRulesProfile rules = state.rulesProfile;
        boolean isFreeHit = innings.freeHitArmed || event.wasFreeHit;

        // 1. Validate dismissals on Wide deliveries (MCC Law 22)
        if (event.extraType == ExtraType.WIDE && event.dismissalType != DismissalType.NONE) {
            switch (event.dismissalType) {
                case STUMPED:
                case RUN_OUT:
                case HIT_WICKET:
                case OBSTRUCTING_FIELD:
                case RETIRED_HURT:
                case RETIRED_OUT:
                    break;
                default:
                    return ValidationResult.error(
                            "Invalid dismissal on a Wide ball: " + event.dismissalType + " is not permitted under cricket laws.");
            }
        }

        // 2. Validate dismissals on a No-Ball (MCC Law 21)
        if (event.extraType == ExtraType.NO_BALL && event.dismissalType != DismissalType.NONE) {
            switch (event.dismissalType) {
                case RUN_OUT:
                case OBSTRUCTING_FIELD:
                case HIT_BALL_TWICE:
                case RETIRED_HURT:
                case RETIRED_OUT:
                    break;
                default:
                    return ValidationResult.error(
                            "Invalid dismissal on a No-Ball: " + event.dismissalType + " is not permitted.");
            }
        }

        // 3. Validate dismissals on a Free Hit (MCC / ICC Playing Conditions)
        if (isFreeHit && event.dismissalType != DismissalType.NONE) {
            switch (event.dismissalType) {
                case RUN_OUT:
                case OBSTRUCTING_FIELD:
                case HIT_BALL_TWICE:
                case RETIRED_HURT:
                case RETIRED_OUT:
                    break;
                default:
                    return ValidationResult.error(
                            "Free Hit active: batter cannot be dismissed " + event.dismissalType + " on a Free Hit.");
            }
        }

        // 4. Validate bowler over quota and consecutive-over restriction at the start of a new over
        if (innings.ballsInCurrentOver == 0 && event.bowlerId > 0) {
            if (!rules.allowConsecutiveOvers && innings.completedOvers > 0
                    && innings.lastOverBowlerId > 0 && innings.lastOverBowlerId == event.bowlerId) {
                return ValidationResult.error("Bowler " + event.bowlerName
                        + " cannot bowl two consecutive overs under active rules.");
            }
            if (rules.maxOversPerBowler > 0) {
                BowlerSpellStat spell = innings.bowlerStats.get(event.bowlerId);
                if (spell != null && spell.getCompletedOvers() >= rules.maxOversPerBowler) {
                    return ValidationResult.error("Bowler " + spell.playerName
                            + " has already completed the maximum quota of "
                            + rules.maxOversPerBowler + " overs.");
                }
            }
        }

        return ValidationResult.ok();
    }

    /**
     * Validates Powerplay / normal fielding circle restrictions (Section 6.5 &amp; Section 18).
     */
    public static ValidationResult validateFieldingRestrictions(MatchState state, int fieldersOutsideCircle) {
        if (state == null) {
            return ValidationResult.error("Match state is required.");
        }
        InningsScorecard inn = state.getCurrentInnings();
        CricketRulesProfile rules = state.rulesProfile;
        boolean inPowerplay = rules.powerplayOvers > 0 && inn.completedOvers < rules.powerplayOvers;
        int maxAllowed = inPowerplay
                ? rules.maxFieldersOutsideCircleInPowerplay
                : rules.maxFieldersOutsideCircleNormal;
        if (fieldersOutsideCircle > maxAllowed) {
            return ValidationResult.error((inPowerplay ? "Powerplay" : "Fielding")
                    + " violation: max " + maxAllowed + " fielders allowed outside circle, found "
                    + fieldersOutsideCircle + ".");
        }
        return ValidationResult.ok();
    }

    /**
     * Declares the current innings closed when permitted by the active ruleset (Test / Multi-Day).
     */
    public static void declareInnings(MatchState state, String actorUid) {
        if (state == null || !state.rulesProfile.declarationAllowed) {
            throw new IllegalStateException("Innings declaration is not permitted under the active ruleset.");
        }
        InningsScorecard inn = state.getCurrentInnings();
        inn.inningsClosed = true;
        inn.declared = true;
        inn.closureReason = "Declared by " + actorUid;
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.INNINGS_BREAK);
        state.correctionAuditTrail.add("DECLARATION by " + actorUid + " at " + inn.getScoreSlashWickets());
    }

    /**
     * Evaluates follow-on eligibility in multi-innings matches (MCC Law 14).
     */
    public static boolean isFollowOnEligible(MatchState state) {
        if (state == null || !state.rulesProfile.followOnEnabled || state.inningsList.size() < 2) {
            return false;
        }
        InningsScorecard inn1 = state.inningsList.get(0);
        InningsScorecard inn2 = state.inningsList.get(1);
        if (!inn1.inningsClosed || !inn2.inningsClosed) {
            return false;
        }
        int lead = inn1.totalRuns - inn2.totalRuns;
        return lead >= state.rulesProfile.followOnLeadThreshold;
    }

    /**
     * Interrupts a live match (e.g., rain, bad light) using the lifecycle state machine.
     */
    public static void interruptMatch(MatchState state, String reason) {
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.INTERRUPTED);
        state.resultText = "Match Interrupted: " + (reason == null ? "Weather / Conditions" : reason);
    }

    /**
     * Resumes an interrupted match with optional reduced overs and an externally supplied,
     * authorized revised target (never invents an unofficial DLS formula).
     */
    public static void resumeWithRevisedConditions(
            MatchState state,
            int revisedMaxOvers,
            int authorizedRevisedTarget) {
        if (revisedMaxOvers > 0 && !state.rulesProfile.rainReductionSupported) {
            throw new IllegalStateException("Rain-reduced overs are disabled in this ruleset.");
        }
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.RESUMED);
        if (revisedMaxOvers > 0) {
            state.effectiveMaxOversPerInnings = revisedMaxOvers;
        }
        if (authorizedRevisedTarget > 0) {
            state.getCurrentInnings().targetRuns = authorizedRevisedTarget;
            state.resultText = "Resumed — Authorized Revised Target: " + authorizedRevisedTarget
                    + " in " + state.effectiveMaxOversPerInnings + " overs";
        } else {
            state.resultText = "Match Resumed";
        }
    }

    public static void abandonMatch(MatchState state, String reason) {
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.ABANDONED);
        state.matchCompleted = true;
        state.isAbandoned = true;
        state.resultText = "Match Abandoned (" + (reason == null ? "Weather" : reason) + ")";
    }

    public static void declareDraw(MatchState state, String reason) {
        if (!state.rulesProfile.allowDraw) {
            throw new IllegalStateException("Draw is not a permitted outcome in this ruleset.");
        }
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.COMPLETED);
        state.matchCompleted = true;
        state.isDrawn = true;
        state.resultText = "Match Drawn (" + (reason == null ? "Time expired" : reason) + ")";
    }

    public static void declareNoResult(MatchState state, String reason) {
        state.lifecycleStage = MatchLifecycleStateMachine.transitionOrThrow(
                state.lifecycleStage, MatchLifecycleStateMachine.LifecycleStage.NO_RESULT);
        state.matchCompleted = true;
        state.isNoResult = true;
        state.resultText = "No Result (" + (reason == null ? "Insufficient overs" : reason) + ")";
    }

    /**
     * Records a Super Over tie-break outcome when the match is tied and Super Over is enabled.
     */
    public static void recordSuperOverOutcome(MatchState state, int teamASuperOverRuns, int teamBSuperOverRuns) {
        if (!state.isTied || !state.rulesProfile.allowSuperOverOnTie) {
            throw new IllegalStateException("Super Over is only valid for tied matches when enabled by ruleset.");
        }
        state.superOverPlayed = true;
        if (teamASuperOverRuns > teamBSuperOverRuns) {
            state.winnerTeamId = state.teamAId;
            state.isTied = false;
            state.resultText = state.teamAName + " won via Super Over (" + teamASuperOverRuns + " vs " + teamBSuperOverRuns + ")";
        } else if (teamBSuperOverRuns > teamASuperOverRuns) {
            state.winnerTeamId = state.teamBId;
            state.isTied = false;
            state.resultText = state.teamBName + " won via Super Over (" + teamBSuperOverRuns + " vs " + teamASuperOverRuns + ")";
        } else {
            state.resultText = "Super Over Tied (" + teamASuperOverRuns + " - " + teamBSuperOverRuns + ")";
        }
    }

    /**
     * Performs an auditable delivery correction by superseding {@code targetEventUuid} with
     * {@code correctedEvent}, replaying the full match state deterministically, and appending
     * an immutable entry to {@code correctionAuditTrail}.
     */
    public static MatchState correctDeliveryEvent(
            MatchState currentState,
            String targetEventUuid,
            DeliveryEvent correctedEvent,
            String actorUid,
            String reason) {
        if (currentState == null || targetEventUuid == null || correctedEvent == null) {
            throw new IllegalArgumentException("State, targetEventUuid, and correctedEvent are required.");
        }
        List<DeliveryEvent> updatedEvents = new ArrayList<>();
        boolean found = false;
        for (DeliveryEvent ev : currentState.appliedEvents) {
            if (ev.eventUuid.equals(targetEventUuid)) {
                updatedEvents.add(correctedEvent);
                found = true;
            } else {
                updatedEvents.add(ev);
            }
        }
        if (!found) {
            throw new IllegalArgumentException("Target delivery event not found: " + targetEventUuid);
        }
        MatchState replayed = replay(
                currentState.matchUuid,
                currentState.rulesProfile,
                currentState.teamAId,
                currentState.teamAName,
                currentState.teamBId,
                currentState.teamBName,
                updatedEvents,
                currentState.lifecycleStatus);
        replayed.correctionAuditTrail.addAll(currentState.correctionAuditTrail);
        replayed.correctionAuditTrail.add("CORRECTION by " + actorUid + " on " + targetEventUuid
                + " -> " + correctedEvent.eventUuid + " (" + (reason == null ? "Scorer correction" : reason) + ")");
        return replayed;
    }

    /**
     * Reconstructs the entire {@link MatchState} deterministically by replaying an ordered list
     * of {@link DeliveryEvent} objects from scratch.
     *
     * <p>Duplicate events sharing the same {@code eventUuid} are ignored so replay and network
     * retries are strictly idempotent.
     */
    public static MatchState replay(
            String matchUuid,
            CricketRulesProfile rulesProfile,
            int teamAId,
            String teamAName,
            int teamBId,
            String teamBName,
            List<DeliveryEvent> events,
            MatchLifecycleStatus lifecycleStatus) {
        MatchState state = new MatchState(
                matchUuid, rulesProfile, teamAId, teamAName, teamBId, teamBName, lifecycleStatus);
        if (events == null || events.isEmpty()) {
            return state;
        }
        Set<String> seenEventUuids = new HashSet<>();
        int currentOverBowlerRuns = 0;
        int currentOverTotalRuns = 0;
        int currentOverWickets = 0;
        int lastInningsNumber = 1;

        for (DeliveryEvent event : events) {
            if (event == null || seenEventUuids.contains(event.eventUuid)) {
                continue;
            }
            if (event.inningsNumber != lastInningsNumber) {
                // Earlier innings must be closed once deliveries begin in a subsequent innings
                for (int prev = 1; prev < event.inningsNumber; prev++) {
                    InningsScorecard prevInn = state.getOrCreateInnings(prev);
                    if (!prevInn.inningsClosed) {
                        prevInn.inningsClosed = true;
                        if (prevInn.closureReason == null || prevInn.closureReason.isEmpty()) {
                            prevInn.closureReason = "Closed / Declared";
                        }
                    }
                }
                currentOverBowlerRuns = 0;
                currentOverTotalRuns = 0;
                currentOverWickets = 0;
                lastInningsNumber = event.inningsNumber;
            }
            seenEventUuids.add(event.eventUuid);
            int[] overAccumulators = new int[]{currentOverBowlerRuns, currentOverTotalRuns, currentOverWickets};
            applySingleEventInternal(state, event, overAccumulators);
            currentOverBowlerRuns = overAccumulators[0];
            currentOverTotalRuns = overAccumulators[1];
            currentOverWickets = overAccumulators[2];
        }
        return state;
    }

    /**
     * Validates and appends a new {@link DeliveryEvent}, returning the updated {@link MatchState}.
     * Throws {@link IllegalArgumentException} if the delivery violates active rules.
     */
    public static MatchState appendDeliveryOrThrow(MatchState currentState, DeliveryEvent newEvent) {
        ValidationResult vr = validateDelivery(currentState, newEvent);
        if (!vr.valid) {
            throw new IllegalArgumentException(vr.errorMessage);
        }
        List<DeliveryEvent> nextEvents = new ArrayList<>(currentState.appliedEvents);
        nextEvents.add(newEvent);
        return replay(
                currentState.matchUuid,
                currentState.rulesProfile,
                currentState.teamAId,
                currentState.teamAName,
                currentState.teamBId,
                currentState.teamBName,
                nextEvents,
                currentState.lifecycleStatus);
    }

    /**
     * Undoes the most recent delivery event and deterministically recomputes the {@link MatchState}.
     */
    public static MatchState undoLastDelivery(MatchState currentState) {
        if (currentState == null || currentState.appliedEvents.isEmpty()) {
            return currentState;
        }
        List<DeliveryEvent> remaining = new ArrayList<>(
                currentState.appliedEvents.subList(0, currentState.appliedEvents.size() - 1));
        return replay(
                currentState.matchUuid,
                currentState.rulesProfile,
                currentState.teamAId,
                currentState.teamAName,
                currentState.teamBId,
                currentState.teamBName,
                remaining,
                currentState.lifecycleStatus);
    }

    /**
     * Transitions the match to the next innings (e.g., after declaration or innings break).
     */
    public static void startNextInnings(MatchState state) {
        if (state == null || state.matchCompleted) {
            return;
        }
        InningsScorecard current = state.getCurrentInnings();
        if (!current.inningsClosed) {
            current.inningsClosed = true;
            current.closureReason = "Declared / Innings Break";
        }
        int maxInnings = state.rulesProfile.inningsPerTeam * 2;
        if (state.currentInningsNumber < maxInnings) {
            state.currentInningsNumber++;
            state.getOrCreateInnings(state.currentInningsNumber);
        }
    }

    private static void applySingleEventInternal(
            MatchState state,
            DeliveryEvent event,
            int[] overAcc) {
        ValidationResult vr = validateDelivery(state, event);
        if (!vr.valid) {
            return;
        }

        CricketRulesProfile rules = state.rulesProfile;
        state.currentInningsNumber = event.inningsNumber;
        InningsScorecard innings = state.getOrCreateInnings(event.inningsNumber);
        state.appliedEvents.add(event);

        // Bind active striker, non-striker, and bowler identities if supplied
        if (event.strikerId > 0) {
            innings.currentStrikerId = event.strikerId;
            innings.currentStrikerName = event.strikerName;
        }
        if (event.nonStrikerId > 0) {
            innings.currentNonStrikerId = event.nonStrikerId;
            innings.currentNonStrikerName = event.nonStrikerName;
        }
        if (event.bowlerId > 0) {
            innings.currentBowlerId = event.bowlerId;
            innings.currentBowlerName = event.bowlerName;
        }

        BatterInningsStat strikerStat = innings.batterStats.computeIfAbsent(
                innings.currentStrikerId,
                id -> new BatterInningsStat(id, innings.currentStrikerName));
        strikerStat.playerName = innings.currentStrikerName;

        BatterInningsStat nonStrikerStat = innings.batterStats.computeIfAbsent(
                innings.currentNonStrikerId,
                id -> new BatterInningsStat(id, innings.currentNonStrikerName));
        nonStrikerStat.playerName = innings.currentNonStrikerName;

        BowlerSpellStat bowlerStat = innings.bowlerStats.computeIfAbsent(
                innings.currentBowlerId,
                id -> new BowlerSpellStat(id, innings.currentBowlerName, rules.ballsPerOver));
        bowlerStat.playerName = innings.currentBowlerName;

        int batterRuns = 0;
        int bowlerRuns = 0;
        int totalDeliveryRuns = 0;
        int physicalRunsBetweenWickets = 0;
        boolean isLegalDelivery = true;
        boolean batterFacedBall = true;

        switch (event.extraType) {
            case WIDE: {
                int penalty = rules.wideBallPenaltyRuns;
                int additional = event.runsOffBat + event.extraRuns + event.overthrowRuns;
                totalDeliveryRuns = penalty + additional;
                bowlerRuns = totalDeliveryRuns;
                innings.extrasWide += totalDeliveryRuns;
                bowlerStat.wides++;
                physicalRunsBetweenWickets = additional;
                isLegalDelivery = !rules.rebowlWideAndNoBall;
                batterFacedBall = false;
                break;
            }
            case NO_BALL: {
                int penalty = rules.noBallPenaltyRuns;
                batterRuns = event.runsOffBat + event.overthrowRuns;
                totalDeliveryRuns = penalty + batterRuns + event.extraRuns;
                bowlerRuns = totalDeliveryRuns;
                innings.extrasNoBall += penalty + event.extraRuns;
                bowlerStat.noBalls++;
                physicalRunsBetweenWickets = batterRuns + event.extraRuns;
                isLegalDelivery = !rules.rebowlWideAndNoBall;
                batterFacedBall = true;
                break;
            }
            case BYE: {
                int byes = (event.extraRuns > 0 ? event.extraRuns : event.runsOffBat) + event.overthrowRuns;
                totalDeliveryRuns = byes;
                innings.extrasBye += byes;
                physicalRunsBetweenWickets = byes;
                isLegalDelivery = true;
                batterFacedBall = true;
                break;
            }
            case LEG_BYE: {
                int legByes = (event.extraRuns > 0 ? event.extraRuns : event.runsOffBat) + event.overthrowRuns;
                totalDeliveryRuns = legByes;
                innings.extrasLegBye += legByes;
                physicalRunsBetweenWickets = legByes;
                isLegalDelivery = true;
                batterFacedBall = true;
                break;
            }
            case PENALTY: {
                int pen = event.extraRuns > 0 ? event.extraRuns : 5;
                totalDeliveryRuns = pen;
                innings.extrasPenalty += pen;
                physicalRunsBetweenWickets = 0;
                isLegalDelivery = false;
                batterFacedBall = false;
                break;
            }
            case NONE:
            default: {
                batterRuns = event.runsOffBat + event.overthrowRuns;
                totalDeliveryRuns = batterRuns;
                bowlerRuns = batterRuns;
                physicalRunsBetweenWickets = batterRuns;
                isLegalDelivery = true;
                batterFacedBall = true;
                break;
            }
        }

        // Update team, batter, bowler, and partnership totals
        innings.totalRuns += totalDeliveryRuns;
        strikerStat.runs += batterRuns;
        if (event.isBoundaryFour && batterRuns >= 4) {
            strikerStat.fours++;
        }
        if (event.isBoundarySix && batterRuns >= 6) {
            strikerStat.sixes++;
        }
        if (batterFacedBall) {
            strikerStat.ballsFaced++;
            if (batterRuns == 0) {
                strikerStat.dotBalls++;
            }
            innings.currentPartnership.totalBalls++;
        }
        innings.currentPartnership.totalRuns += totalDeliveryRuns;
        if (innings.currentStrikerId == innings.currentPartnership.batter1Id) {
            innings.currentPartnership.batter1Runs += batterRuns;
        } else {
            innings.currentPartnership.batter2Runs += batterRuns;
        }
        innings.currentPartnership.extrasInPartnership += (totalDeliveryRuns - batterRuns);

        bowlerStat.runsConceded += bowlerRuns;
        overAcc[0] += bowlerRuns;
        overAcc[1] += totalDeliveryRuns;

        if (isLegalDelivery) {
            innings.totalLegalBalls++;
            innings.ballsInCurrentOver++;
            bowlerStat.legalBallsBowled++;
            if (bowlerRuns == 0) {
                bowlerStat.dotBalls++;
            }
        }

        // Update Free Hit state machine
        if (event.extraType == ExtraType.NO_BALL && rules.freeHitAfterNoBall) {
            innings.freeHitArmed = true;
        } else if (isLegalDelivery) {
            innings.freeHitArmed = false;
        }

        // Record ball token and commentary
        String token = event.toBallToken();
        innings.currentOverTokens.add(token);
        innings.legacyCommentaryBuilder.append(";").append(token);
        String overBallLabel = innings.completedOvers + "." + innings.ballsInCurrentOver;
        String commLine = overBallLabel + " " + innings.currentBowlerName + " to "
                + innings.currentStrikerName + ": " + token
                + (event.note.isEmpty() ? "" : " (" + event.note + ")");
        innings.commentaryLog.add(commLine);

        // Strike rotation from physical runs or batters crossing before catch
        boolean swapEnds = ((physicalRunsBetweenWickets % 2) != 0) || event.crossedBeforeCatch;
        if (swapEnds) {
            swapBattersAtCrease(innings);
        }

        // Handle dismissals or compulsory retirement
        if (event.dismissalType == DismissalType.RETIRED_HURT) {
            int hurtId = event.dismissedPlayerId > 0 ? event.dismissedPlayerId : event.strikerId;
            BatterInningsStat hurtStat = innings.batterStats.getOrDefault(hurtId, strikerStat);
            hurtStat.retiredHurt = true;
            hurtStat.isOut = false;
            bringInNextBatter(innings, hurtId, event.newBatterId, event.newBatterName);
        } else if (event.isTeamWicket()) {
            innings.wickets++;
            overAcc[2]++;
            int outId = event.dismissedPlayerId > 0 ? event.dismissedPlayerId : event.strikerId;
            BatterInningsStat outStat = innings.batterStats.getOrDefault(outId, strikerStat);
            outStat.isOut = true;
            outStat.retiredHurt = false;
            outStat.dismissalType = event.dismissalType;
            outStat.dismissedByBowler = innings.currentBowlerName;
            outStat.fielderName = event.fielderName;

            if (event.isBowlerWicket()) {
                bowlerStat.wickets++;
            }

            innings.fallOfWickets.add(new FallOfWicket(
                    innings.wickets,
                    innings.totalRuns,
                    innings.getOversNotation(),
                    outStat.playerId,
                    outStat.playerName,
                    outStat.getDismissalDescription()));

            if (innings.wickets < rules.getMaxWicketsPerInnings()) {
                bringInNextBatter(innings, outId, event.newBatterId, event.newBatterName);
            }
        } else if (rules.retireAtScore > 0 && strikerStat.runs >= rules.retireAtScore) {
            strikerStat.retiredHurt = true;
            strikerStat.isOut = false;
            bringInNextBatter(innings, strikerStat.playerId, event.newBatterId, event.newBatterName);
        }

        // Check End of Over progression
        if (innings.ballsInCurrentOver >= rules.ballsPerOver) {
            boolean isMaiden = (overAcc[0] == 0);
            if (isMaiden) {
                bowlerStat.maidens++;
            }
            innings.overSummaries.add(new OverSummary(
                    innings.completedOvers + 1,
                    innings.currentBowlerName,
                    overAcc[1],
                    overAcc[2],
                    isMaiden,
                    Collections.unmodifiableList(new ArrayList<>(innings.currentOverTokens)),
                    innings.totalRuns,
                    innings.wickets));

            innings.completedOvers++;
            innings.lastOverBowlerId = innings.currentBowlerId;
            innings.ballsInCurrentOver = 0;
            innings.currentOverTokens.clear();
            innings.legacyCommentaryBuilder.append("||");
            overAcc[0] = 0;
            overAcc[1] = 0;
            overAcc[2] = 0;

            // Swap ends at end of over
            swapBattersAtCrease(innings);
        }

        // Evaluate Innings Completion & Match Result
        evaluateInningsAndMatchStatus(state, innings);
    }

    private static void swapBattersAtCrease(InningsScorecard innings) {
        int tmpId = innings.currentStrikerId;
        String tmpName = innings.currentStrikerName;
        innings.currentStrikerId = innings.currentNonStrikerId;
        innings.currentStrikerName = innings.currentNonStrikerName;
        innings.currentNonStrikerId = tmpId;
        innings.currentNonStrikerName = tmpName;
    }

    private static void bringInNextBatter(
            InningsScorecard innings,
            int outgoingPlayerId,
            int explicitNewBatterId,
            String explicitNewBatterName) {
        int nextId = explicitNewBatterId > 0 ? explicitNewBatterId : (innings.batterStats.size() + 1);
        while (innings.batterStats.containsKey(nextId) && explicitNewBatterId <= 0) {
            nextId++;
        }
        String nextName = (explicitNewBatterName != null && !explicitNewBatterName.isEmpty())
                ? explicitNewBatterName : ("Batter " + nextId);

        innings.batterStats.computeIfAbsent(nextId, id -> new BatterInningsStat(id, nextName));

        if (innings.currentStrikerId == outgoingPlayerId) {
            innings.currentStrikerId = nextId;
            innings.currentStrikerName = nextName;
        } else if (innings.currentNonStrikerId == outgoingPlayerId) {
            innings.currentNonStrikerId = nextId;
            innings.currentNonStrikerName = nextName;
        } else {
            innings.currentStrikerId = nextId;
            innings.currentStrikerName = nextName;
        }

        innings.currentPartnership = new Partnership(
                innings.currentStrikerId,
                innings.currentStrikerName,
                innings.currentNonStrikerId,
                innings.currentNonStrikerName);
    }

    private static void evaluateInningsAndMatchStatus(MatchState state, InningsScorecard innings) {
        CricketRulesProfile rules = state.rulesProfile;
        int maxWickets = rules.getMaxWicketsPerInnings();

        // Check if chasing team reached target
        if (innings.targetRuns > 0 && innings.totalRuns >= innings.targetRuns) {
            innings.inningsClosed = true;
            innings.closureReason = "Target reached";
            state.matchCompleted = true;
            state.winnerTeamId = innings.battingTeamId;
            state.isTied = false;
            int wicketsRemaining = Math.max(1, maxWickets - innings.wickets);
            state.resultText = innings.battingTeamName + " won by " + wicketsRemaining
                    + (wicketsRemaining == 1 ? " wicket" : " wickets");
            return;
        }

        int effectiveOversLimit = state.effectiveMaxOversPerInnings > 0
                ? state.effectiveMaxOversPerInnings : rules.maxOversPerInnings;
        if (innings.wickets >= maxWickets) {
            innings.inningsClosed = true;
            innings.closureReason = "All out";
        } else if (effectiveOversLimit > 0 && innings.completedOvers >= effectiveOversLimit) {
            innings.inningsClosed = true;
            innings.closureReason = "Overs completed";
        }

        if (!innings.inningsClosed) {
            if (innings.targetRuns > 0) {
                int needed = innings.targetRuns - innings.totalRuns;
                int ballsLeft = Math.max(0, rules.getMaxLegalBallsPerInnings() - innings.totalLegalBalls);
                state.resultText = innings.battingTeamName + " need " + needed + " runs in " + ballsLeft + " balls";
            } else {
                state.resultText = innings.getFormattedSummaryLine();
            }
            return;
        }

        // If 1st innings of a 1-innings-per-side match just closed, set target for 2nd innings
        int totalMatchInnings = rules.inningsPerTeam * 2;
        if (innings.inningsNumber == 1 && totalMatchInnings == 2) {
            int target = innings.totalRuns + 1;
            state.resultText = innings.battingTeamName + " scored " + innings.totalRuns + "/" + innings.wickets
                    + ". Target for " + innings.bowlingTeamName + ": " + target;
            return;
        }

        // If final innings closed without reaching target, determine winner or tie
        if (innings.inningsNumber == totalMatchInnings && state.inningsList.size() >= 2) {
            InningsScorecard first = state.inningsList.get(0);
            state.matchCompleted = true;
            if (innings.totalRuns > first.totalRuns) {
                state.winnerTeamId = innings.battingTeamId;
                state.isTied = false;
                int wicketsRemaining = Math.max(1, maxWickets - innings.wickets);
                state.resultText = innings.battingTeamName + " won by " + wicketsRemaining
                        + (wicketsRemaining == 1 ? " wicket" : " wickets");
            } else if (first.totalRuns > innings.totalRuns) {
                state.winnerTeamId = first.battingTeamId;
                state.isTied = false;
                int margin = first.totalRuns - innings.totalRuns;
                state.resultText = first.battingTeamName + " won by " + margin
                        + (margin == 1 ? " run" : " runs");
            } else {
                state.winnerTeamId = 0;
                state.isTied = true;
                state.resultText = "Match Tied (" + first.totalRuns + " - " + innings.totalRuns + ")"
                        + (rules.allowSuperOverOnTie ? " • Super Over Eligible" : "");
            }
        }
    }
}
