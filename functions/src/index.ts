import * as admin from "firebase-admin";
import { onCall, HttpsError, CallableRequest } from "firebase-functions/v2/https";

admin.initializeApp();

const db = admin.firestore();
const auth = admin.auth();

type ClubRole =
  | "CLUB_ADMIN"
  | "ASSISTANT_ADMIN"
  | "TOURNAMENT_MANAGER"
  | "SCORER"
  | "UMPIRE"
  | "COMMENTATOR"
  | "COACH"
  | "CAPTAIN"
  | "PLAYER"
  | "VIEWER";

interface AuditEntry {
  actorUid: string;
  scope: string;
  action: string;
  resourceId: string;
  previousValue?: Record<string, unknown> | null;
  newValue?: Record<string, unknown> | null;
  outcome: "SUCCESS" | "DENIED" | "ERROR";
  timestamp: number;
}

async function writeAuditLog(clubId: string | null, entry: AuditEntry): Promise<void> {
  const ref = clubId
    ? db.collection("clubs").doc(clubId).collection("auditLogs").doc()
    : db.collection("auditLogs").doc();
  await ref.set(entry);
}

async function writeNotification(
  targetUid: string,
  type: string,
  title: string,
  body: string,
  deepLink: string,
  dedupeKey: string
): Promise<void> {
  const notifRef = db.collection("users").doc(targetUid).collection("notifications").doc(dedupeKey);
  await notifRef.set(
    {
      type,
      title,
      body,
      deepLink,
      read: false,
      dedupeKey,
      createdAt: Date.now(),
    },
    { merge: true }
  );
}

function requireAuth(request: CallableRequest<unknown>): { uid: string; email: string; emailVerified: boolean; isSuperAdmin: boolean } {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  return {
    uid: request.auth.uid,
    email: (request.auth.token.email as string | undefined) || "",
    emailVerified: Boolean(request.auth.token.email_verified),
    isSuperAdmin: request.auth.token.superAdmin === true,
  };
}

async function requireClubAdmin(clubId: string, uid: string, isSuperAdmin: boolean): Promise<void> {
  if (isSuperAdmin) {
    return;
  }
  const memberSnap = await db.collection("clubs").doc(clubId).collection("members").doc(uid).get();
  if (!memberSnap.exists) {
    throw new HttpsError("permission-denied", "Caller is not a member of this club.");
  }
  const data = memberSnap.data() || {};
  const roles = (data.roles as string[] | undefined) || [];
  if (data.status !== "ACTIVE" || !roles.includes("CLUB_ADMIN")) {
    throw new HttpsError("permission-denied", "ClubAdmin privileges are required.");
  }
}

/**
 * 1. Single SuperAdmin Server-Enforced Provisioning.
 *
 * Uses server-side environment variable SUPER_ADMIN_EMAIL (never trusted from client).
 * Enforces strictly ONE active SuperAdmin in /platform/governance inside a Firestore transaction.
 */
export const bootstrapSuperAdmin = onCall(async (request) => {
  const caller = requireAuth(request);
  const configuredEmail = (process.env.SUPER_ADMIN_EMAIL || "").trim().toLowerCase();

  if (!configuredEmail) {
    throw new HttpsError("failed-precondition", "SUPER_ADMIN_EMAIL is not configured on the server.");
  }
  if (!caller.emailVerified || caller.email.trim().toLowerCase() !== configuredEmail) {
    await writeAuditLog(null, {
      actorUid: caller.uid,
      scope: "GLOBAL",
      action: "BOOTSTRAP_SUPER_ADMIN",
      resourceId: "platform/governance",
      outcome: "DENIED",
      timestamp: Date.now(),
    });
    throw new HttpsError("permission-denied", "Caller is not authorized to bootstrap SuperAdmin.");
  }

  const govRef = db.collection("platform").doc("governance");
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(govRef);
    if (snap.exists) {
      const existingUid = snap.data()?.superAdminUid as string | undefined;
      if (existingUid && existingUid !== caller.uid) {
        throw new HttpsError("already-exists", "A different active SuperAdmin is already provisioned.");
      }
    }
    tx.set(
      govRef,
      {
        superAdminUid: caller.uid,
        superAdminEmail: configuredEmail,
        provisionedAt: Date.now(),
        platformStatus: "ACTIVE",
      },
      { merge: true }
    );
  });

  await auth.setCustomUserClaims(caller.uid, { superAdmin: true });
  await writeAuditLog(null, {
    actorUid: caller.uid,
    scope: "GLOBAL",
    action: "BOOTSTRAP_SUPER_ADMIN",
    resourceId: "platform/governance",
    newValue: { superAdminUid: caller.uid },
    outcome: "SUCCESS",
    timestamp: Date.now(),
  });

  return { status: "PROVISIONED", superAdminUid: caller.uid };
});

