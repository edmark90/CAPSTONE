"use strict";
/**
 * @file index.ts
 * @brief Complete Trusted Backend (Firebase Cloud Functions v2) for Smart Plant Care V3.1.
 *
 * Implements:
 * 1. mintDeviceCustomToken            — Scoped custom-token auth for ESP32 (no Admin keys on device)
 * 2. claimDevice                      — Physical claim-code verification & ownershipEpoch increment
 * 3. createShareInvite                — Owner creates single-use 24h operator/viewer invite
 * 4. acceptShareInvite                — Authenticated user redeems invite into /acl/members
 * 5. revokeMemberAccess               — Owner revokes member (or member leaves device)
 * 6. unclaimDevice                    — Transitions device to RESET_PENDING & preserves calibration
 * 7. deleteMyAccountAndReleaseDevices — Atomic account deletion + owned-device RESET_PENDING release
 * 8. acknowledgeDeviceReset           — ESP32 confirms local NVS wipe -> transitions to UNCLAIMED
 * 9. refreshWeatherScheduled          — Every 15m Open-Meteo 3-hour max rain probability sync
 * 10. onDeviceEventCreated            — Deduplicated data-only FCM push dispatcher
 * 11. checkDeviceOfflineScheduled     — Every 5m heartbeat watchdog & offline notification
 */
