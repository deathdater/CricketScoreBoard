package com.example.android.cricketscoreboard.platform;

import com.example.android.cricketscoreboard.platform.PlatformModels.AuditLogEntry;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubDiscoveryFilter;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubLifecycleStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubMembership;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.NotificationItem;
import com.example.android.cricketscoreboard.platform.PlatformModels.UserProfile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Centralized multi-tenant governance, RBAC, onboarding, club discovery, and audit service.
 *
 * <p>Mirrors the exact authorization invariants enforced server-side in {@code functions/src/index.ts}
 * and {@code firestore.rules}, enabling deterministic offline testing and local cache validation:
 * <ul>
 *   <li>Strictly ONE authorized SuperAdmin identity (cannot be self-claimed by ordinary users).</li>
 *   <li>ClubAdmin onboarding requires SuperAdmin approval before an active club is provisioned.</li>
 *   <li>Players, Scorers, Umpires, and Commentators retain ONE global identity across multiple clubs.</li>
 *   <li>Club data boundaries and configuration overrides are strictly isolated by {@code clubId}.</li>
 *   <li>All administrative actions emit immutable {@link AuditLogEntry} and deduplicated {@link NotificationItem} records.</li>
 * </ul>
 */
public final class PlatformGovernanceService {

    private final String configuredSuperAdminEmail;
    private String activeSuperAdminUid = null;

    private final Map<String, UserProfile> usersByUid = new LinkedHashMap<>();
    private final Map<String, ClubApplication> clubApplications = new LinkedHashMap<>();
    private final Map<String, ClubProfile> clubsById = new LinkedHashMap<>();
    private final Map<String, Map<String, ClubMembership>> membershipsByClub = new LinkedHashMap<>();
    private final Map<String, List<MembershipRequest>> membershipRequestsByClub = new LinkedHashMap<>();
    private final List<AuditLogEntry> auditLogs = new ArrayList<>();
    private final Map<String, Map<String, NotificationItem>> notificationsByUid = new LinkedHashMap<>();

