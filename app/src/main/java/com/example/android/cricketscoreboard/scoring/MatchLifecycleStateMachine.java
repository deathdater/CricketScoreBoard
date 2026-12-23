package com.example.android.cricketscoreboard.scoring;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Single authoritative match lifecycle state machine (Section 8).
 *
 * <p>Enforces valid state transitions across both online and offline operations, blocks normal
 * scoring events before {@link LifecycleStage#IN_PROGRESS} or after terminal states, and ensures
 * match completion is strictly idempotent.
 */
public final class MatchLifecycleStateMachine {

    public enum LifecycleStage {
        DRAFT,
        SCHEDULED,
        READY,
        TOSS_COMPLETED,
        IN_PROGRESS,
        INTERRUPTED,
        RESUMED,
        INNINGS_BREAK,
        AWAITING_RESULT_CONFIRMATION,
        COMPLETED,
        ABANDONED,
        CANCELLED,
        NO_RESULT,
        SUSPENDED,
        FORFEITED
    }

    private static final Set<LifecycleStage> TERMINAL_STAGES = EnumSet.of(
            LifecycleStage.COMPLETED,
            LifecycleStage.ABANDONED,
            LifecycleStage.CANCELLED,
            LifecycleStage.NO_RESULT,
            LifecycleStage.FORFEITED
    );

    private static final Map<LifecycleStage, Set<LifecycleStage>> ALLOWED_TRANSITIONS =
            new EnumMap<>(LifecycleStage.class);

    static {
        ALLOWED_TRANSITIONS.put(LifecycleStage.DRAFT, EnumSet.of(
                LifecycleStage.SCHEDULED, LifecycleStage.READY, LifecycleStage.CANCELLED));
        ALLOWED_TRANSITIONS.put(LifecycleStage.SCHEDULED, EnumSet.of(
                LifecycleStage.READY, LifecycleStage.TOSS_COMPLETED, LifecycleStage.CANCELLED, LifecycleStage.FORFEITED));
        ALLOWED_TRANSITIONS.put(LifecycleStage.READY, EnumSet.of(
                LifecycleStage.TOSS_COMPLETED, LifecycleStage.IN_PROGRESS, LifecycleStage.CANCELLED, LifecycleStage.FORFEITED));
        ALLOWED_TRANSITIONS.put(LifecycleStage.TOSS_COMPLETED, EnumSet.of(
                LifecycleStage.IN_PROGRESS, LifecycleStage.INTERRUPTED, LifecycleStage.ABANDONED, LifecycleStage.NO_RESULT));
        ALLOWED_TRANSITIONS.put(LifecycleStage.IN_PROGRESS, EnumSet.of(
                LifecycleStage.INTERRUPTED, LifecycleStage.INNINGS_BREAK,
                LifecycleStage.AWAITING_RESULT_CONFIRMATION, LifecycleStage.SUSPENDED,
                LifecycleStage.ABANDONED, LifecycleStage.NO_RESULT, LifecycleStage.COMPLETED));
        ALLOWED_TRANSITIONS.put(LifecycleStage.INTERRUPTED, EnumSet.of(
                LifecycleStage.RESUMED, LifecycleStage.IN_PROGRESS, LifecycleStage.SUSPENDED,
                LifecycleStage.ABANDONED, LifecycleStage.NO_RESULT));
        ALLOWED_TRANSITIONS.put(LifecycleStage.RESUMED, EnumSet.of(
                LifecycleStage.IN_PROGRESS, LifecycleStage.INTERRUPTED,
                LifecycleStage.INNINGS_BREAK, LifecycleStage.AWAITING_RESULT_CONFIRMATION));
        ALLOWED_TRANSITIONS.put(LifecycleStage.SUSPENDED, EnumSet.of(
                LifecycleStage.RESUMED, LifecycleStage.IN_PROGRESS, LifecycleStage.ABANDONED, LifecycleStage.NO_RESULT));
        ALLOWED_TRANSITIONS.put(LifecycleStage.INNINGS_BREAK, EnumSet.of(
                LifecycleStage.IN_PROGRESS, LifecycleStage.INTERRUPTED,
                LifecycleStage.ABANDONED, LifecycleStage.NO_RESULT));
        ALLOWED_TRANSITIONS.put(LifecycleStage.AWAITING_RESULT_CONFIRMATION, EnumSet.of(
                LifecycleStage.COMPLETED, LifecycleStage.IN_PROGRESS));
        for (LifecycleStage terminal : TERMINAL_STAGES) {
            ALLOWED_TRANSITIONS.put(terminal, EnumSet.noneOf(LifecycleStage.class));
        }
    }

    private MatchLifecycleStateMachine() {
    }

    public static boolean isTerminal(LifecycleStage stage) {
        return stage != null && TERMINAL_STAGES.contains(stage);
    }

    public static boolean canAcceptDeliveries(LifecycleStage stage) {
        return stage == LifecycleStage.IN_PROGRESS || stage == LifecycleStage.RESUMED;
    }

    public static boolean canTransition(LifecycleStage from, LifecycleStage to) {
        if (from == null || to == null) {
            return false;
        }
        // Idempotent self-transition for COMPLETED or same-stage sync replay
        if (from == to) {
            return true;
        }
        Set<LifecycleStage> allowed = ALLOWED_TRANSITIONS.get(from);
        return allowed != null && allowed.contains(to);
    }

    /**
     * Validates and performs a lifecycle transition, throwing {@link IllegalStateException}
     * if the transition violates the match state machine.
     */
    public static LifecycleStage transitionOrThrow(LifecycleStage from, LifecycleStage to) {
        if (!canTransition(from, to)) {
            throw new IllegalStateException(
                    "Invalid match lifecycle transition from " + from + " to " + to + ".");
        }
        return to;
    }

    public static Set<LifecycleStage> getAllowedNextStages(LifecycleStage from) {
        Set<LifecycleStage> set = ALLOWED_TRANSITIONS.get(from);
        return set == null ? Collections.emptySet() : Collections.unmodifiableSet(set);
    }

    public static String describeLifecycleOrder() {
        return String.join(" -> ", Arrays.asList(
                "DRAFT", "SCHEDULED", "READY", "TOSS_COMPLETED", "IN_PROGRESS",
                "INTERRUPTED/RESUMED", "INNINGS_BREAK", "AWAITING_RESULT_CONFIRMATION", "COMPLETED"));
    }
}
