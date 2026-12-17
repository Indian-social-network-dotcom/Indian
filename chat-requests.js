import { getApps } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import { getAuth, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import {
  getFirestore, collection, doc, query, where, onSnapshot, setDoc,
  updateDoc, writeBatch, addDoc, serverTimestamp
} from "https://www.gstatic.com/firebasejs/12.19.0/firebase-firestore.js";

(function () {
  "use strict";

  const apps = getApps();
  if (!apps.length) {
    console.warn("Indian Chat Requests: Firebase app is not ready.");
    return;
  }

  const auth = getAuth(apps[0]);
  const db = getFirestore(apps[0]);
  const byId = id => document.getElementById(id);
  const clean = (value, max = 100) => String(value == null ? "" : value)
    .normalize("NFKC").replace(/[\u0000-\u001F\u007F]/g, "").trim().slice(0, max);

  let currentUser = null;
  let incomingRequests = [];
  let outgoingRequests = [];
  let connectionUnsubscribe = null;
  let requestUnsubscribes = [];
  const acceptedPeers = new Set();
  const migratingPeers = new Set();
  let connectionsReady = false;
  let requestsReady = false;
  let incomingReady = false;
  let outgoingReady = false;

  window.indianChatAcceptedPeerUids = acceptedPeers;
  window.indianCanOpenChat = uid => !!currentUser && acceptedPeers.has(String(uid || ""));

  function setStatus(message) {
    const node = byId("firebaseMessageStatus") || byId("indianChatRequestStatus");
    if (node) node.textContent = String(message || "");
  }

  function requestIdFor(senderUid, recipientUid) {
    return "request_" + senderUid + "_" + recipientUid;
  }

  function legacyConnectionId(firstUid, secondUid) {
    return "legacy_" + firstUid + "_" + secondUid;
  }

  function personForUid(uid) {
    return (window.peopleData || []).find(person => String(person.firebaseUid || "") === String(uid)) || null;
  }

  function nameForUid(uid, fallback) {
    const person = personForUid(uid);
    if (person && person.name) return clean(person.name, 60);
    const profile = (window.indianFirebasePublicProfiles || []).find(item => String(item.uid) === String(uid));
    return clean(profile && profile.displayName || fallback || "Indian User", 60);
  }

  function notifyUser(recipientUid, message, requestId) {
    if (!currentUser || !recipientUid || recipientUid === currentUser.uid) return Promise.resolve();
    return addDoc(collection(db, "notifications"), {
      recipientId: recipientUid,
      actorId: currentUser.uid,
      actorName: displayName(),
      actorPhotoURL: clean(currentUser.photoURL || window.profilePhotoURL || "", 2048),
      message: clean(message, 500),
      type: "chat_request",
      targetId: requestId,
      read: false,
      createdAt: serverTimestamp(),
      createdAtMs: Date.now()
    }).catch(error => console.warn("Chat request notification could not be saved:", error));
  }

  function syncAcceptedRequestPeers() {
    incomingRequests.forEach(item => {
      if (item.status === "accepted" && item.senderUid) acceptedPeers.add(String(item.senderUid));
    });
    outgoingRequests.forEach(item => {
      if (item.status === "accepted" && item.recipientUid) acceptedPeers.add(String(item.recipientUid));
    });
  }

  function refreshAcceptedPeers() {
    window.indianChatAcceptedPeerUids = acceptedPeers;
    if (typeof window.renderConversationList === "function") window.renderConversationList();
    renderRequests();
    refreshRequestButtons();
  }

  function isFriendRequestMessage(data) {
    const text = String(data && data.text || "");
    return !!(data && (data.friendRequestType === "request" || data.friendRequestType === "response" ||
      text.indexOf("INDIAN_FRIEND_REQUEST_V1:") === 0 ||
      text.indexOf("INDIAN_FRIEND_RESPONSE_V1:") === 0));
  }

  async function migrateLegacyMessageData(data) {
    if (!currentUser || !data || !data.id) return;
    if (isFriendRequestMessage(data)) return;
    const senderUid = String(data.senderId || "");
    const recipientUid = String(data.receiverId || "");
    if (!senderUid || !recipientUid || senderUid === recipientUid) return;
    if (senderUid !== currentUser.uid && recipientUid !== currentUser.uid) return;
    const peerUid = senderUid === currentUser.uid ? recipientUid : senderUid;
    if (acceptedPeers.has(peerUid) || migratingPeers.has(peerUid)) return;

    migratingPeers.add(peerUid);
    try {
      const connectionId = legacyConnectionId(currentUser.uid, peerUid);
      // Rules permit this one-time migration only when legacyMessageId points
      // to a real old message shared by these exact two participants.
      await setDoc(doc(db, "chatConnections", connectionId), {
        participants: [currentUser.uid, peerUid],
        status: "accepted",
        source: "legacy",
        legacyMessageId: data.id,
        createdAt: serverTimestamp()
      });
      acceptedPeers.add(peerUid);
      refreshAcceptedPeers();
    } catch (error) {
      // An existing connection or a Rules denial is safe: the connection
      // listener will supply existing accepted access when it is available.
      if (error && error.code !== "permission-denied") {
        console.warn("Legacy chat migration could not be completed:", error);
      }
    } finally {
      migratingPeers.delete(peerUid);
    }
  }

  // Reuse the website's existing recent-message listener instead of adding
  // another full messages collection listener and doubling Firestore reads.
  window.migrateIndianLegacyChatMessage = migrateLegacyMessageData;

  function startConnectionListener(uid) {
    if (connectionUnsubscribe) connectionUnsubscribe();
    connectionUnsubscribe = onSnapshot(
      query(collection(db, "chatConnections"), where("participants", "array-contains", uid)),
      snapshot => {
        const nextPeers = new Set();
        snapshot.docs.forEach(item => {
          const data = item.data() || {};
          if (data.status !== "accepted" || !Array.isArray(data.participants)) return;
          data.participants.forEach(peerUid => {
            if (peerUid && peerUid !== uid) nextPeers.add(String(peerUid));
          });
        });
        acceptedPeers.clear();
        nextPeers.forEach(peerUid => acceptedPeers.add(peerUid));
        connectionsReady = true;
        syncAcceptedRequestPeers();
        refreshAcceptedPeers();
      },
      error => {
        setStatus("Accepted chats could not load: " + clean(error && error.message || error, 180));
      }
    );
  }

  function startRequestListeners(uid) {
    requestUnsubscribes.forEach(unsubscribe => { try { unsubscribe(); } catch (error) {} });
    requestUnsubscribes = [];
    incomingRequests = [];
    outgoingRequests = [];
    incomingReady = false;
    outgoingReady = false;
    requestsReady = false;
    renderRequests();
    refreshRequestButtons();

    const incomingQuery = query(collection(db, "chatRequests"), where("recipientUid", "==", uid));
    const outgoingQuery = query(collection(db, "chatRequests"), where("senderUid", "==", uid));

    requestUnsubscribes.push(onSnapshot(incomingQuery, snapshot => {
      incomingRequests = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }));
      incomingReady = true;
      requestsReady = incomingReady && outgoingReady;
      syncAcceptedRequestPeers();
      renderRequests();
      refreshRequestButtons();
      if (requestsReady) refreshAcceptedPeers();
    }, error => {
      const box = byId("indianIncomingChatRequests");
      if (box) box.textContent = "Chat requests could not load: " + clean(error && error.message || error, 160);
    }));

    requestUnsubscribes.push(onSnapshot(outgoingQuery, snapshot => {
      outgoingRequests = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }));
      outgoingReady = true;
      requestsReady = incomingReady && outgoingReady;
      syncAcceptedRequestPeers();
      renderRequests();
      refreshRequestButtons();
      if (requestsReady) refreshAcceptedPeers();
    }, error => {
      const box = byId("indianOutgoingChatRequests");
      if (box) box.textContent = "Sent requests could not load: " + clean(error && error.message || error, 160);
    }));
  }

  function makeButton(label, handler, ariaLabel) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "action";
    button.textContent = label;
    if (ariaLabel) button.setAttribute("aria-label", ariaLabel);
    button.addEventListener("click", async () => {
      button.disabled = true;
      try {
        await handler();
      } catch (error) {
        setStatus("Chat request action failed: " + clean(error && error.message || error, 180));
      } finally {
        renderRequests();
        refreshRequestButtons();
      }
    });
    return button;
  }

  function renderRequests() {
    const incomingBox = byId("indianIncomingChatRequests");
    const outgoingBox = byId("indianOutgoingChatRequests");
    const countNode = byId("indianChatRequestCount");
    if (!incomingBox || !outgoingBox || !countNode) return;

    incomingBox.replaceChildren();
    outgoingBox.replaceChildren();

    if (!currentUser) {
      incomingBox.textContent = "Sign in to see chat requests.";
      outgoingBox.textContent = "";
      countNode.textContent = "";
      return;
    }

    if (!requestsReady) {
      incomingBox.textContent = "Loading chat requests…";
      countNode.textContent = "";
      return;
    }

    const pending = incomingRequests.filter(item => item.status === "pending");
    countNode.textContent = pending.length ? "(" + pending.length + ")" : "(0)";

    if (!pending.length) {
      const empty = document.createElement("p");
      empty.className = "indian-chat-request-note";
      empty.textContent = "No new chat requests.";
      incomingBox.appendChild(empty);
    } else {
      pending.forEach(request => {
        const row = document.createElement("div");
        row.className = "indian-chat-request-row";
        const name = document.createElement("span");
        name.className = "indian-chat-request-name";
        name.textContent = nameForUid(request.senderUid, request.senderName);
        const note = document.createElement("span");
        note.className = "indian-chat-request-note";
        note.textContent = "wants to start chatting. Declined " + (Number(request.declineCount) || 0) + " of 3 times.";
        row.append(name, note);
        row.appendChild(makeButton("Accept", () => acceptRequest(request), "Accept chat request from " + name.textContent));
        row.appendChild(makeButton("Decline", () => declineRequest(request), "Decline chat request from " + name.textContent));
        incomingBox.appendChild(row);
      });
    }

    const visibleOutgoing = outgoingRequests.filter(item => item.status === "pending" || item.status === "declined");
    if (visibleOutgoing.length) {
      const heading = document.createElement("p");
      heading.className = "indian-chat-request-note";
      heading.textContent = "Sent chat requests";
      outgoingBox.appendChild(heading);
      visibleOutgoing.forEach(request => {
        const row = document.createElement("div");
        row.className = "indian-chat-request-row";
        const name = document.createElement("span");
        name.className = "indian-chat-request-name";
        name.textContent = nameForUid(request.recipientUid, request.recipientName);
        const note = document.createElement("span");
        note.className = "indian-chat-request-note";
        if (request.status === "pending") note.textContent = "Request sent. Waiting for a response.";
        else if ((Number(request.declineCount) || 0) >= 3) note.textContent = "Declined 3 times. You cannot send another request.";
        else note.textContent = "Declined " + (Number(request.declineCount) || 0) + " of 3 times. You may request again from Search.";
        row.append(name, note);
        outgoingBox.appendChild(row);
      });
    }
  }

  async function acceptRequest(request) {
    if (!currentUser || request.recipientUid !== currentUser.uid || request.status !== "pending") {
      throw new Error("This chat request is no longer pending.");
    }
    const batch = writeBatch(db);
    batch.update(doc(db, "chatRequests", request.id), {
      status: "accepted",
      acceptedAt: serverTimestamp(),
      updatedAt: serverTimestamp()
    });
    batch.set(doc(db, "chatConnections", request.id), {
      requestId: request.id,
      senderUid: request.senderUid,
      recipientUid: request.recipientUid,
      participants: [request.senderUid, request.recipientUid],
      status: "accepted",
      source: "request",
      createdAt: serverTimestamp()
    });
    await batch.commit();
    incomingRequests = incomingRequests.map(item => item.id === request.id ? { ...item, status: "accepted" } : item);
    acceptedPeers.add(String(request.senderUid));
    refreshAcceptedPeers();
    await notifyUser(request.senderUid, displayName() + " accepted your chat request.", request.id);
    setStatus("Chat request accepted. Ab aap chatting kar sakte hain.");
  }

  async function declineRequest(request) {
    if (!currentUser || request.recipientUid !== currentUser.uid || request.status !== "pending") {
      throw new Error("This chat request is no longer pending.");
    }
    const nextCount = (Number(request.declineCount) || 0) + 1;
    await updateDoc(doc(db, "chatRequests", request.id), {
      status: "declined",
      declineCount: nextCount,
      updatedAt: serverTimestamp()
    });
    incomingRequests = incomingRequests.map(item => item.id === request.id
      ? { ...item, status: "declined", declineCount: nextCount }
      : item);
    await notifyUser(request.senderUid,
      displayName() + " declined your chat request (" + nextCount + " of 3).", request.id);
    setStatus(nextCount >= 3
      ? "Request declined. Is account se ab dobara Chat Request nahi bheji ja sakti."
      : "Request declined. Sender " + (3 - nextCount) + " baar aur request bhej sakta hai.");
  }

  window.indianGetChatRequestRows = function () {
    if (!currentUser || !requestsReady) return [];
    const incoming = incomingRequests.filter(item => item.status === "pending" && item.recipientUid === currentUser.uid)
      .map(item => ({ ...item, direction: "incoming", personName: nameForUid(item.senderUid, item.senderName),
        personPhotoURL: item.senderPhotoURL || (personForUid(item.senderUid)?.photoURL || ""),
        activityMs: Number(item.updatedAtMs || item.createdAtMs) || 0 }));
    const outgoing = outgoingRequests.filter(item => item.status === "pending" && item.senderUid === currentUser.uid)
      .map(item => ({ ...item, direction: "outgoing", personName: nameForUid(item.recipientUid, item.recipientName),
        personPhotoURL: item.recipientPhotoURL || (personForUid(item.recipientUid)?.photoURL || ""),
        activityMs: Number(item.updatedAtMs || item.createdAtMs) || 0 }));
    return incoming.concat(outgoing);
  };
  window.indianAcceptChatRequest = acceptRequest;
  window.indianDeclineChatRequest = declineRequest;

  window.openIndianChatRequestReview = function (request) {
    if (!request || request.direction !== "incoming" || request.recipientUid !== currentUser?.uid) return;
    const old = byId("indianChatRequestReviewDialog");
    if (old) old.remove();
    const overlay = document.createElement("div");
    overlay.id = "indianChatRequestReviewDialog";
    overlay.setAttribute("role", "dialog");
    overlay.setAttribute("aria-modal", "true");
    overlay.setAttribute("aria-label", "Chat request from " + nameForUid(request.senderUid, request.senderName));
    overlay.style.cssText = "position:fixed;inset:0;z-index:99999;background:rgba(0,0,0,.82);display:flex;align-items:center;justify-content:center;padding:18px;box-sizing:border-box;";
    const panel = document.createElement("section");
    panel.className = "conversationCard";
    panel.style.cssText = "width:min(420px,100%);background:#fff;color:#111;padding:18px;border-radius:14px;";
    const heading = document.createElement("h2");
    heading.textContent = "Chat Request";
    const identity = document.createElement("div");
    identity.className = "conversationHeader";
    const avatar = document.createElement("div");
    avatar.className = "personAvatar";
    const photo = request.personPhotoURL || request.senderPhotoURL || personForUid(request.senderUid)?.photoURL || "";
    if (photo) {
      const image = document.createElement("img");
      image.src = photo; image.alt = nameForUid(request.senderUid, request.senderName) + " profile photo";
      avatar.appendChild(image);
      avatar.setAttribute("role", "button"); avatar.tabIndex = 0;
      avatar.addEventListener("click", () => window.openIndianPhoto?.(photo, image.alt));
      avatar.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(photo, image.alt); } });
    } else avatar.textContent = "👤";
    const name = document.createElement("strong");
    name.textContent = nameForUid(request.senderUid, request.senderName);
    identity.append(avatar, name);
    const accept = document.createElement("button");
    accept.type = "button"; accept.className = "action"; accept.textContent = "Accept";
    accept.addEventListener("click", async () => {
      accept.disabled = true;
      try { await acceptRequest(request); overlay.remove(); if (typeof window.renderConversationList === "function") window.renderConversationList(); }
      catch (error) { setStatus("Accept nahi hua: " + clean(error?.message || error, 180)); accept.disabled = false; }
    });
    const decline = document.createElement("button");
    decline.type = "button"; decline.className = "action"; decline.textContent = "Decline";
    decline.addEventListener("click", async () => {
      decline.disabled = true;
      try { await declineRequest(request); overlay.remove(); if (typeof window.renderConversationList === "function") window.renderConversationList(); }
      catch (error) { setStatus("Decline nahi hua: " + clean(error?.message || error, 180)); decline.disabled = false; }
    });
    const close = document.createElement("button");
    close.type = "button"; close.className = "action"; close.textContent = "Close";
    close.addEventListener("click", () => overlay.remove());
    panel.append(heading, identity, accept, decline, close);
    overlay.appendChild(panel);
    overlay.addEventListener("click", event => { if (event.target === overlay) overlay.remove(); });
    document.body.appendChild(overlay);
    close.focus();
  };

  function displayName() {
    return clean(window.profileName || currentUser && currentUser.displayName || "Indian User", 60) || "Indian User";
  }

  function stateFor(targetUid) {
    if (!currentUser || !targetUid || targetUid === currentUser.uid) {
      return { label: "Unavailable", disabled: true, state: "unavailable" };
    }
    if (!connectionsReady || !requestsReady) {
      return { label: "Loading Requests…", disabled: true, state: "loading" };
    }
    if (acceptedPeers.has(targetUid)) return { label: "Open Chat", disabled: false, state: "accepted" };
    const incoming = incomingRequests.find(item => item.senderUid === targetUid && item.status === "pending");
    if (incoming) return { label: "Review in Messages", disabled: true, state: "incoming" };
    const outgoing = outgoingRequests.find(item => item.recipientUid === targetUid);
    if (outgoing && outgoing.status === "accepted") return { label: "Open Chat", disabled: false, state: "accepted" };
    if (outgoing && outgoing.status === "pending") return { label: "Request Sent", disabled: true, state: "pending" };
    if (outgoing && (Number(outgoing.declineCount) || 0) >= 3) return { label: "Blocked After 3 Declines", disabled: true, state: "blocked" };
    if (outgoing && outgoing.status === "declined") return { label: "Send Chat Request Again", disabled: false, state: "retry" };
    return { label: "Send Chat Request", disabled: false, state: "new" };
  }

  async function sendChatRequest(person) {
    if (!currentUser) throw new Error("Sign in to send a Chat Request.");
    const targetUid = String(person && person.firebaseUid || "");
    if (!targetUid || targetUid === currentUser.uid) throw new Error("Choose another registered Indian user.");
    const state = stateFor(targetUid);
    if (state.state === "accepted") {
      const target = personForUid(targetUid);
      if (target && typeof window.openConversation === "function") window.openConversation(target.id);
      return;
    }
    if (state.state === "incoming") {
      setStatus("Is user ki request Messages section mein aayi hui hai. Wahan Accept karein.");
      return;
    }
    if (state.state === "pending") return;
    if (state.state === "blocked") throw new Error("Is user ne aapki request 3 baar decline kar di hai. Ab request nahi bhej sakte.");

    const id = requestIdFor(currentUser.uid, targetUid);
    const old = outgoingRequests.find(item => item.id === id);
    if (old && old.status === "declined") {
      await updateDoc(doc(db, "chatRequests", id), {
        status: "pending",
        updatedAt: serverTimestamp(),
        updatedAtMs: Date.now()
      });
      outgoingRequests = outgoingRequests.map(item => item.id === id ? { ...item, status: "pending", updatedAtMs: Date.now() } : item);
    } else {
      await setDoc(doc(db, "chatRequests", id), {
        senderUid: currentUser.uid,
        recipientUid: targetUid,
        senderName: displayName(),
        recipientName: clean(person.name || "Indian User", 60),
        senderPhotoURL: clean(currentUser.photoURL || window.profilePhotoURL || "", 2048),
        recipientPhotoURL: clean(person.photoURL || "", 2048),
        status: "pending",
        declineCount: 0,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
        createdAtMs: Date.now(),
        updatedAtMs: Date.now()
      });
      outgoingRequests.push({
        id, senderUid: currentUser.uid, recipientUid: targetUid,
        senderName: displayName(), recipientName: clean(person.name || "Indian User", 60),
        senderPhotoURL: clean(currentUser.photoURL || window.profilePhotoURL || "", 2048),
        recipientPhotoURL: clean(person.photoURL || "", 2048),
        status: "pending", declineCount: 0, createdAtMs: Date.now(), updatedAtMs: Date.now()
      });
    }
    await notifyUser(targetUid, displayName() + " sent you a Chat Request.", id);
    setStatus("Chat Request bhej di gayi hai. Ab doosre user ke Accept karne ka intezar karein.");
  }

  function refreshRequestButtons() {
    document.querySelectorAll(".indianChatRequestButton").forEach(button => {
      const targetUid = String(button.dataset.targetUid || "");
      const state = stateFor(targetUid);
      button.textContent = state.label;
      button.disabled = !!state.disabled;
      button.setAttribute("aria-label", state.label + (button.dataset.targetName ? " for " + button.dataset.targetName : ""));
    });
  }

  window.createIndianChatRequestButton = function (person) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "action searchButton indianChatRequestButton";
    button.dataset.targetUid = String(person && person.firebaseUid || "");
    button.dataset.targetName = clean(person && person.name || "Indian User", 60);
    const initialState = stateFor(String(person && person.firebaseUid || ""));
    button.textContent = initialState.label;
    button.disabled = !!initialState.disabled;
    button.setAttribute("aria-label", initialState.label + " for " + button.dataset.targetName);
    button.addEventListener("click", async () => {
      button.disabled = true;
      try {
        const state = stateFor(String(person.firebaseUid || ""));
        if (state.state === "accepted") {
          window.openConversation(person.id);
        } else {
          await sendChatRequest(person);
        }
      } catch (error) {
        setStatus("Chat Request nahi bheji gayi: " + clean(error && error.message || error, 180));
      } finally {
        refreshRequestButtons();
        renderRequests();
      }
    });
    refreshRequestButtons();
    return button;
  };

  function renderSearchUsers() {
    const input = byId("conversationSearchBox");
    const results = byId("messageUserResults");
    if (!input || !results) return;
    const term = clean(input.value, 80).toLowerCase();
    results.replaceChildren();
    results.hidden = !term;
    if (!term) return;
    const profiles = (window.indianFirebasePublicProfiles || []).filter(profile =>
      profile && profile.uid && profile.uid !== currentUser?.uid &&
      (clean(profile.displayName, 60) + " " + clean(profile.bio, 300)).toLowerCase().includes(term)
    ).slice(0, 20);

    const heading = document.createElement("h3");
    heading.textContent = "Registered users";
    results.appendChild(heading);

    if (!profiles.length) {
      const empty = document.createElement("p");
      empty.textContent = "Koi registered user nahi mila. Thodi der baad dobara search karein.";
      results.appendChild(empty);
      return;
    }

    profiles.forEach(profile => {
      const person = personForUid(profile.uid) || {
        id: profile.uid,
        firebaseUid: profile.uid,
        name: clean(profile.displayName || "Indian User", 60),
        bio: clean(profile.bio || "", 300),
        photoURL: clean(profile.photoURL || "", 2048)
      };
      const row = document.createElement("div");
      row.className = "conversationCard";
      const name = document.createElement("strong");
      name.textContent = clean(profile.displayName || "Indian User", 60);
      const bio = document.createElement("p");
      bio.textContent = clean(profile.bio || "", 180);
      row.append(name, bio, window.createIndianChatRequestButton(person));
      results.appendChild(row);
    });
  }

  window.searchRegisteredUsersForMessages = renderSearchUsers;

  onAuthStateChanged(auth, user => {
    currentUser = user || null;
    acceptedPeers.clear();
    incomingRequests = [];
    outgoingRequests = [];
    connectionsReady = false;
    requestsReady = false;
    incomingReady = false;
    outgoingReady = false;
    requestUnsubscribes.forEach(unsubscribe => { try { unsubscribe(); } catch (error) {} });
    requestUnsubscribes = [];
    if (connectionUnsubscribe) connectionUnsubscribe();
    connectionUnsubscribe = null;
    window.indianChatAcceptedPeerUids = acceptedPeers;
    if (!currentUser) {
      renderRequests();
      refreshRequestButtons();
      if (typeof window.renderConversationList === "function") window.renderConversationList();
      return;
    }
    startConnectionListener(currentUser.uid);
    startRequestListeners(currentUser.uid);
    if (typeof window.refreshIndianRecentMessagePreviews === "function") {
      window.refreshIndianRecentMessagePreviews();
    }
    renderRequests();
    refreshRequestButtons();
  });

  document.addEventListener("DOMContentLoaded", () => {
    renderRequests();
    refreshRequestButtons();
  });
})();