/**
 * 2. SuperAdmin Review & Provisioning of a ClubAdmin Application.
 *
 * Atomically transitions /clubApplications/{appId} and, on APPROVED, provisions /clubs/{clubId}
 * and assigns CLUB_ADMIN membership to the applicant.
 */
export const reviewClubApplication = onCall(async (request) => {
  const caller = requireAuth(request);
  if (!caller.isSuperAdmin) {
    throw new HttpsError("permission-denied", "Only the Global SuperAdmin can review club applications.");
  }

  const payload = request.data as {
    applicationId?: string;
    decision?: "APPROVED" | "REJECTED" | "INFO_REQUIRED";
    reviewerNotes?: string;
  };
  if (!payload.applicationId || !payload.decision) {
    throw new HttpsError("invalid-argument", "applicationId and decision are required.");
  }

  const appRef = db.collection("clubApplications").doc(payload.applicationId);
  let provisionedClubId: string | null = null;
  let applicantUid = "";
  let clubName = "";

  await db.runTransaction(async (tx) => {
    const appSnap = await tx.get(appRef);
    if (!appSnap.exists) {
      throw new HttpsError("not-found", "Club application not found.");
    }
    const appData = appSnap.data()!;
    applicantUid = String(appData.applicantUid || "");
    clubName = String(appData.clubName || "Cricket Club");
    const prevStatus = String(appData.status || "");

    if (prevStatus === "APPROVED") {
      throw new HttpsError("failed-precondition", "Application is already approved.");
    }

    const now = Date.now();
    if (payload.decision === "APPROVED") {
      provisionedClubId = `club_${appRef.id}`;
      const clubRef = db.collection("clubs").doc(provisionedClubId);
      const memberRef = clubRef.collection("members").doc(applicantUid);

      tx.set(clubRef, {
        clubId: provisionedClubId,
        name: clubName,
        country: appData.country || "",
        state: appData.state || "",
        city: appData.city || "",
        locality: appData.locality || "",
        formats: appData.formats || ["T20"],
        status: "ACTIVE",
        ownerUid: applicantUid,
        configVersion: 1,
        provisionedAt: now,
        updatedAt: now,
      });

      tx.set(memberRef, {
        uid: applicantUid,
        clubId: provisionedClubId,
        roles: ["CLUB_ADMIN"] as ClubRole[],
        teamIds: [],
        status: "ACTIVE",
        joinedAt: now,
        updatedAt: now,
      });
    }

    tx.update(appRef, {
      status: payload.decision,
      reviewerUid: caller.uid,
      reviewerNotes: payload.reviewerNotes || "",
      provisionedClubId: provisionedClubId,
      reviewedAt: now,
    });
  });

  await writeAuditLog(provisionedClubId, {
    actorUid: caller.uid,
    scope: provisionedClubId ? `CLUB:${provisionedClubId}` : "GLOBAL",
    action: `CLUB_APPLICATION_${payload.decision}`,
    resourceId: payload.applicationId,
    newValue: { decision: payload.decision, provisionedClubId },
    outcome: "SUCCESS",
    timestamp: Date.now(),
  });

  if (applicantUid) {
    await writeNotification(
      applicantUid,
      "CLUB_APPLICATION_DECISION",
      `Club Application ${payload.decision}`,
      `Your application for ${clubName} is now ${payload.decision}.`,
      provisionedClubId ? `club://${provisionedClubId}/dashboard` : `application://${payload.applicationId}`,
      `club_app_${payload.applicationId}_${payload.decision}`
    );
  }

  return { status: payload.decision, clubId: provisionedClubId };
});

/**
 * 3. ClubAdmin Review of Player / Scorer / Umpire / Commentator Membership Request.
 */
