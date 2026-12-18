import { readFile } from "node:fs/promises";
import { before, after, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails
} from "@firebase/rules-unit-testing";
import {
  collection, doc, getDoc, getDocs, query, where,
  setDoc, updateDoc, deleteDoc, deleteField, serverTimestamp, writeBatch
} from "firebase/firestore";

const projectId = "demo-indian-public-profile-migration";
const rules = await readFile(new URL("../firestore.rules", import.meta.url), "utf8");
let env;

before(async () => {
  env = await initializeTestEnvironment({ projectId, firestore: { rules } });
});

after(async () => {
  await env?.cleanup();
});

beforeEach(async () => {
  await env.clearFirestore();
});

const db = uid => env.authenticatedContext(uid).firestore();
const anon = () => env.unauthenticatedContext().firestore();

async function seed(path, data) {
  await env.withSecurityRulesDisabled(async context => {
    await setDoc(doc(context.firestore(), path), data);
  });
}

test("E2EE key material: public keys are signed-in readable and owner writable; recovery backups are owner-only", async () => {
  await assertSucceeds(setDoc(doc(db("alice"), "e2eePublicKeys/alice"), {
    uid: "alice",
    algorithm: "ECDH-P256-HKDF-SHA256-AES256GCM",
    publicKey: { kty: "EC", crv: "P-256", x: "x", y: "y" },
    version: 1,
    updatedAt: serverTimestamp()
  }));
  await assertSucceeds(getDoc(doc(db("bob"), "e2eePublicKeys/alice")));
  await assertFails(updateDoc(doc(db("bob"), "e2eePublicKeys/alice"), {
    publicKey: { kty: "EC", crv: "P-256", x: "bad", y: "bad" },
    updatedAt: serverTimestamp()
  }));

  await assertSucceeds(setDoc(doc(db("alice"), "userEncryptionKeys/alice"), {
    uid: "alice", version: 1, kdf: "PBKDF2-SHA256-310000",
    cipher: "AES-256-GCM", salt: "salt", iv: "iv",
    encryptedPrivateKey: "ciphertext",
    createdAt: serverTimestamp(), updatedAt: serverTimestamp()
  }));
  await assertSucceeds(getDoc(doc(db("alice"), "userEncryptionKeys/alice")));
  await assertFails(getDoc(doc(db("bob"), "userEncryptionKeys/alice")));
  await assertFails(getDocs(collection(db("alice"), "userEncryptionKeys")));
});

test("Group messages: plaintext text and photo/video attachments are available only to members", async () => {
  await seed("groups/plain-group", {
    name: "Plain", createdBy: "alice", members: ["alice", "bob"],
    admins: ["alice"], createdAt: new Date(), updatedAt: new Date(), updatedAtMs: 1
  });
  await assertSucceeds(setDoc(doc(db("alice"), "groups/plain-group/messages/plain-1"), {
    senderId: "alice", senderName: "Alice",
    senderPhotoURL: "https://res.cloudinary.com/example/alice.webp",
    text: "Hello group", createdAt: serverTimestamp(), createdAtMs: 100
  }));
  await assertSucceeds(setDoc(doc(db("bob"), "groups/plain-group/messages/photo-1"), {
    senderId: "bob", senderName: "Bob", senderPhotoURL: "",
    text: "Photo", attachment: {
      type: "image", name: "photo.webp",
      url: "https://res.cloudinary.com/example/photo.webp", publicId: "example/photo"
    },
    createdAt: serverTimestamp(), createdAtMs: 101
  }));
  await assertFails(setDoc(doc(db("carol"), "groups/plain-group/messages/outsider"), {
    senderId: "carol", senderName: "Carol", senderPhotoURL: "",
    text: "I am not a member", createdAt: serverTimestamp(), createdAtMs: 102
  }));
  await assertFails(setDoc(doc(db("alice"), "groups/plain-group/messages/bad-attachment"), {
    senderId: "alice", senderName: "Alice", senderPhotoURL: "",
    text: "", attachment: {
      type: "audio", name: "song.mp3",
      url: "https://res.cloudinary.com/example/song.mp3", publicId: "example/song"
    },
    createdAt: serverTimestamp(), createdAtMs: 103
  }));
  await assertFails(setDoc(doc(db("alice"), "groups/plain-group/messages/encrypted-new"), {
    senderId: "alice", senderName: "Alice", senderPhotoURL: "",
    text: "", e2ee: { version: 1 }, createdAt: serverTimestamp(), createdAtMs: 104
  }));
});

