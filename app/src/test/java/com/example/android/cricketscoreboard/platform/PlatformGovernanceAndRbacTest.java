package com.example.android.cricketscoreboard.platform;

import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubDiscoveryFilter;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubMembership;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.UserProfile;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Verifies Section 15 governance, single SuperAdmin enforcement, ClubAdmin onboarding approval,
 * multi-club global player identity, RBAC isolation, and immutable audit trails.
 */
public class PlatformGovernanceAndRbacTest {

    @Test
    public void singleSuperAdminIsEnforcedAndSelfPromotionIsBlocked() {
        PlatformGovernanceService gov = new PlatformGovernanceService("root@cricketplatform.org");

        // Ordinary user cannot self-claim SuperAdmin
        UserProfile regular = new UserProfile("uid_user1", "Regular User", "user1@example.com");
        regular.isSuperAdmin = true; // malicious client flag
        gov.registerUser(regular);
        assertFalse(gov.isSuperAdmin("uid_user1"));

        // Unverified email cannot bootstrap SuperAdmin even with matching email
        try {
            gov.bootstrapSuperAdmin("uid_root", "root@cricketplatform.org", false);
            fail("Expected SecurityException for unverified email");
        } catch (SecurityException expected) {
            // pass
        }

        // Valid verified SuperAdmin bootstrap succeeds
        gov.bootstrapSuperAdmin("uid_root", "root@cricketplatform.org", true);
        assertTrue(gov.isSuperAdmin("uid_root"));

        // A second user cannot replace or duplicate the single SuperAdmin
        try {
            gov.bootstrapSuperAdmin("uid_imposter", "root@cricketplatform.org", true);
            fail("Expected IllegalStateException for second SuperAdmin");
        } catch (IllegalStateException expected) {
            // pass
        }
        assertEquals("uid_root", gov.getActiveSuperAdminUid());
    }

    @Test
    public void clubAdminOnboardingApprovalAndMultiClubIsolationWorkEndToEnd() {
        PlatformGovernanceService gov = new PlatformGovernanceService("root@cricketplatform.org");
        gov.bootstrapSuperAdmin("uid_root", "root@cricketplatform.org", true);

        gov.registerUser(new UserProfile("uid_admin_a", "Admin A", "adminA@club.org"));
        gov.registerUser(new UserProfile("uid_admin_b", "Admin B", "adminB@club.org"));
        gov.registerUser(new UserProfile("uid_player", "Global Player", "player@cricket.org"));

        // 1. ClubAdmin submits application -> starts as PENDING_REVIEW and is NOT discoverable yet
        ClubApplication appA = new ClubApplication("uid_admin_a", "Admin A", "Alpha Cricket Club");
        appA.country = "India";
        appA.city = "Bengaluru";
        appA.supportedFormatsCsv = "T20,ODI";
        gov.submitClubApplication(appA);
        assertEquals(ClubApplicationStatus.PENDING_REVIEW, appA.status);
        assertTrue(gov.discoverClubs(null).isEmpty());

        // Non-SuperAdmin cannot approve their own club application
        try {
            gov.reviewClubApplication("uid_admin_a", appA.applicationId, ClubApplicationStatus.APPROVED, "self");
            fail("Expected SecurityException for non-SuperAdmin club approval");
        } catch (SecurityException expected) {
            // pass
        }

        // Application is hidden from other non-SuperAdmin users
        assertTrue(gov.getVisibleClubApplications("uid_admin_b").isEmpty());
        assertEquals(1, gov.getVisibleClubApplications("uid_root").size());

        // 2. SuperAdmin approves Club A and Club B
        ClubProfile clubA = gov.reviewClubApplication("uid_root", appA.applicationId, ClubApplicationStatus.APPROVED, "OK");
        assertNotNull(clubA);
        assertTrue(gov.hasPermission("uid_admin_a", clubA.clubId, ClubRole.CLUB_ADMIN));
        assertFalse(gov.hasPermission("uid_admin_b", clubA.clubId, ClubRole.CLUB_ADMIN));

        ClubApplication appB = new ClubApplication("uid_admin_b", "Admin B", "Beta Strikers Club");
        appB.country = "India";
        appB.city = "Mumbai";
        appB.supportedFormatsCsv = "T10";
        gov.submitClubApplication(appB);
        ClubProfile clubB = gov.reviewClubApplication("uid_root", appB.applicationId, ClubApplicationStatus.APPROVED, "OK");

        // 3. Player discovers Club A by city/format without GPS
        ClubDiscoveryFilter filter = new ClubDiscoveryFilter();
        filter.country = "India";
        filter.city = "Bengaluru";
        filter.format = "T20";
        List<ClubProfile> found = gov.discoverClubs(filter);
        assertEquals(1, found.size());
        assertEquals(clubA.clubId, found.get(0).clubId);

        // 4. Player joins BOTH Club A (as PLAYER) and Club B (as SCORER) using ONE global uid
        MembershipRequest reqA = gov.submitMembershipRequest(
                new MembershipRequest(clubA.clubId, "uid_player", "Global Player", ClubRole.PLAYER));
        MembershipRequest reqB = gov.submitMembershipRequest(
                new MembershipRequest(clubB.clubId, "uid_player", "Global Player", ClubRole.SCORER));

        // Admin B cannot approve requests belonging to Club A
        try {
            gov.reviewMembershipRequest("uid_admin_b", clubA.clubId, reqA.requestId, MembershipRequestStatus.APPROVED);
            fail("Expected cross-club SecurityException");
        } catch (SecurityException expected) {
            // pass
        }

        gov.reviewMembershipRequest("uid_admin_a", clubA.clubId, reqA.requestId, MembershipRequestStatus.APPROVED, ClubRole.PLAYER);
        gov.reviewMembershipRequest("uid_admin_b", clubB.clubId, reqB.requestId, MembershipRequestStatus.APPROVED, ClubRole.SCORER);

        List<ClubMembership> playerMemberships = gov.getMembershipsForUser("uid_player");
        assertEquals(2, playerMemberships.size());
        assertTrue(gov.hasPermission("uid_player", clubA.clubId, ClubRole.PLAYER));
        assertFalse(gov.hasPermission("uid_player", clubA.clubId, ClubRole.SCORER));
        assertTrue(gov.hasPermission("uid_player", clubB.clubId, ClubRole.SCORER));

        // 5. Club A configuration update does not affect Club B
        gov.updateClubConfiguration("uid_admin_a", clubA.clubId, "CLUB_T10_STD", false, true);
        assertEquals(2, clubA.configVersion);
        assertEquals(1, clubB.configVersion);
        assertFalse(gov.getAuditLogsForScope("uid_admin_a", clubA.clubId).isEmpty());
    }
}