export const reviewMembershipRequest = onCall(async (request) => {
  const caller = requireAuth(request);
  const payload = request.data as {
    clubId?: string;
    requestId?: string;
    decision?: "APPROVED" | "REJECTED" | "INFO_REQUIRED";
    assignedRoles?: ClubRole[];
    assignedTeamIds?: string[];
    notes?: string;
  };
  if (!payload.clubId || !payload.requestId || !payload.decision) {
    throw new HttpsError("invalid-argument", "clubId, requestId, and decision are required.");
  }

  await requireClubAdmin(payload.clubId, caller.uid, caller.isSuperAdmin);

  const reqRef = db
    .collection("clubs")
    .doc(payload.clubId)
    .collection("membershipRequests")
    .doc(payload.requestId);
  let applicantUid = "";

  await db.runTransaction(async (tx) => {
    const snap = await tx.get(reqRef);
    if (!snap.exists) {
      throw new HttpsError("not-found", "Membership request not found.");
    }
    const data = snap.data()!;
    applicantUid = String(data.applicantUid || "");
    const requestedRole = (data.requestedRole as ClubRole | undefined) || "PLAYER";
    const now = Date.now();

    if (payload.decision === "APPROVED") {
      const memberRef = db
        .collection("clubs")
        .doc(payload.clubId!)
        .collection("members")
        .doc(applicantUid);
      const existingMember = await tx.get(memberRef);
      const existingRoles: string[] = existingMember.exists
        ? ((existingMember.data()?.roles as string[]) || [])
        : [];
      const rolesToGrant = payload.assignedRoles && payload.assignedRoles.length > 0
        ? payload.assignedRoles
        : [requestedRole];
      const mergedRoles = Array.from(new Set([...existingRoles, ...rolesToGrant]));

      tx.set(
        memberRef,
        {
          uid: applicantUid,
          clubId: payload.clubId,
          roles: mergedRoles,
          teamIds: payload.assignedTeamIds || [],
          status: "ACTIVE",
          joinedAt: existingMember.exists ? (existingMember.data()?.joinedAt || now) : now,
          updatedAt: now,
        },
        { merge: true }
      );
    }

    tx.update(reqRef, {
      status: payload.decision,
      reviewerUid: caller.uid,
      reviewerNotes: payload.notes || "",
      updatedAt: now,
    });
  });

  await writeAuditLog(payload.clubId, {
    actorUid: caller.uid,
    scope: `CLUB:${payload.clubId}`,
    action: `MEMBERSHIP_${payload.decision}`,
    resourceId: payload.requestId,
    newValue: { applicantUid, decision: payload.decision },
    outcome: "SUCCESS",
    timestamp: Date.now(),
  });

  if (applicantUid) {
    await writeNotification(
      applicantUid,
      "MEMBERSHIP_DECISION",
      `Club Membership ${payload.decision}`,
      `Your membership request for club ${payload.clubId} was ${payload.decision}.`,
      `club://${payload.clubId}/profile`,
      `mem_req_${payload.requestId}_${payload.decision}`
    );
  }

  return { status: payload.decision, applicantUid };
});

/**
 * 4. Server-Authoritative Transactional Auction Bidding.
 *
 * Prevents concurrent race conditions, enforces server clock, remaining purse reserve
 * for unfilled squad slots, max squad caps, and minimum bid increment rules.
 */
