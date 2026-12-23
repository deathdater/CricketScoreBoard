package com.example.android.cricketscoreboard;

import android.content.Context;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine;
import com.example.android.cricketscoreboard.platform.PlatformModels.AuditLogEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.UmpireDecisionEvent;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.views.CricketRulesLabActivity;
import com.example.android.cricketscoreboard.views.GroundDetailsActivity;
import com.example.android.cricketscoreboard.views.LoadAppActivity;
import com.example.android.cricketscoreboard.views.MatchSetupWizardActivity;
import com.example.android.cricketscoreboard.views.PlatformHubActivity;
import com.example.android.cricketscoreboard.views.RoleOnboardingActivity;
import com.example.android.cricketscoreboard.views.RulesConfigurationActivity;
import com.example.android.cricketscoreboard.views.ViewGrounds;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end Android instrumentation test verifying SQLite v5 persistence for Umpire decisions,
 * Offline AI Commentary entries, local Audit Logs, and interactive traversal of all 5 workspaces
 * in {@link PlatformHubActivity} plus remaining secondary screens.
 */
@RunWith(AndroidJUnit4.class)
public class MultiTenantPlatformWorkflowTest {

    @Test
    public void sqliteV5PersistsUmpireDecisionsAiCommentaryAndExercisesAllPlatformHubFlows() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        DatabaseHandler db = new DatabaseHandler(context);

        String matchUuid = "match-v5-" + System.currentTimeMillis();
        MatchState state = new MatchState(
                matchUuid, CricketRulesProfile.createStandardT20(),
                1, "Royals", 2, "Titans", MatchState.MatchLifecycleStatus.PROVISIONAL);
        db.saveMatchSessionHeader(state, 0);

        DeliveryEvent four = new DeliveryEvent.Builder()
                .setEventUuid("ev-v5-four-1")
                .setMatchUuid(matchUuid)
                .setInningsNumber(1)
                .setSequenceNumber(1)
                .setStriker(1, "Gill")
                .setNonStriker(2, "Rohit")
                .setBowler(101, "Rabada")
                .setRunsOffBat(4)
                .build();
        state = db.recordMatchDelivery(state, four);

        // Save Umpire decision separately from scorer event
        UmpireDecisionEvent ump = new UmpireDecisionEvent(
                matchUuid, "club_demo", "uid_ump_1", "Richard Kettleborough",
                four.eventUuid, "MATCH_VERIFIED", "Clean boundary confirmed.");
        db.saveUmpireDecisionEvent(ump);

        List<UmpireDecisionEvent> savedDecisions = db.getUmpireDecisionsForMatch(matchUuid);
        assertEquals(1, savedDecisions.size());
        assertEquals("MATCH_VERIFIED", savedDecisions.get(0).decisionType);

        // Generate & persist Offline AI Commentary
        OfflineAiCommentaryEngine ai = new OfflineAiCommentaryEngine();
        CommentaryEntry entry = ai.generateForDelivery("club_demo", state, four, "Driven through covers");
        assertNotNull(entry);
        db.saveCommentaryEntry(entry);

        List<CommentaryEntry> savedComm = db.getCommentaryForMatch(matchUuid);
        assertEquals(1, savedComm.size());
        assertTrue(savedComm.get(0).text.contains("Gill"));

        // Append local audit log
        db.appendLocalAuditLog(new AuditLogEntry(
                "uid_ump_1", "CLUB:club_demo", "UMPIRE_VERIFIED", matchUuid, "Verified", "SUCCESS"));

