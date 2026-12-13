// Indian public profile migration — per signed-in owner.
// Copies and verifies activity records in their dedicated collections, then
// removes the legacy activity fields from the owner's publicProfiles document.
// Other users cannot read that profile until profileSchemaVersion is set to 2.

import { getApps } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import { getAuth } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import {
  getFirestore, doc, getDoc, setDoc, updateDoc, deleteField, serverTimestamp
} from "https://www.gstatic.com/firebasejs/12.19.0/firebase-firestore.js";

function cleanStoryList(value, nowMs) {
  return (Array.isArray(value) ? value : [])
    .filter(item => item && Number(item.expiresAt) > nowMs)
    .slice(-3);
}

const legacyActivityFields = [
  "activeStories",
  "lastStoryAtMs",
  "presenceOnline",
  "presenceAtMs",
  "lastSeenAtMs",
  "typingToUid",
  "typingAtMs",
  "liveSession",
  "messageReactions"
];

async function removeLegacyActivityFields(profileRef) {
  const before = await getDoc(profileRef);
  if (!before.exists()) throw new Error("Public profile disappeared before legacy cleanup.");
  const beforeData = before.data() || {};
  const removedFields = legacyActivityFields.filter(key =>
    Object.prototype.hasOwnProperty.call(beforeData, key)
  );
  const patch = {
    profileSchemaVersion: 2,
    updatedAt: serverTimestamp()
  };
  for (const key of legacyActivityFields) patch[key] = deleteField();
  await updateDoc(profileRef, patch);

  const after = await getDoc(profileRef);
  if (!after.exists()) throw new Error("Public profile disappeared during legacy cleanup.");
  const afterData = after.data() || {};
  const remaining = legacyActivityFields.filter(key =>
    Object.prototype.hasOwnProperty.call(afterData, key)
  );
  if (remaining.length) {
    throw new Error("Legacy activity cleanup could not be verified. Remaining fields: " + remaining.join(", "));
  }
  return removedFields;
}

function safeDocPart(value) {
  const original = String(value || "");
  if (!original) throw new Error("Reaction message ID is empty; migration stopped safely.");
  const encoded = encodeURIComponent(original);
  if (encoded.length > 700) {
    throw new Error("Reaction message ID is too long to migrate safely; no legacy data was changed.");
  }
  return encoded;
}

