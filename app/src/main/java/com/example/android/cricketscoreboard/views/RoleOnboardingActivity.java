package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.R;

/**
 * Common Entry &amp; Role-Specific Onboarding Router:
 * {@code Welcome -> Common Profile -> Choose Role -> Authorized Role Workspace}.
 */
public class RoleOnboardingActivity extends AppCompatActivity {

    public static final String PREFS_ONBOARDING = "cricket_role_onboarding_prefs";
    public static final String KEY_USER_NAME = "user_name";
    public static final String KEY_USER_EMAIL = "user_email";
    public static final String KEY_USER_CITY = "user_city";
    public static final String KEY_ACTIVE_ROLE = "active_role";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_role_onboarding);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Welcome & Role Onboarding");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_ONBOARDING, MODE_PRIVATE);
        EditText nameInput = findViewById(R.id.onboard_full_name);
        EditText emailInput = findViewById(R.id.onboard_email);
        EditText cityInput = findViewById(R.id.onboard_city);
        RadioGroup roleGroup = findViewById(R.id.onboard_role_group);
        Button continueBtn = findViewById(R.id.btn_complete_onboarding);

        nameInput.setText(prefs.getString(KEY_USER_NAME, ""));
        emailInput.setText(prefs.getString(KEY_USER_EMAIL, ""));
        cityInput.setText(prefs.getString(KEY_USER_CITY, ""));

        continueBtn.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            String email = emailInput.getText().toString().trim();
            String city = cityInput.getText().toString().trim();
            if (name.isEmpty()) {
                name = "Club Member";
            }

            int checked = roleGroup.getCheckedRadioButtonId();
            String roleLabel = "PLAYER";
            int targetWorkspace = 2; // Player & Officials Club Discovery
            boolean openScorerDirectly = false;

            if (checked == R.id.role_super_admin) {
                roleLabel = "SUPER_ADMIN";
                targetWorkspace = 0;
            } else if (checked == R.id.role_club_admin) {
                roleLabel = "CLUB_ADMIN";
                targetWorkspace = 1;
            } else if (checked == R.id.role_commentator) {
                roleLabel = "COMMENTATOR";
                targetWorkspace = 3;
            } else if (checked == R.id.role_scorer) {
                roleLabel = "SCORER";
                openScorerDirectly = true;
            } else if (checked == R.id.role_umpire) {
                roleLabel = "UMPIRE";
                targetWorkspace = 2;
            }

            prefs.edit()
                    .putString(KEY_USER_NAME, name)
                    .putString(KEY_USER_EMAIL, email)
                    .putString(KEY_USER_CITY, city)
                    .putString(KEY_ACTIVE_ROLE, roleLabel)
                    .apply();

            Toast.makeText(this, "Active Workspace Role: " + roleLabel, Toast.LENGTH_SHORT).show();
            if (openScorerDirectly) {
                startActivity(new Intent(this, MatchSetupWizardActivity.class));
            } else {
                Intent hub = new Intent(this, PlatformHubActivity.class);
                hub.putExtra(PlatformHubActivity.EXTRA_INITIAL_WORKSPACE, targetWorkspace);
                startActivity(hub);
            }
            finish();
        });
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
