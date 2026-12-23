package com.example.android.cricketscoreboard.platform;

import android.content.Context;
import android.util.Log;

import com.example.android.cricketscoreboard.platform.PlatformModels.AuditLogEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubLifecycleStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubMembership;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.UserProfile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Durable offline-first persistence layer for multi-tenant Club Discovery &amp; Governance state.
 * Stores club applications, active/suspended clubs, club configurations, memberships,
 * membership requests, and audit logs in app-private JSON so all governance operations
 * survive app restarts and remain fully functional without internet connectivity.
 */
public final class GovernanceLocalStore {

    private static final String TAG = "GovernanceLocalStore";
    private static final String STORE_FILENAME = "pavilion_governance_store_v1.json";
    public static final String SUPER_ADMIN_UID = "uid_superadmin";
    public static final String SUPER_ADMIN_EMAIL = "superadmin@cricketplatform.org";
    public static final String DEFAULT_OWNER_UID = "uid_owner_1";

    private final File storeFile;

    public GovernanceLocalStore(Context context) {
        this.storeFile = new File(context.getApplicationContext().getFilesDir(), STORE_FILENAME);
    }

    public PlatformGovernanceService loadOrInitialize() {
        PlatformGovernanceService service = new PlatformGovernanceService(SUPER_ADMIN_EMAIL);
        service.bootstrapSuperAdmin(SUPER_ADMIN_UID, SUPER_ADMIN_EMAIL, true);

        if (storeFile.exists() && storeFile.length() > 0) {
            if (readInto(service)) {
                return service;
            }
        }
        seedInitialClubs(service);
        save(service);
        return service;
    }

