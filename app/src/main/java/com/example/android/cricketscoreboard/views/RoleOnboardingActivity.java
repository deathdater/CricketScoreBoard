package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;

/**
 * Email-governed Identity &amp; Role Onboarding Router:
 * {@code Welcome -> Firebase Auth Email -> Choose Role -> Live Firebase Permission Validation -> Workspace}.
 *
 * <p>Baseline {@link ClubRole#PLAYER} works offline; all elevated roles ({@code SUPER_ADMIN},
 * {@code CLUB_ADMIN}, {@code SCORER}, {@code UMPIRE}, {@code COMMENTATOR}) require live Firebase
 * validation tied to the signed-in user's email address.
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
            getSupportActionBar().setTitle("Identity & Role Onboarding");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        SharedPreferences prefs = getSharedPreferences(PREFS_ONBOARDING, MODE_PRIVATE);
        EditText nameInput = findViewById(R.id.onboard_full_name);
        EditText emailInput = findViewById(R.id.onboard_email);
        EditText cityInput = findViewById(R.id.onboard_city);
        RadioGroup roleGroup = findViewById(R.id.onboard_role_group);
        Button continueBtn = findViewById(R.id.btn_complete_onboarding);

        nameInput.setText(prefs.getString(KEY_USER_NAME, ""));
        cityInput.setText(prefs.getString(KEY_USER_CITY, ""));

        String signedInEmail = FirebaseRoleAuthority.getSignedInEmail(this);
        if (!signedInEmail.isEmpty()) {
            emailInput.setText(signedInEmail);
            emailInput.setEnabled(false); // Email is governed by authenticated Firebase identity
        } else {
            emailInput.setText(prefs.getString(KEY_USER_EMAIL, ""));
        }

        continueBtn.setOnClickListener(v -> {
            String name = nameInput.getText().toString().trim();
            if (name.isEmpty()) {
                name = "Club Member";
            }
            String authEmail = FirebaseRoleAuthority.getSignedInEmail(this);
            String email = !authEmail.isEmpty()
                    ? authEmail : emailInput.getText().toString().trim();
            String city = cityInput.getText().toString().trim();

            int checked = roleGroup.getCheckedRadioButtonId();
            ClubRole chosenRole = ClubRole.PLAYER;
            int targetWorkspace = 2; // Player & Officials Club Discovery
            boolean openScorerDirectly = false;

            if (checked == R.id.role_super_admin) {
                chosenRole = ClubRole.SUPER_ADMIN;
                targetWorkspace = 0;
            } else if (checked == R.id.role_club_admin) {
                chosenRole = ClubRole.CLUB_ADMIN;
                targetWorkspace = 1;
            } else if (checked == R.id.role_commentator) {
                chosenRole = ClubRole.COMMENTATOR;
                targetWorkspace = 3;
            } else if (checked == R.id.role_scorer) {
                chosenRole = ClubRole.SCORER;
                openScorerDirectly = true;
            } else if (checked == R.id.role_umpire) {
                chosenRole = ClubRole.UMPIRE;
                targetWorkspace = 2;
            }

            final String finalName = name;
            final String finalEmail = email;
            final String finalCity = city;
            final ClubRole finalRole = chosenRole;
            final int finalWorkspace = targetWorkspace;
            final boolean finalOpenScorer = openScorerDirectly;

            // Baseline PLAYER role works offline without elevated Firebase claims
            if (!FirebaseRoleAuthority.isElevatedRole(finalRole)) {
                saveAndProceed(prefs, finalName, finalEmail, finalCity, finalRole, finalWorkspace, finalOpenScorer);
                return;
            }

            // All elevated roles MUST be validated against Firebase for the signed-in email
            continueBtn.setEnabled(false);
            continueBtn.setText("Validating with Firebase...");
            FirebaseRoleAuthority.validateRoleWithFirebase(this, finalRole, result -> {
                continueBtn.setEnabled(true);
                continueBtn.setText("Continue to Role Workspace");
                if (result.authorized) {
                    saveAndProceed(prefs, finalName, result.email, finalCity, finalRole, finalWorkspace, finalOpenScorer);
                } else {
                    prefs.edit()
                            .putString(KEY_USER_NAME, finalName)
                            .putString(KEY_USER_EMAIL, result.email.isEmpty() ? finalEmail : result.email)
                            .putString(KEY_USER_CITY, finalCity)
                            .putString(KEY_ACTIVE_ROLE, ClubRole.PLAYER.name())
                            .apply();
                    showElevationBlockedDialog(result.message, result.email.isEmpty());
                }
            });
        });
    }

    private void saveAndProceed(
            SharedPreferences prefs,
            String name,
            String email,
            String city,
            ClubRole role,
            int targetWorkspace,
            boolean openScorerDirectly) {
        prefs.edit()
                .putString(KEY_USER_NAME, name)
                .putString(KEY_USER_EMAIL, email)
                .putString(KEY_USER_CITY, city)
                .putString(KEY_ACTIVE_ROLE, role.name())
                .apply();

        Toast.makeText(this, "Active Workspace Role: " + role.name(), Toast.LENGTH_SHORT).show();
        if (openScorerDirectly) {
            startActivity(new Intent(this, MatchSetupWizardActivity.class));
        } else {
            Intent hub = new Intent(this, PlatformHubActivity.class);
            hub.putExtra(PlatformHubActivity.EXTRA_INITIAL_WORKSPACE, targetWorkspace);
            startActivity(hub);
        }
        finish();
    }

    private void showElevationBlockedDialog(String reason, boolean needsSignIn) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("Firebase Role Verification Required")
                .setMessage(reason)
                .setNegativeButton("Close", null);
        if (needsSignIn) {
            builder.setPositiveButton("Sign In with Firebase", (d, w) -> {
                startActivity(new Intent(this, AuthActivity.class));
                finish();
            });
        } else {
            builder.setPositiveButton("Open Club Discovery", (d, w) -> {
                Intent hub = new Intent(this, PlatformHubActivity.class);
                hub.putExtra(PlatformHubActivity.EXTRA_INITIAL_WORKSPACE, 2);
                startActivity(hub);
                finish();
            });
        }
        builder.show();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