window.runIndianPublicProfileMigration = async function () {
  const apps = getApps();
  if (!apps.length) throw new Error("Indian Firebase app is not initialized.");

  const auth = getAuth(apps[0]);
  const db = getFirestore(apps[0]);
  const user = auth.currentUser;
  if (!user) throw new Error("Indian account mein pehle sign in karein.");

  const uid = user.uid;
  const markerRef = doc(db, "publicProfileMigrations", uid);
  const markerSnap = await getDoc(markerRef);
  const legacyProfileRef = doc(db, "publicProfiles", uid);
  const legacySnap = await getDoc(legacyProfileRef);
  if (!legacySnap.exists()) {
    throw new Error("Aapka purana public profile document nahi mila. Koi data change nahi hua.");
  }

  const legacy = legacySnap.data() || {};
  if (markerSnap.exists() && markerSnap.data()?.status === "complete") {
    const removedFields = await removeLegacyActivityFields(legacyProfileRef);
    return {
      status: removedFields.length ? "legacy-fields-removed" : "already-migrated",
      uid,
      removedLegacyFields: removedFields
    };
  }

  // A previous attempt may have completed the atomic profile cleanup but failed
  // before writing the private completion marker. If no legacy activity fields
  // remain, do not try to copy empty legacy values over already-migrated records.
  const hasLegacyActivityData = legacyActivityFields.some(key =>
    Object.prototype.hasOwnProperty.call(legacy, key)
  );
  if (!hasLegacyActivityData) {
    const removedLegacyFields = await removeLegacyActivityFields(legacyProfileRef);
    const report = {
      uid,
      status: "complete",
      stories: 0,
      reactions: 0,
      presenceCopied: false,
      typingCopied: false,
      liveCopied: false,
      removedLegacyFields
    };
    await setDoc(markerRef, {
      uid,
      status: "complete",
      report,
      completedAt: serverTimestamp()
    }, { merge: true });
    return report;
  }

  const nowMs = Date.now();
  const stories = cleanStoryList(legacy.activeStories, nowMs);
  const live = legacy.liveSession && typeof legacy.liveSession === "object"
    ? legacy.liveSession : null;
  const reactions = legacy.messageReactions && typeof legacy.messageReactions === "object"
    ? legacy.messageReactions : {};

  const targets = {
    stories: doc(db, "userStories", uid),
    presence: doc(db, "userPresence", uid),
    typing: doc(db, "userTyping", uid),
    live: doc(db, "userLiveStatus", uid)
  };

  const expectedRecords = [];
  const stableValue = value => {
    if (Array.isArray(value)) return value.map(stableValue);
    if (value && typeof value === "object") {
      return Object.keys(value).sort().reduce((out, key) => {
        out[key] = stableValue(value[key]);
        return out;
      }, {});
    }
    return value;
  };
  const ensureCopied = async (ref, data, mergeExisting) => {
    const existing = await getDoc(ref);
    let finalData = data;
    if (existing.exists()) {
      const current = existing.data() || {};
      finalData = typeof mergeExisting === "function"
        ? mergeExisting(current, data)
        : Object.assign({}, data, current);
      const matches = Object.keys(finalData).every(key =>
        JSON.stringify(stableValue(current[key])) === JSON.stringify(stableValue(finalData[key]))
      );
      if (!matches) await setDoc(ref, finalData, { merge: true });
    } else {
      await setDoc(ref, finalData);
    }
    expectedRecords.push({ ref, data: finalData });
  };

  await ensureCopied(targets.stories, {
    uid,
    activeStories: stories,
    lastStoryAtMs: Number(legacy.lastStoryAtMs) || 0
  }, (current, incoming) => {
    const combined = new Map();
    [...(Array.isArray(incoming.activeStories) ? incoming.activeStories : []),
     ...(Array.isArray(current.activeStories) ? current.activeStories : [])].forEach(story => {
      if (!story || typeof story !== "object") return;
      const key = String(story.id || story.storyId || JSON.stringify(stableValue(story)));
      combined.set(key, story);
    });
    const mergedStories = [...combined.values()]
      .sort((a, b) => (Number(a.createdAtMs) || Number(a.expiresAt) || 0) -
                      (Number(b.createdAtMs) || Number(b.expiresAt) || 0))
      .slice(-3);
    return {
      ...incoming,
      ...current,
      uid,
      activeStories: mergedStories,
      lastStoryAtMs: Math.max(Number(incoming.lastStoryAtMs) || 0, Number(current.lastStoryAtMs) || 0)
    };
  });

  if (legacy.presenceOnline !== undefined ||
      legacy.presenceAtMs !== undefined ||
      legacy.lastSeenAtMs !== undefined) {
    await ensureCopied(targets.presence, {
      uid,
      presenceOnline: legacy.presenceOnline === true,
      presenceAtMs: Number(legacy.presenceAtMs) || 0,
      lastSeenAtMs: Number(legacy.lastSeenAtMs) || 0
    }, (current, incoming) => {
      const currentAt = Number(current.presenceAtMs) || 0;
      const incomingAt = Number(incoming.presenceAtMs) || 0;
      const latest = currentAt >= incomingAt ? current : incoming;
      return {
        ...incoming,
        ...current,
        uid,
        presenceOnline: latest.presenceOnline === true,
        presenceAtMs: Math.max(currentAt, incomingAt),
        lastSeenAtMs: Math.max(Number(current.lastSeenAtMs) || 0, Number(incoming.lastSeenAtMs) || 0)
      };
    });
  }

  const typingAtMs = Number(legacy.typingAtMs) || 0;
  const typingIsFresh = !!legacy.typingToUid && typingAtMs > 0 && typingAtMs <= nowMs && nowMs - typingAtMs < 7000;
  if (legacy.typingToUid !== undefined || legacy.typingAtMs !== undefined) {
    await ensureCopied(targets.typing, {
      uid,
      typingToUid: typingIsFresh ? String(legacy.typingToUid) : "",
      typingAtMs: typingIsFresh ? typingAtMs : 0
    }, (current, incoming) => {
      const currentAt = Number(current.typingAtMs) || 0;
      const incomingAt = Number(incoming.typingAtMs) || 0;
      const latest = currentAt >= incomingAt ? current : incoming;
      const latestAt = Number(latest.typingAtMs) || 0;
      const fresh = latestAt > 0 && latestAt <= nowMs && nowMs - latestAt < 7000;
      return { ...incoming, ...current, uid,
        typingToUid: fresh ? String(latest.typingToUid || "") : "",
        typingAtMs: fresh ? latestAt : 0
      };
    });
  }

  if (live) {
    await ensureCopied(targets.live, { uid, liveSession: live }, (current, incoming) => {
      const currentLive = current.liveSession && typeof current.liveSession === "object" ? current.liveSession : null;
      const incomingLive = incoming.liveSession && typeof incoming.liveSession === "object" ? incoming.liveSession : null;
      const chosen = currentLive && Number(currentLive.updatedAtMs) >= Number(incomingLive?.updatedAtMs || 0)
        ? currentLive : incomingLive;
      return { ...incoming, ...current, uid, liveSession: chosen };
    });
  }

  let reactionCount = 0;
  for (const [messageId, value] of Object.entries(reactions)) {
    const emoji = typeof value === "string"
      ? value
      : value && typeof value === "object" ? value.emoji : "";
    if (!emoji) continue;
    if (typeof emoji !== "string" || emoji.length > 8) {
      throw new Error("Legacy reaction emoji is invalid or longer than the Rules allow; migration stopped safely without changing legacy data.");
    }
    const reactionId = uid + "_" + safeDocPart(messageId);
    if (reactionId.length > 800) {
      throw new Error("Reaction document ID is too long for the migration Rules; no legacy data was changed.");
    }
    const reactionRef = doc(db, "messageReactions", reactionId);
    await ensureCopied(reactionRef, {
      uid,
      messageId,
      emoji,
      // Stable fallback: retries must produce the same record, not a new Date.now().
      // Legacy string reactions have no timestamp; zero is a stable retry-safe fallback.
      createdAtMs: Number(value?.createdAtMs) || 0
    }, (current, incoming) => {
      // Separated reactions are already written by the current app. Preserve the
      // newer record; on equal timestamps keep the separated record as canonical.
      return Number(current.createdAtMs || 0) >= Number(incoming.createdAtMs || 0)
        ? { ...incoming, ...current }
        : { ...current, ...incoming };
    });
    reactionCount++;
  }

  // Re-read every migrated document and verify every copied field before marking complete.
  for (const item of expectedRecords) {
    const check = await getDoc(item.ref);
    if (!check.exists()) throw new Error("Migration verification failed: " + item.ref.path);
    const actual = check.data() || {};
    const matches = Object.keys(item.data).every(key =>
      JSON.stringify(stableValue(actual[key])) === JSON.stringify(stableValue(item.data[key]))
    );
    if (!matches) {
      throw new Error("Migration data verification failed: " + item.ref.path + ". Completion marker was not written.");
    }
  }

  // Only after every separated record verifies, remove activity fields from the
  // publicly readable profile document. The cleanup is one atomic owner update.
  // A failed cleanup leaves the migration marker incomplete so the owner can retry.
  const removedLegacyFields = await removeLegacyActivityFields(legacyProfileRef);

  const report = {
    uid,
    status: "complete",
    stories: stories.length,
    reactions: reactionCount,
    presenceCopied: !!(legacy.presenceOnline !== undefined ||
      legacy.presenceAtMs !== undefined || legacy.lastSeenAtMs !== undefined),
    typingCopied: legacy.typingToUid !== undefined || legacy.typingAtMs !== undefined,
    liveCopied: !!live,
    removedLegacyFields: removedLegacyFields
  };

  await setDoc(markerRef, {
    uid,
    status: "complete",
    report,
    completedAt: serverTimestamp()
  }, { merge: true });

  return report;
};
