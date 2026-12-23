package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine;
import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine.CommentaryStyle;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionPlayerEntry;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionRulesConfig;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionSessionState;
import com.example.android.cricketscoreboard.auction.AuctionModels.FranchiseState;
import com.example.android.cricketscoreboard.auction.AuctionModels.LotStatus;
import com.example.android.cricketscoreboard.auction.AuctionModels.PlayerAuctionRole;
import com.example.android.cricketscoreboard.auction.CricketAuctionEngine;
import com.example.android.cricketscoreboard.platform.FirebasePlatformClient;
import com.example.android.cricketscoreboard.platform.PlatformGovernanceService;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubDiscoveryFilter;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.UmpireDecisionEvent;
import com.example.android.cricketscoreboard.platform.PlatformModels.UserProfile;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.tournament.TournamentEngine;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.FixtureItem;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentConfig;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentStructure;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified Multi-Tenant Role & Platform Hub providing distinct, role-aware workspaces for:
 * <ul>
 *   <li>SuperAdmin Global Governance Dashboard</li>
 *   <li>ClubAdmin Onboarding, Membership Approvals &amp; Configuration</li>
 *   <li>Player / Scorer / Umpire / Commentator Onboarding &amp; Club Discovery</li>
 *   <li>Offline AI Commentary Studio (Zero-network deterministic + pluggable LLM adapter)</li>
 *   <li>Premier League-Style Live Auction &amp; Franchise Purse Console</li>
 * </ul>
 */
public class PlatformHubActivity extends AppCompatActivity {

    public static final String EXTRA_INITIAL_WORKSPACE = "extra_initial_workspace";

    private static final String[] WORKSPACES = new String[]{
            "SuperAdmin — Global Governance",
            "ClubAdmin — Club & Memberships",
            "Player & Officials — Club Discovery",
            "Offline AI Commentary Studio",
            "Premier League Auction Console",
            "Tournament & Fixtures Manager"
    };

    private Spinner workspaceSpinner;
    private Button primaryActionBtn;
    private Button secondaryActionBtn;
    private TextView sectionHeaderText;
    private TextView outputText;

    private DatabaseHandler dbHandler;
    private FirebasePlatformClient firebaseClient;
    private PlatformGovernanceService governance;
    private OfflineAiCommentaryEngine aiEngine;
    private AuctionSessionState auctionSession;
    private TournamentConfig tournamentConfig;