test("Uran views: each playback creates an immutable event owned by the signed-in viewer", async () => {
  const view = {
    uid: "alice", displayName: "Alice", photoURL: "", viewedAt: serverTimestamp()
  };
  const firstEvent = doc(db("alice"), "uranShorts/video-1/views/play-1");
  const secondEvent = doc(db("alice"), "uranShorts/video-1/views/play-2");
  await assertSucceeds(setDoc(firstEvent, view));
  await assertSucceeds(setDoc(secondEvent, view));
  await assertSucceeds(getDocs(collection(db("bob"), "uranShorts/video-1/views")));
  await assertFails(updateDoc(firstEvent, { viewedAt: serverTimestamp() }));
  await assertFails(deleteDoc(firstEvent));
  await assertFails(setDoc(doc(db("bob"), "uranShorts/video-1/views/bob-forged"), view));
  await assertFails(setDoc(doc(db("alice"), "uranShorts/video-1/views/extra-fields"), {
    ...view, extra: true
  }));
  await assertFails(setDoc(doc(db("alice"), "uranShorts/video-1/views/wrong-owner"), {
    ...view, uid: "bob"
  }));
});

test("Uran views: legacy per-viewer records remain readable and owner-updatable", async () => {
  const legacy = doc(db("alice"), "uranShorts/video-1/views/alice");
  await assertSucceeds(setDoc(legacy, {
    uid: "alice", displayName: "Alice", photoURL: "", viewedAt: serverTimestamp()
  }));
  await assertSucceeds(updateDoc(legacy, { viewedAt: serverTimestamp() }));
  await assertFails(updateDoc(doc(db("bob"), "uranShorts/video-1/views/alice"), {
    viewedAt: serverTimestamp()
  }));
});

test("publicProfiles: only migrated profiles are visible to other signed-in users", async () => {
  await seed("publicProfiles/alice", { uid: "alice", displayName: "Alice" });
  await seed("publicProfiles/carol", { uid: "carol", displayName: "Carol", profileSchemaVersion: 2 });

  await assertSucceeds(getDoc(doc(db("alice"), "publicProfiles/alice")));
  await assertFails(getDoc(doc(db("bob"), "publicProfiles/alice")));
  await assertSucceeds(getDoc(doc(db("bob"), "publicProfiles/carol")));
  await assertFails(getDoc(doc(anon(), "publicProfiles/carol")));

  const visible = await getDocs(query(
    collection(db("bob"), "publicProfiles"),
    where("profileSchemaVersion", "==", 2)
  ));
  assert.deepEqual(visible.docs.map(item => item.id), ["carol"]);
  await assertFails(getDocs(collection(db("bob"), "publicProfiles")));

  await assertSucceeds(updateDoc(doc(db("alice"), "publicProfiles/alice"), { displayName: "Alice A" }));
  await assertFails(updateDoc(doc(db("bob"), "publicProfiles/alice"), { displayName: "Mallory" }));
});

test("publicProfiles: owner can atomically remove legacy activity fields after migration", async () => {
  await seed("publicProfiles/alice", {
    uid: "alice",
    displayName: "Alice",
    bio: "Hello",
    photoURL: "https://example.test/alice.webp",
    activeStories: [{ id: "story-1" }],
    lastStoryAtMs: 10,
    presenceOnline: true,
    presenceAtMs: 11,
    lastSeenAtMs: 9,
    typingToUid: "bob",
    typingAtMs: 12,
    liveSession: { isLive: true },
    messageReactions: { "message-1": { emoji: "❤️", createdAtMs: 13 } }
  });
  const profileRef = doc(db("alice"), "publicProfiles/alice");
  const patch = { profileSchemaVersion: 2 };
  for (const field of [
    "activeStories", "lastStoryAtMs", "presenceOnline", "presenceAtMs",
    "lastSeenAtMs", "typingToUid", "typingAtMs", "liveSession", "messageReactions"
  ]) patch[field] = deleteField();
  await assertSucceeds(updateDoc(profileRef, patch));

  const visible = await getDoc(doc(db("bob"), "publicProfiles/alice"));
  const data = visible.data();
  assert.equal(data.profileSchemaVersion, 2);
  assert.equal(data.displayName, "Alice");
  for (const field of [
    "activeStories", "lastStoryAtMs", "presenceOnline", "presenceAtMs",
    "lastSeenAtMs", "typingToUid", "typingAtMs", "liveSession", "messageReactions"
  ]) assert.equal(Object.prototype.hasOwnProperty.call(data, field), false);

  await assertFails(updateDoc(profileRef, { activeStories: [{ id: "reintroduced" }] }));
});