var __createBinding = (this && this.__createBinding) || (Object.create ? (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    var desc = Object.getOwnPropertyDescriptor(m, k);
    if (!desc || ("get" in desc ? !m.__esModule : desc.writable || desc.configurable)) {
      desc = { enumerable: true, get: function() { return m[k]; } };
    }
    Object.defineProperty(o, k2, desc);
}) : (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    o[k2] = m[k];
}));
var __setModuleDefault = (this && this.__setModuleDefault) || (Object.create ? (function(o, v) {
    Object.defineProperty(o, "default", { enumerable: true, value: v });
}) : function(o, v) {
    o["default"] = v;
});
var __importStar = (this && this.__importStar) || (function () {
    var ownKeys = function(o) {
        ownKeys = Object.getOwnPropertyNames || function (o) {
            var ar = [];
            for (var k in o) if (Object.prototype.hasOwnProperty.call(o, k)) ar[ar.length] = k;
            return ar;
        };
        return ownKeys(o);
    };
    return function (mod) {
        if (mod && mod.__esModule) return mod;
        var result = {};
        if (mod != null) for (var k = ownKeys(mod), i = 0; i < k.length; i++) if (k[i] !== "default") __createBinding(result, mod, k[i]);
        __setModuleDefault(result, mod);
        return result;
    };
})();
Object.defineProperty(exports, "__esModule", { value: true });
exports.checkDeviceOfflineScheduled = exports.onDeviceEventCreated = exports.refreshWeatherScheduled = exports.acknowledgeDeviceReset = exports.deleteMyAccountAndReleaseDevices = exports.unclaimDevice = exports.revokeMemberAccess = exports.acceptShareInvite = exports.createShareInvite = exports.claimDevice = exports.mintDeviceCustomToken = void 0;
const crypto = __importStar(require("crypto"));
const admin = __importStar(require("firebase-admin"));
const https_1 = require("firebase-functions/v2/https");
const database_1 = require("firebase-functions/v2/database");
const scheduler_1 = require("firebase-functions/v2/scheduler");
admin.initializeApp();
const db = admin.database();
const firestore = admin.firestore();
function sha256Hex(input) {
    return crypto.createHash("sha256").update(input, "utf8").digest("hex");
}
function timingSafeHexEquals(aHex, bHex) {
    if (!aHex || !bHex || aHex.length !== bHex.length) {
        return false;
    }
    return crypto.timingSafeEqual(Buffer.from(aHex, "utf8"), Buffer.from(bHex, "utf8"));
}
const DEVICE_ID_REGEX = /^[a-zA-Z0-9_-]{3,40}$/;
const INVITE_CODE_REGEX = /^[A-Z0-9]{6,32}$/;
const SAFE_KEY_REGEX = /^[^.#$/[\]]{1,128}$/;
function isValidDeviceId(value) {
    return typeof value === "string" && DEVICE_ID_REGEX.test(value);
}
function isValidInviteCode(value) {
    return typeof value === "string" && INVITE_CODE_REGEX.test(value);
}
function isValidSafeKey(value) {
    return typeof value === "string" && SAFE_KEY_REGEX.test(value);
}
async function sendChunkedMulticast(tokenEntries, data, priority) {
    const pruneUpdates = {};
    const CHUNK_SIZE = 500;
    for (let i = 0; i < tokenEntries.length; i += CHUNK_SIZE) {
        const slice = tokenEntries.slice(i, i + CHUNK_SIZE);
        const multicastResponse = await admin.messaging().sendEachForMulticast({
            tokens: slice.map((t) => t.token),
            data,
            android: { priority },
        });
        multicastResponse.responses.forEach((resp, idx) => {
            if (!resp.success && resp.error) {
                const code = resp.error.code;
                if (code === "messaging/registration-token-not-registered" ||
                    code === "messaging/invalid-registration-token") {
                    const entry = slice[idx];
                    pruneUpdates[`/users/${entry.uid}/fcmTokens/${entry.tokenId}`] = null;
                }
            }
        });
    }
    return pruneUpdates;
}
/**
 * Formats a UTC epoch millisecond timestamp into a Philippine Local Time (Asia/Manila, UTC+8)
 * YYYY-MM-DD calendar date key.
 */
function formatPhDateKey(epochMs) {
    const phMs = epochMs + 8 * 60 * 60 * 1000;
    const d = new Date(phMs);
    const yyyy = d.getUTCFullYear();
    const mm = String(d.getUTCMonth() + 1).padStart(2, "0");
    const dd = String(d.getUTCDate()).padStart(2, "0");
    return `${yyyy}-${mm}-${dd}`;
}
// ============================================================================
// 1. ESP32 DEVICE AUTHENTICATION: mintDeviceCustomToken
// ============================================================================
exports.mintDeviceCustomToken = (0, https_1.onRequest)({ cors: false }, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const { deviceId, deviceAuthSecret, bootId, firmwareVersion } = req.body || {};
    if (!isValidDeviceId(deviceId) || typeof deviceAuthSecret !== "string" || !deviceAuthSecret) {
        res.status(400).json({ error: "Invalid or missing deviceId or deviceAuthSecret" });
        return;
    }
    const secretSnap = await db.ref(`/deviceSecrets/${deviceId}`).get();
    if (!secretSnap.exists()) {
        res.status(403).json({ error: "Unregistered deviceId" });
        return;
    }
    const expectedHash = String(secretSnap.child("deviceAuthSecretSha256").val() || "");
    const providedHash = sha256Hex(deviceAuthSecret);
    if (!timingSafeHexEquals(expectedHash, providedHash)) {
        res.status(403).json({ error: "Invalid device authentication secret" });
        return;
    }
    const metaSnap = await db.ref(`/devices/${deviceId}/meta`).get();
    const ownershipState = String(metaSnap.child("ownershipState").val() || "UNCLAIMED");
    const ownershipEpoch = Number(metaSnap.child("ownershipEpoch").val() || 0);
    if (bootId || firmwareVersion) {
        await db.ref(`/devices/${deviceId}/meta`).update({
            lastBootId: bootId || null,
            firmwareVersion: firmwareVersion || "3.1.0-i2c",
            lastTokenMintedAt: Date.now(),
        });
    }
    const customToken = await admin.auth().createCustomToken(`device:${deviceId}`, {
        role: "device",
        deviceId,
        ownershipEpoch,
    });
    res.status(200).json({
        customToken,
        ownershipState,
        ownershipEpoch,
    });
});
// ============================================================================
// 2. PHYSICAL DEVICE PAIRING: claimDevice
// ============================================================================
exports.claimDevice = (0, https_1.onCall)(async (request) => {
    const uid = request.auth?.uid;
    const isAnonymous = request.auth?.token?.firebase?.sign_in_provider === "anonymous";
    if (!uid || isAnonymous) {
        throw new https_1.HttpsError("unauthenticated", "A signed-in non-guest account is required to claim a device.");
    }
    const deletingSnap = await db.ref(`/deletingAccounts/${uid}`).get();
    if (deletingSnap.exists()) {
        throw new https_1.HttpsError("failed-precondition", "Account deletion is in progress.");
    }
    const { deviceId, claimCode, displayName, lat, lon, timezone } = request.data || {};
    if (!isValidDeviceId(deviceId) || typeof claimCode !== "string" || !claimCode.trim()) {
        throw new https_1.HttpsError("invalid-argument", "Valid deviceId and physical claimCode are required.");
    }
    const secretSnap = await db.ref(`/deviceSecrets/${deviceId}`).get();
    if (!secretSnap.exists()) {
        throw new https_1.HttpsError("not-found", "Device ID not found.");
    }
    const expectedClaimHash = String(secretSnap.child("claimCodeSha256").val() || "");
    const providedClaimHash = sha256Hex(claimCode.trim());
    if (!timingSafeHexEquals(expectedClaimHash, providedClaimHash)) {
        throw new https_1.HttpsError("permission-denied", "Invalid physical claim code.");
    }
    const metaRef = db.ref(`/devices/${deviceId}/meta`);
    const now = Date.now();
    let abortReason = null;
    let committedEpoch = 0;
    const txResult = await metaRef.transaction((current) => {
        abortReason = null;
        const cur = (current && typeof current === "object") ? current : {};
        const currentState = String(cur.ownershipState || "UNCLAIMED");
        const currentOwner = String(cur.ownerUid || "");
        const currentEpoch = Number(cur.ownershipEpoch || 0);
        if (currentState === "RESET_PENDING") {
            abortReason = "reset_pending";
            return undefined;
        }
        if (currentState === "OWNED" && currentOwner && currentOwner !== uid) {
            abortReason = "already_owned";
            return undefined;
        }
        const newEpoch = currentState === "OWNED" && currentOwner === uid ? currentEpoch : currentEpoch + 1;
        committedEpoch = newEpoch;
        const nextMeta = {
            ...cur,
            deviceId,
            displayName: typeof displayName === "string" && displayName.trim()
                ? displayName.trim().slice(0, 35)
                : "Smart Plant Care Unit",
            ownershipState: "OWNED",
            ownerUid: uid,
            ownershipEpoch: newEpoch,
            resetRequired: false,
            claimedAt: now,
        };
        if (typeof lat === "number" && Number.isFinite(lat) && lat >= -90 && lat <= 90 &&
            typeof lon === "number" && Number.isFinite(lon) && lon >= -180 && lon <= 180) {
            nextMeta.location = {
                lat,
                lon,
                timezone: typeof timezone === "string" && timezone.trim() ? timezone.trim() : "Asia/Manila",
            };
        }
        return nextMeta;
    });
    if (!txResult.committed) {
        if (abortReason === "reset_pending") {
            throw new https_1.HttpsError("failed-precondition", "Device is completing a factory reset. Wait until it returns to UNCLAIMED setup mode.");
        }
        if (abortReason === "already_owned") {
            throw new https_1.HttpsError("already-exists", "Device is already claimed by another owner.");
        }
        throw new https_1.HttpsError("aborted", "Could not complete device claim due to concurrent update.");
    }
    const newEpoch = committedEpoch || Number(txResult.snapshot.child("ownershipEpoch").val() || 1);
    const updates = {};
    updates[`/devices/${deviceId}/acl/ownerUid`] = uid;
    updates[`/devices/${deviceId}/acl/members/${uid}`] = {
        role: "owner",
        addedAt: now,
        addedBy: "physical_claim",
    };
    updates[`/users/${uid}/devices/${deviceId}`] = {
        role: "owner",
        ownershipEpoch: newEpoch,
        addedAt: now,
    };
    await db.ref().update(updates);
    return {
        success: true,
        deviceId,
        ownershipState: "OWNED",
        ownershipEpoch: newEpoch,
    };
});
// ============================================================================
// 3. DEVICE SHARING & ACL MANAGEMENT (PHASE 9)
// ============================================================================
exports.createShareInvite = (0, https_1.onCall)(async (request) => {
    const uid = request.auth?.uid;
    const isAnonymous = request.auth?.token?.firebase?.sign_in_provider === "anonymous";
    if (!uid || isAnonymous) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const { deviceId, role } = request.data || {};
    if (!isValidDeviceId(deviceId) || (role !== "operator" && role !== "viewer")) {
        throw new https_1.HttpsError("invalid-argument", "Valid deviceId and role ('operator' or 'viewer') are required.");
    }
    const metaSnap = await db.ref(`/devices/${deviceId}/meta`).get();
    if (metaSnap.child("ownershipState").val() !== "OWNED" ||
        metaSnap.child("ownerUid").val() !== uid) {
        throw new https_1.HttpsError("permission-denied", "Only the device owner can create share invitations.");
    }
    const inviteCode = crypto.randomBytes(6).toString("hex").toUpperCase();
    const now = Date.now();
    const expiresAt = now + 24 * 60 * 60 * 1000; // 24 hours
    const epoch = Number(metaSnap.child("ownershipEpoch").val() || 1);
    const inviteRecord = {
        inviteCode,
        deviceId,
        role,
        createdByUid: uid,
        ownershipEpoch: epoch,
        createdAt: now,
        expiresAt,
        status: "PENDING",
    };
    const updates = {};
    updates[`/devices/${deviceId}/acl/invitations/${inviteCode}`] = inviteRecord;
    updates[`/sharedInvites/${inviteCode}`] = inviteRecord;
    await db.ref().update(updates);
    return { inviteCode, deviceId, role, expiresAt };
});
exports.acceptShareInvite = (0, https_1.onCall)(async (request) => {
    const uid = request.auth?.uid;
    const isAnonymous = request.auth?.token?.firebase?.sign_in_provider === "anonymous";
    if (!uid || isAnonymous) {
        throw new https_1.HttpsError("unauthenticated", "Sign in with a full account to accept a device share invite.");
    }
    const deletingSnap = await db.ref(`/deletingAccounts/${uid}`).get();
    if (deletingSnap.exists()) {
        throw new https_1.HttpsError("failed-precondition", "Account deletion is in progress.");
    }
    const rawCode = typeof request.data?.inviteCode === "string"
        ? request.data.inviteCode.trim().toUpperCase()
        : "";
    let deviceId = typeof request.data?.deviceId === "string"
        ? request.data.deviceId.trim()
        : "";
    if (!isValidInviteCode(rawCode)) {
        throw new https_1.HttpsError("invalid-argument", "A valid inviteCode is required.");
    }
    if (!deviceId) {
        const sharedSnap = await db.ref(`/sharedInvites/${rawCode}`).get();
        if (!sharedSnap.exists()) {
            throw new https_1.HttpsError("not-found", "Invitation not found.");
        }
        deviceId = String(sharedSnap.child("deviceId").val() || "");
    }
    if (!isValidDeviceId(deviceId)) {
        throw new https_1.HttpsError("not-found", "Invitation device not found.");
    }
    const metaSnap = await db.ref(`/devices/${deviceId}/meta`).get();
    if (metaSnap.child("ownershipState").val() !== "OWNED") {
        throw new https_1.HttpsError("failed-precondition", "Device is not currently active.");
    }
    const currentEpoch = Number(metaSnap.child("ownershipEpoch").val() || 0);
    const inviteRef = db.ref(`/devices/${deviceId}/acl/invitations/${rawCode}`);
    const now = Date.now();
    let inviteMissing = false;
    // Atomically claim the single-use invitation so concurrent redemptions cannot succeed twice.
    const txResult = await inviteRef.transaction((current) => {
        inviteMissing = false;
        if (!current || typeof current !== "object") {
            inviteMissing = true;
            return undefined;
        }
        if (current.status !== "PENDING" ||
            Number(current.ownershipEpoch || 0) !== currentEpoch ||
            now > Number(current.expiresAt || 0)) {
            return undefined;
        }
        return {
            ...current,
            status: "ACCEPTED",
            acceptedByUid: uid,
            acceptedAt: now,
        };
    });
    if (!txResult.committed) {
        if (inviteMissing) {
            throw new https_1.HttpsError("not-found", "Invitation not found.");
        }
        throw new https_1.HttpsError("failed-precondition", "Invitation has expired or is no longer valid.");
    }
    const invite = txResult.snapshot.val();
    const role = invite.role === "operator" ? "operator" : "viewer";
    const resolvedProfile = await resolveUserDisplayInfo(uid);
    const updates = {};
    updates[`/sharedInvites/${rawCode}/status`] = "ACCEPTED";
    updates[`/sharedInvites/${rawCode}/acceptedByUid`] = uid;
    updates[`/sharedInvites/${rawCode}/acceptedAt`] = now;
    updates[`/devices/${deviceId}/acl/members/${uid}`] = {
        role,
        email: resolvedProfile.email,
        displayName: resolvedProfile.displayName,
        addedAt: now,
        addedBy: invite.createdByUid,
        inviteCode: rawCode,
    };
    updates[`/users/${uid}/devices/${deviceId}`] = {
        role,
        ownershipEpoch: currentEpoch,
        addedAt: now,
    };
    await db.ref().update(updates);
    return { success: true, deviceId, role };
});
async function resolveUserDisplayInfo(uid, deviceIdForAclFallback) {
    let displayName = "";
    let email = "";
    if (deviceIdForAclFallback) {
        const aclMemberSnap = await db
            .ref(`/devices/${deviceIdForAclFallback}/acl/members/${uid}`)
            .get();
        if (aclMemberSnap.exists()) {
            displayName = String(aclMemberSnap.child("displayName").val() || "").trim();
            email = String(aclMemberSnap.child("email").val() || "").trim();
        }
    }
    if (!displayName || !email) {
        const rtdbProfileSnap = await db.ref(`/users/${uid}/profile`).get();
        if (rtdbProfileSnap.exists()) {
            if (!displayName) {
                displayName = String(rtdbProfileSnap.child("displayName").val() ||
                    rtdbProfileSnap.child("name").val() ||
                    "").trim();
            }
            if (!email) {
                email = String(rtdbProfileSnap.child("email").val() || "").trim();
            }
        }
    }
    if (!displayName || !email) {
        try {
            const fsDoc = await firestore.collection("users").doc(uid).get();
            if (fsDoc.exists) {
                const data = fsDoc.data() || {};
                if (!displayName) {
                    displayName = String(data.name || data.displayName || "").trim();
                }
                if (!email) {
                    email = String(data.email || "").trim();
                }
            }
        }
        catch {
            // Non-fatal fallback
        }
    }
    if (!displayName || !email) {
        try {
            const authUser = await admin.auth().getUser(uid);
            if (!displayName) {
                displayName = String(authUser.displayName || "").trim();
            }
            if (!email) {
                email = String(authUser.email || "").trim();
            }
        }
        catch {
            // Non-fatal fallback
        }
    }
    if (!displayName && email.includes("@")) {
        displayName = email.split("@")[0];
    }
    return {
        displayName: displayName || "Device Owner",
        email,
    };
}
exports.revokeMemberAccess = (0, https_1.onCall)(async (request) => {
    const callerUid = request.auth?.uid;
    if (!callerUid) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const { deviceId, targetUid } = request.data || {};
    if (!isValidDeviceId(deviceId) || !isValidSafeKey(targetUid)) {
        throw new https_1.HttpsError("invalid-argument", "Valid deviceId and targetUid are required.");
    }
    const [metaSnap, aclOwnerSnap, memberSnap, userLinkSnap] = await Promise.all([
        db.ref(`/devices/${deviceId}/meta`).get(),
        db.ref(`/devices/${deviceId}/acl/ownerUid`).get(),
        db.ref(`/devices/${deviceId}/acl/members/${targetUid}`).get(),
        db.ref(`/users/${targetUid}/devices/${deviceId}`).get(),
    ]);
    const ownerUid = String(aclOwnerSnap.val() || metaSnap.child("ownerUid").val() || "");
    if (!ownerUid) {
        throw new https_1.HttpsError("not-found", "Device owner could not be verified.");
    }
    if (targetUid === ownerUid) {
        throw new https_1.HttpsError("failed-precondition", "Owner cannot be revoked via member removal; use unclaimDevice.");
    }
    if (callerUid !== ownerUid && callerUid !== targetUid) {
        throw new https_1.HttpsError("permission-denied", "Only the owner or the member themselves can remove access.");
    }
    // Prevent duplicate revocation events/notifications if the member was already removed
    if (!memberSnap.exists() && !userLinkSnap.exists()) {
        return { success: true, deviceId, removedUid: targetUid, alreadyRemoved: true };
    }
    const now = Date.now();
    const isOwnerInitiatedRevocation = callerUid === ownerUid;
    const deviceName = String(metaSnap.child("displayName").val() || "").trim() || "SmartPlantCare Box";
    const eventId = `rev_${now}_${crypto.randomBytes(6).toString("hex")}`;
    const updates = {};
    updates[`/devices/${deviceId}/acl/members/${targetUid}`] = null;
    updates[`/users/${targetUid}/devices/${deviceId}`] = null;
    // Invalidate any invite codes previously accepted by targetUid so they cannot be reused
    const invitationsSnap = await db.ref(`/devices/${deviceId}/acl/invitations`).get();
    if (invitationsSnap.exists()) {
        invitationsSnap.forEach((invChild) => {
            const code = invChild.key;
            if (!code)
                return;
            const acceptedBy = String(invChild.child("acceptedByUid").val() || "");
            const memberInviteCode = String(memberSnap.child("inviteCode").val() || "");
            if (acceptedBy === targetUid || (memberInviteCode && code === memberInviteCode)) {
                updates[`/devices/${deviceId}/acl/invitations/${code}/status`] = "REVOKED";
                updates[`/devices/${deviceId}/acl/invitations/${code}/revokedAt`] = now;
                updates[`/sharedInvites/${code}`] = null;
            }
        });
    }
    let ownerName = "Device Owner";
    if (isOwnerInitiatedRevocation) {
        const ownerInfo = await resolveUserDisplayInfo(ownerUid, deviceId);
        ownerName = ownerInfo.displayName;
        // Single source of truth: atomically persist immutable revocation event with membership removal
        updates[`/users/${targetUid}/revocations/${eventId}`] = {
            eventId,
            type: "ACCESS_REVOKED",
            deviceId,
            deviceName,
            ownerUid,
            ownerName,
            revokedAt: now,
            acknowledged: false,
        };
    }
    // Commit atomic access revocation + revocation record first
    await db.ref().update(updates);
    // Dispatch targeted data-only FCM push ONLY after revocation is confirmed, and ONLY to targetUid.
    // Push failure never reverses revocation because the persistent revocation record is already stored.
    if (isOwnerInitiatedRevocation) {
        try {
            const tokensSnap = await db.ref(`/users/${targetUid}/fcmTokens`).get();
            const tokenEntries = [];
            if (tokensSnap.exists()) {
                tokensSnap.forEach((tokChild) => {
                    const tok = tokChild.child("token").val();
                    if (typeof tok === "string" && tok.length >= 20 && tokChild.key) {
                        tokenEntries.push({ tokenId: tokChild.key, token: tok });
                    }
                });
            }
            if (tokenEntries.length > 0) {
                const notifTitle = "Monitoring Access Removed";
                const notifBody = `${ownerName} has removed your monitoring access to ${deviceName}.`;
                const pruneUpdates = await sendChunkedMulticast(tokenEntries.map((t) => ({ uid: targetUid, tokenId: t.tokenId, token: t.token })), {
                    type: "ACCESS_REVOKED",
                    eventId,
                    targetUid,
                    deviceId,
                    deviceName,
                    ownerUid,
                    ownerName,
                    revokedAt: String(now),
                    title: notifTitle,
                    body: notifBody,
                }, "high");
                if (Object.keys(pruneUpdates).length > 0) {
                    await db.ref().update(pruneUpdates);
                }
            }
        }
        catch (fcmError) {
            console.error("Failed to dispatch ACCESS_REVOKED FCM push (revocation still committed):", fcmError);
        }
    }
    return {
        success: true,
        deviceId,
        removedUid: targetUid,
        eventId: isOwnerInitiatedRevocation ? eventId : null,
    };
});
// ============================================================================
// 4. UNCLAIM, ACCOUNT DELETION & BOARD RESET LIFECYCLE (PHASE 10)
// ============================================================================
async function buildDeviceResetUpdates(deviceId, updates, excludeUserUid) {
    const devSnap = await db.ref(`/devices/${deviceId}`).get();
    const currentEpoch = Number(devSnap.child("meta/ownershipEpoch").val() || 0);
    const nextEpoch = currentEpoch + 1;
    // Remove device reference from all members' /users/{uid}/devices/{deviceId}
    // Skip excludeUserUid when caller is deleting /users/{excludeUserUid} wholesale in the same update.
    const membersObj = devSnap.child("acl/members").val() || {};
    for (const memberUid of Object.keys(membersObj)) {
        if (excludeUserUid && memberUid === excludeUserUid)
            continue;
        updates[`/users/${memberUid}/devices/${deviceId}`] = null;
    }
    // Clean up any orphaned root /sharedInvites/{code} entries belonging to this device
    const invitationsObj = devSnap.child("acl/invitations").val() || {};
    for (const inviteCode of Object.keys(invitationsObj)) {
        if (isValidSafeKey(inviteCode)) {
            updates[`/sharedInvites/${inviteCode}`] = null;
        }
    }
    // Transition meta to RESET_PENDING with incremented ownershipEpoch
    updates[`/devices/${deviceId}/meta/ownershipState`] = "RESET_PENDING";
    updates[`/devices/${deviceId}/meta/ownerUid`] = null;
    updates[`/devices/${deviceId}/meta/ownershipEpoch`] = nextEpoch;
    updates[`/devices/${deviceId}/meta/resetRequired`] = true;
    updates[`/devices/${deviceId}/meta/unclaimedAt`] = Date.now();
    // Wipe ACL, commands, crop photos, historical events, 7-day history, and notification outbox
    updates[`/devices/${deviceId}/acl`] = null;
    updates[`/devices/${deviceId}/cropPhotos`] = null;
    updates[`/devices/${deviceId}/commandRequests`] = null;
    updates[`/devices/${deviceId}/commandResults`] = null;
    updates[`/devices/${deviceId}/events`] = null;
    updates[`/deviceHistory/${deviceId}`] = null;
    updates[`/notificationOutbox/${deviceId}`] = null;
    // Force safe status representation while preserving physical sensor calibration in /config
    updates[`/devices/${deviceId}/status/pumpState`] = "OFF";
    updates[`/devices/${deviceId}/status/activeValve`] = "none";
    updates[`/devices/${deviceId}/status/irrigationState`] = "BOOT_SAFE";
    return nextEpoch;
}
exports.unclaimDevice = (0, https_1.onCall)(async (request) => {
    const uid = request.auth?.uid;
    if (!uid) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const { deviceId } = request.data || {};
    if (!isValidDeviceId(deviceId)) {
        throw new https_1.HttpsError("invalid-argument", "Valid deviceId is required.");
    }
    const metaSnap = await db.ref(`/devices/${deviceId}/meta`).get();
    if (metaSnap.child("ownerUid").val() !== uid) {
        throw new https_1.HttpsError("permission-denied", "Only the primary owner can unclaim this device.");
    }
    const updates = {};
    const nextEpoch = await buildDeviceResetUpdates(deviceId, updates);
    await db.ref().update(updates);
    return {
        success: true,
        deviceId,
        ownershipState: "RESET_PENDING",
        ownershipEpoch: nextEpoch,
    };
});
exports.deleteMyAccountAndReleaseDevices = (0, https_1.onCall)(async (request) => {
    const uid = request.auth?.uid;
    if (!uid) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    // Step 1: Mark account as deleting to immediately lock out new writes/commands
    await db.ref(`/deletingAccounts/${uid}`).set({ startedAt: Date.now() });
    try {
        const userDevicesSnap = await db.ref(`/users/${uid}/devices`).get();
        const userDevices = userDevicesSnap.val() || {};
        const updates = {};
        for (const deviceId of Object.keys(userDevices)) {
            if (!isValidDeviceId(deviceId))
                continue;
            const [metaSnap, aclOwnerSnap] = await Promise.all([
                db.ref(`/devices/${deviceId}/meta`).get(),
                db.ref(`/devices/${deviceId}/acl/ownerUid`).get(),
            ]);
            const authoritativeOwnerUid = String(aclOwnerSnap.val() || metaSnap.child("ownerUid").val() || "");
            if (authoritativeOwnerUid === uid) {
                // Owned device: release and transition to RESET_PENDING, revoke all other shared users
                await buildDeviceResetUpdates(deviceId, updates, uid);
            }
            else {
                // Shared member only: remove membership without disturbing the owner's device
                updates[`/devices/${deviceId}/acl/members/${uid}`] = null;
            }
        }
        // Wipe user's RTDB tree and deleting lock (no overlapping descendant paths under /users/${uid})
        updates[`/users/${uid}`] = null;
        updates[`/deletingAccounts/${uid}`] = null;
        await db.ref().update(updates);
        // Wipe Firestore profile and plantIdentificationUsage subcollection
        try {
            const usageDoc = firestore
                .collection("users")
                .doc(uid)
                .collection("plantIdentificationUsage")
                .doc("daily");
            await usageDoc.delete();
            await firestore.collection("users").doc(uid).delete();
        }
        catch (err) {
            console.warn("Firestore cleanup warning during account deletion:", err);
        }
        // Delete Firebase Auth user record
        await admin.auth().deleteUser(uid);
        return { success: true };
    }
    catch (err) {
        // Clear deletingAccounts lock so transient errors do not permanently brick the account
        await db.ref(`/deletingAccounts/${uid}`).remove().catch(() => undefined);
        throw err;
    }
});
exports.acknowledgeDeviceReset = (0, https_1.onRequest)({ cors: false }, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const { deviceId, deviceAuthSecret, acknowledgedEpoch } = req.body || {};
    const ackEpoch = Number(acknowledgedEpoch);
    if (!isValidDeviceId(deviceId) ||
        typeof deviceAuthSecret !== "string" ||
        !deviceAuthSecret ||
        !Number.isFinite(ackEpoch) ||
        ackEpoch < 0) {
        res.status(400).json({ error: "Invalid deviceId, deviceAuthSecret, or acknowledgedEpoch" });
        return;
    }
    const secretSnap = await db.ref(`/deviceSecrets/${deviceId}`).get();
    if (!secretSnap.exists()) {
        res.status(403).json({ error: "Unregistered deviceId" });
        return;
    }
    const expectedHash = String(secretSnap.child("deviceAuthSecretSha256").val() || "");
    if (!timingSafeHexEquals(expectedHash, sha256Hex(deviceAuthSecret))) {
        res.status(403).json({ error: "Invalid device secret" });
        return;
    }
    const metaRef = db.ref(`/devices/${deviceId}/meta`);
    const txResult = await metaRef.transaction((current) => {
        if (!current || typeof current !== "object") {
            return undefined;
        }
        const curState = String(current.ownershipState || "");
        const curEpoch = Number(current.ownershipEpoch || 0);
        if (curState !== "RESET_PENDING" || ackEpoch < curEpoch) {
            return undefined;
        }
        return {
            ...current,
            ownershipState: "UNCLAIMED",
            ownerUid: null,
            resetRequired: false,
            lastResetAckEpoch: ackEpoch,
            lastResetAckAt: Date.now(),
        };
    });
    if (!txResult.committed) {
        res.status(409).json({
            error: "Reset acknowledgement rejected: device is not in RESET_PENDING or epoch is stale.",
        });
        return;
    }
    res.status(200).json({
        success: true,
        ownershipState: "UNCLAIMED",
    });
});
// ============================================================================
// 5. OPEN-METEO 3-HOUR PRECIPITATION PROBABILITY SYNC (PHASE 3D)
// ============================================================================
exports.refreshWeatherScheduled = (0, scheduler_1.onSchedule)("every 15 minutes", async () => {
    const devicesSnap = await db.ref("/devices").get();
    if (!devicesSnap.exists()) {
        return;
    }
    const defaultLat = Number(process.env.DEFAULT_LATITUDE || 14.5995);
    const defaultLon = Number(process.env.DEFAULT_LONGITUDE || 120.9842);
    const validityTtlMs = Number(process.env.WEATHER_VALIDITY_TTL_MS || 3600000);
    const tasks = [];
    devicesSnap.forEach((devChild) => {
        const deviceId = devChild.key;
        const ownershipState = devChild.child("meta/ownershipState").val();
        if (ownershipState !== "OWNED") {
            return;
        }
        const rawLat = Number(devChild.child("meta/location/lat").val());
        const rawLon = Number(devChild.child("meta/location/lon").val());
        const lat = Number.isFinite(rawLat) && rawLat >= -90 && rawLat <= 90 ? rawLat : defaultLat;
        const lon = Number.isFinite(rawLon) && rawLon >= -180 && rawLon <= 180 ? rawLon : defaultLon;
        tasks.push((async () => {
            const url = `https://api.open-meteo.com/v1/forecast?latitude=${lat}&longitude=${lon}` +
                `&hourly=precipitation_probability&forecast_hours=3&timezone=auto`;
            try {
                const response = await fetch(url);
                if (!response.ok) {
                    throw new Error(`HTTP ${response.status}`);
                }
                const json = await response.json();
                const probs = json?.hourly?.precipitation_probability || [];
                if (!Array.isArray(probs) || probs.length === 0) {
                    throw new Error("Missing hourly.precipitation_probability");
                }
                // Authoritative rule: maximum precipitation_probability across the next 3 hours
                const maxProb = Math.round(Math.max(...probs.slice(0, 3).map((n) => Number(n) || 0)));
                const now = Date.now();
                // Use update() rather than set() so owner-configured locationName/lat/lon are preserved.
                await db.ref(`/devices/${deviceId}/weather`).update({
                    provider: "open-meteo",
                    valid: true,
                    rainProbabilityPct: Math.min(100, Math.max(0, maxProb)),
                    windowHours: 3,
                    windowLabel: "NEXT 3 H",
                    lat,
                    lon,
                    fetchedAt: now,
                    validUntil: now + validityTtlMs,
                });
            }
            catch (err) {
                console.error(`[Weather] Open-Meteo fetch failed for ${deviceId}:`, err);
                await db.ref(`/devices/${deviceId}/weather/valid`).set(false);
            }
        })());
    });
    await Promise.allSettled(tasks);
});
// ============================================================================
// 6. DEDUPLICATED FCM PUSH DISPATCHER (PHASE 11)
// ============================================================================
exports.onDeviceEventCreated = (0, database_1.onValueCreated)({ ref: "/devices/{deviceId}/events/{eventId}", region: "asia-southeast1" }, async (event) => {
    const { deviceId, eventId } = event.params;
    const evData = event.data.val();
    if (!evData) {
        return;
    }
    const metaSnap = await db.ref(`/devices/${deviceId}/meta`).get();
    if (metaSnap.child("ownershipState").val() !== "OWNED") {
        return;
    }
    const currentEpoch = Number(metaSnap.child("ownershipEpoch").val() || 0);
    if (Number(evData.ownershipEpoch || 0) !== currentEpoch) {
        return;
    }
    const dedupeKey = String(evData.dedupeKey || `${evData.type}:global`).replace(/[.#$/[\]]/g, "_");
    const isRainWet = evData.type === "RAIN_SENSOR_WET";
    const isCritical = evData.severity === "critical" || evData.type === "RAIN_SUSPENSION_STARTED";
    const isIrrigationLifecycle = evData.type === "IRRIGATION_STARTED" || evData.type === "IRRIGATION_COMPLETED";
    const cooldownMs = isIrrigationLifecycle ? 0 : isRainWet ? 60000 : isCritical
        ? Number(process.env.CRITICAL_NOTIFICATION_DEDUPE_COOLDOWN_MS || 60000)
        : Number(process.env.NOTIFICATION_DEDUPE_COOLDOWN_MS || 900000);
    // Separate confirmed cycles; retrying one event must never dispatch it twice.
    const outboxRef = db.ref(`/notificationOutbox/${deviceId}/${isIrrigationLifecycle ? eventId : dedupeKey}`);
    const now = Date.now();
    const dedupeTx = await outboxRef.transaction((current) => {
        if (current && typeof current === "object") {
            if (current.lastEventId === eventId)
                return undefined;
            const lastSentAt = Number(current.lastSentAt || 0);
            if (now - lastSentAt < cooldownMs) {
                return undefined;
            }
        }
        return {
            lastEventId: eventId,
            lastSentAt: now,
            type: evData.type,
        };
    });
    if (!dedupeTx.committed) {
        return;
    }
    const [membersSnap, emptyEpisodeSnap] = await Promise.all([
        db.ref(`/devices/${deviceId}/acl/members`).get(),
        db.ref(`/devices/${deviceId}/status/emptyEpisodeId`).get(),
    ]);
    const emptyEpisodeId = String(emptyEpisodeSnap.val() || "");
    const memberUids = [...new Set([
            ...Object.keys(membersSnap.val() || {}),
            String(metaSnap.child("ownerUid").val() || ""),
        ].filter(Boolean))];
    const pruneUpdates = {};
    // Dispatch per-recipient chunked multicast so every push includes verified targetUid
    // and never exceeds FCM's 500-token multicast batch cap.
    for (const uid of memberUids) {
        const tokensSnap = await db.ref(`/users/${uid}/fcmTokens`).get();
        if (!tokensSnap.exists())
            continue;
        const userTokenEntries = [];
        tokensSnap.forEach((tokChild) => {
            const tok = tokChild.child("token").val();
            if (typeof tok === "string" && tok.length >= 20 && tokChild.key) {
                userTokenEntries.push({ uid, tokenId: tokChild.key, token: tok });
            }
        });
        if (userTokenEntries.length === 0)
            continue;
        const userPrunes = await sendChunkedMulticast(userTokenEntries, {
            eventId: String(eventId),
            deviceId: String(deviceId),
            targetUid: uid,
            deviceName: String(metaSnap.child("displayName").val() || "SmartPlantCare Box"),
            ownershipEpoch: String(currentEpoch),
            emptyEpisodeId,
            type: String(evData.type || "INFO"),
            severity: String(evData.severity || "info"),
            crop: String(evData.crop || "none"),
            title: String(evData.title || "Smart Plant Care Alert"),
            body: String(evData.message || ""),
            createdAt: String(evData.createdAt || now),
            dedupeKey: String(evData.dedupeKey || ""),
        }, isCritical || isIrrigationLifecycle || isRainWet ? "high" : "normal");
        Object.assign(pruneUpdates, userPrunes);
    }
    if (Object.keys(pruneUpdates).length > 0) {
        await db.ref().update(pruneUpdates);
    }
});
// ============================================================================
// 7. SCHEDULED HEARTBEAT MONITOR: checkDeviceOfflineScheduled
// ============================================================================
exports.checkDeviceOfflineScheduled = (0, scheduler_1.onSchedule)("every 5 minutes", async () => {
    const devicesSnap = await db.ref("/devices").get();
    if (!devicesSnap.exists()) {
        return;
    }
    const now = Date.now();
    const offlineThresholdMs = Number(process.env.DEVICE_OFFLINE_THRESHOLD_MS || 180000);
    const updates = {};
    devicesSnap.forEach((devChild) => {
        const deviceId = devChild.key;
        const ownershipState = devChild.child("meta/ownershipState").val();
        const epoch = Number(devChild.child("meta/ownershipEpoch").val() || 0);
        const online = Boolean(devChild.child("status/online").val());
        const lastSeenAt = Number(devChild.child("status/lastSeenAt").val() || 0);
        if (ownershipState === "OWNED" && online && lastSeenAt > 0 && now - lastSeenAt > offlineThresholdMs) {
            updates[`/devices/${deviceId}/status/online`] = false;
            const evId = `${deviceId}_offline_${Math.floor(now / 60000)}`;
            updates[`/devices/${deviceId}/events/${evId}`] = {
                eventId: evId,
                type: "DEVICE_OFFLINE",
                severity: "warning",
                title: "Device Offline",
                message: "Smart Plant Care unit has not reported heartbeat for over 3 minutes.",
                crop: null,
                dedupeKey: "DEVICE_OFFLINE:global",
                createdAt: now,
                ownershipEpoch: epoch,
            };
        }
    });
    if (Object.keys(updates).length > 0) {
        await db.ref().update(updates);
    }
    // Enforce strict 7-day retention (Asia/Manila PHT) on /deviceHistory/{deviceId}/days & minuteDays
    const cutoffDateKey = formatPhDateKey(now - 6 * 24 * 60 * 60 * 1000);
    const historySnap = await db.ref("/deviceHistory").get();
    if (historySnap.exists()) {
        const pruneUpdates = {};
        historySnap.forEach((devHistChild) => {
            const devId = devHistChild.key;
            const daysChild = devHistChild.child("days");
            if (daysChild.exists()) {
                daysChild.forEach((dayChild) => {
                    const dayKey = dayChild.key;
                    if (dayKey && dayKey < cutoffDateKey) {
                        pruneUpdates[`/deviceHistory/${devId}/days/${dayKey}`] = null;
                    }
                });
            }
            const minuteDaysChild = devHistChild.child("minuteDays");
            if (minuteDaysChild.exists()) {
                minuteDaysChild.forEach((minDayChild) => {
                    const dayKey = minDayChild.key;
                    if (dayKey && dayKey < cutoffDateKey) {
                        pruneUpdates[`/deviceHistory/${devId}/minuteDays/${dayKey}`] = null;
                    }
                });
            }
        });
        if (Object.keys(pruneUpdates).length > 0) {
            await db.ref().update(pruneUpdates);
        }
    }
});
//# sourceMappingURL=index.js.map