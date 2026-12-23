package com.example.android.cricketscoreboard.ai;

import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine.CommentaryStyle;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryApprovalState;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentarySource;
import com.example.android.cricketscoreboard.platform.PlatformModels.UmpireDecisionEvent;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.CricketScoringEngine;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Verifies Section 9 & Section 15 Offline AI Commentary guarantees:
 * factual event grounding, replay deduplication, deterministic fallback on LLM failure,
 * umpire event commentary, and human moderation (approve / edit / reject).
 */
public class OfflineAiCommentaryEngineTest {

    @Test
    public void generatesFactualCommentaryDeduplicatesReplaysAndFallsBackOnModelFailure() {
        // Simulate a failing local LLM adapter to verify scoring & fallback resilience
        LocalLlmInferenceAdapter failingAdapter = new LocalLlmInferenceAdapter() {
            @Override
            public ModelRuntimeInfo getRuntimeInfo() {
                return new ModelRuntimeInfo("gemma-2b-int4", "Gemma 2B Int4", 1_500_000_000L, 4096, true, "Apache-2.0");
            }

            @Override
            public boolean isModelReady() {
                return true;
            }

            @Override
            public String generateOffline(String factualEventPrompt, String styleName) {
                throw new RuntimeException("Simulated OOM in local LLM");
            }
        };

        OfflineAiCommentaryEngine engine = new OfflineAiCommentaryEngine(failingAdapter);
        engine.setActiveStyle(CommentaryStyle.ENTHUSIASTIC);

        MatchState state = new MatchState(
                "match-ai-1", CricketRulesProfile.createStandardT20(),
                1, "Titans", 2, "Warriors", MatchLifecycleStatus.PROVISIONAL);

        DeliveryEvent sixEvent = new DeliveryEvent.Builder()
                .setEventUuid("ev-six-1")
                .setMatchUuid("match-ai-1")
                .setInningsNumber(1)
                .setSequenceNumber(1)
                .setStriker(1, "Virat")
                .setNonStriker(2, "Rohit")
                .setBowler(101, "Starc")
                .setRunsOffBat(6)
                .build();

        state = CricketScoringEngine.appendDeliveryOrThrow(state, sixEvent);

        CommentaryEntry entry1 = engine.generateForDelivery("club_1", state, sixEvent, "Over mid-wicket");
        assertNotNull(entry1);
        assertEquals(CommentarySource.AI_GENERATED, entry1.source);
        assertEquals(CommentaryApprovalState.DRAFT, entry1.approvalState);
        assertTrue(entry1.text.contains("SIX"));
        assertTrue(entry1.text.contains("Virat"));
        assertTrue(entry1.text.contains("Over mid-wicket"));

        // Replaying the same eventUuid must return the exact same entry without duplicating
        CommentaryEntry replayed = engine.generateForDelivery("club_1", state, sixEvent, "Over mid-wicket");
        assertSame(entry1, replayed);
        assertEquals(1, engine.getAllEntries().size());

        // Moderation: edit & approve transitions source to AI_EDITED and state to APPROVED
        engine.editAndApproveEntry("ev-six-1", "Virat deposits Starc into the second tier!", "uid_comm_1");
        assertEquals(CommentarySource.AI_EDITED, entry1.source);
        assertEquals(CommentaryApprovalState.APPROVED, entry1.approvalState);
        assertEquals(1, engine.getApprovedEntries().size());

        // Umpire decision commentary is separate and also deduplicated
        UmpireDecisionEvent ump = new UmpireDecisionEvent(
                "match-ai-1", "club_1", "uid_ump_1", "Nitin Menon",
                "ev-six-1", "REVIEW_OVERTURNED", "UltraEdge showed clear spike");
        CommentaryEntry umpEntry = engine.generateForUmpireDecision(state, ump);
        assertNotNull(umpEntry);
        assertTrue(umpEntry.text.contains("Nitin Menon"));
        assertTrue(umpEntry.text.contains("UltraEdge"));

        // Rejecting removes entry from approved list
        engine.rejectEntry(ump.decisionId, "uid_comm_1");
        assertEquals(CommentaryApprovalState.REJECTED, umpEntry.approvalState);
        assertEquals(1, engine.getApprovedEntries().size());
    }
}
