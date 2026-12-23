package com.example.android.cricketscoreboard;

import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority;
import com.example.android.cricketscoreboard.platform.FirebaseRoleAuthority.RoleValidationResult;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Verifies strict email-governed, Firebase-validated RBAC for all elevated roles.
 */
public class FirebaseRoleAuthorityTest {

    @Test
    public void elevatedRolesRequireSignedInEmailAndFirebaseValidation() {
        assertFalse(FirebaseRoleAuthority.isElevatedRole(ClubRole.PLAYER));
        assertTrue(FirebaseRoleAuthority.isElevatedRole(ClubRole.SUPER_ADMIN));
        assertTrue(FirebaseRoleAuthority.isElevatedRole(ClubRole.CLUB_ADMIN));
        assertTrue(FirebaseRoleAuthority.isElevatedRole(ClubRole.SCORER));
        assertTrue(FirebaseRoleAuthority.isElevatedRole(ClubRole.UMPIRE));
        assertTrue(FirebaseRoleAuthority.isElevatedRole(ClubRole.COMMENTATOR));

        // Signed-out user gets PLAYER but is denied any elevated role
        RoleValidationResult guestPlayer = FirebaseRoleAuthority.evaluatePermissions(
                "", ClubRole.PLAYER, null, null, null);
        assertTrue(guestPlayer.authorized);

        RoleValidationResult guestAdmin = FirebaseRoleAuthority.evaluatePermissions(
                "", ClubRole.CLUB_ADMIN, null, null, null);
        assertFalse(guestAdmin.authorized);
        assertTrue(guestAdmin.message.contains("Sign in"));

        // Signed-in user without Firebase claims/memberships is denied self-elevation
        RoleValidationResult normalUserSuper = FirebaseRoleAuthority.evaluatePermissions(
                "player@example.com", ClubRole.SUPER_ADMIN, Collections.emptyMap(), null, null);
        assertFalse(normalUserSuper.authorized);

        RoleValidationResult normalUserScorer = FirebaseRoleAuthority.evaluatePermissions(
                "player@example.com", ClubRole.SCORER, Collections.emptyMap(), null, null);
        assertFalse(normalUserScorer.authorized);
    }

    @Test
    public void firebaseClaimsAndClubMembershipsAuthorizeOnlyMatchingEmail() {
        // 1. Server-issued superAdmin claim authorizes SUPER_ADMIN & CLUB_ADMIN
        Map<String, Object> superClaims = new HashMap<>();
        superClaims.put("superAdmin", true);
        RoleValidationResult superRes = FirebaseRoleAuthority.evaluatePermissions(
                "owner@platform.org", ClubRole.SUPER_ADMIN, superClaims, null, null);
        assertTrue(superRes.authorized);
        assertTrue(superRes.verifiedRoles.contains(ClubRole.SUPER_ADMIN));

        // 2. Club membership document cannot escalate to SUPER_ADMIN, but authorizes SCORER/CLUB_ADMIN
        RoleValidationResult clubAttemptSuper = FirebaseRoleAuthority.evaluatePermissions(
                "scorer@club.org", ClubRole.SUPER_ADMIN, null, null,
                Arrays.asList("SUPER_ADMIN", "SCORER"));
        assertFalse(clubAttemptSuper.authorized);

        RoleValidationResult clubScorer = FirebaseRoleAuthority.evaluatePermissions(
                "scorer@club.org", ClubRole.SCORER, null, null,
                Arrays.asList("SCORER", "UMPIRE"));
        assertTrue(clubScorer.authorized);

        // 3. User document belonging to a different email cannot authorize caller
        Map<String, Object> mismatchedUserDoc = new HashMap<>();
        mismatchedUserDoc.put("email", "realadmin@club.org");
        mismatchedUserDoc.put("superAdmin", true);
        RoleValidationResult spoofed = FirebaseRoleAuthority.evaluatePermissions(
                "attacker@club.org", ClubRole.SUPER_ADMIN, null, mismatchedUserDoc, null);
        assertFalse(spoofed.authorized);
    }
}