for (const collectionName of ["userStories", "userPresence", "userLiveStatus"]) {
  test(collectionName + ": signed-in read and owner-only writes", async () => {
    await seed(collectionName + "/alice", { uid: "alice", marker: true });
    await assertSucceeds(getDoc(doc(db("bob"), collectionName, "alice")));
    await assertFails(setDoc(doc(db("bob"), collectionName, "bob"), { uid: "alice" }));
    await assertSucceeds(setDoc(doc(db("alice"), collectionName, "alice"), { uid: "alice", marker: false }));
    await assertFails(deleteDoc(doc(db("bob"), collectionName, "alice")));
  });
}

test("userTyping: owner and intended recipient can get; unrelated user and list are denied", async () => {
  await seed("userTyping/alice", { uid: "alice", typingToUid: "bob", typingAtMs: 123 });
  await assertSucceeds(getDoc(doc(db("alice"), "userTyping/alice")));
  await assertSucceeds(getDoc(doc(db("bob"), "userTyping/alice")));
  await assertFails(getDoc(doc(db("carol"), "userTyping/alice")));
  await assertSucceeds(getDoc(doc(db("bob"), "userTyping/missing")));
  await assertFails(getDocs(collection(db("bob"), "userTyping")));
  await assertFails(setDoc(doc(db("bob"), "userTyping/alice"), { uid: "alice", typingToUid: "bob" }));
  await assertSucceeds(setDoc(doc(db("alice"), "userTyping/alice"), { uid: "alice", typingToUid: "bob", typingAtMs: 124 }));
});

test("messageReactions: signed-in read and owner-only create/update/delete", async () => {
  await assertSucceeds(setDoc(doc(db("alice"), "messageReactions/alice_msg1"), {
    uid: "alice", messageId: "msg1", emoji: "❤️", createdAtMs: 10
  }));
  await assertSucceeds(getDoc(doc(db("bob"), "messageReactions/alice_msg1")));
  await assertFails(setDoc(doc(db("alice"), "messageReactions/alice_duplicate"), {
    uid: "alice", messageId: "msg1", emoji: "😂", createdAtMs: 12
  }));
  await assertFails(setDoc(doc(db("alice"), "messageReactions/alice_badEmoji"), {
    uid: "alice", messageId: "badEmoji", emoji: "TOO-LONG-EMOJI", createdAtMs: 11
  }));
  await assertFails(setDoc(doc(db("alice"), "messageReactions/alice_extra"), {
    uid: "alice", messageId: "extra", emoji: "❤️", createdAtMs: 11, extra: true
  }));
  await assertFails(updateDoc(doc(db("bob"), "messageReactions/alice_msg1"), { emoji: "😂" }));
  await assertSucceeds(updateDoc(doc(db("alice"), "messageReactions/alice_msg1"), { emoji: "😂" }));
  await assertFails(setDoc(doc(db("bob"), "messageReactions/bob_msg2"), {
    uid: "alice", messageId: "msg2", emoji: "❤️", createdAtMs: 10
  }));
  await assertSucceeds(deleteDoc(doc(db("alice"), "messageReactions/alice_msg1")));
});

test("publicProfileMigrations: private owner marker; no list or delete", async () => {
  await assertSucceeds(setDoc(doc(db("alice"), "publicProfileMigrations/alice"), { uid: "alice", status: "complete" }));
  await assertSucceeds(getDoc(doc(db("alice"), "publicProfileMigrations/alice")));
  await assertFails(getDoc(doc(db("bob"), "publicProfileMigrations/alice")));
  await assertFails(getDocs(collection(db("alice"), "publicProfileMigrations")));
  await assertFails(deleteDoc(doc(db("alice"), "publicProfileMigrations/alice")));
  await assertFails(setDoc(doc(db("bob"), "publicProfileMigrations/bob"), { uid: "alice", status: "complete" }));
});

