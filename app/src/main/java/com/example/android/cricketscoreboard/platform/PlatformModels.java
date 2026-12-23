package com.example.android.cricketscoreboard.platform;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Core domain models for the Multi-Tenant Cricket Club Management Platform:
 * global user identities, club-scoped roles, SuperAdmin governance, ClubAdmin onboarding,
 * club discovery, membership workflows, match officials, notifications, and immutable audit logs.
 */
public final class PlatformModels {

    private PlatformModels() {
    }

    /**
     * Club-scoped and platform-scoped roles. A single user may hold different roles across
     * different clubs without duplicating their global identity.
     */
    public enum ClubRole {
        SUPER_ADMIN,
        CLUB_ADMIN,
        ASSISTANT_ADMIN,
        TOURNAMENT_MANAGER,
        SCORER,
        UMPIRE,
        COMMENTATOR,
        COACH,
        CAPTAIN,
        PLAYER,
        VIEWER
    }

    public enum ClubApplicationStatus {
        PENDING_REVIEW,
        INFO_REQUIRED,
        APPROVED,
        REJECTED
    }

    public enum ClubLifecycleStatus {
        ACTIVE,
        SUSPENDED
    }

    public enum MembershipRequestStatus {
        PENDING,
        UNDER_REVIEW,
        APPROVED,
        REJECTED,
        INFO_REQUIRED,
        WITHDRAWN
    }

    public enum CommentarySource {
        HUMAN,
        AI_GENERATED,
        AI_EDITED
    }

    public enum CommentaryApprovalState {
        DRAFT,
        APPROVED,
        REJECTED
    }

    public static final class UserProfile {
        public String uid;
        public String displayName;
        public String email;
        public String country;
        public String state;
        public String city;
        public String locality;
        public String preferredLanguage;
        public String intendedPrimaryRole;
        public String battingStyle;
        public String bowlingStyle;
        public boolean wicketKeeper;
        public String experienceSummary;
        public String certifications;
        public boolean isSuperAdmin;
        public long createdAt;
        public long updatedAt;

        public UserProfile(String uid, String displayName, String email) {
            this.uid = (uid == null || uid.isEmpty()) ? UUID.randomUUID().toString() : uid;
            this.displayName = displayName == null ? "" : displayName.trim();
            this.email = email == null ? "" : email.trim().toLowerCase();
            this.preferredLanguage = "en";
            this.intendedPrimaryRole = ClubRole.PLAYER.name();
            this.createdAt = System.currentTimeMillis();
            this.updatedAt = this.createdAt;
        }
    }

    public static final class ClubApplication {
        public String applicationId;
        public String applicantUid;
        public String applicantName;
        public String clubName;
        public String country;
        public String state;
        public String city;
        public String locality;
        public String contactInfo;
        public String supportedFormatsCsv;
        public int estimatedTeams;
        public String groundInfo;
        public ClubApplicationStatus status;
        public String reviewerUid;
        public String reviewerNotes;
        public String provisionedClubId;
        public long createdAt;
        public long updatedAt;

        public ClubApplication(String applicantUid, String applicantName, String clubName) {
            this.applicationId = "app_" + UUID.randomUUID().toString().substring(0, 8);
            this.applicantUid = applicantUid;
            this.applicantName = applicantName == null ? "" : applicantName;
            this.clubName = clubName == null ? "" : clubName.trim();
            this.supportedFormatsCsv = "T20,ODI,T10";
            this.estimatedTeams = 2;
            this.status = ClubApplicationStatus.PENDING_REVIEW;
            this.createdAt = System.currentTimeMillis();
            this.updatedAt = this.createdAt;
        }
    }

    public static final class ClubProfile {
        public String clubId;
        public String clubName;
        public String ownerUid;
        public String country;
        public String state;
        public String city;
        public String locality;
        public String supportedFormatsCsv;
        public String ageGroupsCsv;
        public String clubCategory;
        public ClubLifecycleStatus status;
        public int configVersion;
        public String defaultRulesProfileId;
        public boolean aiCommentaryEnabled;
        public boolean auctionModuleEnabled;
        public long createdAt;
        public long updatedAt;

        public ClubProfile(String clubId, String clubName, String ownerUid) {
            this.clubId = clubId;
            this.clubName = clubName;
            this.ownerUid = ownerUid;
            this.supportedFormatsCsv = "T20,ODI";
            this.ageGroupsCsv = "OPEN,U19";
            this.clubCategory = "AMATEUR_CLUB";
            this.status = ClubLifecycleStatus.ACTIVE;
            this.configVersion = 1;
            this.defaultRulesProfileId = "ICC_T20_STD";
            this.aiCommentaryEnabled = true;
            this.auctionModuleEnabled = true;
            this.createdAt = System.currentTimeMillis();
            this.updatedAt = this.createdAt;
        }
    }

    public static final class ClubMembership {
        public String clubId;
        public String uid;
        public final Set<ClubRole> roles = new LinkedHashSet<>();
        public String teamIdsCsv;
        public boolean active;
        public long joinedAt;
        public long updatedAt;

        public ClubMembership(String clubId, String uid, ClubRole... initialRoles) {
            this.clubId = clubId;
            this.uid = uid;
            if (initialRoles != null) {
                this.roles.addAll(Arrays.asList(initialRoles));
            }
            this.teamIdsCsv = "";
            this.active = true;
            this.joinedAt = System.currentTimeMillis();
            this.updatedAt = this.joinedAt;
        }

        public String rolesToCsv() {
            StringBuilder sb = new StringBuilder();
            for (ClubRole r : roles) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(r.name());
            }
            return sb.toString();
        }

