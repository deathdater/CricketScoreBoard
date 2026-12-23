package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile.RulesetLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dedicated Cricket Rules &amp; Playing Conditions Studio (Section 6.8).
 * Displays governing authority, edition, active rule notes, and validates custom club rulesets
 * before saving to {@code RULES_PROFILES}.
 */
public class RulesConfigurationActivity extends AppCompatActivity {

    private DatabaseHandler dbHandler;
    private List<CricketRulesProfile> profiles = new ArrayList<>();
    private Spinner presetSpinner;
    private TextView metadataPreview;
    private TextView validationStatus;
    private EditText customNameInput, oversInput, ballsPerOverInput, playersInput;
    private CheckBox freeHitCheck, lmsCheck;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_rules_configuration);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Cricket Rules Studio");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        dbHandler = new DatabaseHandler(this);
        presetSpinner = findViewById(R.id.spinner_rules_presets);
        metadataPreview = findViewById(R.id.rules_metadata_preview);
        validationStatus = findViewById(R.id.rules_validation_status);
        customNameInput = findViewById(R.id.input_custom_profile_name);
        oversInput = findViewById(R.id.input_overs_per_innings);
        ballsPerOverInput = findViewById(R.id.input_balls_per_over);
        playersInput = findViewById(R.id.input_players_per_side);
        freeHitCheck = findViewById(R.id.checkbox_free_hit);
        lmsCheck = findViewById(R.id.checkbox_last_man_standing);

        Button saveBtn = findViewById(R.id.btn_validate_publish_ruleset);
        Button wizardBtn = findViewById(R.id.btn_launch_match_wizard);

        loadProfilesIntoSpinner();

        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < profiles.size()) {
                    bindProfilePreview(profiles.get(position));
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        saveBtn.setOnClickListener(v -> validateAndSaveCustomProfile());
        wizardBtn.setOnClickListener(v -> startActivity(new Intent(this, MatchSetupWizardActivity.class)));
    }

    private void loadProfilesIntoSpinner() {
        profiles = dbHandler.getAllRulesProfiles();
        List<String> names = new ArrayList<>();
        for (CricketRulesProfile p : profiles) {
            names.add(p.profileName + " [v" + p.version + "]");
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        presetSpinner.setAdapter(adapter);
        if (!profiles.isEmpty()) {
            bindProfilePreview(profiles.get(0));
        }
    }

    private void bindProfilePreview(CricketRulesProfile p) {
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(p.profileId).append(" (v").append(p.version).append(")\n");
        sb.append("Level: ").append(p.rulesetLevel).append(" • Authority: ").append(p.governingAuthority).append("\n");
        sb.append("Reference: ").append(p.lawsReferenceEdition).append("\n");
        sb.append("Effective: ").append(p.effectiveDate).append("\n\n");
        sb.append("ACTIVE PLAYING CONDITIONS:\n");
        for (String note : p.describeActiveRules()) {
            sb.append(" • ").append(note).append("\n");
        }
        sb.append(" • Consecutive Overs Allowed: ").append(p.allowConsecutiveOvers ? "Yes" : "No").append("\n");
        sb.append(" • Powerplay Outside Circle: max ").append(p.maxFieldersOutsideCircleInPowerplay)
                .append(" (Normal: ").append(p.maxFieldersOutsideCircleNormal).append(")\n");
        sb.append(" • Declaration: ").append(p.declarationAllowed ? "Permitted" : "Not Permitted")
                .append(" • Follow-on: ").append(p.followOnEnabled ? ("Lead >= " + p.followOnLeadThreshold) : "N/A");
        metadataPreview.setText(sb.toString());

        customNameInput.setText(p.profileName + " Custom");
        oversInput.setText(String.valueOf(p.maxOversPerInnings));
        ballsPerOverInput.setText(String.valueOf(p.ballsPerOver));
        playersInput.setText(String.valueOf(p.playersPerTeam));
        freeHitCheck.setChecked(p.freeHitAfterNoBall);
        lmsCheck.setChecked(p.lastManStanding);
        validationStatus.setText("Validation Preview: Ready");
    }

    private void validateAndSaveCustomProfile() {
        int overs = parseSafeInt(oversInput.getText().toString(), 20);
        int balls = parseSafeInt(ballsPerOverInput.getText().toString(), 6);
        int players = parseSafeInt(playersInput.getText().toString(), 11);
        String name = customNameInput.getText().toString().trim();

        CricketRulesProfile custom = CricketRulesProfile.createStandardT20().toBuilder()
                .setProfileId("CLUB_CUSTOM_" + UUID.randomUUID().toString().substring(0, 6))
                .setProfileName(name)
                .setFormatCode(CricketRulesProfile.FORMAT_CUSTOM)
                .setRulesetLevel(RulesetLevel.CLUB_RULES)
                .setGoverningAuthority("Club Administrator")
                .setLawsReferenceEdition("Club Custom Variation (based on MCC Laws 2022)")
                .setMaxOversPerInnings(overs)
                .setBallsPerOver(balls)
                .setPlayersPerTeam(players)
                .setMaxOversPerBowler(overs > 0 ? Math.max(1, overs / 5) : 0)
                .setPowerplayOvers(overs > 0 ? Math.min(overs, Math.max(1, overs / 3)) : 0)
                .setFreeHitAfterNoBall(freeHitCheck.isChecked())
                .setLastManStanding(lmsCheck.isChecked())
                .build();

        List<String> errors = custom.validate();
        if (!errors.isEmpty()) {
            validationStatus.setText("Validation Failed: " + String.join("; ", errors));
            Toast.makeText(this, "Fix ruleset validation errors first", Toast.LENGTH_LONG).show();
            return;
        }

        dbHandler.saveRulesProfile(custom);
        validationStatus.setText("Validated & Saved: " + custom.profileName);
        Toast.makeText(this, "Ruleset saved to Club Library", Toast.LENGTH_SHORT).show();
        loadProfilesIntoSpinner();
    }

    private static int parseSafeInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
