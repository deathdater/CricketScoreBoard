package com.example.android.cricketscoreboard.ai;

import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryApprovalState;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentarySource;
import com.example.android.cricketscoreboard.platform.PlatformModels.UmpireDecisionEvent;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.MatchState.BatterInningsStat;
import com.example.android.cricketscoreboard.scoring.MatchState.InningsScorecard;
import com.example.android.cricketscoreboard.scoring.MatchState.OverSummary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lightweight, offline-first AI Cricket Commentary Engine independent of Firebase and
 * {@code CricketScoringEngine}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Consumes ONLY verified {@link DeliveryEvent}, {@link UmpireDecisionEvent}, and human notes.</li>
 *   <li>Never modifies {@link MatchState}, runs, wickets, or official match results.</li>
 *   <li>Deduplicates by {@code eventUuid} so replayed or synced events never create duplicate lines.</li>
 *   <li>Uses an optional {@link LocalLlmInferenceAdapter} when enabled and installed, with an
 *       instant, zero-dependency deterministic fallback that works 100% offline on every Android device.</li>
 *   <li>Clearly marks generated items as {@link CommentarySource#AI_GENERATED} in {@code DRAFT} state
 *       until approved, edited, or rejected by an authorized Commentator or ClubAdmin.</li>
 * </ul>
 */
public final class OfflineAiCommentaryEngine {

    public enum CommentaryStyle {
        PROFESSIONAL,
        ENTHUSIASTIC,
        CONVERSATIONAL,
        CONCISE,
        REGIONAL_HINGLISH
    }

    private boolean aiEnabled = true;
    private CommentaryStyle activeStyle = CommentaryStyle.PROFESSIONAL;
    private LocalLlmInferenceAdapter localLlmAdapter;

    // Deduplication map keyed by linkedEventUuid -> CommentaryEntry
    private final Map<String, CommentaryEntry> entriesByEventUuid = new LinkedHashMap<>();

    public OfflineAiCommentaryEngine() {
        this(null);
    }

    public OfflineAiCommentaryEngine(LocalLlmInferenceAdapter localLlmAdapter) {
        this.localLlmAdapter = localLlmAdapter;
    }

    public boolean isAiEnabled() {
        return aiEnabled;
    }

    public void setAiEnabled(boolean enabled) {
        this.aiEnabled = enabled;
    }

    public CommentaryStyle getActiveStyle() {
        return activeStyle;
    }

    public void setActiveStyle(CommentaryStyle style) {
        if (style != null) {
            this.activeStyle = style;
        }
    }

    public void setLocalLlmAdapter(LocalLlmInferenceAdapter adapter) {
        this.localLlmAdapter = adapter;
    }

    public String getRuntimeStatusSummary() {
        if (!aiEnabled) {
            return "Offline AI Commentary: Disabled";
        }
        if (localLlmAdapter != null && localLlmAdapter.isModelReady()) {
            LocalLlmInferenceAdapter.ModelRuntimeInfo info = localLlmAdapter.getRuntimeInfo();
            return "On-Device LLM Ready: " + info.displayName + " (" + activeStyle.name() + ")";
        }
        return "Offline Deterministic Engine Active (" + activeStyle.name() + " • 0 MB extra storage)";
    }

    /**
     * Generates (or returns the already-generated) commentary entry for a verified {@link DeliveryEvent}.
     * Replaying the same {@code eventUuid} returns the existing entry without duplicating commentary.
     */
    public CommentaryEntry generateForDelivery(
            String clubId,
            MatchState state,
            DeliveryEvent event,
            String humanContextNote) {
        if (!aiEnabled || state == null || event == null) {
            return null;
        }
        if (entriesByEventUuid.containsKey(event.eventUuid)) {
            return entriesByEventUuid.get(event.eventUuid);
        }

        InningsScorecard inn = state.getCurrentInnings();
        String overLabel = inn.getOversNotation();
        String factualPrompt = buildFactualDeliveryPrompt(state, inn, event, humanContextNote);

        String generatedText = null;
        if (localLlmAdapter != null && localLlmAdapter.isModelReady()) {
            try {
                String candidate = localLlmAdapter.generateOffline(factualPrompt, activeStyle.name());
                if (candidate != null && !candidate.trim().isEmpty()) {
                    generatedText = candidate.trim();
                }
            } catch (Throwable ignored) {
                // Model failure must never crash scoring; seamlessly fall back to deterministic generator.
            }
        }
        if (generatedText == null) {
            generatedText = buildDeterministicDeliveryLine(state, inn, event, humanContextNote);
        }

        CommentaryEntry entry = new CommentaryEntry(
                state.matchUuid,
                clubId,
                event.eventUuid,
                overLabel,
                generatedText,
                CommentarySource.AI_GENERATED,
                "offline-ai",
                activeStyle.name());
        entriesByEventUuid.put(event.eventUuid, entry);
        return entry;
    }

    /**
     * Generates an official commentary line for a verified {@link UmpireDecisionEvent},
     * deduplicated by {@code decisionId}.
     */
    public CommentaryEntry generateForUmpireDecision(
            MatchState state,
            UmpireDecisionEvent decision) {
        if (!aiEnabled || state == null || decision == null) {
            return null;
        }
        if (entriesByEventUuid.containsKey(decision.decisionId)) {
            return entriesByEventUuid.get(decision.decisionId);
        }
        InningsScorecard inn = state.getCurrentInnings();
        String text = String.format(Locale.US,
                "[Official Umpire %s] %s: %s",
                decision.umpireName,
                decision.decisionType.replace('_', ' '),
                decision.observationNote.isEmpty() ? "Confirmed on field." : decision.observationNote);

        CommentaryEntry entry = new CommentaryEntry(
                state.matchUuid,
                decision.clubId,
                decision.decisionId,
                inn.getOversNotation(),
                text,
                CommentarySource.AI_GENERATED,
                "offline-ai",
                activeStyle.name());
        entriesByEventUuid.put(decision.decisionId, entry);
        return entry;
    }

    /**
     * Generates commentary sequentially for a batch of queued offline delivery events in order,
     * preserving event ordering and preventing duplicates.
     */
    public List<CommentaryEntry> generateBatchForQueuedEvents(
            String clubId,
            MatchState state,
            List<DeliveryEvent> orderedEvents) {
        List<CommentaryEntry> produced = new ArrayList<>();
        if (!aiEnabled || state == null || orderedEvents == null) {
            return produced;
        }
        for (DeliveryEvent ev : orderedEvents) {
            CommentaryEntry entry = generateForDelivery(clubId, state, ev, ev.note);
            if (entry != null) {
                produced.add(entry);
            }
        }
        return produced;
    }

    /**
     * Generates an end-of-over summary commentary line.
     */
    public String generateOverSummary(MatchState state, OverSummary overSummary) {
        if (state == null || overSummary == null) {
            return "";
        }
        InningsScorecard inn = state.getCurrentInnings();
        if (overSummary.isMaiden) {
            return String.format(Locale.US,
                    "End of Over %d: MAIDEN over by %s! %s stand at %d/%d (CRR %.2f).",
                    overSummary.overNumber, overSummary.bowlerName, inn.battingTeamName,
                    overSummary.cumulativeRunsAfterOver, overSummary.cumulativeWicketsAfterOver,
                    inn.getCurrentRunRate());
        }
        return String.format(Locale.US,
                "End of Over %d: %d runs, %d wicket(s) off %s. %s are %d/%d (CRR %.2f).",
                overSummary.overNumber, overSummary.runsInOver, overSummary.wicketsInOver,
                overSummary.bowlerName, inn.battingTeamName,
                overSummary.cumulativeRunsAfterOver, overSummary.cumulativeWicketsAfterOver,
                inn.getCurrentRunRate());
    }

    /**
     * Approves an AI-generated commentary draft without altering text.
     */
    public void approveEntry(String linkedEventUuid, String reviewerUid) {
        CommentaryEntry entry = entriesByEventUuid.get(linkedEventUuid);
        if (entry != null) {
            entry.approvalState = CommentaryApprovalState.APPROVED;
            entry.authorUid = reviewerUid;
        }
    }

    /**
     * Edits and approves an AI-generated commentary draft, marking its source as {@link CommentarySource#AI_EDITED}.
     */
    public void editAndApproveEntry(String linkedEventUuid, String editedText, String reviewerUid) {
        CommentaryEntry entry = entriesByEventUuid.get(linkedEventUuid);
        if (entry != null && editedText != null && !editedText.trim().isEmpty()) {
            entry.text = editedText.trim();
            entry.source = CommentarySource.AI_EDITED;
            entry.approvalState = CommentaryApprovalState.APPROVED;
            entry.authorUid = reviewerUid;
        }
    }

    /**
     * Rejects an AI-generated commentary draft so it is excluded from public publication.
     */
    public void rejectEntry(String linkedEventUuid, String reviewerUid) {
        CommentaryEntry entry = entriesByEventUuid.get(linkedEventUuid);
        if (entry != null) {
            entry.approvalState = CommentaryApprovalState.REJECTED;
            entry.authorUid = reviewerUid;
        }
    }

    public List<CommentaryEntry> getAllEntries() {
        return Collections.unmodifiableList(new ArrayList<>(entriesByEventUuid.values()));
    }

    public List<CommentaryEntry> getApprovedEntries() {
        List<CommentaryEntry> out = new ArrayList<>();
        for (CommentaryEntry e : entriesByEventUuid.values()) {
            if (e.approvalState == CommentaryApprovalState.APPROVED) {
                out.add(e);
            }
        }
        return out;
    }

    private String buildFactualDeliveryPrompt(
            MatchState state,
            InningsScorecard inn,
            DeliveryEvent event,
            String humanNote) {
        return String.format(Locale.US,
                "Match=%s vs %s | Score=%d/%d (%s ov) | Bowler=%s | Striker=%s | RunsOffBat=%d | Extra=%s(%d) | Dismissal=%s | Note=%s",
                state.teamAName, state.teamBName, inn.totalRuns, inn.wickets, inn.getOversNotation(),
                event.bowlerName, event.strikerName, event.runsOffBat,
                event.extraType.name(), event.extraRuns, event.dismissalType.name(),
                humanNote == null ? "" : humanNote);
    }

    private String buildDeterministicDeliveryLine(
            MatchState state,
            InningsScorecard inn,
            DeliveryEvent event,
            String humanNote) {
        StringBuilder sb = new StringBuilder();
        String bowler = event.bowlerName;
        String striker = event.strikerName;

        if (event.isTeamWicket()) {
            switch (activeStyle) {
                case ENTHUSIASTIC:
                    sb.append("WICKET! Breakthrough for ").append(bowler).append("! ")
                            .append(event.dismissedPlayerName.isEmpty() ? striker : event.dismissedPlayerName)
                            .append(" departs (").append(event.dismissalType.name().replace('_', ' '))
                            .append("). Score: ").append(inn.totalRuns).append("/").append(inn.wickets).append(".");
                    break;
                case REGIONAL_HINGLISH:
                    sb.append("OUT! Kya zabardast wicket ").append(bowler).append(" ke dwara! ")
                            .append(event.dismissedPlayerName.isEmpty() ? striker : event.dismissedPlayerName)
                            .append(" pavilion laute (").append(event.dismissalType.name().replace('_', ' '))
                            .append("). Score ").append(inn.totalRuns).append("/").append(inn.wickets).append(".");
                    break;
                case CONCISE:
                    sb.append("OUT: ").append(event.dismissedPlayerName.isEmpty() ? striker : event.dismissedPlayerName)
                            .append(" (").append(event.dismissalType.name().replace('_', ' '))
                            .append(") b ").append(bowler).append(". ").append(inn.totalRuns).append("/").append(inn.wickets).append(".");
                    break;
                default:
                    sb.append("Wicket! ").append(bowler).append(" strikes — ")
                            .append(event.dismissedPlayerName.isEmpty() ? striker : event.dismissedPlayerName)
                            .append(" is dismissed (").append(event.dismissalType.name().replace('_', ' '))
                            .append("). ").append(inn.battingTeamName).append(" are ")
                            .append(inn.totalRuns).append("/").append(inn.wickets).append(".");
                    break;
            }
        } else if (event.dismissalType == DismissalType.RETIRED_HURT) {
            sb.append(striker).append(" retires hurt and walks off for treatment. Score remains ")
                    .append(inn.totalRuns).append("/").append(inn.wickets).append(".");
        } else if (event.extraType == ExtraType.WIDE) {
            sb.append("Wide signalled against ").append(bowler).append(". Extra run(s) added; ")
                    .append(inn.battingTeamName).append(" move to ").append(inn.totalRuns).append("/").append(inn.wickets).append(".");
        } else if (event.extraType == ExtraType.NO_BALL) {
            sb.append("No-ball from ").append(bowler).append("!");
            if (event.runsOffBat > 0) {
                sb.append(" ").append(striker).append(" scores ").append(event.runsOffBat).append(" off it.");
            }
            if (state.rulesProfile.freeHitAfterNoBall) {
                sb.append(" Free Hit coming up next!");
            }
        } else if (event.isBoundarySix) {
            switch (activeStyle) {
                case ENTHUSIASTIC:
                    sb.append("MASSIVE SIX! ").append(striker).append(" launches ").append(bowler)
                            .append(" cleanly over the ropes!");
                    break;
                case REGIONAL_HINGLISH:
                    sb.append("SHANDAAR CHHAKKA! ").append(striker).append(" ne ").append(bowler)
                            .append(" ki gend ko seema rekha ke paar bheja!");
                    break;
                case CONCISE:
                    sb.append("SIX by ").append(striker).append(" off ").append(bowler).append(".");
                    break;
                default:
                    sb.append("Six! Clean strike by ").append(striker).append(" off ").append(bowler)
                            .append(" for maximum runs.");
                    break;
            }
        } else if (event.isBoundaryFour) {
            if (activeStyle == CommentaryStyle.ENTHUSIASTIC) {
                sb.append("CRACKING FOUR! ").append(striker).append(" pierces the gap off ").append(bowler).append("!");
            } else if (activeStyle == CommentaryStyle.REGIONAL_HINGLISH) {
                sb.append("BEHTAREEN CHAUKA! ").append(striker).append(" ne ").append(bowler)
                        .append(" par chaar run batore.");
            } else {
                sb.append("Four runs! ").append(striker).append(" finds the boundary off ").append(bowler).append(".");
            }
        } else if (event.runsOffBat == 0 && event.extraType == ExtraType.NONE) {
            sb.append(bowler).append(" to ").append(striker).append(", dot ball — tight line and length.");
        } else {
            sb.append(bowler).append(" to ").append(striker).append(", ")
                    .append(event.runsOffBat + event.extraRuns).append(" run(s) taken.");
        }

        // Milestone callout based strictly on verified batter stat
        BatterInningsStat bStat = inn.batterStats.get(event.strikerId);
        if (bStat != null && event.runsOffBat > 0) {
            int prevRuns = bStat.runs - event.runsOffBat;
            if (prevRuns < 50 && bStat.runs >= 50) {
                sb.append(" MILESTONE: Half-century for ").append(bStat.playerName)
                        .append(" (").append(bStat.runs).append(" off ").append(bStat.ballsFaced).append(" balls)!");
            } else if (prevRuns < 100 && bStat.runs >= 100) {
                sb.append(" MILESTONE: Century for ").append(bStat.playerName)
                        .append(" (").append(bStat.runs).append(" off ").append(bStat.ballsFaced).append(" balls)!");
            }
        }

        if (humanNote != null && !humanNote.trim().isEmpty()) {
            sb.append(" [Note: ").append(humanNote.trim()).append("]");
        }
        return sb.toString();
    }
}
