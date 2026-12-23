package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.UserProfileChangeRequest;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.SetOptions;

import java.util.HashMap;
import java.util.Map;

/**
 * Dedicated Sign In / Create Account screen backed by Firebase Authentication.
 * Always preserves an offline guest path so match scoring works without connectivity.
 */
public class AuthActivity extends AppCompatActivity {

    private boolean isSignUpMode = false;
    private TextView titleText;
    private TextView subtitleText;
    private EditText nameInput;
    private EditText emailInput;
    private EditText passwordInput;
    private TextView statusMessage;
    private ProgressBar progressBar;
    private Button submitBtn;
    private Button toggleModeBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auth);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Account");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        titleText = findViewById(R.id.auth_title_text);
        subtitleText = findViewById(R.id.auth_subtitle_text);
        nameInput = findViewById(R.id.auth_name_input);
        emailInput = findViewById(R.id.auth_email_input);
        passwordInput = findViewById(R.id.auth_password_input);
        statusMessage = findViewById(R.id.auth_status_message);
        progressBar = findViewById(R.id.auth_progress);
        submitBtn = findViewById(R.id.btn_auth_submit);
        toggleModeBtn = findViewById(R.id.btn_auth_toggle_mode);
        TextView continueOffline = findViewById(R.id.btn_auth_continue_offline);

        SharedPreferences prefs = getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, MODE_PRIVATE);
        String savedEmail = prefs.getString(RoleOnboardingActivity.KEY_USER_EMAIL, "");
        if (!TextUtils.isEmpty(savedEmail)) {
            emailInput.setText(savedEmail);
        }

        toggleModeBtn.setOnClickListener(v -> {
            isSignUpMode = !isSignUpMode;
            updateModeUi();
        });

        submitBtn.setOnClickListener(v -> performAuth());

        continueOffline.setOnClickListener(v -> {
            startActivity(new Intent(this, LandingPageActivity.class));
            finish();
        });

        updateModeUi();
    }

    private void updateModeUi() {
        statusMessage.setVisibility(View.GONE);
        if (isSignUpMode) {
            titleText.setText("Create your account");
            subtitleText.setText("Set up one global identity across clubs, scoring, and tournaments.");
            nameInput.setVisibility(View.VISIBLE);
            submitBtn.setText("Create Account");
            toggleModeBtn.setText("Already have an account? Sign In");
        } else {
            titleText.setText("Sign in to Pavilion");
            subtitleText.setText("Sync matches, club rosters, and roles securely across devices.");
            nameInput.setVisibility(View.GONE);
            submitBtn.setText("Sign In");
            toggleModeBtn.setText("Create a new account");
        }
    }

    private void performAuth() {
        String name = nameInput.getText().toString().trim();
        String email = emailInput.getText().toString().trim();
        String password = passwordInput.getText().toString();

        if (isSignUpMode && TextUtils.isEmpty(name)) {
            showError("Please enter your full name.");
            return;
        }
        if (TextUtils.isEmpty(email) || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            showError("Please enter a valid email address.");
            return;
        }
        if (TextUtils.isEmpty(password) || password.length() < 6) {
            showError("Password must be at least 6 characters.");
            return;
        }

        FirebaseAuth auth = getFirebaseAuthSafe();
        if (auth == null) {
            showError("Firebase Auth is not initialized on this device. You can continue offline.");
            return;
        }

        setLoading(true);
        if (isSignUpMode) {
            auth.createUserWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        setLoading(false);
                        if (task.isSuccessful()) {
                            FirebaseUser user = auth.getCurrentUser();
                            if (user != null && !TextUtils.isEmpty(name)) {
                                user.updateProfile(new UserProfileChangeRequest.Builder()
                                        .setDisplayName(name)
                                        .build());
                            }
                            persistLocalIdentity(name, email);
                            syncUserProfileAndRoles(user, name, email);
                            Toast.makeText(this, "Account created. Choose your role.", Toast.LENGTH_SHORT).show();
                            startActivity(new Intent(this, LandingPageActivity.class));
                            startActivity(new Intent(this, RoleOnboardingActivity.class));
                            finish();
                        } else {
                            String msg = task.getException() != null
                                    ? task.getException().getLocalizedMessage()
                                    : "Account creation failed.";
                            showError(msg);
                        }
                    });
        } else {
            auth.signInWithEmailAndPassword(email, password)
                    .addOnCompleteListener(this, task -> {
                        setLoading(false);
                        if (task.isSuccessful()) {
                            FirebaseUser user = auth.getCurrentUser();
                            String displayName = user != null && !TextUtils.isEmpty(user.getDisplayName())
                                    ? user.getDisplayName()
                                    : "";
                            persistLocalIdentity(displayName, email);
                            syncUserProfileAndRoles(user, displayName, email);
                            Toast.makeText(this, "Signed in as " + email, Toast.LENGTH_SHORT).show();
                            startActivity(new Intent(this, LandingPageActivity.class));
                            finish();
                        } else {
                            String msg = task.getException() != null
                                    ? task.getException().getLocalizedMessage()
                                    : "Sign in failed. Check credentials or network.";
                            showError(msg);
                        }
                    });
        }
    }

    private void syncUserProfileAndRoles(FirebaseUser user, String name, String email) {
        if (user == null) return;
        try {
            Map<String, Object> profile = new HashMap<>();
            profile.put("uid", user.getUid());
            profile.put("email", FirebaseRoleAuthority.normalizeEmail(email));
            if (!TextUtils.isEmpty(name)) {
                profile.put("displayName", name);
            }
            profile.put("updatedAt", System.currentTimeMillis());
            FirebaseFirestore.getInstance()
                    .collection("users")
                    .document(user.getUid())
                    .set(profile, SetOptions.merge());
        } catch (Exception ignored) {
        }
        FirebaseRoleAuthority.validateRoleWithFirebase(this, ClubRole.PLAYER, result -> {
            // Verified role snapshot cached for signed-in email
        });
    }

    private void persistLocalIdentity(String name, String email) {
        SharedPreferences prefs = getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit().putString(RoleOnboardingActivity.KEY_USER_EMAIL, email);
        if (!TextUtils.isEmpty(name)) {
            editor.putString(RoleOnboardingActivity.KEY_USER_NAME, name);
        }
        editor.apply();
    }

    private FirebaseAuth getFirebaseAuthSafe() {
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this);
            }
            return FirebaseAuth.getInstance();
        } catch (Exception e) {
            return null;
        }
    }

    private void setLoading(boolean loading) {
        progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        submitBtn.setEnabled(!loading);
        toggleModeBtn.setEnabled(!loading);
        if (loading) {
            statusMessage.setVisibility(View.GONE);
        }
    }

    private void showError(String message) {
        statusMessage.setText(message);
        statusMessage.setVisibility(View.VISIBLE);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