test("storyInteractions: accepts a story in separated userStories", async () => {
  await seed("userStories/story-owner", {
    uid: "story-owner",
    activeStories: [{ id: "story-1", expiresAt: Date.now() + 60000 }]
  });
  const interaction = {
    ownerUid: "story-owner", storyId: "story-1", viewerUid: "viewer",
    viewerName: "Viewer", viewerPhotoURL: "", viewedAtMs: Date.now(),
    liked: false, reaction: ""
  };
  await assertSucceeds(setDoc(doc(db("viewer"), "storyInteractions/story-owner_story-1_viewer"), interaction));
});

test("storyInteractions: legacy publicProfiles story fallback remains available", async () => {
  await seed("publicProfiles/story-owner", {
    uid: "story-owner", displayName: "Owner",
    activeStories: [{ id: "legacy-story", expiresAt: Date.now() + 60000 }]
  });
  const interaction = {
    ownerUid: "story-owner", storyId: "legacy-story", viewerUid: "viewer",
    viewerName: "Viewer", viewerPhotoURL: "", viewedAtMs: Date.now(),
    liked: false, reaction: ""
  };
  await assertSucceeds(setDoc(doc(db("viewer"), "storyInteractions/story-owner_legacy-story_viewer"), interaction));
});

test("personal messages: receiver can only mark read; sender retains edit/delete", async () => {
  await seed("messages/message-1", {
    senderId: "alice", receiverId: "bob", text: "hello", read: false, edited: false
  });
  await assertSucceeds(updateDoc(doc(db("bob"), "messages/message-1"), { read: true }));
  await assertFails(updateDoc(doc(db("bob"), "messages/message-1"), { text: "changed by receiver" }));
  await assertFails(updateDoc(doc(db("bob"), "messages/message-1"), { read: false }));
  await assertFails(updateDoc(doc(db("carol"), "messages/message-1"), { read: true }));
  await assertFails(deleteDoc(doc(db("bob"), "messages/message-1")));
  await assertSucceeds(updateDoc(doc(db("alice"), "messages/message-1"), { text: "edited", edited: true }));
  await assertSucceeds(deleteDoc(doc(db("alice"), "messages/message-1")));
});

test("personal messages: receiver can mark a legacy message read when read field is absent", async () => {
  await seed("messages/legacy-message", {
    senderId: "alice", receiverId: "bob", text: "older message"
  });
  await assertSucceeds(updateDoc(doc(db("bob"), "messages/legacy-message"), { read: true }));
});

test("Group Chat: member-only group/message access and sender-only deletion", async () => {
  await seed("groups/group-1", {
    name: "Test", createdBy: "alice", members: ["alice", "bob"], admins: ["alice"],
    createdAt: new Date(), updatedAt: new Date(), updatedAtMs: 1
  });
  await seed("groups/group-1/messages/msg-1", {
    senderId: "alice", senderName: "Alice", text: "hello", createdAt: new Date()
  });
  await assertSucceeds(getDoc(doc(db("bob"), "groups/group-1")));
  await assertFails(getDoc(doc(db("carol"), "groups/group-1")));
  const memberQuery = query(collection(db("bob"), "groups"), where("members", "array-contains", "bob"));
  await assertSucceeds(getDocs(memberQuery));
  await assertSucceeds(getDoc(doc(db("bob"), "groups/group-1/messages/msg-1")));
  await assertFails(getDoc(doc(db("carol"), "groups/group-1/messages/msg-1")));
  await assertFails(deleteDoc(doc(db("bob"), "groups/group-1/messages/msg-1")));
  await assertSucceeds(deleteDoc(doc(db("alice"), "groups/group-1/messages/msg-1")));
});