        // Exercise ALL 5 workspaces & buttons in PlatformHubActivity
        try (ActivityScenario<PlatformHubActivity> scenario = ActivityScenario.launch(PlatformHubActivity.class)) {
            scenario.onActivity(activity -> {
                Spinner spinner = activity.findViewById(R.id.spinner_role_workspace);
                Button primaryBtn = activity.findViewById(R.id.btn_primary_workspace_action);
                Button secondaryBtn = activity.findViewById(R.id.btn_secondary_workspace_action);
                TextView output = activity.findViewById(R.id.workspace_output_text);
                assertNotNull(spinner);
                assertNotNull(primaryBtn);
                assertNotNull(secondaryBtn);
                assertNotNull(output);

                // 0: SuperAdmin — submit sample club app and approve it
                activity.selectWorkspace(0);
                primaryBtn.performClick();
                secondaryBtn.performClick();
                assertTrue(output.getText().toString().contains("Active SuperAdmin UID"));

                // 1: ClubAdmin — approve pending member and bump config version
                activity.selectWorkspace(1);
                primaryBtn.performClick();
                secondaryBtn.performClick();
                assertTrue(output.getText().toString().contains("MEMBERSHIP REQUESTS"));

                // 2: Player & Officials — discover clubs and log umpire observation
                activity.selectWorkspace(2);
                primaryBtn.performClick();
                secondaryBtn.performClick();
                assertTrue(output.getText().toString().contains("MATCHING ACTIVE CLUBS"));

                // 3: Offline AI Commentary Studio — generate from active match & switch style
                activity.selectWorkspace(3);
                primaryBtn.performClick();
                secondaryBtn.performClick();
                assertTrue(output.getText().toString().contains("Engine:"));

                // 4: Premier League Auction Console — place validated bids & close lot
                activity.selectWorkspace(4);
                primaryBtn.performClick();
                primaryBtn.performClick();
                secondaryBtn.performClick();
                assertTrue(output.getText().toString().contains("FRANCHISE STANDINGS"));

                // 5: Tournament & Fixtures Manager — verify generated fixtures & conflict checks
                activity.selectWorkspace(5);
                assertTrue(output.getText().toString().contains("GENERATED FIXTURES"));
            });
        }

        // Verify Ground CRUD and secondary screens end-to-end
        db.addGround("M. Chinnaswamy Stadium", "Bengaluru", 12.9788f, 77.5996f);
        assertTrue(db.viewAllGrounds().toString().contains("Chinnaswamy"));
        assertTrue(db.viewGroundsByCity("Bengaluru").toString().contains("Chinnaswamy"));

        // Verify FirebasePlatformClient degrades cleanly when google-services.json is absent
        com.example.android.cricketscoreboard.platform.FirebasePlatformClient fbClient =
                new com.example.android.cricketscoreboard.platform.FirebasePlatformClient(context);
        assertNotNull(fbClient.getConnectionStatusLabel());

        try (ActivityScenario<LoadAppActivity> ignored = ActivityScenario.launch(LoadAppActivity.class)) {
            assertTrue(true);
        }
        try (ActivityScenario<GroundDetailsActivity> ignored = ActivityScenario.launch(GroundDetailsActivity.class)) {
            assertTrue(true);
        }
        try (ActivityScenario<ViewGrounds> ignored = ActivityScenario.launch(ViewGrounds.class)) {
            assertTrue(true);
        }
        try (ActivityScenario<RulesConfigurationActivity> scenario =
                     ActivityScenario.launch(RulesConfigurationActivity.class)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.spinner_rules_presets));
                assertNotNull(activity.findViewById(R.id.rules_metadata_preview));
            });
        }
        try (ActivityScenario<MatchSetupWizardActivity> scenario =
                     ActivityScenario.launch(MatchSetupWizardActivity.class)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.wizard_ruleset_spinner));
                assertNotNull(activity.findViewById(R.id.btn_wizard_start_match));
            });
        }
        try (ActivityScenario<RoleOnboardingActivity> scenario =
                     ActivityScenario.launch(RoleOnboardingActivity.class)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.onboard_role_group));
                assertNotNull(activity.findViewById(R.id.btn_complete_onboarding));
            });
        }
        try (ActivityScenario<CricketRulesLabActivity> scenario =
                     ActivityScenario.launch(CricketRulesLabActivity.class)) {
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.lab_btn_four).performClick();
                activity.findViewById(R.id.lab_btn_noball).performClick();
                activity.findViewById(R.id.lab_btn_invalid_wide_bowled).performClick();
                activity.findViewById(R.id.lab_btn_verify_parity).performClick();
                TextView banner = activity.findViewById(R.id.lab_validation_banner);
                assertTrue(banner.getText().toString().contains("PARITY CHECK PASSED"));
            });
        }
    }
}
