package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import androidx.appcompat.app.AppCompatActivity;
import android.os.Bundle;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.appcompat.view.menu.MenuPopupHelper;
import androidx.appcompat.widget.PopupMenu;
import android.util.Log;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import com.example.android.cricketscoreboard.CricketAnimations;
import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.UiSettingsDialog;
import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.sync.CloudSyncDialog;
import com.example.android.cricketscoreboard.sync.SyncPreferences;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

import java.util.List;
import java.util.Locale;

public class LandingPageActivity extends AppCompatActivity {
    View playerDetailbtn, teamDetailbtn, groundDetailbtn, scheduleMatchesbtn;
    View viewMatchSummaryBtn, setRulesBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_landing_page);

        // Initializing Menu for Team Details
        teamDetailbtn = findViewById(R.id.teamDetails_btn);
        teamPopup();

        // Initializing Menu for Player Details
        playerDetailbtn = findViewById(R.id.playerDetails_btn);
        playerPopup();

        // Initializing Menu for Ground Details
        groundDetailbtn = findViewById(R.id.groundDetails_btn);
        groundPopup();

        // Initializing Menu for Schedule Matches
        scheduleMatchesbtn = findViewById(R.id.scheduleMatch_btn);
        schedulePopup();

        // Secondary tiles: Match Summary opens Match Center tabs; Set Rules opens Preferences & Rules
        viewMatchSummaryBtn = findViewById(R.id.viewMatchSummary_btn);
        if (viewMatchSummaryBtn != null) {
            viewMatchSummaryBtn.setOnClickListener(v -> {
                Intent intent = new Intent(LandingPageActivity.this, ScorerTabActivity.class);
                startActivity(intent);
            });
        }

        setRulesBtn = findViewById(R.id.setRules_btn);
        if (setRulesBtn != null) {
            setRulesBtn.setOnClickListener(v ->
                    startActivity(new Intent(LandingPageActivity.this, RulesConfigurationActivity.class)));
        }

        View summaryCard = findViewById(R.id.dashboard_summary_card);
        if (summaryCard != null) {
            summaryCard.setOnClickListener(v ->
                    CloudSyncDialog.show(LandingPageActivity.this, this::refreshClubSummaryBanner));
        }

        View quickScorerBtn = findViewById(R.id.quickScorer_btn);
        if (quickScorerBtn != null) {
            quickScorerBtn.setOnClickListener(v ->
                    startActivity(new Intent(LandingPageActivity.this, ScorerPadActivity.class)));
        }

        View platformHubBtn = findViewById(R.id.btn_open_platform_hub);
        if (platformHubBtn != null) {
            platformHubBtn.setOnClickListener(v -> {
                String activeRole = getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, MODE_PRIVATE)
                        .getString(RoleOnboardingActivity.KEY_ACTIVE_ROLE, "PLAYER");
                int targetWorkspace = 2; // Player & Officials Club Discovery
                if ("SUPER_ADMIN".equals(activeRole)) {
                    targetWorkspace = 0;
                } else if ("CLUB_ADMIN".equals(activeRole)) {
                    targetWorkspace = 1;
                }
                openPlatformWorkspace(targetWorkspace);
            });
        }

        View aiCommBtn = findViewById(R.id.btn_open_ai_commentary);
        if (aiCommBtn != null) {
            aiCommBtn.setOnClickListener(v -> openPlatformWorkspace(3));
        }

        View auctionBtn = findViewById(R.id.btn_open_auction_console);
        if (auctionBtn != null) {
            auctionBtn.setOnClickListener(v -> openPlatformWorkspace(4));
        }

        View tournamentBtn = findViewById(R.id.btn_open_tournament_manager);
        if (tournamentBtn != null) {
            tournamentBtn.setOnClickListener(v -> openPlatformWorkspace(5));
        }

        View onboardBtn = findViewById(R.id.btn_open_role_onboarding);
        if (onboardBtn != null) {
            onboardBtn.setOnClickListener(v ->
                    startActivity(new Intent(LandingPageActivity.this, RoleOnboardingActivity.class)));
        }

        View qaLabBtn = findViewById(R.id.btn_open_rules_qa_lab);
        if (qaLabBtn != null) {
            qaLabBtn.setOnClickListener(v ->
                    startActivity(new Intent(LandingPageActivity.this, CricketRulesLabActivity.class)));
        }

        View headerSettingsBtn = findViewById(R.id.btn_header_settings);
        if (headerSettingsBtn != null) {
            headerSettingsBtn.setOnClickListener(v -> UiSettingsDialog.show(LandingPageActivity.this));
        }

        Button accountCloudSyncBtn = findViewById(R.id.btn_account_cloud_sync);
        if (accountCloudSyncBtn != null) {
            accountCloudSyncBtn.setOnClickListener(v ->
                    CloudSyncDialog.show(LandingPageActivity.this, this::refreshClubSummaryBanner));
        }

        Button accountAuthBtn = findViewById(R.id.btn_account_auth_action);
        if (accountAuthBtn != null) {
            accountAuthBtn.setOnClickListener(v -> handleAccountAuthAction());
        }

        setupBottomNavigation();
        refreshClubSummaryBanner();
    }

    private void setupBottomNavigation() {
        BottomNavigationView bottomNav = findViewById(R.id.bottom_navigation);
        TextView headerTitle = findViewById(R.id.tab_header_title);
        View tabHome = findViewById(R.id.tab_home_container);
        View tabMatches = findViewById(R.id.tab_matches_container);
        View tabClub = findViewById(R.id.tab_club_container);
        View tabAccount = findViewById(R.id.tab_account_container);
        if (bottomNav == null) {
            return;
        }
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (tabHome != null) tabHome.setVisibility(id == R.id.nav_home ? View.VISIBLE : View.GONE);
            if (tabMatches != null) tabMatches.setVisibility(id == R.id.nav_matches ? View.VISIBLE : View.GONE);
            if (tabClub != null) tabClub.setVisibility(id == R.id.nav_club ? View.VISIBLE : View.GONE);
            if (tabAccount != null) tabAccount.setVisibility(id == R.id.nav_account ? View.VISIBLE : View.GONE);
            View activeTab = id == R.id.nav_matches ? tabMatches
                    : (id == R.id.nav_club ? tabClub : (id == R.id.nav_account ? tabAccount : tabHome));
            CricketAnimations.animateTabReveal(activeTab);
            if (headerTitle != null) {
                if (id == R.id.nav_matches) headerTitle.setText("Matches");
                else if (id == R.id.nav_club) headerTitle.setText("Club");
                else if (id == R.id.nav_account) headerTitle.setText("Account");
                else headerTitle.setText("Pavilion");
            }
            return true;
        });
    }

    private void handleAccountAuthAction() {
        FirebaseUser current = getSignedInUser();
        if (current != null) {
            try {
                FirebaseAuth.getInstance().signOut();
                FirebaseRoleAuthority.clearVerifiedSession(this);
                Toast.makeText(this, "Signed out. Elevated roles cleared; offline mode active.", Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) {
            }
            refreshClubSummaryBanner();
        } else {
            startActivity(new Intent(this, AuthActivity.class));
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

    private void openPlatformWorkspace(int workspaceIndex) {
        Intent intent = new Intent(LandingPageActivity.this, PlatformHubActivity.class);
        intent.putExtra(PlatformHubActivity.EXTRA_INITIAL_WORKSPACE, workspaceIndex);
        startActivity(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshClubSummaryBanner();
    }

    private void refreshClubSummaryBanner() {
        TextView subtitle = findViewById(R.id.dashboard_summary_subtitle);
        if (subtitle == null) {
            return;
        }
        try {
            DatabaseHandler db = new DatabaseHandler(this);
            List<String> teams = db.getAllTeamNames();
            List<String> players = db.viewAllPlayers();
            int schedules = db.getNumberOfSchedules();
            int teamCount = teams != null ? teams.size() : 0;
            int playerCount = players != null ? players.size() : 0;
            SyncPreferences syncPrefs = SyncPreferences.get(this);
            String storedRole = getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, MODE_PRIVATE)
                    .getString(RoleOnboardingActivity.KEY_ACTIVE_ROLE, "PLAYER");
            ClubRole resolvedRole = ClubRole.PLAYER;
            try {
                ClubRole parsed = ClubRole.valueOf(storedRole);
                if (!FirebaseRoleAuthority.isElevatedRole(parsed)
                        || FirebaseRoleAuthority.hasVerifiedRole(this, parsed)) {
                    resolvedRole = parsed;
                }
            } catch (IllegalArgumentException ignored) {
            }
            String activeRole = resolvedRole.name();
            String syncBadge = syncPrefs.isSyncEnabled()
                    ? "  •  Sync: " + syncPrefs.getClubId()
                    : "";
            TextView statTeams = findViewById(R.id.hero_stat_teams);
            TextView statPlayers = findViewById(R.id.hero_stat_players);
            TextView statMatches = findViewById(R.id.hero_stat_matches);
            TextView heroRole = findViewById(R.id.hero_role_label);
            TextView heroPill = findViewById(R.id.hero_status_pill);
            if (statTeams != null) statTeams.setText(String.valueOf(teamCount));
            if (statPlayers != null) statPlayers.setText(String.valueOf(playerCount));
            if (statMatches != null) statMatches.setText(String.valueOf(schedules));
            if (heroRole != null) heroRole.setText("Workspace • " + activeRole);
            if (heroPill != null) heroPill.setText(syncPrefs.isSyncEnabled() ? "CLOUD SYNCED" : "OFFLINE READY");

            subtitle.setText(String.format(Locale.US,
                    "Role: %s  •  %d Teams  •  %d Players  •  %d Scheduled Matches%s",
                    activeRole, teamCount, playerCount, schedules, syncBadge));

            TextView accountTitle = findViewById(R.id.account_status_title);
            TextView accountSubtitle = findViewById(R.id.account_status_subtitle);
            Button accountAuthBtn = findViewById(R.id.btn_account_auth_action);
            FirebaseUser user = getSignedInUser();
            if (accountTitle != null && accountSubtitle != null && accountAuthBtn != null) {
                if (user != null) {
                    String email = user.getEmail() != null ? user.getEmail() : "Signed In";
                    accountTitle.setText(email);
                    accountSubtitle.setText("Active role: " + activeRole + " • Firebase Auth verified");
                    accountAuthBtn.setText("Sign Out");
                } else {
                    accountTitle.setText("Offline Guest");
                    accountSubtitle.setText("Sign in to sync clubs, rosters, and matches with Firebase.");
                    accountAuthBtn.setText("Sign In / Create Account");
                }
            }
        } catch (Exception e) {
            Log.v("LandingPageActivity", "Summary banner refresh failed: " + e);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.scorer_pad, menu);
        MenuItem settingsItem = menu.findItem(R.id.action_settings);
        if (settingsItem != null) {
            settingsItem.setIcon(R.drawable.ic_settings_24dp);
            settingsItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.action_platform_hub) {
            startActivity(new Intent(this, PlatformHubActivity.class));
            return true;
        }
        if (item.getItemId() == R.id.action_settings) {
            UiSettingsDialog.show(this);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void teamPopup(){
        teamDetailbtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(final View v) {
                PopupMenu popup = new PopupMenu(LandingPageActivity.this,teamDetailbtn);

                popup.getMenuInflater().inflate(R.menu.landing_page_popupmenu,popup.getMenu());

                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener(){

                    public boolean onMenuItemClick(MenuItem item) {

                        if (item.getTitle().toString().equals("New")) {

                            Toast.makeText(LandingPageActivity.this, "New Team Details", Toast.LENGTH_SHORT).show();
                            teamDetails(v);
                            return true;
                        } else if (item.getTitle().toString().equals("View/Edit")) {
                            DatabaseHandler db=new DatabaseHandler(LandingPageActivity.this);
                            List<String> val= db.getAllTeamNames();
                            if(val.isEmpty()) {
                                Log.v("TEAM LIST", "List is empty");
                                Toast.makeText(LandingPageActivity.this,"No Data Found!!",Toast.LENGTH_SHORT).show();

                            }
                            else{
                                viewTeams(v);

                            Toast.makeText(LandingPageActivity.this, "View/Edit Team Details", Toast.LENGTH_SHORT).show();

                            return true;
                            }
                        }

                        return true;

                    }
                });
                // to show icons in the popup menu Phew!!
                MenuPopupHelper menuHelper=new MenuPopupHelper(LandingPageActivity.this,(MenuBuilder)popup.getMenu(), teamDetailbtn);
                menuHelper.setForceShowIcon(true);
                menuHelper.show();

            }
        });


    }


    public void groundPopup(){
        groundDetailbtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(final View v) {
                PopupMenu popup = new PopupMenu(LandingPageActivity.this,groundDetailbtn);

                popup.getMenuInflater().inflate(R.menu.landing_page_popupmenu,popup.getMenu());

                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener(){

                    public boolean onMenuItemClick(MenuItem item) {

                        if (item.getTitle().toString().equals("New")) {

                            Toast.makeText(LandingPageActivity.this, "New Ground Details", Toast.LENGTH_SHORT).show();
                            groundDetails(v);
                            return true;
                        } else if (item.getTitle().toString().equals("View/Edit")) {
                            Toast.makeText(LandingPageActivity.this, "View/Edit Ground Details", Toast.LENGTH_SHORT).show();
                            viewGrounds(v);
                            return true;
                        }

                        return true;

                    }
                });
                // to show icons in the popup menu Phew!!
                MenuPopupHelper menuHelper=new MenuPopupHelper(LandingPageActivity.this,(MenuBuilder)popup.getMenu(), groundDetailbtn);
                menuHelper.setForceShowIcon(true);
                menuHelper.show();
            }
        });


    }
    public void playerPopup(){
        playerDetailbtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(final View v) {
                PopupMenu popup = new PopupMenu(LandingPageActivity.this,playerDetailbtn);

                popup.getMenuInflater().inflate(R.menu.landing_page_popupmenu,popup.getMenu());

                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener(){

                    public boolean onMenuItemClick(MenuItem item) {

                        if (item.getTitle().toString().equals("New")) {

                            Toast.makeText(LandingPageActivity.this, "New Player Details", Toast.LENGTH_SHORT).show();
                            playerDetails(v);
                            return true;
                        } else if (item.getTitle().toString().equals("View/Edit")) {

                            DatabaseHandler db=new DatabaseHandler(LandingPageActivity.this);
                            List<String> val= db.viewAllPlayers();
                            if(val.isEmpty()) {
                                Log.v("Player LIST", "List is empty");
                                Toast.makeText(LandingPageActivity.this,"No Data Found!!",Toast.LENGTH_SHORT).show();

                            }
                            else{
                                Toast.makeText(LandingPageActivity.this, "View/Edit Player Details", Toast.LENGTH_SHORT).show();
                                viewPlayers(v);
                                return true;
                            }

                        }

                        return true;

                    }
                });
                // to show icons in the popup menu Phew!!
             MenuPopupHelper menuHelper=new MenuPopupHelper(LandingPageActivity.this,(MenuBuilder)popup.getMenu(), playerDetailbtn);
               menuHelper.setForceShowIcon(true);
              menuHelper.show();

            }
        });

    }

    public void schedulePopup(){
        scheduleMatchesbtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(final View v) {
                PopupMenu popup = new PopupMenu(LandingPageActivity.this,scheduleMatchesbtn);

                popup.getMenuInflater().inflate(R.menu.landing_page_popupmenu,popup.getMenu());
                popup.setGravity(Gravity.AXIS_PULL_AFTER);
                popup.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener(){

                    public boolean onMenuItemClick(MenuItem item) {

                        if (item.getTitle().toString().equals("New")) {

                            Toast.makeText(LandingPageActivity.this, "New Match Schedule", Toast.LENGTH_SHORT).show();
                            scheduleMatches(v);
                            return true;
                        } else if (item.getTitle().toString().equals("View/Edit")) {

                            Toast.makeText(LandingPageActivity.this, "View/Edit Match Schedule", Toast.LENGTH_SHORT).show();
                            viewScheduleMatches(v);
                            return true;
                        }

                        return true;

                    }
                });
                // to show icons in the popup menu Phew!!
                MenuPopupHelper menuHelper=new MenuPopupHelper(LandingPageActivity.this,(MenuBuilder)popup.getMenu(), scheduleMatchesbtn);
                menuHelper.setForceShowIcon(true);
                menuHelper.show();
            }
        });

    }

    public void teamDetails(View view){
            Intent intent = new Intent(LandingPageActivity.this,TeamDetails.class);
            startActivity(intent);
    }
    public void viewTeams(View view){
        Intent intent = new Intent(LandingPageActivity.this,ViewTeams.class);
        startActivity(intent);
    }
    public void viewPlayers(View view){
        Intent intent = new Intent(LandingPageActivity.this,ViewPlayers.class);
        startActivity(intent);
    }

    public void viewGrounds(View view){
        Intent intent = new Intent(LandingPageActivity.this,ViewGrounds.class);
        startActivity(intent);
    }
    public void playerDetails(View view){
        Intent intent = new Intent(LandingPageActivity.this,PlayerDetailsActivity.class);
        startActivity(intent);
    }

    public void groundDetails(View view){
        Intent intent = new Intent(LandingPageActivity.this,GroundDetailsActivity.class);
        startActivity(intent);
    }

    public void scheduleMatches(View view){
        Intent intent = new Intent(LandingPageActivity.this,ScheduleMatches.class);
        startActivity(intent);
    }
    public void viewScheduleMatches(View view){
        Intent intent = new Intent(LandingPageActivity.this,ViewSchedules.class);
        startActivity(intent);
    }
    public void startMatch(View view){
        Intent intent = new Intent(LandingPageActivity.this, MatchSetupWizardActivity.class);
        startActivity(intent);
    }
}