    public void save(PlatformGovernanceService service) {
        try {
            JSONObject root = new JSONObject();

            JSONArray usersArr = new JSONArray();
            for (UserProfile u : service.exportUsers()) {
                JSONObject o = new JSONObject();
                o.put("uid", u.uid);
                o.put("displayName", u.displayName);
                o.put("email", u.email);
                o.put("intendedPrimaryRole", u.intendedPrimaryRole);
                o.put("battingStyle", u.battingStyle == null ? "" : u.battingStyle);
                o.put("isSuperAdmin", u.isSuperAdmin);
                usersArr.put(o);
            }
            root.put("users", usersArr);

            JSONArray appsArr = new JSONArray();
            for (ClubApplication a : service.exportClubApplications()) {
                JSONObject o = new JSONObject();
                o.put("applicationId", a.applicationId);
                o.put("applicantUid", a.applicantUid);
                o.put("applicantName", a.applicantName);
                o.put("clubName", a.clubName);
                o.put("country", a.country == null ? "" : a.country);
                o.put("state", a.state == null ? "" : a.state);
                o.put("city", a.city == null ? "" : a.city);
                o.put("locality", a.locality == null ? "" : a.locality);
                o.put("supportedFormatsCsv", a.supportedFormatsCsv == null ? "T20,ODI" : a.supportedFormatsCsv);
                o.put("estimatedTeams", a.estimatedTeams);
                o.put("groundInfo", a.groundInfo == null ? "" : a.groundInfo);
                o.put("status", a.status.name());
                o.put("reviewerUid", a.reviewerUid == null ? "" : a.reviewerUid);
                o.put("reviewerNotes", a.reviewerNotes == null ? "" : a.reviewerNotes);
                o.put("provisionedClubId", a.provisionedClubId == null ? "" : a.provisionedClubId);
                o.put("createdAt", a.createdAt);
                o.put("updatedAt", a.updatedAt);
                appsArr.put(o);
            }
            root.put("clubApplications", appsArr);

            JSONArray clubsArr = new JSONArray();
            for (ClubProfile c : service.getAllClubs()) {
                JSONObject o = new JSONObject();
                o.put("clubId", c.clubId);
                o.put("clubName", c.clubName);
                o.put("ownerUid", c.ownerUid);
                o.put("country", c.country == null ? "" : c.country);
                o.put("state", c.state == null ? "" : c.state);
                o.put("city", c.city == null ? "" : c.city);
                o.put("locality", c.locality == null ? "" : c.locality);
                o.put("supportedFormatsCsv", c.supportedFormatsCsv == null ? "T20,ODI" : c.supportedFormatsCsv);
                o.put("ageGroupsCsv", c.ageGroupsCsv == null ? "OPEN,U19" : c.ageGroupsCsv);
                o.put("clubCategory", c.clubCategory == null ? "AMATEUR_CLUB" : c.clubCategory);
                o.put("status", c.status.name());
                o.put("configVersion", c.configVersion);
                o.put("defaultRulesProfileId", c.defaultRulesProfileId == null ? "ICC_T20_STD" : c.defaultRulesProfileId);
                o.put("aiCommentaryEnabled", c.aiCommentaryEnabled);
                o.put("auctionModuleEnabled", c.auctionModuleEnabled);
                o.put("createdAt", c.createdAt);
                o.put("updatedAt", c.updatedAt);
                clubsArr.put(o);
            }
            root.put("clubs", clubsArr);

            JSONArray memArr = new JSONArray();
            for (ClubMembership m : service.exportMemberships()) {
                JSONObject o = new JSONObject();
                o.put("clubId", m.clubId);
                o.put("uid", m.uid);
                o.put("rolesCsv", m.rolesToCsv());
                o.put("teamIdsCsv", m.teamIdsCsv == null ? "" : m.teamIdsCsv);
                o.put("active", m.active);
                o.put("joinedAt", m.joinedAt);
                o.put("updatedAt", m.updatedAt);
                memArr.put(o);
            }
            root.put("memberships", memArr);

            JSONArray reqArr = new JSONArray();
            for (MembershipRequest r : service.exportMembershipRequests()) {
                JSONObject o = new JSONObject();
                o.put("requestId", r.requestId);
                o.put("clubId", r.clubId);
                o.put("applicantUid", r.applicantUid);
                o.put("applicantName", r.applicantName);
                o.put("requestedRole", r.requestedRole.name());
                o.put("preferredTeamCategory", r.preferredTeamCategory == null ? "First XI" : r.preferredTeamCategory);
                o.put("note", r.note == null ? "" : r.note);
                o.put("status", r.status.name());
                o.put("reviewerUid", r.reviewerUid == null ? "" : r.reviewerUid);
                o.put("reviewerNotes", r.reviewerNotes == null ? "" : r.reviewerNotes);
                o.put("createdAt", r.createdAt);
                o.put("updatedAt", r.updatedAt);
                reqArr.put(o);
            }
            root.put("membershipRequests", reqArr);

            JSONArray logsArr = new JSONArray();
            List<AuditLogEntry> logs = service.exportAuditLogs();
            int start = Math.max(0, logs.size() - 100);
            for (int i = start; i < logs.size(); i++) {
                AuditLogEntry e = logs.get(i);
                JSONObject o = new JSONObject();
                o.put("actorUid", e.actorUid);
                o.put("scope", e.scope);
                o.put("action", e.action);
                o.put("resourceId", e.resourceId);
                o.put("detail", e.detail);
                o.put("outcome", e.outcome);
                o.put("timestamp", e.timestamp);
                logsArr.put(o);
            }
            root.put("auditLogs", logsArr);

            try (FileOutputStream fos = new FileOutputStream(storeFile)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to persist governance store", e);
        }
    }

    private boolean readInto(PlatformGovernanceService service) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (FileInputStream fis = new FileInputStream(storeFile)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
            }
            JSONObject root = new JSONObject(baos.toString("UTF-8"));

            List<UserProfile> users = new ArrayList<>();
            JSONArray usersArr = root.optJSONArray("users");
            if (usersArr != null) {
                for (int i = 0; i < usersArr.length(); i++) {
                    JSONObject o = usersArr.getJSONObject(i);
                    UserProfile u = new UserProfile(
                            o.getString("uid"), o.optString("displayName"), o.optString("email"));
                    u.intendedPrimaryRole = o.optString("intendedPrimaryRole", ClubRole.PLAYER.name());
                    u.battingStyle = o.optString("battingStyle", "");
                    u.isSuperAdmin = o.optBoolean("isSuperAdmin", false);
                    users.add(u);
                }
            }

            List<ClubApplication> apps = new ArrayList<>();
            JSONArray appsArr = root.optJSONArray("clubApplications");
            if (appsArr != null) {
                for (int i = 0; i < appsArr.length(); i++) {
                    JSONObject o = appsArr.getJSONObject(i);
                    ClubApplication a = new ClubApplication(
                            o.getString("applicantUid"), o.optString("applicantName"), o.getString("clubName"));
                    a.applicationId = o.getString("applicationId");
                    a.country = o.optString("country", "");
                    a.state = o.optString("state", "");
                    a.city = o.optString("city", "");
                    a.locality = o.optString("locality", "");
                    a.supportedFormatsCsv = o.optString("supportedFormatsCsv", "T20,ODI");
                    a.estimatedTeams = o.optInt("estimatedTeams", 2);
                    a.groundInfo = o.optString("groundInfo", "");
                    a.status = ClubApplicationStatus.valueOf(o.optString("status", "PENDING_REVIEW"));
                    a.reviewerUid = o.optString("reviewerUid", "");
                    a.reviewerNotes = o.optString("reviewerNotes", "");
                    a.provisionedClubId = o.optString("provisionedClubId", "");
                    a.createdAt = o.optLong("createdAt", System.currentTimeMillis());
                    a.updatedAt = o.optLong("updatedAt", a.createdAt);
                    apps.add(a);
                }
            }

            List<ClubProfile> clubs = new ArrayList<>();
            JSONArray clubsArr = root.optJSONArray("clubs");
            if (clubsArr != null) {
                for (int i = 0; i < clubsArr.length(); i++) {
                    JSONObject o = clubsArr.getJSONObject(i);
                    ClubProfile c = new ClubProfile(
                            o.getString("clubId"), o.getString("clubName"), o.getString("ownerUid"));
                    c.country = o.optString("country", "");
                    c.state = o.optString("state", "");
                    c.city = o.optString("city", "");
                    c.locality = o.optString("locality", "");
                    c.supportedFormatsCsv = o.optString("supportedFormatsCsv", "T20,ODI");
                    c.ageGroupsCsv = o.optString("ageGroupsCsv", "OPEN,U19");
                    c.clubCategory = o.optString("clubCategory", "AMATEUR_CLUB");
                    c.status = ClubLifecycleStatus.valueOf(o.optString("status", "ACTIVE"));
                    c.configVersion = o.optInt("configVersion", 1);
                    c.defaultRulesProfileId = o.optString("defaultRulesProfileId", "ICC_T20_STD");
                    c.aiCommentaryEnabled = o.optBoolean("aiCommentaryEnabled", true);
                    c.auctionModuleEnabled = o.optBoolean("auctionModuleEnabled", true);
                    c.createdAt = o.optLong("createdAt", System.currentTimeMillis());
                    c.updatedAt = o.optLong("updatedAt", c.createdAt);
                    clubs.add(c);
                }
            }

            List<ClubMembership> memberships = new ArrayList<>();
            JSONArray memArr = root.optJSONArray("memberships");
            if (memArr != null) {
                for (int i = 0; i < memArr.length(); i++) {
                    JSONObject o = memArr.getJSONObject(i);
                    ClubMembership m = new ClubMembership(o.getString("clubId"), o.getString("uid"));
                    m.roles.addAll(ClubMembership.rolesFromCsv(o.optString("rolesCsv", "")));
                    m.teamIdsCsv = o.optString("teamIdsCsv", "");
                    m.active = o.optBoolean("active", true);
                    m.joinedAt = o.optLong("joinedAt", System.currentTimeMillis());
                    m.updatedAt = o.optLong("updatedAt", m.joinedAt);
                    memberships.add(m);
                }
            }

            List<MembershipRequest> reqs = new ArrayList<>();
            JSONArray reqArr = root.optJSONArray("membershipRequests");
            if (reqArr != null) {
                for (int i = 0; i < reqArr.length(); i++) {
                    JSONObject o = reqArr.getJSONObject(i);
                    MembershipRequest r = new MembershipRequest(
                            o.getString("clubId"),
                            o.getString("applicantUid"),
                            o.optString("applicantName"),
                            ClubRole.valueOf(o.optString("requestedRole", "PLAYER")));
                    r.requestId = o.getString("requestId");
                    r.preferredTeamCategory = o.optString("preferredTeamCategory", "First XI");
                    r.note = o.optString("note", "");
                    r.status = MembershipRequestStatus.valueOf(o.optString("status", "PENDING"));
                    r.reviewerUid = o.optString("reviewerUid", "");
                    r.reviewerNotes = o.optString("reviewerNotes", "");
                    r.createdAt = o.optLong("createdAt", System.currentTimeMillis());
                    r.updatedAt = o.optLong("updatedAt", r.createdAt);
                    reqs.add(r);
                }
            }

            List<AuditLogEntry> logs = new ArrayList<>();
            JSONArray logsArr = root.optJSONArray("auditLogs");
            if (logsArr != null) {
                for (int i = 0; i < logsArr.length(); i++) {
                    JSONObject o = logsArr.getJSONObject(i);
                    AuditLogEntry e = new AuditLogEntry(
                            o.optString("actorUid"),
                            o.optString("scope"),
                            o.optString("action"),
                            o.optString("resourceId"),
                            o.optString("detail"),
                            o.optString("outcome"));
                    logs.add(e);
                }
            }

            service.restorePersistedState(users, apps, clubs, memberships, reqs, logs);
            return !clubs.isEmpty();
        } catch (Exception e) {
            Log.e(TAG, "Failed to read governance store; re-seeding", e);
            return false;
        }
    }

    private void seedInitialClubs(PlatformGovernanceService governance) {
        UserProfile owner1 = new UserProfile(DEFAULT_OWNER_UID, "Club Owner", "owner@royalcc.org");
        owner1.intendedPrimaryRole = ClubRole.CLUB_ADMIN.name();
        governance.registerUser(owner1);

        ClubApplication app1 = new ClubApplication(DEFAULT_OWNER_UID, "Club Owner", "Royal Strikers Cricket Club");
        app1.country = "India";
        app1.state = "Karnataka";
        app1.city = "Bengaluru";
        app1.locality = "Indiranagar";
        app1.groundInfo = "Indiranagar Turf Ground";
        app1.supportedFormatsCsv = "T20,ODI,T10";
        governance.submitClubApplication(app1);
        ClubProfile club1 = governance.reviewClubApplication(
                SUPER_ADMIN_UID, app1.applicationId, ClubApplicationStatus.APPROVED, "Verified ground & roster");

        ClubApplication app2 = new ClubApplication(DEFAULT_OWNER_UID, "Club Owner", "Marine Drive Gymkhana");
        app2.country = "India";
        app2.state = "Maharashtra";
        app2.city = "Mumbai";
        app2.locality = "Marine Lines";
        app2.groundInfo = "Oval Maidan Pitch 3";
        app2.supportedFormatsCsv = "Test,ODI,T20";
        governance.submitClubApplication(app2);
        governance.reviewClubApplication(
                SUPER_ADMIN_UID, app2.applicationId, ClubApplicationStatus.APPROVED, "Historic club verified");

        ClubApplication app3 = new ClubApplication(DEFAULT_OWNER_UID, "Club Owner", "Thames Valley Cricket Club");
        app3.country = "United Kingdom";
        app3.state = "Surrey";
        app3.city = "London";
        app3.locality = "Richmond";
        app3.groundInfo = "Richmond Green Pavilion";
        app3.supportedFormatsCsv = "Test,ODI,The Hundred,T20";
        governance.submitClubApplication(app3);
        governance.reviewClubApplication(
                SUPER_ADMIN_UID, app3.applicationId, ClubApplicationStatus.APPROVED, "ECB affiliated club");

        UserProfile player = new UserProfile("uid_player_1", "Aarav Sharma", "aarav@players.org");
        player.intendedPrimaryRole = ClubRole.PLAYER.name();
        player.battingStyle = "Right-Hand Bat";
        governance.registerUser(player);

        MembershipRequest req = new MembershipRequest(club1.clubId, "uid_player_1", "Aarav Sharma", ClubRole.PLAYER);
        req.preferredTeamCategory = "First XI";
        req.note = "Opening batter & part-time off-spin";
        governance.submitMembershipRequest(req);
    }
}
