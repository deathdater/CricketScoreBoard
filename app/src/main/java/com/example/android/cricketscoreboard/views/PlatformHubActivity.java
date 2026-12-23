package com.example.android.cricketscoreboard.views;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.android.cricketscoreboard.CricketAnimations;
import com.example.android.cricketscoreboard.DatabaseHandler;
import com.example.android.cricketscoreboard.R;
import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine;
import com.example.android.cricketscoreboard.ai.OfflineAiCommentaryEngine.CommentaryStyle;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionPlayerEntry;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionRulesConfig;
import com.example.android.cricketscoreboard.auction.AuctionModels.AuctionSessionState;
import com.example.android.cricketscoreboard.auction.AuctionModels.FranchiseState;
import com.example.android.cricketscoreboard.auction.AuctionModels.PlayerAuctionRole;
import com.example.android.cricketscoreboard.auction.CricketAuctionEngine;
import com.example.android.cricketscoreboard.platform.FirebasePlatformClient;
import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority;
import com.example.android.cricketscoreboard.platform.GovernanceLocalStore;
import com.example.android.cricketscoreboard.platform.PlatformGovernanceService;
import com.example.android.cricketscoreboard.platform.PlatformModels.AuditLogEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubDiscoveryFilter;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubLifecycleStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubMembership;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.CommentaryEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.UmpireDecisionEvent;
import com.example.android.cricketscoreboard.scoring.CricketRulesProfile;
import com.example.android.cricketscoreboard.scoring.MatchState;
import com.example.android.cricketscoreboard.sync.FirestoreRemoteStore;
import com.example.android.cricketscoreboard.tournament.TournamentEngine;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.FixtureItem;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentConfig;
import com.example.android.cricketscoreboard.tournament.TournamentEngine.TournamentStructure;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified Multi-Tenant Club Discovery, Governance &amp; Platform Hub providing persistent,
 * interactive role-aware workspaces for:
 * <ul>
 *   <li>SuperAdmin Global Governance Dashboard (Club Applications, Approvals, Suspensions, Audit Logs)</li>
 *   <li>ClubAdmin Operations (Multi-Club Switcher, Club Config, Membership Approvals, Active Roster)</li>
 *   <li>Player &amp; Officials Club Discovery (Live Search, Country/Format Filters, Apply to Join, My Requests)</li>
 *   <li>Offline AI Commentary Studio</li>
 *   <li>Premier League-Style Live Auction &amp; Franchise Purse Console</li>
 *   <li>Tournament &amp; Fixtures Manager</li>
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

    private static final String[] FILTER_COUNTRIES = new String[]{
            "All Countries", "India", "United Kingdom", "Australia", "USA", "South Africa", "New Zealand"
    };

    private static final String[] FILTER_FORMATS = new String[]{
            "All Formats", "T20", "ODI", "Test", "T10", "The Hundred"
    };

    private static final String[] RULESET_OPTIONS = new String[]{
            "ICC_T20_STD", "ICC_ODI_STD", "MCC_TEST_STD", "THE_HUNDRED", "CLUB_T10_SOCIAL"
    };

    private Spinner workspaceSpinner;
    private Button primaryActionBtn;
    private Button secondaryActionBtn;
    private TextView sectionHeaderText;
    private TextView outputText;
    private LinearLayout interactiveContainer;
    private View discoveryFilterPanel;
    private EditText discoverySearchInput;
    private Spinner discoveryCountrySpinner;
    private Spinner discoveryFormatSpinner;
    private View clubAdminSelectorPanel;
    private Spinner managedClubSpinner;

    private DatabaseHandler dbHandler;
    private FirebasePlatformClient firebaseClient;
    private GovernanceLocalStore governanceStore;
    private PlatformGovernanceService governance;
    private OfflineAiCommentaryEngine aiEngine;
    private AuctionSessionState auctionSession;
    private TournamentConfig tournamentConfig;

    private String selectedClubId = "";
    private final List<ClubProfile> managedClubsCache = new ArrayList<>();
    private int currentWorkspacePosition = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_platform_hub);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle("Club Discovery & Governance");
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        dbHandler = new DatabaseHandler(this);
        firebaseClient = new FirebasePlatformClient(this);
        governanceStore = new GovernanceLocalStore(this);
        initServices();
        bindViews();

        TextView subtitle = findViewById(R.id.platform_hub_subtitle);
        if (subtitle != null) {
            subtitle.setText(firebaseClient.getConnectionStatusLabel());
        }
        int initialWorkspace = getIntent() != null
                ? getIntent().getIntExtra(EXTRA_INITIAL_WORKSPACE, 2) : 2;
        if (initialWorkspace < 0 || initialWorkspace >= WORKSPACES.length) {
            initialWorkspace = 2;
        }
        selectWorkspace(initialWorkspace);
    }

    private void initServices() {
        governance = governanceStore.loadOrInitialize();
        List<ClubProfile> allClubs = governance.getAllClubs();
        if (!allClubs.isEmpty()) {
            selectedClubId = allClubs.get(0).clubId;
        }

        aiEngine = new OfflineAiCommentaryEngine();

        AuctionRulesConfig rules = new AuctionRulesConfig();
        rules.currencySymbol = "$";
        rules.teamPurseBudget = 5000L;
        rules.minSquadSize = 2;
        rules.maxSquadSize = 5;
        rules.defaultMinBasePrice = 200L;
        auctionSession = new AuctionSessionState(selectedClubId, "Club Premier Auction", "Season 2026", rules);

        FranchiseState f1 = new FranchiseState("fr_titans", "Metro Titans", "MT", 5000L, 1);
        f1.managerUids.add("uid_mgr_1");
        FranchiseState f2 = new FranchiseState("fr_royals", "Deccan Royals", "DR", 5000L, 1);
        f2.managerUids.add("uid_mgr_2");
        CricketAuctionEngine.addFranchise(auctionSession, f1);
        CricketAuctionEngine.addFranchise(auctionSession, f2);

        AuctionPlayerEntry p1 = new AuctionPlayerEntry(
                "uid_player_1", "Aarav Sharma", PlayerAuctionRole.ALL_ROUNDER, "MARQUEE", 500L, false);
        CricketAuctionEngine.registerPlayerCandidate(auctionSession, p1);
        CricketAuctionEngine.verifyPlayerForPool(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID, p1.playerEntryId);
        CricketAuctionEngine.setAuctionLive(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID);
        CricketAuctionEngine.nominatePlayer(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID, p1.playerEntryId, System.currentTimeMillis());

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
        interactiveContainer = findViewById(R.id.workspace_interactive_container);
        discoveryFilterPanel = findViewById(R.id.discovery_filter_panel);
        discoverySearchInput = findViewById(R.id.discovery_search_input);
        discoveryCountrySpinner = findViewById(R.id.discovery_country_spinner);
        discoveryFormatSpinner = findViewById(R.id.discovery_format_spinner);
        clubAdminSelectorPanel = findViewById(R.id.club_admin_selector_panel);
        managedClubSpinner = findViewById(R.id.spinner_managed_club);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, Arrays.asList(WORKSPACES));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        workspaceSpinner.setAdapter(adapter);
        workspaceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                currentWorkspacePosition = position;
                renderWorkspace(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        ArrayAdapter<String> countryAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, Arrays.asList(FILTER_COUNTRIES));
        countryAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        discoveryCountrySpinner.setAdapter(countryAdapter);

        ArrayAdapter<String> formatAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, Arrays.asList(FILTER_FORMATS));
        formatAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        discoveryFormatSpinner.setAdapter(formatAdapter);

        AdapterView.OnItemSelectedListener filterListener = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (currentWorkspacePosition == 2) {
                    renderPlayerDiscoveryWorkspace();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        };
        discoveryCountrySpinner.setOnItemSelectedListener(filterListener);
        discoveryFormatSpinner.setOnItemSelectedListener(filterListener);

        discoverySearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentWorkspacePosition == 2) {
                    renderPlayerDiscoveryWorkspace();
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    public void selectWorkspace(int position) {
        currentWorkspacePosition = position;
        if (workspaceSpinner != null && workspaceSpinner.getSelectedItemPosition() != position) {
            workspaceSpinner.setSelection(position);
        }
        renderWorkspace(position);
    }

    private void renderWorkspace(int position) {
        if (discoveryFilterPanel != null) {
            discoveryFilterPanel.setVisibility(position == 2 ? View.VISIBLE : View.GONE);
        }
        if (clubAdminSelectorPanel != null) {
            clubAdminSelectorPanel.setVisibility(position == 1 ? View.VISIBLE : View.GONE);
        }
        if (interactiveContainer != null) {
            interactiveContainer.removeAllViews();
        }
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

    // =========================================================================
    // WORKSPACE 0: SUPERADMIN — GLOBAL GOVERNANCE
    // =========================================================================

    private void renderSuperAdminWorkspace() {
        sectionHeaderText.setText("SuperAdmin Global Governance Summary");
        primaryActionBtn.setText("Register New Club");
        secondaryActionBtn.setText("Approve Pending");

        Map<String, Object> m = governance.getSuperAdminGlobalMetrics(GovernanceLocalStore.SUPER_ADMIN_UID);
        List<ClubApplication> apps = governance.getVisibleClubApplications(GovernanceLocalStore.SUPER_ADMIN_UID);
        List<ClubProfile> clubs = governance.getAllClubs();

        StringBuilder sb = new StringBuilder();
        sb.append("Active SuperAdmin UID: ").append(governance.getActiveSuperAdminUid()).append("\n");
        sb.append("Registered Users: ").append(m.get("totalUsers")).append("\n");
        sb.append("Active Clubs: ").append(m.get("activeClubs"))
                .append("  •  Suspended: ").append(m.get("suspendedClubs")).append("\n");
        sb.append("Pending Club Applications: ").append(m.get("pendingClubApplications")).append("\n");
        sb.append("Global Audit Events: ").append(m.get("totalAuditEvents")).append("\n");
        outputText.setText(sb.toString());

        interactiveContainer.removeAllViews();

        // Firebase Role Authorization Status Banner
        addRoleAuthorizationBanner(ClubRole.SUPER_ADMIN);

        // 1. Club Applications Queue
        addSectionTitle("CLUB APPLICATIONS (" + apps.size() + ")");
        if (apps.isEmpty()) {
            addEmptyHint("No club applications submitted yet.");
        } else {
            for (ClubApplication app : apps) {
                LinearLayout card = createSurfaceCard();
                addCardHeaderRow(card, app.clubName, app.status.name(), statusColorForApp(app.status));
                addCardMeta(card, String.format(Locale.US, "%s, %s, %s  •  Formats: %s",
                        safe(app.city), safe(app.state), safe(app.country), safe(app.supportedFormatsCsv)));
                addCardMeta(card, "Applicant: " + safe(app.applicantName)
                        + (app.groundInfo != null && !app.groundInfo.isEmpty() ? "  •  Ground: " + app.groundInfo : ""));
                if (app.reviewerNotes != null && !app.reviewerNotes.isEmpty()) {
                    addCardMeta(card, "Review Note: " + app.reviewerNotes);
                }

                if (app.status == ClubApplicationStatus.PENDING_REVIEW
                        || app.status == ClubApplicationStatus.INFO_REQUIRED) {
                    LinearLayout actions = createActionRow();
                    actions.addView(createSmallActionButton("Approve", true, v -> {
                        if (!requireElevatedPermission(ClubRole.SUPER_ADMIN, "approve club applications")) return;
                        governance.reviewClubApplication(
                                GovernanceLocalStore.SUPER_ADMIN_UID, app.applicationId,
                                ClubApplicationStatus.APPROVED, "Verified & provisioned by SuperAdmin");
                        persistAndMirrorAudit("CLUB_APPROVED", app.applicationId, app.clubName);
                        CricketAnimations.showCalloutBanner(this, "CLUB APPROVED • " + app.clubName, 0xFF1E7E34, 0xFFFFFFFF);
                        Toast.makeText(this, app.clubName + " is now ACTIVE", Toast.LENGTH_SHORT).show();
                        renderSuperAdminWorkspace();
                    }));
                    actions.addView(createSmallActionButton("Request Info", false, v -> {
                        if (!requireElevatedPermission(ClubRole.SUPER_ADMIN, "request club info")) return;
                        showDecisionNoteDialog("Request Additional Info", app.clubName, note -> {
                            governance.reviewClubApplication(
                                    GovernanceLocalStore.SUPER_ADMIN_UID, app.applicationId,
                                    ClubApplicationStatus.INFO_REQUIRED, note);
                            persistAndMirrorAudit("CLUB_INFO_REQUIRED", app.applicationId, note);
                            renderSuperAdminWorkspace();
                        });
                    }));
                    actions.addView(createSmallActionButton("Reject", false, v -> {
                        if (!requireElevatedPermission(ClubRole.SUPER_ADMIN, "reject club applications")) return;
                        showDecisionNoteDialog("Reject Club Application", app.clubName, note -> {
                            governance.reviewClubApplication(
                                    GovernanceLocalStore.SUPER_ADMIN_UID, app.applicationId,
                                    ClubApplicationStatus.REJECTED, note);
                            persistAndMirrorAudit("CLUB_REJECTED", app.applicationId, note);
                            renderSuperAdminWorkspace();
                        });
                    }));
                    card.addView(actions);
                }
                interactiveContainer.addView(card);
            }
        }

        // 2. Active & Suspended Clubs Lifecycle Governance
        addSectionTitle("CLUB LIFECYCLE GOVERNANCE (" + clubs.size() + ")");
        for (ClubProfile club : clubs) {
            LinearLayout card = createSurfaceCard();
            boolean isActive = club.status == ClubLifecycleStatus.ACTIVE;
            addCardHeaderRow(card, club.clubName, club.status.name(),
                    isActive ? R.color.colorSuccess : R.color.colorDanger);
            addCardMeta(card, String.format(Locale.US, "%s, %s  •  %d Active Members  •  Config v%d",
                    safe(club.city), safe(club.country), governance.getActiveMemberCount(club.clubId), club.configVersion));
            addCardMeta(card, "Formats: " + safe(club.supportedFormatsCsv) + "  •  Ruleset: " + safe(club.defaultRulesProfileId));

            LinearLayout actions = createActionRow();
            actions.addView(createSmallActionButton(
                    isActive ? "Suspend Club" : "Reactivate Club", !isActive, v -> {
                        if (!requireElevatedPermission(ClubRole.SUPER_ADMIN, "change club lifecycle status")) return;
                        ClubLifecycleStatus next = isActive
                                ? ClubLifecycleStatus.SUSPENDED : ClubLifecycleStatus.ACTIVE;
                        governance.setClubLifecycleStatus(GovernanceLocalStore.SUPER_ADMIN_UID, club.clubId, next);
                        persistAndMirrorAudit("CLUB_STATUS_" + next.name(), club.clubId, club.clubName);
                        Toast.makeText(this, club.clubName + " marked " + next.name(), Toast.LENGTH_SHORT).show();
                        renderSuperAdminWorkspace();
                    }));
            actions.addView(createSmallActionButton("Manage Club", false, v -> {
                selectedClubId = club.clubId;
                selectWorkspace(1);
            }));
            card.addView(actions);
            interactiveContainer.addView(card);
        }

        // 3. Audit Trail Action
        LinearLayout auditCard = createSurfaceCard();
        addCardHeaderRow(auditCard, "Immutable Governance Audit Log",
                m.get("totalAuditEvents") + " EVENTS", R.color.colorPrimary);
        addCardMeta(auditCard, "Every club application, approval, suspension, and membership decision is recorded.");
        LinearLayout auditActions = createActionRow();
        auditActions.addView(createSmallActionButton("Inspect Audit Trail", false, v -> showAuditTrailDialog(null)));
        auditCard.addView(auditActions);
        interactiveContainer.addView(auditCard);

        primaryActionBtn.setOnClickListener(v -> showClubApplicationDialog());

        secondaryActionBtn.setOnClickListener(v -> {
            if (!requireElevatedPermission(ClubRole.SUPER_ADMIN, "approve pending club applications")) return;
            int approvedCount = 0;
            for (ClubApplication a : governance.getVisibleClubApplications(GovernanceLocalStore.SUPER_ADMIN_UID)) {
                if (a.status == ClubApplicationStatus.PENDING_REVIEW) {
                    governance.reviewClubApplication(
                            GovernanceLocalStore.SUPER_ADMIN_UID, a.applicationId,
                            ClubApplicationStatus.APPROVED, "Approved via SuperAdmin Hub");
                    approvedCount++;
                }
            }
            if (approvedCount > 0) {
                persistAndMirrorAudit("BULK_CLUB_APPROVAL", "GLOBAL", "Approved " + approvedCount);
            }
            Toast.makeText(this, "Approved " + approvedCount + " club application(s)", Toast.LENGTH_SHORT).show();
            renderSuperAdminWorkspace();
        });
    }

    // =========================================================================
    // WORKSPACE 1: CLUBADMIN — CLUB OPERATIONS, CONFIG & MEMBERSHIPS
    // =========================================================================

    private void renderClubAdminWorkspace() {
        sectionHeaderText.setText("ClubAdmin Operations & Membership Approvals");
        primaryActionBtn.setText("Approve Next Pending");
        secondaryActionBtn.setText("Configure Club");

        managedClubsCache.clear();
        managedClubsCache.addAll(governance.getAllClubs());
        if (managedClubsCache.isEmpty()) {
            outputText.setText("No provisioned clubs available yet. Submit & approve a club first.");
            return;
        }
        int selectedIdx = 0;
        for (int i = 0; i < managedClubsCache.size(); i++) {
            if (managedClubsCache.get(i).clubId.equals(selectedClubId)) {
                selectedIdx = i;
                break;
            }
        }
        ClubProfile activeClub = managedClubsCache.get(selectedIdx);
        selectedClubId = activeClub.clubId;

        List<String> clubNames = new ArrayList<>();
        for (ClubProfile c : managedClubsCache) {
            clubNames.add(c.clubName + " (" + safe(c.city) + ")");
        }
        ArrayAdapter<String> clubAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, clubNames);
        clubAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        managedClubSpinner.setOnItemSelectedListener(null);
        managedClubSpinner.setAdapter(clubAdapter);
        managedClubSpinner.setSelection(selectedIdx, false);
        managedClubSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < managedClubsCache.size()) {
                    String nextId = managedClubsCache.get(pos).clubId;
                    if (!nextId.equals(selectedClubId)) {
                        selectedClubId = nextId;
                        renderClubAdminWorkspace();
                    }
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        List<MembershipRequest> reqs = governance.getMembershipRequestsForClub(
                GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId);
        List<ClubMembership> members = governance.getClubMembers(
                GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId);

        StringBuilder sb = new StringBuilder();
        sb.append("Club Namespace: ").append(activeClub.clubId).append("\n");
        sb.append("Config v").append(activeClub.configVersion)
                .append("  •  Ruleset: ").append(activeClub.defaultRulesProfileId)
                .append("  •  AI: ").append(activeClub.aiCommentaryEnabled ? "ON" : "OFF")
                .append("  •  Auctions: ").append(activeClub.auctionModuleEnabled ? "ON" : "OFF").append("\n");
        sb.append("Local SQLite Teams: ").append(dbHandler.getAllTeamNames().size())
                .append("  •  Players: ").append(dbHandler.viewAllPlayers().size()).append("\n\n");
        sb.append("MEMBERSHIP REQUESTS: ").append(reqs.size()).append("\n");
        outputText.setText(sb.toString());

        interactiveContainer.removeAllViews();

        // Firebase Role Authorization Status Banner
        addRoleAuthorizationBanner(ClubRole.CLUB_ADMIN);

        // 1. Club Configuration Summary Card
        LinearLayout configCard = createSurfaceCard();
        addCardHeaderRow(configCard, activeClub.clubName, "CONFIG v" + activeClub.configVersion, R.color.colorPrimary);
        addCardMeta(configCard, String.format(Locale.US, "%s, %s, %s  •  Formats: %s",
                safe(activeClub.city), safe(activeClub.state), safe(activeClub.country), safe(activeClub.supportedFormatsCsv)));
        addCardMeta(configCard, "Ruleset: " + safe(activeClub.defaultRulesProfileId)
                + "  •  AI Comm: " + (activeClub.aiCommentaryEnabled ? "Enabled" : "Disabled")
                + "  •  Auctions: " + (activeClub.auctionModuleEnabled ? "Enabled" : "Disabled"));
        LinearLayout cfgActions = createActionRow();
        cfgActions.addView(createSmallActionButton("Edit Club Settings", true, v -> {
            if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "modify club configuration")) return;
            showClubConfigDialog(activeClub);
        }));
        cfgActions.addView(createSmallActionButton("Club Audit Log", false, v -> showAuditTrailDialog(activeClub.clubId)));
        configCard.addView(cfgActions);
        interactiveContainer.addView(configCard);

        // 2. Incoming Membership Requests
        addSectionTitle("MEMBERSHIP REQUESTS (" + reqs.size() + ")");
        if (reqs.isEmpty()) {
            addEmptyHint("No membership requests for " + activeClub.clubName + " yet.");
        } else {
            for (MembershipRequest r : reqs) {
                LinearLayout card = createSurfaceCard();
                addCardHeaderRow(card, r.applicantName, r.status.name(), statusColorForMemberReq(r.status));
                addCardMeta(card, "Requested Role: " + r.requestedRole.name()
                        + "  •  Team: " + safe(r.preferredTeamCategory));
                if (r.note != null && !r.note.isEmpty()) {
                    addCardMeta(card, "Note: " + r.note);
                }
                if (r.status == MembershipRequestStatus.PENDING
                        || r.status == MembershipRequestStatus.INFO_REQUIRED) {
                    LinearLayout actions = createActionRow();
                    actions.addView(createSmallActionButton("Approve", true, v -> {
                        if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "approve club members")) return;
                        governance.reviewMembershipRequest(
                                GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId, r.requestId,
                                MembershipRequestStatus.APPROVED, r.requestedRole);
                        persistAndMirrorAudit("MEMBER_APPROVED", r.requestId, r.applicantName);
                        Toast.makeText(this, r.applicantName + " joined as " + r.requestedRole, Toast.LENGTH_SHORT).show();
                        renderClubAdminWorkspace();
                    }));
                    actions.addView(createSmallActionButton("Reject", false, v -> {
                        if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "reject club members")) return;
                        governance.reviewMembershipRequest(
                                GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId, r.requestId,
                                MembershipRequestStatus.REJECTED);
                        persistAndMirrorAudit("MEMBER_REJECTED", r.requestId, r.applicantName);
                        Toast.makeText(this, "Request rejected", Toast.LENGTH_SHORT).show();
                        renderClubAdminWorkspace();
                    }));
                    card.addView(actions);
                }
                interactiveContainer.addView(card);
            }
        }

        // 3. Active Club Members Roster
        addSectionTitle("ACTIVE CLUB MEMBERS (" + members.size() + ")");
        for (ClubMembership mem : members) {
            LinearLayout card = createSurfaceCard();
            boolean isOwner = activeClub.ownerUid != null && activeClub.ownerUid.equals(mem.uid);
            addCardHeaderRow(card, mem.uid, mem.rolesToCsv(), R.color.colorSuccess);
            addCardMeta(card, isOwner ? "Primary Club Owner & Administrator" : "Active verified club member");
            if (!isOwner) {
                LinearLayout actions = createActionRow();
                actions.addView(createSmallActionButton("Revoke Access", false, v -> {
                    if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "revoke club membership")) return;
                    governance.revokeClubMembership(GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId, mem.uid);
                    persistAndMirrorAudit("MEMBER_REVOKED", mem.uid, activeClub.clubId);
                    Toast.makeText(this, "Removed " + mem.uid + " from " + activeClub.clubName, Toast.LENGTH_SHORT).show();
                    renderClubAdminWorkspace();
                }));
                card.addView(actions);
            }
            interactiveContainer.addView(card);
        }

        primaryActionBtn.setOnClickListener(v -> {
            if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "approve pending membership requests")) return;
            for (MembershipRequest r : reqs) {
                if (r.status == MembershipRequestStatus.PENDING) {
                    governance.reviewMembershipRequest(
                            GovernanceLocalStore.SUPER_ADMIN_UID, activeClub.clubId, r.requestId,
                            MembershipRequestStatus.APPROVED, r.requestedRole);
                    persistAndMirrorAudit("MEMBER_APPROVED", r.requestId, r.applicantName);
                    Toast.makeText(this, "Approved " + r.applicantName, Toast.LENGTH_SHORT).show();
                    renderClubAdminWorkspace();
                    return;
                }
            }
            Toast.makeText(this, "No pending membership requests for this club", Toast.LENGTH_SHORT).show();
        });

        secondaryActionBtn.setOnClickListener(v -> {
            if (!requireElevatedPermission(ClubRole.CLUB_ADMIN, "configure club settings")) return;
            showClubConfigDialog(activeClub);
        });
    }

    // =========================================================================
    // WORKSPACE 2: PLAYER & OFFICIALS — CLUB DISCOVERY
    // =========================================================================

    private void renderPlayerDiscoveryWorkspace() {
        sectionHeaderText.setText("Player & Officials Club Discovery");
        primaryActionBtn.setText("Register New Club");
        secondaryActionBtn.setText("Log Umpire Verification");

        String query = discoverySearchInput != null ? discoverySearchInput.getText().toString().trim() : "";
        String countrySel = discoveryCountrySpinner != null && discoveryCountrySpinner.getSelectedItem() != null
                ? discoveryCountrySpinner.getSelectedItem().toString() : "All Countries";
        String formatSel = discoveryFormatSpinner != null && discoveryFormatSpinner.getSelectedItem() != null
                ? discoveryFormatSpinner.getSelectedItem().toString() : "All Formats";

        ClubDiscoveryFilter filter = new ClubDiscoveryFilter();
        if (!"All Countries".equals(countrySel)) {
            filter.country = countrySel;
        }
        if (!"All Formats".equals(formatSel)) {
            filter.format = formatSel;
        }
        List<ClubProfile> clubs = governance.discoverClubsWithQuery(query, filter);

        StringBuilder sb = new StringBuilder();
        sb.append("FILTER: ").append(countrySel).append(" • ").append(formatSel)
                .append(query.isEmpty() ? "" : " • \"" + query + "\"").append("\n");
        sb.append("MATCHING ACTIVE CLUBS (").append(clubs.size()).append("):\n");
        for (ClubProfile c : clubs) {
            sb.append(String.format(Locale.US, "• %s — %s, %s (Formats: %s, Config v%d)\n",
                    c.clubName, safe(c.city), safe(c.country), safe(c.supportedFormatsCsv), c.configVersion));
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

        interactiveContainer.removeAllViews();

        // 1. Discoverable Active Clubs Cards
        addSectionTitle("ACTIVE CLUBS (" + clubs.size() + ")");
        if (clubs.isEmpty()) {
            addEmptyHint("No active clubs match your current search & filter criteria.");
        } else {
            for (ClubProfile club : clubs) {
                LinearLayout card = createSurfaceCard();
                addCardHeaderRow(card, club.clubName, "ACTIVE", R.color.colorSuccess);
                addCardMeta(card, String.format(Locale.US, "%s, %s, %s",
                        safe(club.locality).isEmpty() ? safe(club.city) : club.locality + ", " + safe(club.city),
                        safe(club.state), safe(club.country)));
                addCardMeta(card, "Formats: " + safe(club.supportedFormatsCsv)
                        + "  •  Members: " + governance.getActiveMemberCount(club.clubId)
                        + "  •  Rules: " + safe(club.defaultRulesProfileId));

                LinearLayout actions = createActionRow();
                actions.addView(createSmallActionButton("Apply to Join", true, v -> showJoinClubDialog(club)));
                actions.addView(createSmallActionButton("View Club Info", false, v -> showClubDetailsDialog(club)));
                card.addView(actions);
                interactiveContainer.addView(card);
            }
        }

        // 2. My Submitted Membership Applications
        String currentUid = getCurrentActorUid();
        List<MembershipRequest> myReqs = governance.getMembershipRequestsForUser(currentUid);
        if (!myReqs.isEmpty()) {
            addSectionTitle("MY CLUB APPLICATIONS (" + myReqs.size() + ")");
            for (MembershipRequest r : myReqs) {
                ClubProfile targetClub = governance.getClubById(r.clubId);
                String clubTitle = targetClub != null ? targetClub.clubName : r.clubId;
                LinearLayout card = createSurfaceCard();
                addCardHeaderRow(card, clubTitle, r.status.name(), statusColorForMemberReq(r.status));
                addCardMeta(card, "Role: " + r.requestedRole.name() + "  •  Team: " + safe(r.preferredTeamCategory));
                if (r.status == MembershipRequestStatus.PENDING
                        || r.status == MembershipRequestStatus.INFO_REQUIRED) {
                    LinearLayout actions = createActionRow();
                    actions.addView(createSmallActionButton("Withdraw Request", false, v -> {
                        governance.withdrawMembershipRequest(currentUid, r.clubId, r.requestId);
                        persistAndMirrorAudit("MEMBER_WITHDRAWN", r.requestId, clubTitle);
                        Toast.makeText(this, "Application withdrawn", Toast.LENGTH_SHORT).show();
                        renderPlayerDiscoveryWorkspace();
                    }));
                    card.addView(actions);
                }
                interactiveContainer.addView(card);
            }
        }

        primaryActionBtn.setOnClickListener(v -> showClubApplicationDialog());

        secondaryActionBtn.setOnClickListener(v -> {
            MatchState active = dbHandler.getLatestActiveMatchState();
            if (active != null) {
                UmpireDecisionEvent ev = new UmpireDecisionEvent(
                        active.matchUuid, selectedClubId, "uid_umpire_1", "Elite Umpire",
                        "", "MATCH_VERIFIED", "Pitch inspection and match conditions verified.");
                dbHandler.saveUmpireDecisionEvent(ev);
                Toast.makeText(this, "Umpire observation saved to SQLite v5", Toast.LENGTH_SHORT).show();
                renderPlayerDiscoveryWorkspace();
            } else {
                Toast.makeText(this, "Open Scorer Pad first to start a match session", Toast.LENGTH_SHORT).show();
            }
        });
    }

    // =========================================================================
    // DIALOGS: REGISTER CLUB, APPLY TO JOIN, CONFIGURE CLUB, AUDIT TRAIL
    // =========================================================================

    private void showClubApplicationDialog() {
        LinearLayout form = createDialogForm();

        EditText clubNameInput = addDialogInput(form, "Club Name (e.g., Coastal Strikers CC)", "");
        EditText countryInput = addDialogInput(form, "Country (e.g., India, United Kingdom)", "India");
        EditText stateInput = addDialogInput(form, "State / Region (e.g., Maharashtra)", "");
        EditText cityInput = addDialogInput(form, "City (e.g., Mumbai)", "");
        EditText localityInput = addDialogInput(form, "Locality / Area (e.g., Bandra)", "");
        EditText groundInput = addDialogInput(form, "Home Ground / Facility", "");
        EditText formatsInput = addDialogInput(form, "Formats (e.g., T20,ODI,Test)", "T20,ODI");

        new AlertDialog.Builder(this)
                .setTitle("Register New Cricket Club")
                .setView(form)
                .setPositiveButton("Submit for Approval", (d, w) -> {
                    String name = clubNameInput.getText().toString().trim();
                    if (name.length() < 3) {
                        Toast.makeText(this, "Club name must be at least 3 characters", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ClubApplication newApp = new ClubApplication(
                            getCurrentActorUid(), getCurrentActorName(), name);
                    newApp.country = orDefault(countryInput.getText().toString().trim(), "India");
                    newApp.state = stateInput.getText().toString().trim();
                    newApp.city = orDefault(cityInput.getText().toString().trim(), "Mumbai");
                    newApp.locality = localityInput.getText().toString().trim();
                    newApp.groundInfo = groundInput.getText().toString().trim();
                    newApp.supportedFormatsCsv = orDefault(formatsInput.getText().toString().trim(), "T20,ODI");
                    governance.submitClubApplication(newApp);
                    persistAndMirrorAudit("CLUB_APP_SUBMITTED", newApp.applicationId, name);
                    if (firebaseClient.isLiveBackendAvailable()) {
                        new Thread(() -> {
                            try {
                                firebaseClient.submitClubApplicationToFirestore(newApp);
                            } catch (Exception ignored) {
                            }
                        }).start();
                    }
                    Toast.makeText(this, "Submitted (" + newApp.status + ") for SuperAdmin review", Toast.LENGTH_LONG).show();
                    renderWorkspace(currentWorkspacePosition);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showJoinClubDialog(ClubProfile club) {
        LinearLayout form = createDialogForm();

        TextView roleLabel = new TextView(this);
        roleLabel.setText("Requested Club Role");
        roleLabel.setTextColor(ContextCompat.getColor(this, R.color.colorTextSecondary));
        form.addView(roleLabel);

        Spinner roleSpinner = new Spinner(this);
        ClubRole[] joinRoles = new ClubRole[]{
                ClubRole.PLAYER, ClubRole.SCORER, ClubRole.UMPIRE, ClubRole.COMMENTATOR, ClubRole.COACH
        };
        List<String> roleLabels = new ArrayList<>();
        for (ClubRole r : joinRoles) roleLabels.add(r.name());
        ArrayAdapter<String> roleAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, roleLabels);
        roleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        roleSpinner.setAdapter(roleAdapter);
        form.addView(roleSpinner);

        EditText teamInput = addDialogInput(form, "Preferred Team / Category (e.g., First XI, U-19)", "First XI");
        EditText noteInput = addDialogInput(form, "Playing style, experience, or note", "");

        new AlertDialog.Builder(this)
                .setTitle("Apply to " + club.clubName)
                .setView(form)
                .setPositiveButton("Submit Request", (d, w) -> {
                    ClubRole chosenRole = joinRoles[roleSpinner.getSelectedItemPosition()];
                    MembershipRequest req = new MembershipRequest(
                            club.clubId, getCurrentActorUid(), getCurrentActorName(), chosenRole);
                    req.preferredTeamCategory = orDefault(teamInput.getText().toString().trim(), "First XI");
                    req.note = noteInput.getText().toString().trim();
                    governance.submitMembershipRequest(req);
                    persistAndMirrorAudit("MEMBERSHIP_REQUESTED", req.requestId, club.clubName);
                    if (firebaseClient.isLiveBackendAvailable()) {
                        new Thread(() -> {
                            try {
                                firebaseClient.submitMembershipRequestToFirestore(req);
                            } catch (Exception ignored) {
                            }
                        }).start();
                    }
                    Toast.makeText(this, "Membership request sent to " + club.clubName, Toast.LENGTH_LONG).show();
                    renderPlayerDiscoveryWorkspace();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showClubDetailsDialog(ClubProfile club) {
        String msg = "Club ID: " + club.clubId + "\n"
                + "Location: " + safe(club.locality) + ", " + safe(club.city) + ", " + safe(club.state) + ", " + safe(club.country) + "\n"
                + "Formats: " + safe(club.supportedFormatsCsv) + "\n"
                + "Age Groups: " + safe(club.ageGroupsCsv) + "\n"
                + "Default Ruleset: " + safe(club.defaultRulesProfileId) + "\n"
                + "Active Members: " + governance.getActiveMemberCount(club.clubId) + "\n"
                + "AI Commentary: " + (club.aiCommentaryEnabled ? "Enabled" : "Disabled") + "\n"
                + "League Auctions: " + (club.auctionModuleEnabled ? "Enabled" : "Disabled") + "\n"
                + "Config Version: v" + club.configVersion;
        new AlertDialog.Builder(this)
                .setTitle(club.clubName)
                .setMessage(msg)
                .setPositiveButton("Apply to Join", (d, w) -> showJoinClubDialog(club))
                .setNegativeButton("Close", null)
                .show();
    }

    private void showClubConfigDialog(ClubProfile club) {
        LinearLayout form = createDialogForm();

        TextView rulesLabel = new TextView(this);
        rulesLabel.setText("Default Playing Conditions Ruleset");
        rulesLabel.setTextColor(ContextCompat.getColor(this, R.color.colorTextSecondary));
        form.addView(rulesLabel);

        Spinner rulesSpinner = new Spinner(this);
        ArrayAdapter<String> rulesAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, Arrays.asList(RULESET_OPTIONS));
        rulesAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        rulesSpinner.setAdapter(rulesAdapter);
        for (int i = 0; i < RULESET_OPTIONS.length; i++) {
            if (RULESET_OPTIONS[i].equals(club.defaultRulesProfileId)) {
                rulesSpinner.setSelection(i);
                break;
            }
        }
        form.addView(rulesSpinner);

        CheckBox aiBox = new CheckBox(this);
        aiBox.setText("Enable Offline AI Commentary");
        aiBox.setChecked(club.aiCommentaryEnabled);
        form.addView(aiBox);

        CheckBox auctionBox = new CheckBox(this);
        auctionBox.setText("Enable League Auction Module");
        auctionBox.setChecked(club.auctionModuleEnabled);
        form.addView(auctionBox);

        new AlertDialog.Builder(this)
                .setTitle("Configure " + club.clubName)
                .setView(form)
                .setPositiveButton("Save Config", (d, w) -> {
                    String ruleset = RULESET_OPTIONS[rulesSpinner.getSelectedItemPosition()];
                    ClubProfile updated = governance.updateClubConfiguration(
                            GovernanceLocalStore.SUPER_ADMIN_UID, club.clubId,
                            ruleset, aiBox.isChecked(), auctionBox.isChecked());
                    persistAndMirrorAudit("CLUB_CONFIG_SAVED", club.clubId, "v" + updated.configVersion);
                    Toast.makeText(this, "Saved configuration v" + updated.configVersion, Toast.LENGTH_SHORT).show();
                    renderClubAdminWorkspace();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDecisionNoteDialog(String title, String clubName, OnNoteSubmitted listener) {
        LinearLayout form = createDialogForm();
        EditText noteInput = addDialogInput(form, "Reason or requested details", "");
        new AlertDialog.Builder(this)
                .setTitle(title + " — " + clubName)
                .setView(form)
                .setPositiveButton("Confirm", (d, w) -> {
                    String note = orDefault(noteInput.getText().toString().trim(), "Reviewed by SuperAdmin");
                    listener.onSubmit(note);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAuditTrailDialog(String clubIdOrNull) {
        List<AuditLogEntry> logs = governance.getAuditLogsForScope(GovernanceLocalStore.SUPER_ADMIN_UID, clubIdOrNull);
        StringBuilder sb = new StringBuilder();
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        for (int i = logs.size() - 1; i >= Math.max(0, logs.size() - 30); i--) {
            AuditLogEntry e = logs.get(i);
            sb.append(df.format(new Date(e.timestamp))).append("\n");
            sb.append("[").append(e.outcome).append("] ").append(e.action)
                    .append(" (").append(e.scope).append(")\n");
            if (e.detail != null && !e.detail.isEmpty()) {
                sb.append("  ").append(e.detail).append("\n");
            }
            sb.append("\n");
        }
        if (sb.length() == 0) {
            sb.append("No audit records found for this scope.");
        }
        new AlertDialog.Builder(this)
                .setTitle(clubIdOrNull == null ? "Global Governance Audit Trail" : "Club Audit Trail")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    private interface OnNoteSubmitted {
        void onSubmit(String note);
    }

    // =========================================================================
    // WORKSPACES 3, 4, 5: AI COMMENTARY, AUCTIONS, TOURNAMENTS (PRESERVED)
    // =========================================================================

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
                    selectedClubId, active, active.appliedEvents);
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
                CricketAuctionEngine.closeCurrentLot(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID);
                Toast.makeText(this, "Lot finalized and squad updated!", Toast.LENGTH_SHORT).show();
                renderAuctionWorkspace();
            } else {
                AuctionPlayerEntry nextP = new AuctionPlayerEntry(
                        "uid_p_" + (auctionSession.playerPool.size() + 1),
                        "Player #" + (auctionSession.playerPool.size() + 1),
                        PlayerAuctionRole.BOWLER, "CAPPED", 300L, false);
                CricketAuctionEngine.registerPlayerCandidate(auctionSession, nextP);
                CricketAuctionEngine.verifyPlayerForPool(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID, nextP.playerEntryId);
                CricketAuctionEngine.nominatePlayer(auctionSession, GovernanceLocalStore.DEFAULT_OWNER_UID, nextP.playerEntryId, System.currentTimeMillis());
                renderAuctionWorkspace();
            }
        });
    }

    // =========================================================================
    // UI BUILDER HELPERS & PERSISTENCE
    // =========================================================================

    private void addRoleAuthorizationBanner(ClubRole requiredRole) {
        LinearLayout card = createSurfaceCard();
        boolean verified = FirebaseRoleAuthority.hasVerifiedRole(this, requiredRole);
        String email = FirebaseRoleAuthority.getSignedInEmail(this);
        if (verified) {
            addCardHeaderRow(card, "Firebase Role Verified", requiredRole.name(), R.color.colorSuccess);
            addCardMeta(card, "Signed-in email: " + email + " • Authorized by Firebase");
        } else {
            addCardHeaderRow(card, "Firebase Validation Required", "READ-ONLY", R.color.colorWarning);
            String msg = email.isEmpty()
                    ? "Sign in with an authorized Firebase email to perform " + requiredRole.name() + " actions."
                    : email + " does not hold Firebase-verified " + requiredRole.name() + " permissions.";
            addCardMeta(card, msg);
            LinearLayout row = createActionRow();
            row.addView(createSmallActionButton(
                    email.isEmpty() ? "Sign In with Firebase" : "Re-Validate Role", true, v -> {
                        if (email.isEmpty()) {
                            startActivity(new Intent(this, AuthActivity.class));
                        } else {
                            FirebaseRoleAuthority.validateRoleWithFirebase(this, requiredRole, result -> {
                                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
                                renderWorkspace(currentWorkspacePosition);
                            });
                        }
                    }));
            card.addView(row);
        }
        interactiveContainer.addView(card);
    }

    private boolean requireElevatedPermission(ClubRole requiredRole, String actionDescription) {
        if (FirebaseRoleAuthority.hasVerifiedRole(this, requiredRole)) {
            return true;
        }
        String email = FirebaseRoleAuthority.getSignedInEmail(this);
        String detail = email.isEmpty()
                ? "Sign in with a verified Firebase email to " + actionDescription + "."
                : "Your email (" + email + ") is not authorized in Firebase for "
                + requiredRole.name() + " to " + actionDescription + ".";
        Toast.makeText(this, detail, Toast.LENGTH_LONG).show();
        return false;
    }

    private void persistAndMirrorAudit(String action, String resourceId, String detail) {
        governanceStore.save(governance);
        dbHandler.appendLocalAuditLog(new AuditLogEntry(
                getCurrentActorUid(), "GLOBAL", action, resourceId, detail, "SUCCESS"));
    }

    private String getCurrentActorUid() {
        String fbUid = FirestoreRemoteStore.getAuthenticatedUserUid(this);
        if (fbUid != null && !fbUid.isEmpty()) {
            return fbUid;
        }
        return "uid_player_1";
    }

    private String getCurrentActorName() {
        SharedPreferences prefs = getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, MODE_PRIVATE);
        String name = prefs.getString(RoleOnboardingActivity.KEY_USER_NAME, "");
        return name.isEmpty() ? "Club Member" : name;
    }

    private void addSectionTitle(String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(12f);
        tv.setTextColor(ContextCompat.getColor(this, R.color.colorTextSecondary));
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(14), dp(4), dp(8));
        tv.setLayoutParams(lp);
        interactiveContainer.addView(tv);
    }

    private void addEmptyHint(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextSize(13f);
        tv.setTextColor(ContextCompat.getColor(this, R.color.colorTextMuted));
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        interactiveContainer.addView(tv);
    }

    private LinearLayout createSurfaceCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_grouped_surface);
        int p = dp(16);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        CricketAnimations.animateCardEntrance(card, interactiveContainer.getChildCount());
        return card;
    }

    private void addCardHeaderRow(LinearLayout card, String title, String badgeText, int badgeColorRes) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(16f);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setTextColor(ContextCompat.getColor(this, R.color.colorTextPrimary));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleView.setLayoutParams(titleLp);
        row.addView(titleView);

        TextView badge = new TextView(this);
        badge.setText(badgeText);
        badge.setTextSize(11f);
        badge.setTypeface(null, android.graphics.Typeface.BOLD);
        badge.setTextColor(ContextCompat.getColor(this, badgeColorRes));
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        row.addView(badge);

        card.addView(row);
    }

    private void addCardMeta(LinearLayout card, String text) {
        TextView meta = new TextView(this);
        meta.setText(text);
        meta.setTextSize(13f);
        meta.setTextColor(ContextCompat.getColor(this, R.color.colorTextSecondary));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        meta.setLayoutParams(lp);
        card.addView(meta);
    }

    private LinearLayout createActionRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);
        return row;
    }

    private Button createSmallActionButton(String label, boolean primary, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(12.5f);
        btn.setStateListAnimator(null);
        btn.setMinimumHeight(dp(40));
        btn.setMinHeight(dp(40));
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        if (primary) {
            btn.setBackgroundColor(ContextCompat.getColor(this, R.color.colorPrimary));
            btn.setTextColor(ContextCompat.getColor(this, R.color.colorOnPrimary));
        } else {
            btn.setBackgroundResource(R.drawable.rectangle);
            btn.setTextColor(ContextCompat.getColor(this, R.color.colorTextPrimary));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(listener);
        return btn;
    }

    private LinearLayout createDialogForm() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        form.setPadding(pad, dp(12), pad, 0);
        return form;
    }

    private EditText addDialogInput(LinearLayout form, String hint, String initialValue) {
        EditText input = new EditText(this);
        input.setHint(hint);
        if (initialValue != null && !initialValue.isEmpty()) {
            input.setText(initialValue);
        }
        form.addView(input);
        return input;
    }

    private int statusColorForApp(ClubApplicationStatus status) {
        if (status == ClubApplicationStatus.APPROVED) return R.color.colorSuccess;
        if (status == ClubApplicationStatus.REJECTED) return R.color.colorDanger;
        return R.color.colorWarning;
    }

    private int statusColorForMemberReq(MembershipRequestStatus status) {
        if (status == MembershipRequestStatus.APPROVED) return R.color.colorSuccess;
        if (status == MembershipRequestStatus.REJECTED || status == MembershipRequestStatus.WITHDRAWN) {
            return R.color.colorDanger;
        }
        return R.color.colorWarning;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String orDefault(String value, String fallback) {
        return (value == null || value.isEmpty()) ? fallback : value;
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