    private String demoClubId = "";
    private String demoAppId = "";
    private String demoMemberReqId = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_platform_hub);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Global Cricket Platform");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        dbHandler = new DatabaseHandler(this);
        firebaseClient = new FirebasePlatformClient(this);
        initServices();
        bindViews();
        TextView subtitle = findViewById(R.id.platform_hub_subtitle);
        if (subtitle != null) {
            subtitle.setText(firebaseClient.getConnectionStatusLabel());
        }
        int initialWorkspace = getIntent() != null
                ? getIntent().getIntExtra(EXTRA_INITIAL_WORKSPACE, 0) : 0;
        if (initialWorkspace < 0 || initialWorkspace >= WORKSPACES.length) {
            initialWorkspace = 0;
        }
        selectWorkspace(initialWorkspace);
    }

    private void initServices() {
        governance = new PlatformGovernanceService("superadmin@cricketplatform.org");
        governance.bootstrapSuperAdmin("uid_superadmin", "superadmin@cricketplatform.org", true);

        UserProfile clubOwner = new UserProfile("uid_owner_1", "Club Owner", "owner@royalcc.org");
        clubOwner.intendedPrimaryRole = ClubRole.CLUB_ADMIN.name();
        governance.registerUser(clubOwner);

        ClubApplication app = new ClubApplication("uid_owner_1", "Club Owner", "Royal Strikers Cricket Club");
        app.country = "India";
        app.state = "Karnataka";
        app.city = "Bengaluru";
        app.locality = "Indiranagar";
        app.supportedFormatsCsv = "T20,ODI,T10";
        governance.submitClubApplication(app);
        demoAppId = app.applicationId;

        ClubProfile approvedClub = governance.reviewClubApplication(
                "uid_superadmin", app.applicationId, ClubApplicationStatus.APPROVED, "Verified ground & roster");
        demoClubId = approvedClub.clubId;

        UserProfile player = new UserProfile("uid_player_1", "Aarav Sharma", "aarav@players.org");
        player.intendedPrimaryRole = ClubRole.PLAYER.name();
        player.battingStyle = "Right-Hand Bat";
        governance.registerUser(player);

        MembershipRequest req = new MembershipRequest(demoClubId, "uid_player_1", "Aarav Sharma", ClubRole.PLAYER);
        governance.submitMembershipRequest(req);
        demoMemberReqId = req.requestId;

        aiEngine = new OfflineAiCommentaryEngine();

        AuctionRulesConfig rules = new AuctionRulesConfig();
        rules.currencySymbol = "$";
        rules.teamPurseBudget = 5000L;
        rules.minSquadSize = 2;
        rules.maxSquadSize = 5;
        rules.defaultMinBasePrice = 200L;
        auctionSession = new AuctionSessionState(demoClubId, "Club Premier Auction", "Season 2026", rules);

        FranchiseState f1 = new FranchiseState("fr_titans", "Metro Titans", "MT", 5000L, 1);
        f1.managerUids.add("uid_mgr_1");
        FranchiseState f2 = new FranchiseState("fr_royals", "Deccan Royals", "DR", 5000L, 1);
        f2.managerUids.add("uid_mgr_2");
        CricketAuctionEngine.addFranchise(auctionSession, f1);
        CricketAuctionEngine.addFranchise(auctionSession, f2);

        AuctionPlayerEntry p1 = new AuctionPlayerEntry(
                "uid_player_1", "Aarav Sharma", PlayerAuctionRole.ALL_ROUNDER, "MARQUEE", 500L, false);
        CricketAuctionEngine.registerPlayerCandidate(auctionSession, p1);
        CricketAuctionEngine.verifyPlayerForPool(auctionSession, "uid_owner_1", p1.playerEntryId);
        CricketAuctionEngine.setAuctionLive(auctionSession, "uid_owner_1");
        CricketAuctionEngine.nominatePlayer(auctionSession, "uid_owner_1", p1.playerEntryId, System.currentTimeMillis());

        tournamentConfig = new TournamentConfig(
                "Club Champions Trophy 2026",
                TournamentStructure.ROUND_ROBIN,
                CricketRulesProfile.createStandardT20());
        tournamentConfig.teams.addAll(Arrays.asList("Metro Titans", "Deccan Royals", "Coastal XI", "Strikers CC"));
        TournamentEngine.generateFixtures(tournamentConfig, "Central Club Ground");
    }

    private void bindViews() {
        workspaceSpinner = findViewById(R.id.spinner_role_workspace);
        primaryActionBtn = findViewById(R.id.btn_primary_workspace_action);
        secondaryActionBtn = findViewById(R.id.btn_secondary_workspace_action);
        sectionHeaderText = findViewById(R.id.workspace_section_header);
        outputText = findViewById(R.id.workspace_output_text);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, Arrays.asList(WORKSPACES));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        workspaceSpinner.setAdapter(adapter);
        workspaceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                renderWorkspace(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    public void selectWorkspace(int position) {
        if (workspaceSpinner != null && workspaceSpinner.getSelectedItemPosition() != position) {
            workspaceSpinner.setSelection(position);
        }
        renderWorkspace(position);
    }

    private void renderWorkspace(int position) {
        switch (position) {
            case 0:
                renderSuperAdminWorkspace();
                break;
            case 1:
                renderClubAdminWorkspace();
                break;
            case 2:
                renderPlayerDiscoveryWorkspace();
                break;
            case 3:
                renderAiCommentaryWorkspace();
                break;
            case 4:
                renderAuctionWorkspace();
                break;
            case 5:
            default:
                renderTournamentWorkspace();
                break;
        }
    }

    private void renderTournamentWorkspace() {
        sectionHeaderText.setText("Tournament & League Fixtures Manager");
        primaryActionBtn.setText("Open Match Wizard");
        secondaryActionBtn.setText("Open Rules Studio");

        List<String> validationErrors = TournamentEngine.validateFixtures(tournamentConfig.fixtures);
        StringBuilder sb = new StringBuilder();
        sb.append("TOURNAMENT: ").append(tournamentConfig.name).append("\n");
        sb.append("Structure: ").append(tournamentConfig.structure)
                .append("  •  Ruleset: ").append(tournamentConfig.ruleset.profileName).append("\n");
        sb.append("Fixture Validation: ").append(validationErrors.isEmpty() ? "PASS (0 conflicts)" : validationErrors.size() + " issues").append("\n\n");
        sb.append("GENERATED FIXTURES (").append(tournamentConfig.fixtures.size()).append("):\n");
        for (FixtureItem f : tournamentConfig.fixtures) {
            sb.append(String.format(Locale.US, "• Rd %d (%s): %s vs %s @ %s\n",
                    f.roundNumber, f.scheduledDate, f.teamA, f.teamB, f.venue));
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v ->
                startActivity(new Intent(this, MatchSetupWizardActivity.class)));
        secondaryActionBtn.setOnClickListener(v ->
                startActivity(new Intent(this, RulesConfigurationActivity.class)));
    }

    private void renderSuperAdminWorkspace() {
        sectionHeaderText.setText("SuperAdmin Global Governance Dashboard");
        primaryActionBtn.setText("Submit Sample Club App");
        secondaryActionBtn.setText("Approve Pending Apps");

        Map<String, Object> m = governance.getSuperAdminGlobalMetrics("uid_superadmin");
        List<ClubApplication> apps = governance.getVisibleClubApplications("uid_superadmin");
        StringBuilder sb = new StringBuilder();
        sb.append("Active SuperAdmin UID: ").append(governance.getActiveSuperAdminUid()).append("\n");
        sb.append("Registered Users: ").append(m.get("totalUsers")).append("\n");
        sb.append("Active Clubs: ").append(m.get("activeClubs"))
                .append("  •  Suspended: ").append(m.get("suspendedClubs")).append("\n");
        sb.append("Pending Club Applications: ").append(m.get("pendingClubApplications")).append("\n");
        sb.append("Global Audit Events: ").append(m.get("totalAuditEvents")).append("\n\n");
        sb.append("CLUB APPLICATIONS QUEUE:\n");
        for (ClubApplication a : apps) {
            sb.append(String.format(Locale.US, "• %s (%s, %s) — [%s]\n",
                    a.clubName, a.city, a.country, a.status));
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v -> showClubApplicationDialog());

        secondaryActionBtn.setOnClickListener(v -> {
            int approvedCount = 0;
            for (ClubApplication a : governance.getVisibleClubApplications("uid_superadmin")) {
                if (a.status == ClubApplicationStatus.PENDING_REVIEW) {
                    governance.reviewClubApplication(
                            "uid_superadmin", a.applicationId, ClubApplicationStatus.APPROVED, "Approved via Hub");
                    approvedCount++;
                }
            }
            Toast.makeText(this, "Approved " + approvedCount + " club application(s)", Toast.LENGTH_SHORT).show();
            renderSuperAdminWorkspace();
        });
    }

    private void showClubApplicationDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad, pad, 0);

        EditText clubNameInput = new EditText(this);
        clubNameInput.setHint("Club Name (e.g., Coastal Strikers CC)");
        form.addView(clubNameInput);

        EditText cityInput = new EditText(this);
        cityInput.setHint("City (e.g., Mumbai)");
        form.addView(cityInput);

        EditText formatsInput = new EditText(this);
        formatsInput.setHint("Formats (e.g., T20,ODI,T10)");
        formatsInput.setText("T20,ODI");
        form.addView(formatsInput);

        new AlertDialog.Builder(this)
                .setTitle("ClubAdmin Onboarding Application")
                .setView(form)
                .setPositiveButton("Submit for SuperAdmin Review", (d, w) -> {
                    String name = clubNameInput.getText().toString().trim();
                    if (name.length() < 3) {
                        Toast.makeText(this, "Club name must be at least 3 characters", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ClubApplication newApp = new ClubApplication("uid_owner_1", "Club Owner", name);
                    newApp.country = "India";
                    newApp.city = cityInput.getText().toString().trim().isEmpty()
                            ? "Mumbai" : cityInput.getText().toString().trim();
                    newApp.supportedFormatsCsv = formatsInput.getText().toString().trim();
                    governance.submitClubApplication(newApp);
                    if (firebaseClient.isLiveBackendAvailable()) {
                        new Thread(() -> {
                            try {
                                firebaseClient.submitClubApplicationToFirestore(newApp);
                            } catch (Exception ignored) {
                            }
                        }).start();
                    }
                    Toast.makeText(this, "Submitted (" + newApp.status + ")", Toast.LENGTH_SHORT).show();
                    renderSuperAdminWorkspace();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renderClubAdminWorkspace() {
        sectionHeaderText.setText("ClubAdmin Operations & Membership Approvals");
        primaryActionBtn.setText("Approve Pending Member");
        secondaryActionBtn.setText("Bump Club Config v+1");

        List<MembershipRequest> reqs = governance.getMembershipRequestsForClub("uid_owner_1", demoClubId);
        StringBuilder sb = new StringBuilder();
        sb.append("Club Namespace: ").append(demoClubId).append("\n");
        sb.append("Local SQLite Teams: ").append(dbHandler.getAllTeamNames().size())
                .append("  •  Players: ").append(dbHandler.viewAllPlayers().size()).append("\n\n");
        sb.append("MEMBERSHIP REQUESTS:\n");
        for (MembershipRequest r : reqs) {
            sb.append(String.format(Locale.US, "• %s (Role: %s) — [%s]\n",
                    r.applicantName, r.requestedRole, r.status));
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v -> {
            governance.reviewMembershipRequest(
                    "uid_owner_1", demoClubId, demoMemberReqId,
                    MembershipRequestStatus.APPROVED, ClubRole.PLAYER);
            Toast.makeText(this, "Player membership approved!", Toast.LENGTH_SHORT).show();
            renderClubAdminWorkspace();
        });

        secondaryActionBtn.setOnClickListener(v -> {
            ClubProfile updated = governance.updateClubConfiguration(
                    "uid_owner_1", demoClubId, "ICC_T20_STD", true, true);
            Toast.makeText(this, "Club config updated to v" + updated.configVersion, Toast.LENGTH_SHORT).show();
            renderClubAdminWorkspace();
        });
    }

    private void renderPlayerDiscoveryWorkspace() {
        sectionHeaderText.setText("Player & Officials Club Discovery (No Forced GPS)");
        primaryActionBtn.setText("Discover T20 Clubs");
        secondaryActionBtn.setText("Log Umpire Verification");

        ClubDiscoveryFilter filter = new ClubDiscoveryFilter();
        filter.country = "India";
        filter.format = "T20";
        List<ClubProfile> clubs = governance.discoverClubs(filter);

        StringBuilder sb = new StringBuilder();
        sb.append("FILTER: Country=India, Format=T20 (Manual Location Entry)\n");
        sb.append("MATCHING ACTIVE CLUBS (").append(clubs.size()).append("):\n");
        for (ClubProfile c : clubs) {
            sb.append(String.format(Locale.US, "• %s — %s, %s (Formats: %s, Config v%d)\n",
                    c.clubName, c.city, c.country, c.supportedFormatsCsv, c.configVersion));
        }
        MatchState latest = dbHandler.getLatestActiveMatchState();
        if (latest != null) {
            List<UmpireDecisionEvent> decisions = dbHandler.getUmpireDecisionsForMatch(latest.matchUuid);
            sb.append("\nUMPIRE OFFICIAL OBSERVATIONS (").append(decisions.size()).append("):\n");
            for (UmpireDecisionEvent d : decisions) {
                sb.append("• [").append(d.decisionType).append("] ").append(d.observationNote).append("\n");
            }
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v -> {
            Toast.makeText(this, "Found " + clubs.size() + " active club(s)", Toast.LENGTH_SHORT).show();
            renderPlayerDiscoveryWorkspace();
        });

        secondaryActionBtn.setOnClickListener(v -> {
            MatchState active = dbHandler.getLatestActiveMatchState();
            if (active != null) {
                UmpireDecisionEvent ev = new UmpireDecisionEvent(
                        active.matchUuid, demoClubId, "uid_umpire_1", "Elite Umpire",
                        "", "MATCH_VERIFIED", "Pitch inspection and match conditions verified.");
                dbHandler.saveUmpireDecisionEvent(ev);
                Toast.makeText(this, "Umpire observation saved to SQLite v5", Toast.LENGTH_SHORT).show();
                renderPlayerDiscoveryWorkspace();
            } else {
                Toast.makeText(this, "Open Scorer Pad first to start a match session", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void renderAiCommentaryWorkspace() {
        sectionHeaderText.setText("Offline AI Commentary Studio");
        primaryActionBtn.setText("Generate From Active Match");
        secondaryActionBtn.setText("Switch Style (" + aiEngine.getActiveStyle().name() + ")");

        MatchState latest = dbHandler.getLatestActiveMatchState();
        StringBuilder sb = new StringBuilder();
        sb.append("Engine: ").append(aiEngine.getRuntimeStatusSummary()).append("\n");
        sb.append("Strict Rule: Read-only consumer of verified delivery events; never modifies score.\n\n");

        if (latest == null) {
            sb.append("No active match session found. Record deliveries in Scorer Pad first.\n");
        } else {
            List<CommentaryEntry> persisted = dbHandler.getCommentaryForMatch(latest.matchUuid);
            sb.append("Match: ").append(latest.teamAName).append(" vs ").append(latest.teamBName)
                    .append(" (").append(latest.appliedEvents.size()).append(" verified events)\n");
            sb.append("Saved Commentary Lines: ").append(persisted.size()).append("\n\n");
            for (CommentaryEntry e : persisted) {
                sb.append(String.format(Locale.US, "[%s | %s] %s %s\n",
                        e.source, e.approvalState, e.overBallLabel, e.text));
            }
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v -> {
            MatchState active = dbHandler.getLatestActiveMatchState();
            if (active == null || active.appliedEvents.isEmpty()) {
                Toast.makeText(this, "Record at least 1 delivery in Scorer Pad first", Toast.LENGTH_SHORT).show();
                return;
            }
            List<CommentaryEntry> generated = aiEngine.generateBatchForQueuedEvents(
                    demoClubId, active, active.appliedEvents);
            for (CommentaryEntry e : generated) {
                dbHandler.saveCommentaryEntry(e);
            }
            Toast.makeText(this, "Generated " + generated.size() + " offline AI commentary lines", Toast.LENGTH_SHORT).show();
            renderAiCommentaryWorkspace();
        });

        secondaryActionBtn.setOnClickListener(v -> {
            CommentaryStyle[] styles = CommentaryStyle.values();
            int nextIdx = (aiEngine.getActiveStyle().ordinal() + 1) % styles.length;
            aiEngine.setActiveStyle(styles[nextIdx]);
            renderAiCommentaryWorkspace();
        });
    }

    private void renderAuctionWorkspace() {
        sectionHeaderText.setText("Premier League Auction & Franchise Console");
        primaryActionBtn.setText("Place Validated Bid");
        secondaryActionBtn.setText("Close Current Lot");

        StringBuilder sb = new StringBuilder();
        sb.append(CricketAuctionEngine.buildAuctionDashboardReport(auctionSession)).append("\n");
        if (!auctionSession.currentPlayerEntryId.isEmpty()) {
            AuctionPlayerEntry cur = auctionSession.playerPool.get(auctionSession.currentPlayerEntryId);
            if (cur != null) {
                long nextMin = auctionSession.rules.computeNextMinimumBid(
                        auctionSession.currentHighestBid, cur.basePrice);
                sb.append("ACTIVE LOT: ").append(cur.playerName).append(" (").append(cur.role).append(")\n");
                sb.append("Current Highest Bid: ").append(auctionSession.rules.currencySymbol)
                        .append(auctionSession.currentHighestBid)
                        .append("  •  Next Valid Bid: ").append(auctionSession.rules.currencySymbol)
                        .append(nextMin).append("\n");
            }
        } else {
            sb.append("ACTIVE LOT: None (All lots closed or awaiting nomination)\n");
        }
        outputText.setText(sb.toString());

        primaryActionBtn.setOnClickListener(v -> {
            if (auctionSession.currentPlayerEntryId.isEmpty()) {
                Toast.makeText(this, "No active nominated lot", Toast.LENGTH_SHORT).show();
                return;
            }
            AuctionPlayerEntry cur = auctionSession.playerPool.get(auctionSession.currentPlayerEntryId);
            long nextBid = auctionSession.rules.computeNextMinimumBid(
                    auctionSession.currentHighestBid, cur.basePrice);
            boolean bidByTitans = !"fr_titans".equals(auctionSession.currentHighestFranchiseId);
            String franchiseId = bidByTitans ? "fr_titans" : "fr_royals";
            String mgrUid = bidByTitans ? "uid_mgr_1" : "uid_mgr_2";
            try {
                CricketAuctionEngine.placeBid(auctionSession, franchiseId, mgrUid, nextBid, System.currentTimeMillis());
                renderAuctionWorkspace();
            } catch (Exception ex) {
                Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        secondaryActionBtn.setOnClickListener(v -> {
            if (!auctionSession.currentPlayerEntryId.isEmpty()) {
                CricketAuctionEngine.closeCurrentLot(auctionSession, "uid_owner_1");
                Toast.makeText(this, "Lot finalized and squad updated!", Toast.LENGTH_SHORT).show();
                renderAuctionWorkspace();
            } else {
                // Re-nominate a fresh sample player so user can test another lot
                AuctionPlayerEntry nextP = new AuctionPlayerEntry(
                        "uid_p_" + (auctionSession.playerPool.size() + 1),
                        "Player #" + (auctionSession.playerPool.size() + 1),
                        PlayerAuctionRole.BOWLER, "CAPPED", 300L, false);
                CricketAuctionEngine.registerPlayerCandidate(auctionSession, nextP);
                CricketAuctionEngine.verifyPlayerForPool(auctionSession, "uid_owner_1", nextP.playerEntryId);
                CricketAuctionEngine.nominatePlayer(auctionSession, "uid_owner_1", nextP.playerEntryId, System.currentTimeMillis());
                renderAuctionWorkspace();
            }
        });
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