test("Group discovery and join requests: metadata is public, requests are private, creator acceptance adds the member atomically", async () => {
  await seed("groups/group-join-1", {
    name: "Study Circle", createdBy: "alice", members: ["alice"], admins: ["alice"],
    createdAt: new Date(), updatedAt: new Date(), updatedAtMs: 1
  });
  await assertSucceeds(setDoc(doc(db("alice"), "publicGroupDirectory/group-join-1"), {
    groupId: "group-join-1", name: "Study Circle", creatorUid: "alice",
    photoURL: "", createdAt: serverTimestamp(), updatedAtMs: 1
  }));
  await assertSucceeds(getDocs(collection(db("bob"), "publicGroupDirectory")));
  await assertFails(setDoc(doc(db("bob"), "publicGroupDirectory/forged-group"), {
    groupId: "forged-group", name: "Fake", creatorUid: "bob",
    photoURL: "", createdAt: serverTimestamp(), updatedAtMs: 1
  }));

  const requestId = "join_group-join-1_bob";
  const requestData = {
    groupId: "group-join-1", groupName: "Study Circle", creatorUid: "alice",
    requesterUid: "bob", requesterName: "Bob", requesterPhotoURL: "",
    status: "pending", createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
    createdAtMs: 1, updatedAtMs: 1
  };
  await assertSucceeds(setDoc(doc(db("bob"), "groupJoinRequests/" + requestId), requestData));
  await assertSucceeds(getDoc(doc(db("alice"), "groupJoinRequests/" + requestId)));
  await assertSucceeds(getDoc(doc(db("bob"), "groupJoinRequests/" + requestId)));
  await assertFails(getDoc(doc(db("carol"), "groupJoinRequests/" + requestId)));

  const aliceDb = db("alice");
  const batch = writeBatch(aliceDb);
  batch.update(doc(aliceDb, "groups/group-join-1"), {
    members: ["alice", "bob"], updatedAt: serverTimestamp(), updatedAtMs: 2
  });
  batch.update(doc(aliceDb, "groupJoinRequests/" + requestId), {
    status: "accepted", updatedAt: serverTimestamp(), updatedAtMs: 2
  });
  await assertSucceeds(batch.commit());
  await assertSucceeds(getDoc(doc(db("bob"), "groups/group-join-1")));
});

test("Indian Racing: only the two room players can read race state; each player writes only their own record", async () => {
  await assertSucceeds(setDoc(doc(db("alice"), "games/race-1"), {
    type: "racing", status: "waiting", createdBy: "alice",
    players: [{ uid: "alice", name: "Alice" }],
    state: { track: "city", finishDistance: 1500 }
  }));

  await assertSucceeds(updateDoc(doc(db("bob"), "games/race-1"), {
    players: [{ uid: "alice", name: "Alice" }, { uid: "bob", name: "Bob" }],
    status: "playing"
  }));

  const aliceState = {
    uid: "alice", name: "Alice", distance: 120, lane: -0.5,
    speed: 110, finished: false, updatedAtMs: 1000
  };
  const bobState = {
    uid: "bob", name: "Bob", distance: 100, lane: 0.5,
    speed: 95, finished: false, updatedAtMs: 1001
  };
  await assertSucceeds(setDoc(doc(db("alice"), "games/race-1/racePlayers/alice"), aliceState));
  await assertSucceeds(setDoc(doc(db("bob"), "games/race-1/racePlayers/bob"), bobState));
  await assertSucceeds(getDoc(doc(db("bob"), "games/race-1/racePlayers/alice")));
  await assertSucceeds(getDoc(doc(db("alice"), "games/race-1/racePlayers/bob")));
  await assertFails(getDoc(doc(db("carol"), "games/race-1/racePlayers/alice")));
  await assertFails(setDoc(doc(db("carol"), "games/race-1/racePlayers/carol"), {
    ...aliceState, uid: "carol"
  }));
  await assertFails(updateDoc(doc(db("bob"), "games/race-1/racePlayers/alice"), { distance: 999 }));
  await assertSucceeds(updateDoc(doc(db("alice"), "games/race-1/racePlayers/alice"), { distance: 140, updatedAtMs: 2000 }));
  await assertFails(updateDoc(doc(db("alice"), "games/race-1/racePlayers/alice"), { speed: 999 }));
});


