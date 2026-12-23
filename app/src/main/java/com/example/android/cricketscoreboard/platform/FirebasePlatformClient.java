package com.example.android.cricketscoreboard.platform;

import android.content.Context;
import android.util.Log;

import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplication;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubApplicationStatus;
import com.example.android.cricketscoreboard.platform.PlatformModels.ClubRole;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequest;
import com.example.android.cricketscoreboard.platform.PlatformModels.MembershipRequestStatus;
import com.example.android.cricketscoreboard.sync.FirestoreRemoteStore;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.HttpsCallableResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Production Android bridge to the server-enforced Firebase Cloud Functions in
 * {@code functions/src/index.ts} and multi-tenant Firestore governance collections.
 *
 * <p>Degrades gracefully when {@code google-services.json} is not present or the device is offline
 * so ordinary scoring and local workflows remain unaffected.
 */
public final class FirebasePlatformClient {

    private static final String TAG = "FirebasePlatformClient";
    private static final long TIMEOUT_SECONDS = 15L;

    private final Context appContext;

    public FirebasePlatformClient(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public boolean isLiveBackendAvailable() {
        return FirestoreRemoteStore.isFirebaseConfigured(appContext)
                && !FirestoreRemoteStore.getAuthenticatedUserUid(appContext).isEmpty();
    }

    public String getConnectionStatusLabel() {
        if (!FirestoreRemoteStore.isFirebaseConfigured(appContext)) {
            return "Offline Local Engine (add app/google-services.json to enable live Firebase)";
        }
        String email = FirestoreRemoteStore.getAuthenticatedUserEmail(appContext);
        if (email.isEmpty()) {
            return "Firebase Ready (Sign in via Cloud Sync to call server Functions)";
        }
        return "Live Firebase Connected (" + email + ")";
    }

    /**
     * Calls the server-side {@code bootstrapSuperAdmin} Cloud Function.
     */
    public Map<String, Object> callBootstrapSuperAdmin() throws Exception {
        return callFunction("bootstrapSuperAdmin", new HashMap<>());
    }

    /**
     * Submits a new {@link ClubApplication} directly to {@code /clubApplications/{appId}}
     * with {@code status = PENDING_REVIEW} (enforced by {@code firestore.rules}).
     */
    public void submitClubApplicationToFirestore(ClubApplication app) throws Exception {
        requireLiveBackend();
        Map<String, Object> data = new HashMap<>();
        data.put("applicationId", app.applicationId);
        data.put("applicantUid", FirestoreRemoteStore.getAuthenticatedUserUid(appContext));
        data.put("applicantName", app.applicantName);
        data.put("clubName", app.clubName);
        data.put("country", app.country);
        data.put("state", app.state);
        data.put("city", app.city);
        data.put("locality", app.locality);
        data.put("formats", PlatformModels.splitCsv(app.supportedFormatsCsv));
        data.put("estimatedTeams", app.estimatedTeams);
        data.put("groundInfo", app.groundInfo == null ? "" : app.groundInfo);
        data.put("status", ClubApplicationStatus.PENDING_REVIEW.name());
        data.put("createdAt", System.currentTimeMillis());

        Tasks.await(
                FirebaseFirestore.getInstance()
                        .collection("clubApplications")
                        .document(app.applicationId)
                        .set(data),
                TIMEOUT_SECONDS,
                TimeUnit.SECONDS
        );
    }

    /**
     * Calls the SuperAdmin-only {@code reviewClubApplication} Cloud Function.
     */
    public Map<String, Object> callReviewClubApplication(
            String applicationId,
            ClubApplicationStatus decision,
            String reviewerNotes) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("applicationId", applicationId);
        payload.put("decision", decision.name());
        payload.put("reviewerNotes", reviewerNotes == null ? "" : reviewerNotes);
        return callFunction("reviewClubApplication", payload);
    }

    /**
     * Submits a Player / Scorer / Umpire / Commentator membership request to
     * {@code /clubs/{clubId}/membershipRequests/{requestId}}.
     */
    public void submitMembershipRequestToFirestore(MembershipRequest req) throws Exception {
        requireLiveBackend();
        Map<String, Object> data = new HashMap<>();
        data.put("requestId", req.requestId);
        data.put("clubId", req.clubId);
        data.put("applicantUid", FirestoreRemoteStore.getAuthenticatedUserUid(appContext));
        data.put("applicantName", req.applicantName);
        data.put("requestedRole", req.requestedRole.name());
        data.put("preferredTeamCategory", req.preferredTeamCategory);
        data.put("note", req.note);
        data.put("status", MembershipRequestStatus.PENDING.name());
        data.put("createdAt", System.currentTimeMillis());

        Tasks.await(
                FirebaseFirestore.getInstance()
                        .collection("clubs")
                        .document(req.clubId)
                        .collection("membershipRequests")
                        .document(req.requestId)
                        .set(data),
                TIMEOUT_SECONDS,
                TimeUnit.SECONDS
        );
    }

    /**
     * Calls the ClubAdmin-only {@code reviewMembershipRequest} Cloud Function.
     */
    public Map<String, Object> callReviewMembershipRequest(
            String clubId,
            String requestId,
            MembershipRequestStatus decision,
            List<ClubRole> assignedRoles,
            String notes) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("clubId", clubId);
        payload.put("requestId", requestId);
        payload.put("decision", decision.name());
        List<String> roleNames = new ArrayList<>();
        if (assignedRoles != null) {
            for (ClubRole r : assignedRoles) {
                roleNames.add(r.name());
            }
        }
        payload.put("assignedRoles", roleNames);
        payload.put("notes", notes == null ? "" : notes);
        return callFunction("reviewMembershipRequest", payload);
    }

    /**
     * Calls the server-authoritative transactional {@code placeAuctionBid} Cloud Function.
     */
    public Map<String, Object> callPlaceAuctionBid(
            String clubId,
            String auctionId,
            String franchiseId,
            String playerEntryId,
            long bidAmount) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("clubId", clubId);
        payload.put("auctionId", auctionId);
        payload.put("franchiseId", franchiseId);
        payload.put("playerEntryId", playerEntryId);
        payload.put("bidAmount", bidAmount);
        return callFunction("placeAuctionBid", payload);
    }

    /**
     * Calls {@code recordClubBackupSnapshot} Cloud Function with a club-scoped checksum.
     */
    public Map<String, Object> callRecordClubBackup(
            String clubId,
            String checksumSha256,
            Map<String, Integer> recordCounts,
            String backupType) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("clubId", clubId);
        payload.put("checksumSha256", checksumSha256);
        payload.put("recordCounts", recordCounts);
        payload.put("type", backupType == null ? "MANUAL" : backupType);
        return callFunction("recordClubBackupSnapshot", payload);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> callFunction(String functionName, Map<String, Object> data) throws Exception {
        requireLiveBackend();
        HttpsCallableResult result = Tasks.await(
                FirebaseFunctions.getInstance()
                        .getHttpsCallable(functionName)
                        .call(data),
                TIMEOUT_SECONDS,
                TimeUnit.SECONDS
        );
        Object raw = result.getData();
        if (raw instanceof Map) {
            return (Map<String, Object>) raw;
        }
        Map<String, Object> wrapped = new HashMap<>();
        wrapped.put("result", raw);
        Log.i(TAG, "Cloud Function " + functionName + " completed.");
        return wrapped;
    }

    private void requireLiveBackend() {
        if (!isLiveBackendAvailable()) {
            throw new IllegalStateException(
                    "Live Firebase backend is not active (ensure app/google-services.json is configured and user is signed in).");
        }
    }
}
