package com.example.android.cricketscoreboard.platform;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.views.RoleOnboardingActivity;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.GetTokenResult;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.QueryDocumentSnapshot;
import com.google.firebase.firestore.QuerySnapshot;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Email-governed, Firebase-validated Role-Based Access Control (RBAC) authority.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Every user's role permissions are bound strictly to their verified Firebase Auth email.</li>
 *   <li>{@link ClubRole#PLAYER} is the default baseline role; all elevated roles
 *       ({@code SUPER_ADMIN}, {@code CLUB_ADMIN}, {@code SCORER}, {@code UMPIRE},
 *       {@code COMMENTATOR}, {@code COACH}) require live Firebase validation against server-issued
 *       ID Token custom claims and/or active Firestore club membership documents.</li>
 *   <li>Cached verified roles are keyed to the normalized signed-in email and immediately cleared
 *       on sign-out or account switch to prevent privilege leakage.</li>
 * </ul>
 */
public final class FirebaseRoleAuthority {

    private static final String TAG = "FirebaseRoleAuthority";
    private static final String PREFS_AUTH_ROLES = "cricket_firebase_verified_roles";
    private static final String KEY_VERIFIED_EMAIL = "verified_email";
    private static final String KEY_VERIFIED_UID = "verified_uid";
    private static final String KEY_VERIFIED_ROLES_CSV = "verified_roles_csv";
    private static final String KEY_VERIFIED_AT_MS = "verified_at_ms";
    private static final long FIREBASE_TIMEOUT_SEC = 10L;

    private FirebaseRoleAuthority() {
    }

    public static final class RoleValidationResult {
        public final boolean authorized;
        public final String email;
        public final ClubRole requestedRole;
        public final Set<ClubRole> verifiedRoles;
        public final String message;

        public RoleValidationResult(
                boolean authorized,
                String email,
                ClubRole requestedRole,
                Set<ClubRole> verifiedRoles,
                String message) {
            this.authorized = authorized;
            this.email = email == null ? "" : email;
            this.requestedRole = requestedRole;
            this.verifiedRoles = verifiedRoles == null
                    ? Collections.emptySet() : Collections.unmodifiableSet(new LinkedHashSet<>(verifiedRoles));
            this.message = message == null ? "" : message;
        }
    }

    public interface ValidationCallback {
        void onComplete(@NonNull RoleValidationResult result);
    }

    /**
     * Returns {@code true} for any role above baseline {@link ClubRole#PLAYER} / {@link ClubRole#VIEWER}.
     */
    public static boolean isElevatedRole(@Nullable ClubRole role) {
        return role != null && role != ClubRole.PLAYER && role != ClubRole.VIEWER;
    }

    @NonNull
    public static String normalizeEmail(@Nullable String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Pure deterministic evaluator used by both live Firebase validation and unit tests.
     * Computes the exact set of authorized roles for {@code signedInEmail} from server-verified
     * ID Token claims and Firestore user/member documents.
     */
    @NonNull
    public static RoleValidationResult evaluatePermissions(
            @Nullable String signedInEmail,
            @NonNull ClubRole requestedRole,
            @Nullable Map<String, Object> tokenClaims,
            @Nullable Map<String, Object> userDocData,
            @Nullable List<String> firestoreActiveClubRoles) {
        String email = normalizeEmail(signedInEmail);
        Set<ClubRole> granted = new LinkedHashSet<>();
        granted.add(ClubRole.PLAYER);

        if (email.isEmpty()) {
            if (!isElevatedRole(requestedRole)) {
                return new RoleValidationResult(true, "", requestedRole, granted,
                        "Baseline PLAYER access granted (offline/guest).");
            }
            return new RoleValidationResult(false, "", requestedRole, granted,
                    "Sign in with a verified Firebase email to validate " + requestedRole.name() + " permissions.");
        }

        // 1. Server-issued Firebase Auth ID Token custom claims
        if (tokenClaims != null) {
            Object superAdminClaim = tokenClaims.get("superAdmin");
            if (Boolean.TRUE.equals(superAdminClaim)) {
                granted.add(ClubRole.SUPER_ADMIN);
                granted.add(ClubRole.CLUB_ADMIN);
            }
            Object roleClaim = tokenClaims.get("role");
            addRoleByNameIfValid(granted, roleClaim instanceof String ? (String) roleClaim : null);
            Object rolesClaim = tokenClaims.get("roles");
            if (rolesClaim instanceof List<?>) {
                for (Object item : (List<?>) rolesClaim) {
                    if (item instanceof String) {
                        addRoleByNameIfValid(granted, (String) item);
                    }
                }
            }
        }

        // 2. Server-protected Firestore /users/{uid} record (must match signed-in email if email field present)
        if (userDocData != null) {
            String docEmail = normalizeEmail(userDocData.get("email") instanceof String
                    ? (String) userDocData.get("email") : "");
            boolean emailMatches = docEmail.isEmpty() || docEmail.equals(email);
            if (emailMatches) {
                if (Boolean.TRUE.equals(userDocData.get("superAdmin"))) {
                    granted.add(ClubRole.SUPER_ADMIN);
                    granted.add(ClubRole.CLUB_ADMIN);
                }
                Object verifiedRoles = userDocData.get("verifiedRoles");
                if (verifiedRoles instanceof List<?>) {
                    for (Object item : (List<?>) verifiedRoles) {
                        if (item instanceof String) {
                            addRoleByNameIfValid(granted, (String) item);
                        }
                    }
                }
            }
        }

        // 3. Active club membership roles from Firestore /clubs/{clubId}/members/{uid}
        if (firestoreActiveClubRoles != null) {
            for (String roleName : firestoreActiveClubRoles) {
                // Club docs can never grant global SUPER_ADMIN
                if (!ClubRole.SUPER_ADMIN.name().equalsIgnoreCase(roleName)) {
                    addRoleByNameIfValid(granted, roleName);
                }
            }
        }

        boolean authorized = !isElevatedRole(requestedRole)
                || granted.contains(ClubRole.SUPER_ADMIN)
                || granted.contains(requestedRole);

        String message = authorized
                ? "Firebase verified " + requestedRole.name() + " permissions for " + email + "."
                : "Access denied: " + email + " does not have Firebase-approved "
                + requestedRole.name() + " permissions. Apply through Club Discovery or contact your administrator.";

        return new RoleValidationResult(authorized, email, requestedRole, granted, message);
    }

    /**
     * Returns the currently signed-in Firebase user's normalized email, or empty string if signed out.
     */
    @NonNull
    public static String getSignedInEmail(@NonNull Context context) {
        FirebaseUser user = getCurrentFirebaseUser(context);
        return user != null ? normalizeEmail(user.getEmail()) : "";
    }

    /**
     * Checks whether the currently signed-in Firebase email has cached Firebase-verified
     * authorization for {@code requiredRole}. Never allows stale permissions from a different email.
     */
    public static boolean hasVerifiedRole(@NonNull Context context, @NonNull ClubRole requiredRole) {
        if (!isElevatedRole(requiredRole)) {
            return true;
        }
        String currentEmail = getSignedInEmail(context);
        if (currentEmail.isEmpty()) {
            return false;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_AUTH_ROLES, Context.MODE_PRIVATE);
        String cachedEmail = normalizeEmail(prefs.getString(KEY_VERIFIED_EMAIL, ""));
        if (!currentEmail.equals(cachedEmail)) {
            return false;
        }
        Set<ClubRole> roles = parseRolesCsv(prefs.getString(KEY_VERIFIED_ROLES_CSV, ""));
        return roles.contains(ClubRole.SUPER_ADMIN) || roles.contains(requiredRole);
    }

    @NonNull
    public static Set<ClubRole> getCachedVerifiedRoles(@NonNull Context context) {
        Set<ClubRole> out = new LinkedHashSet<>();
        out.add(ClubRole.PLAYER);
        String currentEmail = getSignedInEmail(context);
        if (currentEmail.isEmpty()) {
            return out;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_AUTH_ROLES, Context.MODE_PRIVATE);
        if (currentEmail.equals(normalizeEmail(prefs.getString(KEY_VERIFIED_EMAIL, "")))) {
            out.addAll(parseRolesCsv(prefs.getString(KEY_VERIFIED_ROLES_CSV, "")));
        }
        return out;
    }

    /**
     * Clears cached Firebase-verified roles and resets active role to {@code PLAYER} on sign-out.
     */
    public static void clearVerifiedSession(@NonNull Context context) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS_AUTH_ROLES, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply();
        context.getApplicationContext()
                .getSharedPreferences(RoleOnboardingActivity.PREFS_ONBOARDING, Context.MODE_PRIVATE)
                .edit()
                .putString(RoleOnboardingActivity.KEY_ACTIVE_ROLE, ClubRole.PLAYER.name())
                .apply();
    }

    /**
     * Performs live Firebase Auth token + Firestore validation for {@code requestedRole} on a
     * background thread and delivers the {@link RoleValidationResult} on the main thread.
     */
    public static void validateRoleWithFirebase(
            @NonNull Context context,
            @NonNull ClubRole requestedRole,
            @NonNull ValidationCallback callback) {
        Context appCtx = context.getApplicationContext();
        Handler mainHandler = new Handler(Looper.getMainLooper());

        Executors.newSingleThreadExecutor().execute(() -> {
            FirebaseUser user = getCurrentFirebaseUser(appCtx);
            if (user == null || normalizeEmail(user.getEmail()).isEmpty()) {
                RoleValidationResult res = evaluatePermissions("", requestedRole, null, null, null);
                mainHandler.post(() -> callback.onComplete(res));
                return;
            }

            String email = normalizeEmail(user.getEmail());
            String uid = user.getUid();
            Map<String, Object> claims = null;
            Map<String, Object> userDocData = null;
            Set<String> clubRoles = new LinkedHashSet<>();

            try {
                GetTokenResult tokenResult = Tasks.await(
                        user.getIdToken(true), FIREBASE_TIMEOUT_SEC, TimeUnit.SECONDS);
                if (tokenResult != null) {
                    claims = tokenResult.getClaims();
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to refresh Firebase ID token claims", e);
            }

            try {
                FirebaseFirestore fs = FirebaseFirestore.getInstance();
                DocumentSnapshot userSnap = Tasks.await(
                        fs.collection("users").document(uid).get(),
                        FIREBASE_TIMEOUT_SEC, TimeUnit.SECONDS);
                if (userSnap != null && userSnap.exists()) {
                    userDocData = userSnap.getData();
                }

                // Query active club memberships for this user's UID
                QuerySnapshot memberSnaps = Tasks.await(
                        fs.collectionGroup("members")
                                .whereEqualTo("uid", uid)
                                .whereEqualTo("status", "ACTIVE")
                                .get(),
                        FIREBASE_TIMEOUT_SEC, TimeUnit.SECONDS);
                if (memberSnaps != null) {
                    for (QueryDocumentSnapshot doc : memberSnaps) {
                        Object rolesObj = doc.get("roles");
                        if (rolesObj instanceof List<?>) {
                            for (Object r : (List<?>) rolesObj) {
                                if (r instanceof String) {
                                    clubRoles.add((String) r);
                                }
                            }
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Firestore role lookup degraded (offline or rules restricted): " + e.getMessage());
            }

            RoleValidationResult result = evaluatePermissions(
                    email, requestedRole, claims, userDocData, new java.util.ArrayList<>(clubRoles));
            persistVerifiedSnapshot(appCtx, uid, email, result.verifiedRoles);
            mainHandler.post(() -> callback.onComplete(result));
        });
    }

    private static void persistVerifiedSnapshot(
            Context appCtx, String uid, String email, Set<ClubRole> roles) {
        StringBuilder csv = new StringBuilder();
        for (ClubRole r : roles) {
            if (csv.length() > 0) csv.append(',');
            csv.append(r.name());
        }
        appCtx.getSharedPreferences(PREFS_AUTH_ROLES, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_VERIFIED_UID, uid)
                .putString(KEY_VERIFIED_EMAIL, email)
                .putString(KEY_VERIFIED_ROLES_CSV, csv.toString())
                .putLong(KEY_VERIFIED_AT_MS, System.currentTimeMillis())
                .apply();
    }

    private static FirebaseUser getCurrentFirebaseUser(Context context) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context);
            }
            return FirebaseAuth.getInstance().getCurrentUser();
        } catch (Exception e) {
            return null;
        }
    }

    private static void addRoleByNameIfValid(Set<ClubRole> target, @Nullable String name) {
        if (name == null || name.trim().isEmpty()) return;
        try {
            target.add(ClubRole.valueOf(name.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
        }
    }

    private static Set<ClubRole> parseRolesCsv(@Nullable String csv) {
        Set<ClubRole> out = new LinkedHashSet<>();
        if (csv == null || csv.trim().isEmpty()) return out;
        for (String token : csv.split(",")) {
            addRoleByNameIfValid(out, token);
        }
        return out;
    }
}
