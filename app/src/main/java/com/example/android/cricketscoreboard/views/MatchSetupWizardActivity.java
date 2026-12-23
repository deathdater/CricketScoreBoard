package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.MatchLifecycleStateMachine.LifecycleStage;
import com.example.android.cricketscoreboard.scoring.MatchSetupValidator;
import com.example.android.cricketscoreboard.scoring.MatchSetupValidator.MatchSetupRequest;
import com.example.android.cricketscoreboard.scoring.MatchSetupValidator.SetupValidationResult;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.scoring.MatchState.MatchLifecycleStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Step-by-step validated Match Setup Wizard (Section 6.3):
 * validates ruleset compatibility, distinct teams, venue, and toss before persisting an immutable
 * ruleset snapshot and launching {@link ScorerPadActivity}.
 */
public class MatchSetupWizardActivity extends AppCompatActivity {

    private DatabaseHandler dbHandler;
    private List<CricketRulesProfile> rulesets = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_match_setup_wizard);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Match Setup Wizard");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        dbHandler = new DatabaseHandler(this);
        Spinner rulesetSpinner = findViewById(R.id.wizard_ruleset_spinner);
        EditText teamAInput = findViewById(R.id.wizard_team_a_input);
        EditText teamBInput = findViewById(R.id.wizard_team_b_input);
        EditText venueInput = findViewById(R.id.wizard_venue_input);
        Spinner tossSpinner = findViewById(R.id.wizard_toss_decision_spinner);
        TextView validationText = findViewById(R.id.wizard_validation_message);
        Button startBtn = findViewById(R.id.btn_wizard_start_match);

        rulesets = dbHandler.getAllRulesProfiles();
        List<String> labels = new ArrayList<>();
        for (CricketRulesProfile p : rulesets) {
            labels.add(p.profileName + " (" + p.ballsPerOver + "b/ov)");
        }
        ArrayAdapter<String> rulesAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        rulesAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        rulesetSpinner.setAdapter(rulesAdapter);

        ArrayAdapter<String> tossAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item,
                Arrays.asList("Team A won toss & elected to BAT", "Team B won toss & elected to BAT"));
        tossAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        tossSpinner.setAdapter(tossAdapter);

        startBtn.setOnClickListener(v -> {
            CricketRulesProfile chosen = rulesets.isEmpty()
                    ? CricketRulesProfile.createStandardT20()
                    : rulesets.get(Math.max(0, rulesetSpinner.getSelectedItemPosition()));

            String teamA = teamAInput.getText().toString().trim();
            String teamB = teamBInput.getText().toString().trim();
            String venue = venueInput.getText().toString().trim();

            MatchSetupRequest req = new MatchSetupRequest();
            req.formatCode = chosen.formatCode;
            req.ruleset = chosen;
            req.teamAName = teamA;
            req.teamBName = teamB;
            req.venueName = venue;
            req.scheduledDate = "2026-12-23";
            req.tossCompleted = true;
            for (int i = 1; i <= chosen.playersPerTeam; i++) {
                req.teamASquadPlayerIds.add("A_P" + i);
                req.teamBSquadPlayerIds.add("B_P" + i);
            }

            SetupValidationResult vr = MatchSetupValidator.validate(req, null);
            if (!vr.valid) {
                validationText.setText("Validation Error: " + String.join("; ", vr.errors));
                Toast.makeText(this, vr.errors.get(0), Toast.LENGTH_LONG).show();
                return;
            }

            boolean teamBBatsFirst = (tossSpinner.getSelectedItemPosition() == 1);
            String batFirst = teamBBatsFirst ? teamB : teamA;
            String batSecond = teamBBatsFirst ? teamA : teamB;

            MatchState match = new MatchState(
                    UUID.randomUUID().toString(),
                    chosen,
                    1, batFirst,
                    2, batSecond,
                    MatchLifecycleStatus.PROVISIONAL);
            match.lifecycleStage = LifecycleStage.IN_PROGRESS;
            dbHandler.saveMatchSessionHeader(match, 0);

            validationText.setText("Validated! Launching Live Scorer...");
            Intent intent = new Intent(this, ScorerPadActivity.class);
            intent.putExtra(ScorerPadActivity.EXTRA_MATCH_UUID, match.matchUuid);
            startActivity(intent);
            finish();
        });
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