        public static Set<ClubRole> rolesFromCsv(String csv) {
            Set<ClubRole> set = new LinkedHashSet<>();
            if (csv == null || csv.trim().isEmpty()) {
                return set;
            }
            for (String token : csv.split(",")) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty()) {
                    try {
                        set.add(ClubRole.valueOf(trimmed));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            return set;
        }
    }

    public static final class MembershipRequest {
        public String requestId;
        public String clubId;
        public String applicantUid;
        public String applicantName;
        public ClubRole requestedRole;
        public String preferredTeamCategory;
        public String note;
        public MembershipRequestStatus status;
        public String reviewerUid;
        public String reviewerNotes;
        public long createdAt;
        public long updatedAt;

        public MembershipRequest(String clubId, String applicantUid, String applicantName, ClubRole requestedRole) {
            this.requestId = "mreq_" + UUID.randomUUID().toString().substring(0, 8);
            this.clubId = clubId;
            this.applicantUid = applicantUid;
            this.applicantName = applicantName == null ? "" : applicantName;
            this.requestedRole = requestedRole == null ? ClubRole.PLAYER : requestedRole;
            this.preferredTeamCategory = "First XI";
            this.note = "";
            this.status = MembershipRequestStatus.PENDING;
            this.createdAt = System.currentTimeMillis();
            this.updatedAt = this.createdAt;
        }
    }

    public static final class UmpireDecisionEvent {
        public String decisionId;
        public String matchUuid;
        public String clubId;
        public String umpireUid;
        public String umpireName;
        public String linkedDeliveryEventUuid;
        public String decisionType; // OUT_CONFIRMED, NOT_OUT, REVIEW_OVERTURNED, PENALTY_AWARDED, RAIN_DELAY, MATCH_VERIFIED
        public String observationNote;
        public long timestamp;

        public UmpireDecisionEvent(
                String matchUuid,
                String clubId,
                String umpireUid,
                String umpireName,
                String linkedDeliveryEventUuid,
                String decisionType,
                String observationNote) {
            this.decisionId = "ump_" + UUID.randomUUID().toString().substring(0, 8);
            this.matchUuid = matchUuid;
            this.clubId = clubId;
            this.umpireUid = umpireUid;
            this.umpireName = umpireName == null ? "Official Umpire" : umpireName;
            this.linkedDeliveryEventUuid = linkedDeliveryEventUuid == null ? "" : linkedDeliveryEventUuid;
            this.decisionType = decisionType == null ? "OBSERVATION" : decisionType;
            this.observationNote = observationNote == null ? "" : observationNote;
            this.timestamp = System.currentTimeMillis();
        }
    }

    public static final class CommentaryEntry {
        public String commentaryId;
        public String matchUuid;
        public String clubId;
        public String linkedEventUuid;
        public String overBallLabel;
        public String text;
        public CommentarySource source;
        public CommentaryApprovalState approvalState;
        public String authorUid;
        public String styleTag;
        public long timestamp;

        public CommentaryEntry(
                String matchUuid,
                String clubId,
                String linkedEventUuid,
                String overBallLabel,
                String text,
                CommentarySource source,
                String authorUid,
                String styleTag) {
            this.commentaryId = "comm_" + UUID.randomUUID().toString().substring(0, 8);
            this.matchUuid = matchUuid;
            this.clubId = clubId;
            this.linkedEventUuid = linkedEventUuid == null ? "" : linkedEventUuid;
            this.overBallLabel = overBallLabel == null ? "" : overBallLabel;
            this.text = text == null ? "" : text;
            this.source = source == null ? CommentarySource.HUMAN : source;
            this.approvalState = (this.source == CommentarySource.HUMAN)
                    ? CommentaryApprovalState.APPROVED : CommentaryApprovalState.DRAFT;
            this.authorUid = authorUid == null ? "system" : authorUid;
            this.styleTag = styleTag == null ? "PROFESSIONAL" : styleTag;
            this.timestamp = System.currentTimeMillis();
        }
    }

    public static final class AuditLogEntry {
        public final String logId;
        public final String actorUid;
        public final String scope;
        public final String action;
        public final String resourceId;
        public final String detail;
        public final String outcome;
        public final long timestamp;

        public AuditLogEntry(String actorUid, String scope, String action, String resourceId, String detail, String outcome) {
            this.logId = "aud_" + UUID.randomUUID().toString().substring(0, 8);
            this.actorUid = actorUid == null ? "anonymous" : actorUid;
            this.scope = scope == null ? "GLOBAL" : scope;
            this.action = action == null ? "UNKNOWN" : action;
            this.resourceId = resourceId == null ? "" : resourceId;
            this.detail = detail == null ? "" : detail;
            this.outcome = outcome == null ? "SUCCESS" : outcome;
            this.timestamp = System.currentTimeMillis();
        }
    }

    public static final class NotificationItem {
        public final String notificationId;
        public final String targetUid;
        public final String type;
        public final String title;
        public final String body;
        public final String dedupeKey;
        public boolean read;
        public final long createdAt;

        public NotificationItem(String targetUid, String type, String title, String body, String dedupeKey) {
            this.notificationId = "ntf_" + UUID.randomUUID().toString().substring(0, 8);
            this.targetUid = targetUid;
            this.type = type;
            this.title = title;
            this.body = body;
            this.dedupeKey = dedupeKey;
            this.read = false;
            this.createdAt = System.currentTimeMillis();
        }
    }

    public static final class ClubDiscoveryFilter {
        public String country = "";
        public String state = "";
        public String city = "";
        public String locality = "";
        public String format = "";
        public String ageGroup = "";
    }

    public static List<String> splitCsv(String csv) {
        if (csv == null || csv.trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        for (String p : csv.split(",")) {
            String t = p.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }
}
