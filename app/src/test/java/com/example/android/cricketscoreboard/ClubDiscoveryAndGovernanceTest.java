package com.example.android.cricketscoreboard;

import com.example.android.cricketscoreboard.platform.PlatformGovernanceService;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubDiscoveryFilter;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubLifecycleStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubProfile;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Verifies end-to-end Club Discovery search/filtering, SuperAdmin lifecycle governance
 * (info request, approval, suspension, reactivation), membership withdrawal/revocation,
 * and state export/restore round-trip.
 */
public class ClubDiscoveryAndGovernanceTest {

    @Test
    public void fullDiscoveryAndGovernanceLifecycleWorksEndToEnd() {
        PlatformGovernanceService svc = new PlatformGovernanceService("super@cricket.org");
        svc.bootstrapSuperAdmin("uid_super", "super@cricket.org", true);

        // 1. Submit two club applications in different countries/formats
        ClubApplication app1 = new ClubApplication("uid_admin_1", "Rajesh", "Coastal Strikers CC");
        app1.country = "India";
        app1.state = "Maharashtra";
        app1.city = "Mumbai";
        app1.locality = "Bandra";
        app1.supportedFormatsCsv = "T20,ODI";
        svc.submitClubApplication(app1);

        ClubApplication app2 = new ClubApplication("uid_admin_2", "Oliver", "Thames Valley CC");
        app2.country = "United Kingdom";
        app2.city = "London";
        app2.supportedFormatsCsv = "Test,The Hundred";
        svc.submitClubApplication(app2);

        // Request info then approve app1; approve app2
        svc.reviewClubApplication("uid_super", app1.applicationId,
                ClubApplicationStatus.INFO_REQUIRED, "Provide ground address");
        ClubProfile club1 = svc.reviewClubApplication("uid_super", app1.applicationId,
                ClubApplicationStatus.APPROVED, "Verified");
        ClubProfile club2 = svc.reviewClubApplication("uid_super", app2.applicationId,
                ClubApplicationStatus.APPROVED, "Verified");

        // 2. Search & filter discovery
        ClubDiscoveryFilter indiaT20 = new ClubDiscoveryFilter();
        indiaT20.country = "India";
        indiaT20.format = "T20";
        List<ClubProfile> results = svc.discoverClubsWithQuery("Bandra", indiaT20);
        assertEquals(1, results.size());
        assertEquals("Coastal Strikers CC", results.get(0).clubName);

        // 3. Suspend club1 -> disappears from active discovery; reactivate -> reappears
        svc.setClubLifecycleStatus("uid_super", club1.clubId, ClubLifecycleStatus.SUSPENDED);
        assertTrue(svc.discoverClubsWithQuery("Coastal", null).isEmpty());
        svc.setClubLifecycleStatus("uid_super", club1.clubId, ClubLifecycleStatus.ACTIVE);
        assertEquals(1, svc.discoverClubsWithQuery("Coastal", null).size());

        // 4. Membership request -> withdraw by applicant
        MembershipRequest req1 = new MembershipRequest(club1.clubId, "uid_p1", "Kiran", ClubRole.SCORER);
        svc.submitMembershipRequest(req1);
        svc.withdrawMembershipRequest("uid_p1", club1.clubId, req1.requestId);
        assertEquals(MembershipRequestStatus.WITHDRAWN,
                svc.getMembershipRequestsForUser("uid_p1").get(0).status);

        // 5. Membership request -> approve -> revoke non-owner member
        MembershipRequest req2 = new MembershipRequest(club2.clubId, "uid_p2", "Maya", ClubRole.UMPIRE);
        svc.submitMembershipRequest(req2);
        svc.reviewMembershipRequest("uid_admin_2", club2.clubId, req2.requestId,
                MembershipRequestStatus.APPROVED, ClubRole.UMPIRE);
        assertEquals(2, svc.getActiveMemberCount(club2.clubId)); // owner + Maya
        assertTrue(svc.hasPermission("uid_p2", club2.clubId, ClubRole.UMPIRE));

        svc.revokeClubMembership("uid_admin_2", club2.clubId, "uid_p2");
        assertEquals(1, svc.getActiveMemberCount(club2.clubId));
        assertFalse(svc.hasPermission("uid_p2", club2.clubId, ClubRole.UMPIRE));

        // 6. Export & restore round-trip preserves all governance state
        PlatformGovernanceService restored = new PlatformGovernanceService("super@cricket.org");
        restored.bootstrapSuperAdmin("uid_super", "super@cricket.org", true);
        restored.restorePersistedState(
                svc.exportUsers(),
                svc.exportClubApplications(),
                svc.getAllClubs(),
                svc.exportMemberships(),
                svc.exportMembershipRequests(),
                svc.exportAuditLogs());
        assertEquals(2, restored.getAllClubs().size());
        assertEquals(svc.exportAuditLogs().size(), restored.exportAuditLogs().size());
    }
}