    public PlatformGovernanceService(String configuredSuperAdminEmail) {
        this.configuredSuperAdminEmail = configuredSuperAdminEmail == null
                ? "" : configuredSuperAdminEmail.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Registers or updates a global user identity (single identity across all clubs).
     */
    public UserProfile registerUser(UserProfile profile) {
        if (profile == null || profile.email.isEmpty()) {
            throw new IllegalArgumentException("User profile with valid email is required.");
        }
        // Never allow client-submitted profile to self-grant SuperAdmin
        profile.isSuperAdmin = (activeSuperAdminUid != null && activeSuperAdminUid.equals(profile.uid));
        usersByUid.put(profile.uid, profile);
        recordAudit(profile.uid, "GLOBAL", "USER_REGISTERED", profile.uid,
                "Email=" + profile.email + ", Role=" + profile.intendedPrimaryRole, "SUCCESS");
        return profile;
    }

    /**
     * Controlled provisioning of the single Global SuperAdmin identity.
     * Enforces email verification, server-configured bootstrap email, and singleton uniqueness.
     */
    public void bootstrapSuperAdmin(String uid, String verifiedEmail, boolean emailVerified) {
        String normalized = verifiedEmail == null ? "" : verifiedEmail.trim().toLowerCase(Locale.ROOT);
        if (!emailVerified || configuredSuperAdminEmail.isEmpty() || !configuredSuperAdminEmail.equals(normalized)) {
            recordAudit(uid, "GLOBAL", "BOOTSTRAP_SUPER_ADMIN", "platform/governance",
                    "Unauthorized email attempt: " + normalized, "DENIED");
            throw new SecurityException("Caller is not authorized to provision the Global SuperAdmin.");
        }
        if (activeSuperAdminUid != null && !activeSuperAdminUid.equals(uid)) {
            recordAudit(uid, "GLOBAL", "BOOTSTRAP_SUPER_ADMIN", "platform/governance",
                    "SuperAdmin already provisioned to " + activeSuperAdminUid, "DENIED");
            throw new IllegalStateException("Exactly one active SuperAdmin is permitted.");
        }
        activeSuperAdminUid = uid;
        UserProfile user = usersByUid.computeIfAbsent(uid, id -> new UserProfile(id, "Global SuperAdmin", normalized));
        user.isSuperAdmin = true;
        recordAudit(uid, "GLOBAL", "BOOTSTRAP_SUPER_ADMIN", "platform/governance",
                "SuperAdmin provisioned", "SUCCESS");
    }

    public boolean isSuperAdmin(String uid) {
        return uid != null && uid.equals(activeSuperAdminUid);
    }

    public String getActiveSuperAdminUid() {
        return activeSuperAdminUid;
    }

    /**
     * Submits a new ClubAdmin onboarding application in {@code PENDING_REVIEW} state.
     * Does NOT create an active club until reviewed and approved by the SuperAdmin.
     */
    public ClubApplication submitClubApplication(ClubApplication application) {
        if (application == null || application.clubName.length() < 3) {
            throw new IllegalArgumentException("Club name must be at least 3 characters.");
        }
        application.status = ClubApplicationStatus.PENDING_REVIEW;
        application.provisionedClubId = null;
        clubApplications.put(application.applicationId, application);
        recordAudit(application.applicantUid, "GLOBAL", "CLUB_APPLICATION_SUBMITTED",
                application.applicationId, "Club=" + application.clubName, "SUCCESS");
        if (activeSuperAdminUid != null) {
            notifyUser(activeSuperAdminUid, "CLUB_APPLICATION_PENDING",
                    "New Club Application",
                    application.clubName + " applied for onboarding.",
                    "pending_" + application.applicationId);
        }
        return application;
    }

    /**
     * Lists ClubAdmin applications visible to {@code callerUid}.
     * SuperAdmin sees all applications; applicants see only their own.
     */
    public List<ClubApplication> getVisibleClubApplications(String callerUid) {
        List<ClubApplication> result = new ArrayList<>();
        boolean superAdmin = isSuperAdmin(callerUid);
        for (ClubApplication app : clubApplications.values()) {
            if (superAdmin || (callerUid != null && callerUid.equals(app.applicantUid))) {
                result.add(app);
            }
        }
        return result;
    }

    /**
     * SuperAdmin-only review of a ClubAdmin application.
     * On {@code APPROVED}, atomically provisions the isolated {@link ClubProfile} and assigns
     * {@link ClubRole#CLUB_ADMIN} membership to the applicant.
     */
    public ClubProfile reviewClubApplication(
            String reviewerUid,
            String applicationId,
            ClubApplicationStatus decision,
            String reviewerNotes) {
        if (!isSuperAdmin(reviewerUid)) {
            recordAudit(reviewerUid, "GLOBAL", "REVIEW_CLUB_APPLICATION", applicationId,
                    "Non-SuperAdmin attempted review", "DENIED");
            throw new SecurityException("Only the Global SuperAdmin may review club applications.");
        }
        ClubApplication app = clubApplications.get(applicationId);
        if (app == null) {
            throw new IllegalArgumentException("Club application not found: " + applicationId);
        }
        if (app.status == ClubApplicationStatus.APPROVED) {
            throw new IllegalStateException("Application is already approved.");
        }
        app.status = decision;
        app.reviewerUid = reviewerUid;
        app.reviewerNotes = reviewerNotes == null ? "" : reviewerNotes;
        app.updatedAt = System.currentTimeMillis();

        ClubProfile provisioned = null;
        if (decision == ClubApplicationStatus.APPROVED) {
            String clubId = "club_" + app.applicationId;
            provisioned = new ClubProfile(clubId, app.clubName, app.applicantUid);
            provisioned.country = app.country;
            provisioned.state = app.state;
            provisioned.city = app.city;
            provisioned.locality = app.locality;
            provisioned.supportedFormatsCsv = app.supportedFormatsCsv;
            clubsById.put(clubId, provisioned);
            app.provisionedClubId = clubId;

            ClubMembership ownerMembership = new ClubMembership(clubId, app.applicantUid, ClubRole.CLUB_ADMIN);
            membershipsByClub.computeIfAbsent(clubId, k -> new LinkedHashMap<>())
                    .put(app.applicantUid, ownerMembership);
        }

        recordAudit(reviewerUid, provisioned != null ? "CLUB:" + provisioned.clubId : "GLOBAL",
                "CLUB_APPLICATION_" + decision.name(), applicationId,
                "Notes=" + app.reviewerNotes, "SUCCESS");
        notifyUser(app.applicantUid, "CLUB_APPLICATION_DECISION",
                "Club Application " + decision.name(),
                "Your application for " + app.clubName + " is now " + decision.name(),
                "club_app_" + applicationId + "_" + decision.name());
        return provisioned;
    }

    /**
     * SuperAdmin-only suspension or reactivation of a club.
     */
    public void setClubLifecycleStatus(String actorUid, String clubId, ClubLifecycleStatus newStatus) {
        if (!isSuperAdmin(actorUid)) {
            throw new SecurityException("Only SuperAdmin can suspend or reactivate clubs.");
        }
        ClubProfile club = clubsById.get(clubId);
        if (club == null) {
            throw new IllegalArgumentException("Club not found: " + clubId);
        }
        club.status = newStatus;
        club.updatedAt = System.currentTimeMillis();
        recordAudit(actorUid, "CLUB:" + clubId, "CLUB_STATUS_" + newStatus.name(), clubId, "", "SUCCESS");
    }

    /**
     * Discovers active clubs using location (manual or optional GPS-resolved fields) and cricket format criteria.
     */
    public List<ClubProfile> discoverClubs(ClubDiscoveryFilter filter) {
        List<ClubProfile> matches = new ArrayList<>();
        for (ClubProfile club : clubsById.values()) {
            if (club.status != ClubLifecycleStatus.ACTIVE) {
                continue;
            }
            if (filter != null) {
                if (!matchesIgnoreCase(club.country, filter.country)) continue;
                if (!matchesIgnoreCase(club.state, filter.state)) continue;
                if (!matchesIgnoreCase(club.city, filter.city)) continue;
                if (!matchesIgnoreCase(club.locality, filter.locality)) continue;
                if (!containsIgnoreCase(club.supportedFormatsCsv, filter.format)) continue;
                if (!containsIgnoreCase(club.ageGroupsCsv, filter.ageGroup)) continue;
            }
            matches.add(club);
        }
        return matches;
    }

    /**
     * Submits a Player / Scorer / Umpire / Commentator membership request to an active club.
     */
    public MembershipRequest submitMembershipRequest(MembershipRequest request) {
        ClubProfile club = clubsById.get(request.clubId);
        if (club == null || club.status != ClubLifecycleStatus.ACTIVE) {
            throw new IllegalArgumentException("Target club does not exist or is not active.");
        }
        request.status = MembershipRequestStatus.PENDING;
        membershipRequestsByClub.computeIfAbsent(request.clubId, k -> new ArrayList<>()).add(request);
        recordAudit(request.applicantUid, "CLUB:" + request.clubId, "MEMBERSHIP_REQUEST_SUBMITTED",
                request.requestId, "RequestedRole=" + request.requestedRole, "SUCCESS");
        notifyUser(club.ownerUid, "MEMBERSHIP_REQUEST_NEW",
                "New " + request.requestedRole + " Request",
                request.applicantName + " requested to join " + club.clubName,
                "mreq_new_" + request.requestId);
        return request;
    }

    /**
     * ClubAdmin-only approval or rejection of a club membership request.
     * Preserves the user's single global identity when joining multiple clubs.
     */
    public ClubMembership reviewMembershipRequest(
            String reviewerUid,
            String clubId,
            String requestId,
            MembershipRequestStatus decision,
            ClubRole... grantedRoles) {
        if (!hasPermission(reviewerUid, clubId, ClubRole.CLUB_ADMIN)) {
            recordAudit(reviewerUid, "CLUB:" + clubId, "REVIEW_MEMBERSHIP", requestId,
                    "Caller lacks CLUB_ADMIN permission", "DENIED");
            throw new SecurityException("ClubAdmin privileges required to review membership requests.");
        }
        List<MembershipRequest> list = membershipRequestsByClub.getOrDefault(clubId, Collections.emptyList());
        MembershipRequest target = null;
        for (MembershipRequest r : list) {
            if (r.requestId.equals(requestId)) {
                target = r;
                break;
            }
        }
        if (target == null) {
            throw new IllegalArgumentException("Membership request not found: " + requestId);
        }
        target.status = decision;
        target.reviewerUid = reviewerUid;
        target.updatedAt = System.currentTimeMillis();

        ClubMembership membership = null;
        if (decision == MembershipRequestStatus.APPROVED) {
            Map<String, ClubMembership> clubMembers =
                    membershipsByClub.computeIfAbsent(clubId, k -> new LinkedHashMap<>());
            membership = clubMembers.get(target.applicantUid);
            if (membership == null) {
                membership = new ClubMembership(clubId, target.applicantUid);
                clubMembers.put(target.applicantUid, membership);
            }
            if (grantedRoles != null && grantedRoles.length > 0) {
                for (ClubRole role : grantedRoles) {
                    if (role != ClubRole.SUPER_ADMIN) {
                        membership.roles.add(role);
                    }
                }
            } else {
                membership.roles.add(target.requestedRole == ClubRole.SUPER_ADMIN
                        ? ClubRole.PLAYER : target.requestedRole);
            }
            membership.active = true;
            membership.updatedAt = System.currentTimeMillis();
        }

        recordAudit(reviewerUid, "CLUB:" + clubId, "MEMBERSHIP_" + decision.name(),
                requestId, "Applicant=" + target.applicantUid, "SUCCESS");
        notifyUser(target.applicantUid, "MEMBERSHIP_DECISION",
                "Membership " + decision.name(),
                "Your request to join club " + clubId + " was " + decision.name(),
                "mreq_dec_" + requestId + "_" + decision.name());
        return membership;
    }

    /**
     * Centralized RBAC check verifying global SuperAdmin or active club-scoped role membership.
     */
    public boolean hasPermission(String uid, String clubId, ClubRole requiredRole) {
        if (uid == null || uid.isEmpty()) {
            return false;
        }
        if (isSuperAdmin(uid)) {
            return true;
        }
        if (requiredRole == ClubRole.SUPER_ADMIN) {
            return false;
        }
        if (clubId == null || clubId.isEmpty()) {
            return false;
        }
        Map<String, ClubMembership> members = membershipsByClub.get(clubId);
        if (members == null) {
            return false;
        }
        ClubMembership m = members.get(uid);
        if (m == null || !m.active) {
            return false;
        }
        return m.roles.contains(requiredRole) || m.roles.contains(ClubRole.CLUB_ADMIN);
    }

    /**
     * Updates a club's versioned configuration without affecting other clubs.
     */
    public ClubProfile updateClubConfiguration(
            String actorUid,
            String clubId,
            String defaultRulesProfileId,
            boolean aiCommentaryEnabled,
            boolean auctionModuleEnabled) {
        if (!hasPermission(actorUid, clubId, ClubRole.CLUB_ADMIN)) {
            throw new SecurityException("Only ClubAdmin of " + clubId + " may modify its configuration.");
        }
        ClubProfile club = clubsById.get(clubId);
        if (club == null) {
            throw new IllegalArgumentException("Club not found: " + clubId);
        }
        club.defaultRulesProfileId = defaultRulesProfileId;
        club.aiCommentaryEnabled = aiCommentaryEnabled;
        club.auctionModuleEnabled = auctionModuleEnabled;
        club.configVersion += 1;
        club.updatedAt = System.currentTimeMillis();
        recordAudit(actorUid, "CLUB:" + clubId, "CLUB_CONFIG_UPDATED", clubId,
                "v" + club.configVersion + ", rules=" + defaultRulesProfileId, "SUCCESS");
        return club;
    }

    public List<ClubMembership> getMembershipsForUser(String uid) {
        List<ClubMembership> list = new ArrayList<>();
        for (Map<String, ClubMembership> clubMap : membershipsByClub.values()) {
            ClubMembership m = clubMap.get(uid);
            if (m != null && m.active) {
                list.add(m);
            }
        }
        return list;
    }

    public List<MembershipRequest> getMembershipRequestsForClub(String actorUid, String clubId) {
        if (!hasPermission(actorUid, clubId, ClubRole.CLUB_ADMIN)) {
            throw new SecurityException("Unauthorized access to club membership requests.");
        }
        return new ArrayList<>(membershipRequestsByClub.getOrDefault(clubId, Collections.emptyList()));
    }

    public List<AuditLogEntry> getAuditLogsForScope(String actorUid, String clubId) {
        List<AuditLogEntry> out = new ArrayList<>();
        if (clubId == null) {
            if (!isSuperAdmin(actorUid)) {
                throw new SecurityException("Global audit logs are restricted to SuperAdmin.");
            }
            return new ArrayList<>(auditLogs);
        }
        if (!hasPermission(actorUid, clubId, ClubRole.CLUB_ADMIN)) {
            throw new SecurityException("Club audit logs are restricted to ClubAdmin or SuperAdmin.");
        }
        String prefix = "CLUB:" + clubId;
        for (AuditLogEntry entry : auditLogs) {
            if (prefix.equals(entry.scope)) {
                out.add(entry);
            }
        }
        return out;
    }

    public List<NotificationItem> getNotificationsForUser(String uid) {
        Map<String, NotificationItem> map = notificationsByUid.get(uid);
        return map == null ? Collections.emptyList() : new ArrayList<>(map.values());
    }

    public Map<String, Object> getSuperAdminGlobalMetrics(String callerUid) {
        if (!isSuperAdmin(callerUid)) {
            throw new SecurityException("Global platform metrics are restricted to SuperAdmin.");
        }
        int pendingApps = 0;
        for (ClubApplication a : clubApplications.values()) {
            if (a.status == ClubApplicationStatus.PENDING_REVIEW) {
                pendingApps++;
            }
        }
        int activeClubs = 0;
        int suspendedClubs = 0;
        for (ClubProfile c : clubsById.values()) {
            if (c.status == ClubLifecycleStatus.ACTIVE) activeClubs++;
            else suspendedClubs++;
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalUsers", usersByUid.size());
        metrics.put("totalClubs", clubsById.size());
        metrics.put("activeClubs", activeClubs);
        metrics.put("suspendedClubs", suspendedClubs);
        metrics.put("pendingClubApplications", pendingApps);
        metrics.put("totalAuditEvents", auditLogs.size());
        return metrics;
    }

    public List<ClubProfile> getAllClubs() {
        return new ArrayList<>(clubsById.values());
    }

    public ClubProfile getClubById(String clubId) {
        return clubsById.get(clubId);
    }

    /**
     * Discovers active clubs using optional free-text query (name/city/locality/state/country/formats)
     * combined with structured {@link ClubDiscoveryFilter} criteria.
     */
    public List<ClubProfile> discoverClubsWithQuery(String query, ClubDiscoveryFilter filter) {
        List<ClubProfile> base = discoverClubs(filter);
        if (query == null || query.trim().isEmpty()) {
            return base;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        List<ClubProfile> filtered = new ArrayList<>();
        for (ClubProfile c : base) {
            if (containsIgnoreCase(c.clubName, needle)
                    || containsIgnoreCase(c.city, needle)
                    || containsIgnoreCase(c.locality, needle)
                    || containsIgnoreCase(c.state, needle)
                    || containsIgnoreCase(c.country, needle)
                    || containsIgnoreCase(c.supportedFormatsCsv, needle)) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    /**
     * Lists all active members of a club.
     */
    public List<ClubMembership> getClubMembers(String actorUid, String clubId) {
        if (!hasPermission(actorUid, clubId, ClubRole.CLUB_ADMIN)) {
            throw new SecurityException("ClubAdmin or SuperAdmin required to list club members.");
        }
        Map<String, ClubMembership> map = membershipsByClub.get(clubId);
        if (map == null) {
            return Collections.emptyList();
        }
        List<ClubMembership> active = new ArrayList<>();
        for (ClubMembership m : map.values()) {
            if (m.active) {
                active.add(m);
            }
        }
        return active;
    }

    /**
     * Revokes a member's active membership in a club (owner cannot be self-revoked).
     */
    public void revokeClubMembership(String actorUid, String clubId, String targetUid) {
        if (!hasPermission(actorUid, clubId, ClubRole.CLUB_ADMIN)) {
            throw new SecurityException("ClubAdmin or SuperAdmin required to revoke membership.");
        }
        ClubProfile club = clubsById.get(clubId);
        if (club != null && club.ownerUid != null && club.ownerUid.equals(targetUid)) {
            throw new IllegalStateException("Club owner cannot be removed from their own club.");
        }
        Map<String, ClubMembership> map = membershipsByClub.get(clubId);
        if (map != null && map.containsKey(targetUid)) {
            ClubMembership m = map.get(targetUid);
            if (m != null) {
                m.active = false;
                m.updatedAt = System.currentTimeMillis();
                recordAudit(actorUid, "CLUB:" + clubId, "MEMBERSHIP_REVOKED", targetUid,
                        "Removed from club", "SUCCESS");
            }
        }
    }

    /**
     * Allows an applicant to withdraw their own pending or info-required membership request.
     */
    public void withdrawMembershipRequest(String applicantUid, String clubId, String requestId) {
        List<MembershipRequest> list = membershipRequestsByClub.getOrDefault(clubId, Collections.emptyList());
        for (MembershipRequest r : list) {
            if (r.requestId.equals(requestId)) {
                if (applicantUid == null || !applicantUid.equals(r.applicantUid)) {
                    throw new SecurityException("Only the applicant may withdraw their membership request.");
                }
                if (r.status == MembershipRequestStatus.APPROVED) {
                    throw new IllegalStateException("Cannot withdraw an already approved request.");
                }
                r.status = MembershipRequestStatus.WITHDRAWN;
                r.updatedAt = System.currentTimeMillis();
                recordAudit(applicantUid, "CLUB:" + clubId, "MEMBERSHIP_WITHDRAWN", requestId, "", "SUCCESS");
                return;
            }
        }
        throw new IllegalArgumentException("Membership request not found: " + requestId);
    }

    /**
     * Returns all membership requests submitted by {@code applicantUid} across all clubs.
     */
    public List<MembershipRequest> getMembershipRequestsForUser(String applicantUid) {
        List<MembershipRequest> result = new ArrayList<>();
        if (applicantUid == null || applicantUid.isEmpty()) {
            return result;
        }
        for (List<MembershipRequest> list : membershipRequestsByClub.values()) {
            for (MembershipRequest r : list) {
                if (applicantUid.equals(r.applicantUid)) {
                    result.add(r);
                }
            }
        }
        return result;
    }

    public int getActiveMemberCount(String clubId) {
        Map<String, ClubMembership> map = membershipsByClub.get(clubId);
        if (map == null) {
            return 0;
        }
        int count = 0;
        for (ClubMembership m : map.values()) {
            if (m.active) count++;
        }
        return count;
    }

    public List<UserProfile> exportUsers() {
        return new ArrayList<>(usersByUid.values());
    }

    public List<ClubApplication> exportClubApplications() {
        return new ArrayList<>(clubApplications.values());
    }

    public List<ClubMembership> exportMemberships() {
        List<ClubMembership> all = new ArrayList<>();
        for (Map<String, ClubMembership> map : membershipsByClub.values()) {
            all.addAll(map.values());
        }
        return all;
    }

    public List<MembershipRequest> exportMembershipRequests() {
        List<MembershipRequest> all = new ArrayList<>();
        for (List<MembershipRequest> list : membershipRequestsByClub.values()) {
            all.addAll(list);
        }
        return all;
    }

    public List<AuditLogEntry> exportAuditLogs() {
        return new ArrayList<>(auditLogs);
    }

    /**
     * Restores persisted governance state (users, club applications, active/suspended clubs,
     * club memberships, membership requests, and immutable audit logs) without mutating invariants.
     */
    public void restorePersistedState(
            List<UserProfile> users,
            List<ClubApplication> apps,
            List<ClubProfile> clubs,
            List<ClubMembership> memberships,
            List<MembershipRequest> requests,
            List<AuditLogEntry> logs) {
        if (users != null) {
            for (UserProfile u : users) {
                usersByUid.put(u.uid, u);
            }
        }
        if (apps != null) {
            for (ClubApplication a : apps) {
                clubApplications.put(a.applicationId, a);
            }
        }
        if (clubs != null) {
            for (ClubProfile c : clubs) {
                clubsById.put(c.clubId, c);
            }
        }
        if (memberships != null) {
            for (ClubMembership m : memberships) {
                membershipsByClub.computeIfAbsent(m.clubId, k -> new LinkedHashMap<>()).put(m.uid, m);
            }
        }
        if (requests != null) {
            for (MembershipRequest r : requests) {
                membershipRequestsByClub.computeIfAbsent(r.clubId, k -> new ArrayList<>()).add(r);
            }
        }
        if (logs != null) {
            auditLogs.clear();
            auditLogs.addAll(logs);
        }
    }

    private void recordAudit(String actorUid, String scope, String action, String resourceId, String detail, String outcome) {
        auditLogs.add(new AuditLogEntry(actorUid, scope, action, resourceId, detail, outcome));
    }

    private void notifyUser(String targetUid, String type, String title, String body, String dedupeKey) {
        if (targetUid == null || targetUid.isEmpty()) {
            return;
        }
        Map<String, NotificationItem> userMap =
                notificationsByUid.computeIfAbsent(targetUid, k -> new LinkedHashMap<>());
        if (!userMap.containsKey(dedupeKey)) {
            userMap.put(dedupeKey, new NotificationItem(targetUid, type, title, body, dedupeKey));
        }
    }

    private static boolean matchesIgnoreCase(String actual, String filter) {
        if (filter == null || filter.trim().isEmpty()) {
            return true;
        }
        return actual != null && actual.trim().equalsIgnoreCase(filter.trim());
    }

    private static boolean containsIgnoreCase(String csv, String filter) {
        if (filter == null || filter.trim().isEmpty()) {
            return true;
        }
        return csv != null && csv.toLowerCase(Locale.ROOT).contains(filter.trim().toLowerCase(Locale.ROOT));
    }
}