export const placeAuctionBid = onCall(async (request) => {
  const caller = requireAuth(request);
  const payload = request.data as {
    clubId?: string;
    auctionId?: string;
    franchiseId?: string;
    playerEntryId?: string;
    bidAmount?: number;
  };
  if (
    !payload.clubId ||
    !payload.auctionId ||
    !payload.franchiseId ||
    !payload.playerEntryId ||
    typeof payload.bidAmount !== "number"
  ) {
    throw new HttpsError("invalid-argument", "Missing required bid parameters.");
  }

  const auctionRef = db.collection("clubs").doc(payload.clubId).collection("auctions").doc(payload.auctionId);
  const franchiseRef = auctionRef.collection("franchises").doc(payload.franchiseId);
  const playerRef = auctionRef.collection("pool").doc(payload.playerEntryId);
  const bidRef = auctionRef.collection("bids").doc();

  const result = await db.runTransaction(async (tx) => {
    const [auctionSnap, franchiseSnap, playerSnap] = await Promise.all([
      tx.get(auctionRef),
      tx.get(franchiseRef),
      tx.get(playerRef),
    ]);

    if (!auctionSnap.exists || !franchiseSnap.exists || !playerSnap.exists) {
      throw new HttpsError("not-found", "Auction, franchise, or player entry not found.");
    }

    const auction = auctionSnap.data()!;
    const franchise = franchiseSnap.data()!;
    const player = playerSnap.data()!;
    const now = Date.now();

    if (auction.status !== "LIVE") {
      throw new HttpsError("failed-precondition", "Auction is not LIVE.");
    }
    if (player.status !== "NOMINATED" || auction.currentPlayerEntryId !== payload.playerEntryId) {
      throw new HttpsError("failed-precondition", "Player is not the active nominated lot.");
    }
    const expiresAt = Number(auction.currentLotExpiresAt || 0);
    if (expiresAt > 0 && now > expiresAt) {
      throw new HttpsError("deadline-exceeded", "Bidding timer for this lot has expired.");
    }

    const authorizedManagers = (franchise.managerUids as string[] | undefined) || [];
    if (!caller.isSuperAdmin && !authorizedManagers.includes(caller.uid)) {
      throw new HttpsError("permission-denied", "Caller is not an authorized manager for this franchise.");
    }

    const minSquadSize = Number(auction.minSquadSize || 11);
    const maxSquadSize = Number(auction.maxSquadSize || 25);
    const defaultMinBasePrice = Number(auction.defaultMinBasePrice || 0);
    const currentSquadCount = Number(franchise.squadCount || 0);
    const remainingPurse = Number(franchise.remainingPurse || 0);

    if (currentSquadCount >= maxSquadSize) {
      throw new HttpsError("failed-precondition", "Franchise has already reached maximum squad size.");
    }

    const remainingRequiredSlotsAfterThis = Math.max(0, minSquadSize - (currentSquadCount + 1));
    const maxAllowedBid = remainingPurse - remainingRequiredSlotsAfterThis * defaultMinBasePrice;
    if (payload.bidAmount! > maxAllowedBid) {
      throw new HttpsError(
        "failed-precondition",
        `Bid exceeds maximum permissible purse (${maxAllowedBid}) after reserving for remaining squad slots.`
      );
    }

    const currentHighestBid = Number(auction.currentHighestBid || 0);
    const basePrice = Number(player.basePrice || 0);
    const minIncrement = Number(auction.minBidIncrement || 1);
    const minNextBid = currentHighestBid <= 0 ? basePrice : currentHighestBid + minIncrement;

    if (payload.bidAmount! < minNextBid) {
      throw new HttpsError("invalid-argument", `Bid must be at least ${minNextBid}.`);
    }

    const extensionMs = Number(auction.antiSnipeExtensionSeconds || 15) * 1000;
    const nextExpiresAt = expiresAt > 0 ? Math.max(expiresAt, now + extensionMs) : now + extensionMs;

    tx.set(bidRef, {
      bidId: bidRef.id,
      playerEntryId: payload.playerEntryId,
      franchiseId: payload.franchiseId,
      actorUid: caller.uid,
      bidAmount: payload.bidAmount,
      timestamp: now,
    });

    tx.update(auctionRef, {
      currentHighestBid: payload.bidAmount,
      currentHighestFranchiseId: payload.franchiseId,
      currentLotExpiresAt: nextExpiresAt,
      updatedAt: now,
    });

    return { acceptedBid: payload.bidAmount, bidId: bidRef.id, nextExpiresAt };
  });

  await writeAuditLog(payload.clubId, {
    actorUid: caller.uid,
    scope: `CLUB:${payload.clubId}`,
    action: "AUCTION_BID_ACCEPTED",
    resourceId: `${payload.auctionId}/${payload.playerEntryId}`,
    newValue: result,
    outcome: "SUCCESS",
    timestamp: Date.now(),
  });

  return result;
});

/**
 * 5. Authorized Club Backup Metadata Recording (Strictly scoped to caller's clubId).
 */
export const recordClubBackupSnapshot = onCall(async (request) => {
  const caller = requireAuth(request);
  const payload = request.data as {
    clubId?: string;
    checksumSha256?: string;
    recordCounts?: Record<string, number>;
    type?: "MANUAL" | "SCHEDULED";
  };
  if (!payload.clubId || !payload.checksumSha256) {
    throw new HttpsError("invalid-argument", "clubId and checksumSha256 are required.");
  }

  await requireClubAdmin(payload.clubId, caller.uid, caller.isSuperAdmin);

  const backupRef = db.collection("clubs").doc(payload.clubId).collection("backups").doc();
  const now = Date.now();
  const storagePath = `clubs/${payload.clubId}/backups/${backupRef.id}.json`;

  await backupRef.set({
    backupId: backupRef.id,
    clubId: payload.clubId,
    storagePath,
    checksumSha256: payload.checksumSha256,
    recordCounts: payload.recordCounts || {},
    type: payload.type || "MANUAL",
    createdByUid: caller.uid,
    createdAt: now,
  });

  await writeAuditLog(payload.clubId, {
    actorUid: caller.uid,
    scope: `CLUB:${payload.clubId}`,
    action: "CLUB_BACKUP_CREATED",
    resourceId: backupRef.id,
    newValue: { storagePath, checksumSha256: payload.checksumSha256 },
    outcome: "SUCCESS",
    timestamp: now,
  });

  return { backupId: backupRef.id, storagePath };
});