test("Chat Requests: direct messages are blocked until the recipient accepts", async () => {
  await seed("publicProfiles/bob", { uid: "bob", displayName: "Bob" });
  const requestId = "request_alice_bob";
  await assertSucceeds(setDoc(doc(db("alice"), "chatRequests/" + requestId), {
    senderUid: "alice", recipientUid: "bob", senderName: "Alice", recipientName: "Bob",
    senderPhotoURL: "https://res.cloudinary.com/example/alice.webp",
    recipientPhotoURL: "https://res.cloudinary.com/example/bob.webp",
    status: "pending", declineCount: 0, createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
    createdAtMs: 1, updatedAtMs: 1
  }));

  await assertFails(setDoc(doc(db("alice"), "messages/before-accept"), {
    senderId: "alice", receiverId: "bob", text: "hello"
  }));
  await assertFails(setDoc(doc(db("bob"), "messages/before-accept-reverse"), {
    senderId: "bob", receiverId: "alice", text: "hello"
  }));
  await assertFails(setDoc(doc(db("alice"), "calls/call-before-accept"), {
    callerId: "alice", calleeId: "bob", callType: "audio", status: "preparing", createdAtMs: 1
  }));
  await assertFails(getDoc(doc(db("carol"), "chatRequests/" + requestId)));

  const bobDb = db("bob");
  const batch = writeBatch(bobDb);
  batch.update(doc(bobDb, "chatRequests/" + requestId), {
    status: "accepted", acceptedAt: serverTimestamp(), updatedAt: serverTimestamp()
  });
  batch.set(doc(bobDb, "chatConnections/" + requestId), {
    requestId, senderUid: "alice", recipientUid: "bob",
    participants: ["alice", "bob"], status: "accepted",
    source: "request", createdAt: serverTimestamp()
  });
  await assertSucceeds(batch.commit());

  await assertSucceeds(setDoc(doc(db("alice"), "messages/after-accept"), {
    senderId: "alice", receiverId: "bob", text: "Now we can chat"
  }));
  await assertSucceeds(setDoc(doc(db("bob"), "messages/after-accept-reply"), {
    senderId: "bob", receiverId: "alice", text: "Reply"
  }));
  await assertFails(setDoc(doc(db("alice"), "messages/new-encrypted-message-blocked"), {
    senderId: "alice", receiverId: "bob", text: "", e2ee: { version: 1 }
  }));
  await assertSucceeds(setDoc(doc(db("alice"), "calls/call-after-accept"), {
    callerId: "alice", calleeId: "bob", callType: "audio", status: "preparing", createdAtMs: 2
  }));
});

test("Chat Requests: sender may retry twice, but the third decline blocks future requests", async () => {
  await seed("publicProfiles/bob", { uid: "bob", displayName: "Bob" });
  const requestId = "request_alice_bob";
  const requestRef = doc(db("alice"), "chatRequests/" + requestId);
  await assertSucceeds(setDoc(requestRef, {
    senderUid: "alice", recipientUid: "bob", senderName: "Alice", recipientName: "Bob",
    senderPhotoURL: "https://res.cloudinary.com/example/alice.webp",
    recipientPhotoURL: "https://res.cloudinary.com/example/bob.webp",
    status: "pending", declineCount: 0, createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
    createdAtMs: 1, updatedAtMs: 1
  }));

  for (let count = 1; count <= 3; count++) {
    await assertSucceeds(updateDoc(doc(db("bob"), "chatRequests/" + requestId), {
      status: "declined", declineCount: count, updatedAt: serverTimestamp()
    }));
    if (count < 3) {
      await assertSucceeds(updateDoc(requestRef, {
        status: "pending", updatedAt: serverTimestamp()
      }));
    }
  }

  await assertFails(updateDoc(requestRef, {
    status: "pending", updatedAt: serverTimestamp()
  }));
  await assertFails(updateDoc(doc(db("bob"), "chatRequests/" + requestId), {
    status: "declined", declineCount: 4, updatedAt: serverTimestamp()
  }));
});

test("Legacy encrypted personal messages can be converted to plaintext by their sender", async () => {
  await seed("messages/legacy-encrypted", {
    senderId: "alice", receiverId: "bob", text: "",
    e2ee: { version: 1 }, edited: false, read: false
  });
  await assertSucceeds(updateDoc(doc(db("alice"), "messages/legacy-encrypted"), {
    text: "Edited on the old chat",
    e2ee: deleteField(),
    edited: true
  }));
  await assertSucceeds(getDoc(doc(db("bob"), "messages/legacy-encrypted")));
  await assertFails(updateDoc(doc(db("bob"), "messages/legacy-encrypted"), {
    text: "Forged edit", e2ee: deleteField(), edited: true
  }));
});

test("Chat Connections: a real legacy message can preserve an old conversation", async () => {
  await seed("messages/old-chat-message", {
    senderId: "alice", receiverId: "bob", text: "Old conversation", edited: false
  });
  await assertSucceeds(setDoc(doc(db("alice"), "chatConnections/legacy_alice_bob"), {
    participants: ["alice", "bob"], status: "accepted", source: "legacy",
    legacyMessageId: "old-chat-message", createdAt: serverTimestamp()
  }));
  await assertSucceeds(setDoc(doc(db("bob"), "messages/new-chat-message"), {
    senderId: "bob", receiverId: "alice", text: "Old chat continues"
  }));
});

