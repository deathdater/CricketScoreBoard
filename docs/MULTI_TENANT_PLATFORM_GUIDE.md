# Multi-Tenant Global Cricket Club Platform Guide

This guide documents the **Multi-Tenant Platform Architecture**, **Firebase Cloud Functions & Security Rules**, **Offline AI Commentary Engine**, and **Premier League-Style Cricket Auction Engine** added to `CricketScoreBoard`.

---

## 1. Platform Roles & Governance Model

| Role | Scope | Provisioning & Approval Flow |
| :--- | :--- | :--- |
| **SuperAdmin** (`SUPER_ADMIN`) | Global Platform (Strictly 1 active) | Provisioned exclusively via server-side `bootstrapSuperAdmin` Cloud Function using the `SUPER_ADMIN_EMAIL` environment secret + Firestore `/platform/governance` transaction + Firebase Auth custom claim `{ superAdmin: true }`. |
| **ClubAdmin** (`CLUB_ADMIN`) | Single Club Namespace | Submits `/clubApplications/{appId}` (`PENDING_REVIEW`). Provisioned into `/clubs/{clubId}` only upon SuperAdmin approval via `reviewClubApplication`. |
| **Player / Scorer / Umpire / Commentator** | Club-Scoped (Single Global UID) | Registers one global identity in `/users/{uid}`, discovers active clubs via Country/State/City/Format filters (no forced GPS), and submits `/clubs/{clubId}/membershipRequests/{reqId}` for ClubAdmin approval via `reviewMembershipRequest`. |

---

## 2. Firebase Backend Deployment & Emulator Setup

### Cloud Functions (`functions/`)
```bash
cd functions
npm install
npm run build
# Set the single SuperAdmin bootstrap email in Firebase Functions environment:
firebase functions:secrets:set SUPER_ADMIN_EMAIL
firebase deploy --only firestore:rules,firestore:indexes,storage,functions
```

### Local Firebase Emulator Suite
```bash
firebase emulators:start --only auth,functions,firestore,storage
```

---

## 3. Offline AI Commentary Engine (`com.example.android.cricketscoreboard.ai`)
- **Strict Separation:** `OfflineAiCommentaryEngine` consumes verified read-only `DeliveryEvent` and `UmpireDecisionEvent` objects. It never writes to `CricketScoringEngine` or modifies scores/results.
- **Zero-Network Operation:** Supports an optional pluggable `LocalLlmInferenceAdapter` (e.g., MediaPipe/LiteRT quantized local models) with an instant deterministic style-aware fallback (`PROFESSIONAL`, `ENTHUSIASTIC`, `CONVERSATIONAL`, `CONCISE`, `REGIONAL_HINGLISH`).
- **Deduplication & Moderation:** Every generated item is keyed by `linkedEventUuid` so replayed events never duplicate commentary, starts in `DRAFT` (`AI_GENERATED`), and can be approved (`APPROVED`), edited (`AI_EDITED`), or rejected (`REJECTED`).

---

## 4. Premier League-Style Cricket Auction Engine (`com.example.android.cricketscoreboard.auction`)
- **Server-Authoritative Parity:** `CricketAuctionEngine` mirrors the exact validation executed inside the `placeAuctionBid` Cloud Function transaction:
  - Administrator player verification before entering the pool (`PENDING_VERIFICATION -> AVAILABLE`)
  - Purse reserve math (`remainingPurse - (minRemainingSlots * defaultMinBasePrice)`)
  - Maximum squad size and overseas player quotas
  - Tiered bid increment slabs and anti-snipe timer extensions
  - Optional Right-To-Match (RTM) card execution when enabled in `AuctionRulesConfig`
