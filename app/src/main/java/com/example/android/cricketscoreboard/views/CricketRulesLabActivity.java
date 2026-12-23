package com.example.android.cricketscoreboard.views;

import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.scoring.CricketAnalyticsCalculator;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.CricketScoringEngine;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.DismissalType;
import com.example.android.cricketscoreboard.scoring.DeliveryEvent.ExtraType;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.MatchState.BatterInningsStat;
import com.example.android.cricketscoreboard.scoring.MatchState.InningsScorecard;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Internal Development &amp; QA **Cricket Rules Test Laboratory**.
 *
 * <p>Allows testers to pick any versioned {@link CricketRulesProfile}, simulate legal/extra/wicket
 * deliveries, deliberately inject invalid cricket events (e.g., Bowled on Wide, Caught on Free Hit,
 * Powerplay fielding violations), and run an automated cross-layer parity check verifying that
 * {@code Offline Event Log == Replayed MatchState == Scorecard Totals}.
 */
public class CricketRulesLabActivity extends AppCompatActivity {

    private List<CricketRulesProfile> templates;
    private MatchState simState;
    private TextView validationBanner;
    private TextView scorecardOutput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cricket_rules_lab);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Cricket Rules QA Lab");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        validationBanner = findViewById(R.id.lab_validation_banner);
        scorecardOutput = findViewById(R.id.lab_scorecard_output);
        Spinner rulesSpinner = findViewById(R.id.lab_ruleset_spinner);

        templates = CricketRulesProfile.getOfficialTemplates();
        List<String> names = new ArrayList<>();
        for (CricketRulesProfile p : templates) {
            names.add(p.profileName + " (" + p.ballsPerOver + "b/ov)");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        rulesSpinner.setAdapter(adapter);

        resetSimulation(templates.get(0));

        rulesSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                resetSimulation(templates.get(position));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        findViewById(R.id.lab_btn_reset_sim).setOnClickListener(v ->
                resetSimulation(templates.get(Math.max(0, rulesSpinner.getSelectedItemPosition()))));
        findViewById(R.id.lab_btn_verify_parity).setOnClickListener(v -> verifyReplayParity());

        findViewById(R.id.lab_btn_dot).setOnClickListener(v -> simulateDelivery(0, ExtraType.NONE, DismissalType.NONE));
        findViewById(R.id.lab_btn_single).setOnClickListener(v -> simulateDelivery(1, ExtraType.NONE, DismissalType.NONE));
        findViewById(R.id.lab_btn_four).setOnClickListener(v -> simulateDelivery(4, ExtraType.NONE, DismissalType.NONE));
        findViewById(R.id.lab_btn_six).setOnClickListener(v -> simulateDelivery(6, ExtraType.NONE, DismissalType.NONE));
        findViewById(R.id.lab_btn_wide).setOnClickListener(v -> simulateDelivery(0, ExtraType.WIDE, DismissalType.NONE));
        findViewById(R.id.lab_btn_noball).setOnClickListener(v -> simulateDelivery(0, ExtraType.NO_BALL, DismissalType.NONE));
        findViewById(R.id.lab_btn_wicket).setOnClickListener(v -> simulateDelivery(0, ExtraType.NONE, DismissalType.BOWLED));
        findViewById(R.id.lab_btn_undo).setOnClickListener(v -> {
            simState = CricketScoringEngine.undoLastDelivery(simState);
            validationBanner.setText("ACCEPTED: Last delivery undone via deterministic event replay.");
            renderState();
        });

        findViewById(R.id.lab_btn_invalid_wide_bowled).setOnClickListener(v ->
                simulateDelivery(0, ExtraType.WIDE, DismissalType.BOWLED));
        findViewById(R.id.lab_btn_invalid_powerplay).setOnClickListener(v -> {
            CricketScoringEngine.ValidationResult vr =
                    CricketScoringEngine.validateFieldingRestrictions(simState, 6);
            validationBanner.setText((vr.valid ? "ACCEPTED: " : "BLOCKED BY RULES ENGINE: ") + vr.errorMessage);
        });
    }

    private void resetSimulation(CricketRulesProfile profile) {
        simState = new MatchState(
                "qa-lab-" + UUID.randomUUID().toString().substring(0, 6),
                profile, 1, "QA Home XI", 2, "QA Visitors XI",
                MatchLifecycleStatus.PROVISIONAL);
        validationBanner.setText("Loaded Ruleset: " + profile.profileName + " (" + profile.lawsReferenceEdition + ")");
        renderState();
    }

    private void simulateDelivery(int runsOffBat, ExtraType extraType, DismissalType dismissalType) {
        InningsScorecard inn = simState.getCurrentInnings();
        int bowlerId = 101 + (inn.completedOvers % 3);
        String bowlerName = "QA Bowler " + (1 + (inn.completedOvers % 3));

        DeliveryEvent ev = new DeliveryEvent.Builder()
                .setMatchUuid(simState.matchUuid)
                .setInningsNumber(simState.currentInningsNumber)
                .setSequenceNumber(simState.appliedEvents.size() + 1)
                .setStriker(inn.currentStrikerId, inn.currentStrikerName)
                .setNonStriker(inn.currentNonStrikerId, inn.currentNonStrikerName)
                .setBowler(bowlerId, bowlerName)
                .setRunsOffBat(runsOffBat)
                .setExtraType(extraType)
                .setDismissal(dismissalType, inn.currentStrikerId, inn.currentStrikerName, "", 0, "")
                .setWasFreeHit(inn.freeHitArmed)
                .build();

        CricketScoringEngine.ValidationResult vr = CricketScoringEngine.validateDelivery(simState, ev);
        if (!vr.valid) {
            validationBanner.setText("BLOCKED BY RULES ENGINE: " + vr.errorMessage);
            return;
        }
        simState = CricketScoringEngine.appendDeliveryOrThrow(simState, ev);
        validationBanner.setText("ACCEPTED: " + ev.toBallToken()
                + (simState.getCurrentInnings().freeHitArmed ? "  •  FREE HIT ARMED!" : ""));
        renderState();
    }

    private void verifyReplayParity() {
        MatchState replayed = CricketScoringEngine.replay(
                simState.matchUuid, simState.rulesProfile,
                simState.teamAId, simState.teamAName,
                simState.teamBId, simState.teamBName,
                simState.appliedEvents, simState.lifecycleStatus);
        InningsScorecard cur = simState.getCurrentInnings();
        InningsScorecard rep = replayed.getCurrentInnings();

        int sumBatters = 0;
        for (BatterInningsStat b : cur.batterStats.values()) {
            sumBatters += b.runs;
        }
        boolean totalsMatch = (cur.totalRuns == rep.totalRuns)
                && (cur.wickets == rep.wickets)
                && (cur.totalLegalBalls == rep.totalLegalBalls)
                && (cur.totalRuns == sumBatters + cur.getTotalExtras());

        validationBanner.setText(String.format(Locale.US,
                "PARITY CHECK %s: Events=%d | Score=%d/%d | Batters(%d)+Extras(%d)=%d | Replayed=%d/%d",
                totalsMatch ? "PASSED" : "FAILED",
                simState.appliedEvents.size(), cur.totalRuns, cur.wickets,
                sumBatters, cur.getTotalExtras(), sumBatters + cur.getTotalExtras(),
                rep.totalRuns, rep.wickets));
    }

    private void renderState() {
        scorecardOutput.setText(CricketAnalyticsCalculator.buildFullScorecardReport(simState));
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