test("Chat Connections: legacy migration cannot invent an old conversation", async () => {
  await seed("messages/other-users-message", {
    senderId: "bob", receiverId: "carol", text: "Not Alice's conversation"
  });
  await assertFails(setDoc(doc(db("alice"), "chatConnections/legacy_alice_bob"), {
    participants: ["alice", "bob"], status: "accepted", source: "legacy",
    legacyMessageId: "other-users-message", createdAt: serverTimestamp()
  }));
  await assertFails(setDoc(doc(db("alice"), "chatConnections/legacy_alice_carol"), {
    participants: ["alice", "carol"], status: "accepted", source: "legacy",
    legacyMessageId: "missing-message", createdAt: serverTimestamp()
  }));
});

test("Friend Requests remain supported but do not grant chat access", async () => {
  await assertSucceeds(setDoc(doc(db("alice"), "messages/friend-request"), {
    senderId: "alice", receiverId: "bob", senderName: "Alice",
    friendRequestType: "request", friendRequestSenderName: "Alice",
    friendRequestTargetName: "Bob", text: "INDIAN_FRIEND_REQUEST_V1:{}"
  }));
  await assertFails(setDoc(doc(db("alice"), "messages/normal-before-chat"), {
    senderId: "alice", receiverId: "bob", text: "A normal message"
  }));
});

test("Help acceptance system messages remain available only for the accepted helper", async () => {
  await seed("helpRequests/help-1", {
    uid: "alice", acceptedHelperUid: "bob", acceptedOfferId: "offer-1", status: "In Progress"
  });
  await seed("helpOffers/offer-1", {
    requestId: "help-1", requesterUid: "alice", helperUid: "bob", status: "accepted"
  });
  await assertSucceeds(setDoc(doc(db("alice"), "messages/help-system-message"), {
    senderId: "alice", receiverId: "bob", text: "Help Request Accepted",
    systemType: "help_request_accepted", helpRequestId: "help-1"
  }));
  await assertFails(setDoc(doc(db("alice"), "messages/help-system-message-invalid"), {
    senderId: "alice", receiverId: "carol", text: "Help Request Accepted",
    systemType: "help_request_accepted", helpRequestId: "help-1"
  }));
});

test("notifications: owner and allowlisted feature notifications only", async () => {
  const notification = {
    recipientId: "bob",
    actorId: "alice",
    actorName: "Alice",
    actorPhotoURL: "https://res.cloudinary.com/example/alice.webp",
    message: "Alice sent you a chat request.",
    type: "chat_request",
    targetId: "request_alice_bob",
    read: false,
    createdAt: serverTimestamp(),
    createdAtMs: 123
  };
  await assertSucceeds(setDoc(doc(db("alice"), "notifications/chat-request"), notification));
  await assertSucceeds(setDoc(doc(db("alice"), "notifications/group-join-request"), {
    ...notification, type: "group_join_request", targetId: "join_group-1_bob"
  }));
  await assertSucceeds(setDoc(doc(db("alice"), "notifications/friend-request"), {
    ...notification, type: "friend_request", targetId: "friend-request-1"
  }));
  await assertSucceeds(setDoc(doc(db("alice"), "notifications/help-offer"), {
    ...notification, type: "help_offer", targetId: "help-1"
  }));
  await assertSucceeds(setDoc(doc(db("alice"), "notifications/self"), {
    ...notification, recipientId: "alice", type: "general", targetId: null
  }));

  await assertFails(setDoc(doc(db("alice"), "notifications/forged-actor"), {
    ...notification, actorId: "mallory"
  }));
  await assertFails(setDoc(doc(db("alice"), "notifications/arbitrary-remote"), {
    ...notification, type: "admin_alert"
  }));
  await assertFails(setDoc(doc(db("alice"), "notifications/already-read"), {
    ...notification, read: true
  }));
  await assertFails(setDoc(doc(db("alice"), "notifications/extra-field"), {
    ...notification, isAdmin: true
  }));
  await assertFails(setDoc(doc(anon(), "notifications/anonymous"), notification));

  await assertSucceeds(updateDoc(doc(db("bob"), "notifications/chat-request"), { read: true }));
  await assertFails(updateDoc(doc(db("alice"), "notifications/chat-request"), { message: "Tampered" }));
});
