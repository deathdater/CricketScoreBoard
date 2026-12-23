package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.UiPreferences;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

/**
 * Minimal Welcome screen offering Firebase Sign In / Create Account alongside one-tap offline entry.
 * Respects the user's "Skip welcome screen on startup" preference in {@link UiPreferences}.
 */
public class LoadAppActivity extends AppCompatActivity {

    public void openSignIn(View view) {
        FirebaseUser current = getSignedInUser();
        if (current != null) {
            mainScreen(view);
        } else {
            startActivity(new Intent(LoadAppActivity.this, AuthActivity.class));
        }
    }

    public void mainScreen(View view) {
        Intent intent = new Intent(LoadAppActivity.this, LandingPageActivity.class);
        startActivity(intent);
    }

    public void openOnboarding(View view) {
        startActivity(new Intent(LoadAppActivity.this, LandingPageActivity.class));
        startActivity(new Intent(LoadAppActivity.this, RoleOnboardingActivity.class));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (UiPreferences.get(this).isSkipSplashEnabled()) {
            startActivity(new Intent(this, LandingPageActivity.class));
            finish();
            return;
        }
        setContentView(R.layout.activity_loadapp);
        refreshAuthState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAuthState();
    }

    private void refreshAuthState() {
        Button primaryBtn = findViewById(R.id.btn_welcome_sign_in);
        Button secondaryBtn = findViewById(R.id.btn_welcome_continue);
        TextView hint = findViewById(R.id.fullscreenTapHint_text_view);
        FirebaseUser user = getSignedInUser();
        if (user != null) {
            if (primaryBtn != null) {
                primaryBtn.setText("Continue");
            }
            if (secondaryBtn != null) {
                secondaryBtn.setText("Switch Role");
                secondaryBtn.setOnClickListener(this::openOnboarding);
            }
            if (hint != null && user.getEmail() != null) {
                hint.setText("Signed in as " + user.getEmail());
            }
        } else {
            if (primaryBtn != null) {
                primaryBtn.setText("Sign In / Create Account");
            }
            if (secondaryBtn != null) {
                secondaryBtn.setText("Continue Offline");
                secondaryBtn.setOnClickListener(this::mainScreen);
            }
        }
    }

    private FirebaseUser getSignedInUser() {
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this);
            }
            return FirebaseAuth.getInstance().getCurrentUser();
        } catch (Exception e) {
            return null;
        }
    }
}
