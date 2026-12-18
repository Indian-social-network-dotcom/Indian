/* Indian Group Chat — unified with the Personal Chats list; private text groups only. */
import { getApps } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import { getAuth, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import {
  getFirestore, collection, doc, addDoc, updateDoc, query, where,
  onSnapshot, getDoc, getDocs, orderBy, limit, startAfter, serverTimestamp, arrayUnion, setDoc, writeBatch
} from "https://www.gstatic.com/firebasejs/12.19.0/firebase-firestore.js";

(function () {
  "use strict";
  const apps = getApps();
  if (!apps.length) {
    console.warn("Indian Group Chat: Firebase app is not ready.");
    return;
  }

  const auth = getAuth(apps[0]);
  const db = getFirestore(apps[0]);
  let currentUser = null;
  let groupsUnsubscribe = null;
  let messagesUnsubscribe = null;
  let activeGroupId = "";
  let activeGroup = null;
  let groupCache = [];
  const groupMessageUnsubs = new Map();
  const groupAttachmentUrls = new Map();
  const publicDirectorySynced = new Set();
  let groupMode = false;
  let groupMessageRows = [];
  let groupMessageSearch = "";
  let activeGroupPaging = null;
  const GROUP_MESSAGE_PAGE_SIZE = 20;
  let incomingGroupJoinRequests = [];
  let outgoingGroupJoinRequests = [];
  let activeGroupJoinRequests = [];
  let incomingGroupJoinReady = false;
  let outgoingGroupJoinReady = false;
  let groupJoinRequestsReady = false;
  let groupJoinUnsubscribes = [];
  let activeGroupJoinUnsubscribe = null;
  let originalRenderConversationList = null;
  let originalOpenConversation = null;

  const el = id => document.getElementById(id);
  const safe = (value, max = 2000) => String(value == null ? "" : value)
    .normalize("NFKC").replace(/[\u0000-\u001F\u007F]/g, "").trim().slice(0, max);
  const setStatus = message => {
    const node = el("indianGroupStatus");
    if (node) node.textContent = message || "";
  };
  const displayName = () => safe(window.profileName || currentUser?.displayName || "Indian User", 60);
  const currentPhoto = () => safe(currentUser?.photoURL || window.profilePhotoURL || "", 2048);
  const groupRequestId = (groupId, uid) => "join_" + groupId + "_" + uid;

  async function syncPublicGroupDirectory(group) {
    if (!currentUser || !group || group.createdBy !== currentUser.uid || publicDirectorySynced.has(group.id)) return;
    const directoryRef = doc(db, "publicGroupDirectory", group.id);
    try {
      const existing = await getDoc(directoryRef);
      const name = safe(group.name || "Group", 60);
      const photoURL = safe(group.photoURL || "", 2048);
      if (!existing.exists()) {
        await setDoc(directoryRef, {
          groupId: group.id, name, creatorUid: currentUser.uid,
          photoURL, createdAt: serverTimestamp(), updatedAtMs: Date.now()
        });
      } else {
        const data = existing.data() || {};
        if (data.creatorUid === currentUser.uid &&
            (data.name !== name || data.photoURL !== photoURL)) {
          await updateDoc(directoryRef, { name, photoURL, updatedAtMs: Date.now() });
        }
      }
      publicDirectorySynced.add(group.id);
    } catch (error) {
      console.warn("Public group directory sync could not complete:", group.id, error);
    }
  }

  function sendGroupJoinNotification(recipientUid, requestId, message) {
    if (!recipientUid || recipientUid === currentUser?.uid) return Promise.resolve();
    return addDoc(collection(db, "notifications"), {
      recipientId: recipientUid, actorId: currentUser.uid,
      actorName: displayName(), actorPhotoURL: currentPhoto(),
      message: safe(message, 500), type: "group_join_request",
      targetId: requestId, read: false,
      createdAt: serverTimestamp(), createdAtMs: Date.now()
    }).catch(error => console.warn("Group join notification could not be saved:", error));
  }

  function startGroupJoinListeners(uid) {
    groupJoinUnsubscribes.forEach(stop => { try { stop(); } catch (error) {} });
    groupJoinUnsubscribes = [];
    incomingGroupJoinRequests = [];
    outgoingGroupJoinRequests = [];
    incomingGroupJoinReady = false;
    outgoingGroupJoinReady = false;
    groupJoinRequestsReady = false;
    const incoming = query(collection(db, "groupJoinRequests"), where("creatorUid", "==", uid));
    const outgoing = query(collection(db, "groupJoinRequests"), where("requesterUid", "==", uid));
    groupJoinUnsubscribes.push(onSnapshot(incoming, snapshot => {
      incomingGroupJoinRequests = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }));
      incomingGroupJoinReady = true;
      groupJoinRequestsReady = incomingGroupJoinReady && outgoingGroupJoinReady;
      refreshChatList();
      if (groupMode) renderGroupJoinRequestItems();
    }, error => console.warn("Incoming group join requests could not load:", error)));
    groupJoinUnsubscribes.push(onSnapshot(outgoing, snapshot => {
      outgoingGroupJoinRequests = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }));
      outgoingGroupJoinReady = true;
      groupJoinRequestsReady = incomingGroupJoinReady && outgoingGroupJoinReady;
      refreshChatList();
    }, error => console.warn("Sent group join requests could not load:", error)));
  }

  async function sendGroupJoinRequest(group) {
    if (!currentUser || !group?.id || !group.creatorUid) throw new Error("Group request ke liye sign in karein.");
    if (group.creatorUid === currentUser.uid) throw new Error("Yeh aapka group hai.");
    if (groupCache.some(item => item.id === group.id)) throw new Error("Aap pehle se group member hain.");
    const id = groupRequestId(group.id, currentUser.uid);
    const existing = outgoingGroupJoinRequests.find(item => item.id === id);
    if (existing?.status === "pending") return;
    if (existing?.status === "declined") throw new Error("Creator ne is request ko decline kiya hai.");
    const payload = {
      groupId: group.id, groupName: safe(group.name || "Group", 60),
      creatorUid: group.creatorUid, requesterUid: currentUser.uid,
      requesterName: displayName(), requesterPhotoURL: currentPhoto(),
      status: "pending", createdAt: serverTimestamp(), updatedAt: serverTimestamp(),
      createdAtMs: Date.now(), updatedAtMs: Date.now()
    };
    await setDoc(doc(db, "groupJoinRequests", id), payload);
    await sendGroupJoinNotification(group.creatorUid, id, displayName() + " requested to join " + payload.groupName + ".");
    setStatus("Group Chat Request bhej di gayi hai. Creator ke Accept karne ka intezar karein.");
  }

  async function decideGroupJoinRequest(request, accept) {
    if (!currentUser || request.creatorUid !== currentUser.uid || request.status !== "pending") {
      throw new Error("Yeh request ab pending nahi hai.");
    }
    const batch = writeBatch(db);
    if (accept) {
      batch.update(doc(db, "groups", request.groupId), {
        members: arrayUnion(request.requesterUid),
        updatedAt: serverTimestamp(), updatedAtMs: Date.now()
      });
    }
    batch.update(doc(db, "groupJoinRequests", request.id), {
      status: accept ? "accepted" : "declined",
      updatedAt: serverTimestamp(), updatedAtMs: Date.now()
    });
    await batch.commit();
    await sendGroupJoinNotification(request.requesterUid, request.id,
      accept ? "Your request to join " + request.groupName + " was accepted." :
        "Your request to join " + request.groupName + " was declined.");
    setStatus(accept ? "Group request accept ho gayi." : "Group request decline ho gayi.");
  }

  function renderGroupJoinRequestItems() {
    const box = el("chatMessages");
    if (!box || !activeGroup || activeGroup.createdBy !== currentUser?.uid) return;
    box.querySelectorAll("[data-group-join-request]").forEach(node => node.remove());
    activeGroupJoinRequests.filter(item => item.status === "pending").forEach(request => {
      const row = document.createElement("div");
      row.className = "messageBubble received";
      row.dataset.groupJoinRequest = request.id;
      row.dataset.activityMs = String(Number(request.createdAtMs) || 0);
      const name = document.createElement("strong");
      name.textContent = request.requesterName || "Indian User";
      const message = document.createElement("p");
      message.textContent = "wants to join this group.";
      const accept = createActionButton("Accept", async () => {
        accept.disabled = true;
        try { await decideGroupJoinRequest(request, true); }
        catch(error) { setStatus("Accept nahi hua: " + safe(error?.message || error, 180)); accept.disabled = false; }
      }, "Accept group request from " + name.textContent);
      const decline = createActionButton("Decline", async () => {
        decline.disabled = true;
        try { await decideGroupJoinRequest(request, false); }
        catch(error) { setStatus("Decline nahi hua: " + safe(error?.message || error, 180)); decline.disabled = false; }
      }, "Decline group request from " + name.textContent);
      if (request.requesterPhotoURL) {
        const photo = document.createElement("img");
        photo.src = request.requesterPhotoURL;
        photo.alt = request.requesterName ? request.requesterName + " profile photo" : "Requester profile photo";
        photo.width = 40; photo.height = 40; photo.style.cssText = "width:40px;height:40px;object-fit:cover;border-radius:50%;cursor:pointer;";
        photo.setAttribute("role", "button"); photo.tabIndex = 0;
        photo.addEventListener("click", () => window.openIndianPhoto?.(request.requesterPhotoURL, photo.alt));
        photo.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(request.requesterPhotoURL, photo.alt); } });
        row.appendChild(photo);
      }
      row.append(name, message, accept, decline);
      box.appendChild(row);
    });
    Array.from(box.querySelectorAll(":scope > .messageBubble"))
      .sort((a,b) => (Number(a.dataset.activityMs)||0) - (Number(b.dataset.activityMs)||0))
      .forEach(node => box.appendChild(node));
  }

  async function startActiveGroupJoinListener(groupId) {
    if (activeGroupJoinUnsubscribe) activeGroupJoinUnsubscribe();
    activeGroupJoinRequests = [];
    if (!currentUser || activeGroup?.createdBy !== currentUser.uid) return;
    const requestQuery = query(collection(db, "groupJoinRequests"),
      where("groupId", "==", groupId), where("creatorUid", "==", currentUser.uid));
    activeGroupJoinUnsubscribe = onSnapshot(requestQuery, snapshot => {
      activeGroupJoinRequests = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }));
      renderGroupJoinRequestItems();
    }, error => console.warn("Group requests for this chat could not load:", error));
  }

  function createActionButton(label, handler, ariaLabel) {
    const button = document.createElement("button");
    button.type = "button";
    button.className = "action";
    button.textContent = label;
    if (ariaLabel) button.setAttribute("aria-label", ariaLabel);
    button.addEventListener("click", handler);
    return button;
  }

  function ensureGroupControls() {
    const panel = document.querySelector("#messagesLayout .chatPanel");
    const messages = el("chatMessages");
    if (!panel || !messages) return null;
    let controls = el("indianUnifiedGroupControls");
    if (controls) return controls;

    controls = document.createElement("section");
    controls.id = "indianUnifiedGroupControls";
    controls.hidden = true;
    controls.style.marginTop = "10px";
    controls.setAttribute("aria-label", "Group chat controls");

    const composer = document.createElement("div");
    composer.id = "indianUnifiedGroupComposer";
    const label = document.createElement("label");
    label.htmlFor = "indianUnifiedGroupText";
    label.textContent = "Group message";
    const input = document.createElement("textarea");
    input.id = "indianUnifiedGroupText";
    input.setAttribute("aria-label", "Write a group message");
    input.rows = 1;
    input.maxLength = 2000;
    input.placeholder = "Write a group message…";
    input.style.cssText = "display:block;width:100%;box-sizing:border-box;padding:10px;margin:6px 0;";
    const send = createActionButton("Send", sendGroupMessage, "Send group message");
    send.id = "indianUnifiedGroupSend";
    const syncGroupSendVisibility = () => {
      const hasAttachment = !!window.getIndianSelectedMessageAttachment?.();
      send.hidden = !(input.value.trim() || hasAttachment);
      send.style.display = send.hidden ? "none" : "flex";
    };
    input.addEventListener("input", syncGroupSendVisibility);
    ["messagePhotoInput", "messageVideoInput"].forEach(id => {
      el(id)?.addEventListener("change", syncGroupSendVisibility);
    });
    send.hidden = true;
    input.addEventListener("keydown", event => {
      if (event.key === "Enter" && !event.shiftKey) {
        event.preventDefault();
        sendGroupMessage();
      }
    });
    composer.append(label, input, send);
    const sharedRow = el("indianChatComposerRow");
    if (sharedRow) {
      const attachment = sharedRow.querySelector(".indian-chat-attachment");
      const more = sharedRow.querySelector(".indian-chat-more");
      sharedRow.insertBefore(input, attachment || more || null);
      if (more) more.insertAdjacentElement("afterend", send);
      else sharedRow.appendChild(send);
    } else {
      messages.insertAdjacentElement("afterend", composer);
    }

    const memberArea = document.createElement("div");
    memberArea.id = "indianUnifiedGroupMemberArea";
    memberArea.style.marginTop = "12px";
    const photoHeading = document.createElement("h4");
    photoHeading.textContent = "Group photo";
    const photoInput = document.createElement("input");
    photoInput.id = "indianUnifiedGroupPhotoInput";
    photoInput.type = "file";
    photoInput.accept = "image/jpeg,image/png,image/webp";
    photoInput.setAttribute("aria-label", "Choose a group photo");
    const photoButton = createActionButton("Update group photo", uploadGroupPhoto, "Update group photo");
    memberArea.append(photoHeading, photoInput, photoButton);
    const heading = document.createElement("h4");
    heading.textContent = "Add a member";
    const memberLabel = document.createElement("label");
    memberLabel.htmlFor = "indianUnifiedGroupMemberSearch";
    memberLabel.textContent = "Search registered Indian users";
    const memberInput = document.createElement("input");
    memberInput.id = "indianUnifiedGroupMemberSearch";
    memberInput.type = "search";
    memberInput.maxLength = 60;
    memberInput.placeholder = "Type a display name";
    memberInput.style.cssText = "display:block;width:100%;max-width:420px;box-sizing:border-box;padding:10px;margin:6px 0;";
    const search = createActionButton("Search users", searchMembers);
    search.id = "indianUnifiedGroupMemberSearchButton";
    const results = document.createElement("div");
    results.id = "indianUnifiedGroupMemberResults";
    results.setAttribute("aria-live", "polite");
    memberArea.append(heading, memberLabel, memberInput, search, results);

    controls.append(memberArea);
    const menuPanel = el("indianChatMorePanel");
    if (menuPanel) menuPanel.appendChild(controls);
    else messages.insertAdjacentElement("afterend", controls);
    controls.hidden = true;
    return controls;
  }

  function renderGroupCards() {
    const list = el("conversationList");
    if (!list) return;

    list.querySelectorAll("[data-indian-group-id], [data-group-join-outgoing]").forEach(node => node.remove());
    groupCache.forEach(group => {
      const card = document.createElement("div");
      card.className = "conversationCard";
      card.dataset.indianGroupId = group.id;
      card.setAttribute("role", "group");
      card.setAttribute("aria-label", "Group conversation: " + (group.name || "Unnamed group"));

      const header = document.createElement("div");
      header.className = "conversationHeader";
      const avatar = document.createElement("div");
      avatar.className = "personAvatar";
      avatar.setAttribute("aria-hidden", "true");
      if (group.photoURL) {
        const image = document.createElement("img");
        image.src = group.photoURL; image.alt = ""; image.loading = "lazy";
        image.style.cursor = "pointer";
        image.addEventListener("click", event => { event.stopPropagation(); window.openIndianPhoto?.(group.photoURL, (group.name || "Group") + " photo"); });
        avatar.removeAttribute("aria-hidden");
        image.setAttribute("role", "button"); image.tabIndex = 0;
        image.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(group.photoURL, (group.name || "Group") + " photo"); } });
        avatar.appendChild(image);
      } else {
        avatar.textContent = "👥";
      }

      const info = document.createElement("div");
      info.className = "conversationInfo";
      const name = document.createElement("div");
      name.className = "conversationName";
      name.textContent = group.name || "Unnamed group";
      const preview = document.createElement("div");
      preview.className = "conversationPreview";
      preview.textContent = group.lastMessageText || "No messages yet.";
      const memberMeta = document.createElement("div");
      memberMeta.className = "messageConversationMeta";
      memberMeta.textContent = (Array.isArray(group.members) ? group.members.length : 0) + " members";
      info.append(name, preview, memberMeta);

      const open = createActionButton("Open Chat", () => openGroup(group.id),
        "Open group chat " + (group.name || "Unnamed group"));
      header.append(avatar, info, open);
      card.appendChild(header);
      list.appendChild(card);
    });
    outgoingGroupJoinRequests.filter(request => request.status === "pending").forEach(request => {
      const card = document.createElement("div");
      card.className = "conversationCard indianGroupJoinPending";
      card.dataset.groupJoinOutgoing = request.id;
      card.dataset.activityMs = String(Number(request.updatedAtMs || request.createdAtMs) || 0);
      const header = document.createElement("div");
      header.className = "conversationHeader";
      const avatar = document.createElement("div");
      avatar.className = "personAvatar";
      avatar.textContent = "👥";
      const info = document.createElement("div");
      info.className = "conversationInfo";
      const name = document.createElement("div");
      name.className = "conversationName";
      name.textContent = request.groupName || "Group";
      const state = document.createElement("div");
      state.className = "conversationPreview";
      state.textContent = "Not Accepted";
      info.append(name, state);
      header.append(avatar, info);
      card.appendChild(header);
      list.appendChild(card);
    });

    const cards = Array.from(list.querySelectorAll(".conversationCard"));
    const cardTime = card => {
      if (card.dataset.activityMs && !card.dataset.personId && !card.dataset.indianGroupId)
        return Number(card.dataset.activityMs) || 0;
      const groupId = card.dataset.indianGroupId;
      if (groupId) {
        const item = groupCache.find(group => group.id === groupId);
        return item ? Math.max(Number(item.lastMessageAtMs) || 0, Number(item.updatedAtMs) || 0) : 0;
      }
      const personId = Number(card.dataset.personId);
      const person = typeof window.getIndianPersonById === "function"
        ? window.getIndianPersonById(personId) : null;
      if (!person) return 0;
      const messages = typeof window.getMessagesForPerson === "function"
        ? window.getMessagesForPerson(personId) : [];
      const localTime = messages.length
        ? Number(messages[messages.length - 1].timestampValue) || 0 : 0;
      return Math.max(Number(person.latestMessageAtMs) || 0, localTime);
    };
    cards.sort((a, b) => {
      const aPerson = a.dataset.personId ? window.getIndianPersonById?.(Number(a.dataset.personId)) : null;
      const bPerson = b.dataset.personId ? window.getIndianPersonById?.(Number(b.dataset.personId)) : null;
      const aMeta = aPerson && window.getMessageMeta ? window.getMessageMeta(aPerson.id) : {};
      const bMeta = bPerson && window.getMessageMeta ? window.getMessageMeta(bPerson.id) : {};
      if (!!aMeta.pinned !== !!bMeta.pinned) return aMeta.pinned ? -1 : 1;
      return cardTime(b) - cardTime(a);
    });
    cards.forEach(card => list.appendChild(card));
    renderGroupSearchResults();
  }

  function syncGroupMessageListeners() {
    const activeIds = new Set(groupCache.map(group => group.id));
    for (const [groupId, unsubscribe] of groupMessageUnsubs) {
      if (!activeIds.has(groupId)) {
        try { unsubscribe(); } catch (error) {}
        groupMessageUnsubs.delete(groupId);
      }
    }
    groupCache.forEach(group => {
      if (groupMessageUnsubs.has(group.id)) return;
      const latestQuery = query(
        collection(db, "groups", group.id, "messages"),
        orderBy("createdAt", "desc"),
        limit(1)
      );
      const unsubscribe = onSnapshot(latestQuery, snapshot => {
        const currentGroup = groupCache.find(item => item.id === group.id) || group;
        const latest = snapshot.docs[0];
        if (latest) {
          const data = latest.data() || {};
          const timestamp = Number(data.createdAtMs) ||
            (data.createdAt && typeof data.createdAt.toMillis === "function" ? data.createdAt.toMillis() : 0);
          currentGroup.lastMessageAtMs = timestamp || Number(currentGroup.updatedAtMs) || 0;
          currentGroup.lastMessageText = String(data.text || (data.attachment ? "Attachment" : "Message")).slice(0, 180);
        } else {
          currentGroup.lastMessageAtMs = 0;
          currentGroup.lastMessageText = "";
        }
        refreshChatList();
      }, error => {
        console.warn("Indian group latest-message listener failed", group.id, error);
      });
      groupMessageUnsubs.set(group.id, unsubscribe);
    });
  }

  function clearGroupMessageListeners() {
    for (const unsubscribe of groupMessageUnsubs.values()) {
      try { unsubscribe(); } catch (error) {}
    }
    groupMessageUnsubs.clear();
  }

  function installConversationHooks() {
    if (!originalRenderConversationList && typeof window.renderConversationList === "function") {
      originalRenderConversationList = window.renderConversationList;
      window.renderConversationList = function () {
        const result = originalRenderConversationList.apply(this, arguments);
        renderGroupCards();
        return result;
      };
    }
    if (!originalOpenConversation && typeof window.openConversation === "function") {
      originalOpenConversation = window.openConversation;
      window.openConversation = function () {
        closeGroupMode();
        return originalOpenConversation.apply(this, arguments);
      };
    }
  }

  function groupMessageTimestamp(message) {
    return Number(message?.createdAtMs) ||
      (message?.createdAt && typeof message.createdAt.toMillis === "function" ? message.createdAt.toMillis() : 0);
  }

  async function decodeGroupMessage(item, groupId) {
    const data = item.data() || {};
    if (!data.e2ee) return { id: item.id, ...data };
    try {
      const decoded = await window.IndianMessageCrypto.decryptMessage(data.e2ee);
      const attachment = decoded?.attachment ? {
        ...decoded.attachment,
        localBlobUrl: groupAttachmentUrls.get(groupId + "_" + item.id) || ""
      } : null;
      return { id: item.id, ...data, text: safe(decoded?.text, 2000), attachment, encryptionError: false };
    } catch (error) {
      console.warn("Indian group encrypted message could not be decrypted:", error);
      return { id: item.id, ...data,
        text: "Encrypted message — use the original device that has its old encryption key.",
        encryptionError: true };
    }
  }

  async function loadOlderGroupMessages() {
    const paging = activeGroupPaging;
    if (!groupMode || !activeGroupId || !paging || paging.loading || !paging.hasMore || !paging.cursor) return false;
    paging.loading = true;
    try {
      const olderQuery = query(
        collection(db, "groups", activeGroupId, "messages"),
        orderBy("createdAt", "desc"),
        startAfter(paging.cursor),
        limit(GROUP_MESSAGE_PAGE_SIZE)
      );
      const snapshot = await getDocs(olderQuery);
      if (snapshot.docs.length) paging.cursor = snapshot.docs[snapshot.docs.length - 1];
      if (snapshot.docs.length < GROUP_MESSAGE_PAGE_SIZE) paging.hasMore = false;
      const decoded = await Promise.all(snapshot.docs.map(item => decodeGroupMessage(item, activeGroupId)));
      decoded.forEach(message => paging.rows.set(message.id, message));
      if (decoded.length) {
        paging.visibleCount += decoded.length;
        window.__indianPreserveChatScrollAdjustment = true;
        const allRows = Array.from(paging.rows.values()).sort((a, b) => groupMessageTimestamp(a) - groupMessageTimestamp(b));
        renderGroupMessages(allRows.slice(-paging.visibleCount));
      }
      return decoded.length > 0;
    } catch (error) {
      console.warn("Older group messages could not load:", error);
      setStatus("Older group messages could not load. Please try again.");
      return false;
    } finally {
      paging.loading = false;
      const button = el("chatMessages")?.querySelector(".indianLoadOlderMessages");
      if (button) {
        if (!paging.hasMore) button.remove();
        else { button.disabled = false; button.textContent = "Load older messages"; }
      }
    }
  }
  window.indianLoadOlderGroupMessages = loadOlderGroupMessages;

  function renderGroupMessages(rows) {
    groupMessageRows = Array.isArray(rows) ? rows.slice() : [];
    const box = el("chatMessages");
    if (!box) return;
    if (box.dataset.indianOlderScrollBound !== "true") {
      box.dataset.indianOlderScrollBound = "true";
      box.addEventListener("scroll", () => {
        if (box.scrollTop > 36) return;
        if (document.body.classList.contains("indian-chat-group")) {
          loadOlderGroupMessages();
        } else if (typeof window.indianLoadOlderPersonalMessages === "function") {
          window.indianLoadOlderPersonalMessages(window.indianSelectedConversationPersonId);
        }
      }, { passive: true });
    }
    const previousScrollTop = box.scrollTop;
    const previousScrollHeight = box.scrollHeight;
    const wasAtBottom = previousScrollHeight - box.clientHeight - previousScrollTop < 70;
    const wasInitialized = box.dataset.indianChatInitialized === "true";
    const activeElement = document.activeElement;
    const focusedBubble = activeElement && box.contains(activeElement) ? activeElement.closest(".messageBubble") : null;
    const focusedMessageId = focusedBubble?.dataset.messageId || "";
    const focusedAriaLabel = activeElement && focusedBubble ? activeElement.getAttribute("aria-label") : "";
    box.replaceChildren();

    if (activeGroupPaging?.hasMore) {
      const olderButton = document.createElement("button");
      olderButton.type = "button";
      olderButton.className = "action indianLoadOlderMessages";
      olderButton.textContent = activeGroupPaging.loading ? "Loading older messages…" : "Load older messages";
      olderButton.disabled = !!activeGroupPaging.loading;
      olderButton.setAttribute("aria-label", "Load 20 older group messages");
      olderButton.addEventListener("click", loadOlderGroupMessages);
      box.appendChild(olderButton);
    }

    const term = String(groupMessageSearch || "").trim().toLowerCase();
    rows = groupMessageRows.filter(message =>
      !term || String(message.text || "").toLowerCase().includes(term) ||
      String(message.senderName || "").toLowerCase().includes(term));
    if (!rows.length) {
      const empty = document.createElement("p");
      empty.className = "chatEmpty";
      empty.textContent = "No messages yet. Send the first message.";
      box.appendChild(empty);
      renderGroupJoinRequestItems();
    } else {
      rows.forEach(message => {
        const wrap = document.createElement("div");
        wrap.className = "messageBubble " + (message.senderId === currentUser?.uid ? "sent" : "received");
        wrap.dataset.messageId = String(message.id || "");
        wrap.tabIndex = 0;
        wrap.dataset.activityMs = String(groupMessageTimestamp(message));
        const senderPhoto = message.senderPhotoURL ||
          (window.indianFirebasePublicProfiles || []).find(profile => profile.uid === message.senderId)?.photoURL || "";
        if (senderPhoto) {
          const photo = document.createElement("img");
          photo.src = senderPhoto; photo.alt = (message.senderName || "Indian User") + " profile photo";
          photo.width = 36; photo.height = 36; photo.style.cssText = "width:36px;height:36px;object-fit:cover;border-radius:50%;cursor:pointer;";
          photo.setAttribute("role", "button"); photo.tabIndex = 0;
          photo.addEventListener("click", () => window.openIndianPhoto?.(senderPhoto, photo.alt));
          photo.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(senderPhoto, photo.alt); } });
          wrap.appendChild(photo);
        }
        const who = document.createElement("strong");
        who.textContent = message.senderName || "Indian User";
        const body = document.createElement("p");
        body.textContent = message.text || "";
        wrap.append(who, body);
        if (message.attachment) {
          const attachment = message.attachment;
          const encrypted = attachment.encrypted === true && attachment.crypto;
          if (attachment.type === "document") {
            const link = document.createElement("a");
            link.textContent = "Download document: " + safe(attachment.name || "document", 180);
            link.setAttribute("download", safe(attachment.name || "indian-document", 180));
            link.rel = "noopener noreferrer"; link.href = attachment.localBlobUrl || "#";
            wrap.appendChild(link);
            if (encrypted && !attachment.localBlobUrl && !attachment.decrypting) {
              attachment.decrypting = true;
              const loading = document.createElement("small"); loading.textContent = "Decrypting secure document…"; wrap.appendChild(loading);
              window.IndianMessageCrypto.decryptAttachment(attachment.crypto, attachment.url).then(blob => {
                attachment.localBlobUrl = URL.createObjectURL(blob);
                groupAttachmentUrls.set(activeGroupId + "_" + message.id, attachment.localBlobUrl);
                link.href = attachment.localBlobUrl; loading.remove();
              }).catch(error => { loading.textContent = "Secure document unavailable. Try the original device with its old encryption key. " + safe(error?.message || error, 120); })
                .finally(() => { attachment.decrypting = false; });
            }
          } else {
            const media = attachment.type === "audio" ? document.createElement("audio") :
              attachment.type === "video" ? document.createElement("video") : document.createElement("img");
            if (attachment.type === "audio") {
              media.controls = true; media.preload = "none";
              media.setAttribute("aria-label", "Group audio attachment: " + safe(attachment.name || "audio", 180));
            } else if (attachment.type === "video") {
              media.className = "messageAttachmentVideo"; media.controls = true; media.playsInline = true; media.preload = "metadata";
              media.setAttribute("aria-label", "Group video attachment: " + safe(attachment.name || "video", 180));
            } else {
              media.className = "messageAttachmentImage"; media.alt = "Group photo attachment: " + safe(attachment.name || "photo", 180);
              media.tabIndex = 0; media.style.cursor = "pointer";
              media.addEventListener("click", () => { if (media.src) window.openIndianPhoto?.(media.src, media.alt); });
            }
            if (attachment.localBlobUrl || !encrypted) media.src = attachment.localBlobUrl || attachment.url;
            wrap.appendChild(media);
            if (encrypted && !attachment.localBlobUrl && !attachment.decrypting) {
              attachment.decrypting = true;
              const loading = document.createElement("small"); loading.textContent = "Decrypting secure attachment…"; wrap.appendChild(loading);
              window.IndianMessageCrypto.decryptAttachment(attachment.crypto, attachment.url).then(blob => {
                attachment.localBlobUrl = URL.createObjectURL(blob);
                groupAttachmentUrls.set(activeGroupId + "_" + message.id, attachment.localBlobUrl);
                media.src = attachment.localBlobUrl; loading.remove();
              }).catch(error => { loading.textContent = "Secure attachment unavailable. Try the original device with its old encryption key. " + safe(error?.message || error, 120); })
                .finally(() => { attachment.decrypting = false; });
            }
          }
        }
        const time = document.createElement("small");
        time.textContent = message.createdAt?.toDate ? message.createdAt.toDate().toLocaleString() : "";
        wrap.append(time);
        box.appendChild(wrap);
      });
      renderGroupJoinRequestItems();
    }

    const newScrollHeight = box.scrollHeight;
    if (!wasInitialized) {
      box.scrollTop = box.scrollHeight;
      box.dataset.indianChatInitialized = "true";
    } else if (wasAtBottom) {
      box.scrollTop = box.scrollHeight;
    } else if (window.__indianPreserveChatScrollAdjustment) {
      box.scrollTop = previousScrollTop + (newScrollHeight - previousScrollHeight);
    } else {
      box.scrollTop = previousScrollTop;
    }
    window.__indianPreserveChatScrollAdjustment = false;
    if (focusedMessageId) {
      const target = Array.from(box.querySelectorAll(".messageBubble")).find(node => node.dataset.messageId === focusedMessageId);
      if (target) {
        const focusTarget = focusedAriaLabel ? Array.from(target.querySelectorAll("[aria-label]")).find(node => node.getAttribute("aria-label") === focusedAriaLabel) : null;
        (focusTarget || target).focus({ preventScroll: true });
      }
    }
  }

  function renderGroupHeader() {
    document.body.classList.add("indian-chat-open", "indian-chat-group");
    const title = el("chatTitle");
    const presence = el("chatPresence");
    const avatar = el("chatProfileAvatar");
    const controls = ensureGroupControls();
    const personalComposer = el("messageComposer");
    const typing = el("chatTypingStatus");
    const headerActions = document.querySelector("#messagesLayout .chatHeaderActions");

    if (title) title.textContent = activeGroup?.name || "Group chat";
    if (presence) presence.textContent =
      (Array.isArray(activeGroup?.members) ? activeGroup.members.length : 0) + " members";
    if (avatar) {
      avatar.replaceChildren();
      if (activeGroup?.photoURL) {
        const image = document.createElement("img");
        image.src = activeGroup.photoURL; image.alt = (activeGroup.name || "Group") + " photo";
        image.style.cssText = "width:100%;height:100%;object-fit:cover;border-radius:50%;cursor:pointer;";
        image.setAttribute("role", "button"); image.tabIndex = 0;
        image.addEventListener("click", () => window.openIndianPhoto?.(activeGroup.photoURL, image.alt));
        image.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(activeGroup.photoURL, image.alt); } });
        avatar.appendChild(image);
      } else {
        avatar.textContent = "👥";
      }
      avatar.setAttribute("aria-label", "Group conversation");
    }
    if (personalComposer) personalComposer.style.display = "block";
    const personalText = el("messageText"), personalSend = el("sendMessageButton");
    const groupText = el("indianUnifiedGroupText"), groupSend = el("indianUnifiedGroupSend");
    // Only the group composer field is visible while a group is open.
    if (personalText) {
      personalText.hidden = true;
      personalText.style.setProperty("display", "none", "important");
    }
    if (personalSend) {
      personalSend.hidden = true;
      personalSend.style.setProperty("display", "none", "important");
    }
    if (groupText) {
      groupText.hidden = false;
      groupText.style.setProperty("display", "block", "important");
    }
    if (groupSend) {
      const hasGroupAttachment = !!window.getIndianSelectedMessageAttachment?.();
      groupSend.hidden = !(groupText && groupText.value.trim()) && !hasGroupAttachment;
      groupSend.style.display = groupSend.hidden ? "none" : "flex";
    }
    const groupLabel = document.querySelector('label[for="indianUnifiedGroupText"]');
    if (groupLabel) groupLabel.classList.add("sr-only");
    if (typing) typing.hidden = true;
    if (headerActions) headerActions.style.display = "";
    document.querySelectorAll("#messagesLayout .messageCallActions button").forEach((button, index) => {
      button.disabled = true;
      button.title = "Group calls will be added in a later update";
      button.setAttribute("aria-label", index === 0 ? "Group voice calls are not available yet" : "Group video calls are not available yet");
    });
    if (controls) {
      controls.hidden = false;
      controls.style.marginTop = "0";
      const memberArea = el("indianUnifiedGroupMemberArea");
      if (memberArea) memberArea.hidden = !(activeGroup?.admins || []).includes(currentUser?.uid);
      const photoInput = el("indianUnifiedGroupPhotoInput");
      const photoButton = memberArea?.querySelector('button[aria-label="Update group photo"]');
      if (photoInput) photoInput.hidden = activeGroup?.createdBy !== currentUser?.uid;
      if (photoButton) photoButton.hidden = activeGroup?.createdBy !== currentUser?.uid;
    }
  }

  function closeGroupMode() {
    groupMode = false;
    document.body.classList.remove("indian-chat-group");
    if (messagesUnsubscribe) {
      messagesUnsubscribe();
      messagesUnsubscribe = null;
    }
    if (activeGroupJoinUnsubscribe) { activeGroupJoinUnsubscribe(); activeGroupJoinUnsubscribe = null; }
    activeGroupJoinRequests = [];
    activeGroupId = "";
    activeGroup = null;
    groupMessageRows = [];
    groupMessageSearch = "";
    activeGroupPaging = null;
    window.indianLoadOlderGroupMessages = null;
    const controls = el("indianUnifiedGroupControls");
    const personalComposer = el("messageComposer");
    const typing = el("chatTypingStatus");
    const headerActions = document.querySelector("#messagesLayout .chatHeaderActions");
    if (controls) controls.hidden = true;
    const memberArea = el("indianUnifiedGroupMemberArea");
    if (memberArea) memberArea.hidden = true;
    if (personalComposer) personalComposer.style.display = "";
    const personalText = el("messageText"), personalSend = el("sendMessageButton");
    const groupText = el("indianUnifiedGroupText"), groupSend = el("indianUnifiedGroupSend");
    // Restore the personal composer and keep the group field fully hidden.
    if (personalText) {
      personalText.hidden = false;
      personalText.style.removeProperty("display");
    }
    if (personalSend) {
      personalSend.hidden = false;
      personalSend.style.removeProperty("display");
    }
    if (groupText) {
      groupText.hidden = true;
      groupText.style.setProperty("display", "none", "important");
    }
    if (groupSend) { groupSend.hidden = true; groupSend.style.setProperty("display", "none", "important"); }
    if (typing) typing.hidden = false;
    if (headerActions) headerActions.style.display = "";
    document.querySelectorAll("#messagesLayout .messageCallActions button").forEach((button, index) => {
      button.disabled = false;
      button.title = index === 0 ? "Voice call" : "Video call";
      button.setAttribute("aria-label", index === 0 ? "Start voice call" : "Start video call");
    });
  }

  function openGroup(groupId) {
    const group = groupCache.find(item => item.id === groupId) ||
      (activeGroup?.id === groupId ? activeGroup : null);
    if (!group) return;
    document.body.classList.add("indian-chat-open", "indian-chat-group");

    groupMode = true;
    activeGroupId = groupId;
    activeGroup = group;
    const layout = el("messagesLayout");
    const results = el("messageUserResults");
    if (layout) layout.style.display = "";
    if (results) {
      results.hidden = true;
      results.replaceChildren();
    }
    const search = el("conversationSearchBox");
    if (search) search.value = "";
    const previousSearch = el("indianChatPreviousSearch");
    if (previousSearch) previousSearch.value = "";
    groupMessageSearch = "";
    renderGroupHeader();

    const box = el("chatMessages");
    if (box) {
      box.replaceChildren();
      const loading = document.createElement("p");
      loading.textContent = "Loading group messages…";
      box.appendChild(loading);
    }
    if (messagesUnsubscribe) messagesUnsubscribe();
    if (box) {
      box.dataset.indianChatInitialized = "false";
      box.scrollTop = 0;
      box.replaceChildren();
      const loading = document.createElement("p");
      loading.textContent = "Loading group messages…";
      box.appendChild(loading);
    }
    if (messagesUnsubscribe) messagesUnsubscribe();
    activeGroupPaging = { cursor: null, hasMore: true, loading: false, initialized: false, visibleCount: GROUP_MESSAGE_PAGE_SIZE, rows: new Map() };
    const messageQuery = query(
      collection(db, "groups", groupId, "messages"),
      orderBy("createdAt", "desc"),
      limit(GROUP_MESSAGE_PAGE_SIZE)
    );
    startActiveGroupJoinListener(groupId);
    messagesUnsubscribe = onSnapshot(messageQuery, async snapshot => {
      const paging = activeGroupPaging;
      if (!paging || activeGroupId !== groupId) return;
      const wasInitialized = paging.initialized;
      if (!wasInitialized) {
        paging.cursor = snapshot.docs.length ? snapshot.docs[snapshot.docs.length - 1] : null;
        paging.hasMore = snapshot.docs.length === GROUP_MESSAGE_PAGE_SIZE;
      }
      const decoded = await Promise.all(snapshot.docs.map(item => decodeGroupMessage(item, groupId)));
      let newlyArrived = 0;
      decoded.forEach(message => {
        if (!paging.rows.has(message.id) && wasInitialized) newlyArrived++;
        paging.rows.set(message.id, message);
      });
      if (newlyArrived) paging.visibleCount += newlyArrived;
      paging.initialized = true;
      const allRows = Array.from(paging.rows.values()).sort((a, b) => groupMessageTimestamp(a) - groupMessageTimestamp(b));
      renderGroupMessages(allRows.slice(-paging.visibleCount));
      setStatus("");
    }, error => {
      console.error("Indian group messages read error", error);
      setStatus("Group messages error: " + (error?.code || "unknown") + " — " + (error?.message || "No details"));
    });

    const section = el("messagesSection");
    if (section) section.style.display = "block";
    const input = el("indianUnifiedGroupText");
    if (input) input.focus();
  }

  async function createGroup() {
    if (!currentUser) {
      setStatus("Sign in first.");
      return;
    }
    const input = el("indianNewGroupName");
    const name = safe(input?.value, 60);
    if (!name) {
      setStatus("Group ka naam likhiye.");
      input?.focus();
      return;
    }
    const button = el("indianCreateGroupButton");
    if (button) button.disabled = true;
    try {
      const ref = await addDoc(collection(db, "groups"), {
        name,
        createdBy: currentUser.uid,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
        updatedAtMs: Date.now(),
        members: [currentUser.uid],
        admins: [currentUser.uid]
      });
      publicDirectorySynced.add(ref.id);
      try {
        await setDoc(doc(db, "publicGroupDirectory", ref.id), {
          groupId: ref.id, name, creatorUid: currentUser.uid,
          photoURL: "", createdAt: serverTimestamp(), updatedAtMs: Date.now()
        });
      } catch (directoryError) {
        publicDirectorySynced.delete(ref.id);
        throw directoryError;
      }
      if (input) input.value = "";
      const details = el("indianCreateGroupDetails");
      if (details) details.open = false;
      activeGroup = {
        id: ref.id,
        name,
        createdBy: currentUser.uid,
        members: [currentUser.uid],
        admins: [currentUser.uid]
      };
      activeGroupId = ref.id;
      if (!groupCache.some(item => item.id === ref.id)) groupCache.unshift(activeGroup);
      renderGroupCards();
      openGroup(ref.id);
      setStatus("Group ban gaya. Ab aap member add kar sakte hain.");
    } catch (error) {
      console.error("Indian group create error", error);
      setStatus("Group create error: " + (error?.code || "unknown") + " — " + (error?.message || "No details"));
    } finally {
      if (button) button.disabled = false;
    }
  }

  async function uploadGroupPhoto() {
    if (!currentUser || !activeGroup || activeGroup.createdBy !== currentUser.uid) {
      setStatus("Sirf group creator group photo badal sakta hai.");
      return;
    }
    const input = el("indianUnifiedGroupPhotoInput");
    const file = input?.files?.[0];
    if (!file) { setStatus("Pehle group photo choose karein."); return; }
    if (file.size > 5 * 1024 * 1024) { setStatus("Group photo maximum 5 MB ki ho sakti hai."); return; }
    if (!["image/jpeg", "image/png", "image/webp"].includes(file.type)) {
      setStatus("Group photo JPG, PNG ya WebP format mein honi chahiye."); return;
    }
    try {
      const form = new FormData();
      form.append("file", file);
      form.append("upload_preset", "indian_social_upload");
      form.append("folder", "indian_social/group-photos");
      const response = await fetch("https://api.cloudinary.com/v1_1/k4cyxxet/image/upload", { method: "POST", body: form });
      const result = await response.json();
      if (!response.ok || !result.secure_url) throw new Error(result.error?.message || "Group photo upload nahi ho saka.");
      const photoURL = String(result.secure_url);
      const updatedAtMs = Date.now();
      await updateDoc(doc(db, "groups", activeGroupId), { photoURL, updatedAt: serverTimestamp(), updatedAtMs });
      const directoryRef = doc(db, "publicGroupDirectory", activeGroupId);
      const directorySnap = await getDoc(directoryRef);
      if (directorySnap.exists()) {
        await updateDoc(directoryRef, { photoURL, updatedAtMs });
      } else {
        await setDoc(directoryRef, {
          groupId: activeGroupId, name: safe(activeGroup.name || "Group", 60),
          creatorUid: currentUser.uid, photoURL, createdAt: serverTimestamp(), updatedAtMs
        });
      }
      activeGroup.photoURL = photoURL;
      const cached = groupCache.find(item => item.id === activeGroupId);
      if (cached) cached.photoURL = photoURL;
      if (input) input.value = "";
      renderGroupHeader();
      renderGroupCards();
      setStatus("Group photo update ho gayi.");
    } catch (error) {
      setStatus("Group photo update nahi hui: " + safe(error?.message || error, 180));
    }
  }

  async function searchMembers() {
    if (!currentUser || !activeGroup) {
      setStatus("Pehle group kholiye.");
      return;
    }
    const term = safe(el("indianUnifiedGroupMemberSearch")?.value, 60).toLowerCase();
    const results = el("indianUnifiedGroupMemberResults");
    if (!results) return;
    results.replaceChildren();
    if (term.length < 2) {
      setStatus("Search ke liye kam se kam 2 letters likhiye.");
      return;
    }

    try {
      const snapshot = await getDocs(query(
        collection(db, "publicProfiles"),
        where("profileSchemaVersion", "==", 2)
      ));
      const matches = snapshot.docs.map(item => ({ uid: item.id, ...item.data() }))
        .filter(profile => profile.uid !== currentUser.uid &&
          !(activeGroup.members || []).includes(profile.uid) &&
          safe(profile.displayName, 60).toLowerCase().includes(term))
        .slice(0, 20);

      if (!matches.length) {
        const empty = document.createElement("p");
        empty.textContent = "Koi registered user nahi mila.";
        results.appendChild(empty);
        return;
      }

      matches.forEach(profile => {
        const row = document.createElement("div");
        row.className = "conversationCard";
        const name = document.createElement("span");
        name.textContent = safe(profile.displayName, 60) || "Indian User";
        const add = createActionButton("Add", async () => {
          add.disabled = true;
          try {
            await updateDoc(doc(db, "groups", activeGroupId), {
              members: arrayUnion(profile.uid),
              updatedAt: serverTimestamp(),
              updatedAtMs: Date.now()
            });
            activeGroup.members = Array.from(new Set([...(activeGroup.members || []), profile.uid]));
            const cached = groupCache.find(item => item.id === activeGroupId);
            if (cached) cached.members = activeGroup.members.slice();
            renderGroupHeader();
            renderGroupCards();
            row.remove();
            setStatus("Member add ho gaya: " + name.textContent);
          } catch (error) {
            console.error("Indian group add member error", error);
            setStatus("Member add nahi hua: " + (error?.code || "unknown") + " — " + (error?.message || "No details"));
            add.disabled = false;
          }
        }, "Add " + (profile.displayName || "member") + " to group");
        row.append(name, add);
        results.appendChild(row);
      });
      setStatus(matches.length + " registered users mile.");
    } catch (error) {
      console.error("Indian group member search error", error);
      setStatus("User search error: " + (error?.code || "unknown") + " — " + (error?.message || "No details"));
    }
  }

  async function sendGroupMessage() {
    if (!currentUser || !activeGroupId || !groupMode) return;
    const input = el("indianUnifiedGroupText");
    const message = safe(input?.value, 2000);
    const selectedAttachment = window.getIndianSelectedMessageAttachment?.() || null;
    if (!message && !selectedAttachment) return;
    const send = el("indianUnifiedGroupSend");
    if (send) send.disabled = true;
    try {
      const attachment = selectedAttachment
        ? await window.uploadIndianMessageAttachment(selectedAttachment.file, selectedAttachment.type)
        : null;
      const payload = {
        senderId: currentUser.uid,
        senderName: safe(currentUser.displayName || currentUser.email || "Indian User", 60),
        senderPhotoURL: currentPhoto(),
        text: message,
        createdAt: serverTimestamp(),
        createdAtMs: Date.now()
      };
      if (attachment) payload.attachment = {
        type: attachment.type === "video" ? "video" : "image",
        name: safe(attachment.name || (attachment.type === "video" ? "video" : "photo"), 180),
        url: attachment.url,
        publicId: safe(attachment.publicId || "", 240)
      };
      await addDoc(collection(db, "groups", activeGroupId, "messages"), payload);
      if (input) input.value = "";
      window.clearIndianSelectedMessageAttachment?.();
      if (send) { send.hidden = true; send.style.display = "none"; }
      if (typeof window.indianUpdateChatSendVisibility === "function") window.indianUpdateChatSendVisibility();
      setStatus("");
    } catch (error) {
      console.error("Indian group send error", error);
      setStatus("Message send error: " + (error?.code || "unknown") + " — " + (error?.message || "No details"));
    } finally {
      if (send) send.disabled = false;
    }
  }

  window.indianFilterGroupMessages = function(value) {
    groupMessageSearch = safe(value,120).toLowerCase();
    renderGroupMessages(groupMessageRows);
  };
  window.openIndianGroupJoinRequest = async function(requestId) {
    let request = incomingGroupJoinRequests.find(item => item.id === requestId) ||
      outgoingGroupJoinRequests.find(item => item.id === requestId);
    if (!request) {
      try {
        const snap = await getDoc(doc(db, "groupJoinRequests", requestId));
        if (snap.exists()) request = { id: snap.id, ...(snap.data() || {}) };
      } catch (error) { console.warn("Group request notification target could not load:", error); }
    }
    if (!request) return;
    let group = groupCache.find(item => item.id === request.groupId);
    if (!group && currentUser &&
        (request.creatorUid === currentUser.uid ||
         (request.requesterUid === currentUser.uid && request.status === "accepted"))) {
      try {
        const groupSnap = await getDoc(doc(db, "groups", request.groupId));
        if (groupSnap.exists()) {
          group = { id: groupSnap.id, ...(groupSnap.data() || {}) };
          if (!groupCache.some(item => item.id === group.id)) groupCache.unshift(group);
        }
      } catch (error) { console.warn("Group notification conversation could not open:", error); }
    }
    if (group && request.creatorUid === currentUser?.uid) openGroup(group.id);
    else if (group && request.requesterUid === currentUser?.uid && request.status === "accepted") openGroup(group.id);
  };
  window.indianCloseGroupMode = closeGroupMode;

  function ensureGroupSearchResults() {
    const input = el("conversationSearchBox");
    const userResults = el("messageUserResults");
    if (!input || !userResults) return null;
    let area = el("indianGroupChatSearchResults");
    if (!area) {
      area = document.createElement("section");
      area.id = "indianGroupChatSearchResults";
      area.setAttribute("aria-label", "Matching groups");
      area.setAttribute("aria-live", "polite");
      userResults.insertAdjacentElement("afterend", area);
      input.addEventListener("input", renderGroupSearchResults);
    }
    return area;
  }

  function renderGroupSearchResults() {
    const input = el("conversationSearchBox");
    const area = ensureGroupSearchResults();
    if (!input || !area) return;
    const term = String(input.value || "").trim().toLowerCase();
    area.replaceChildren();
    if (!term) { area.hidden = true; return; }
    area.hidden = false;
    const heading = document.createElement("h3");
    heading.textContent = "Matching groups";
    area.appendChild(heading);
    const loading = document.createElement("p");
    loading.textContent = "Searching group names…";
    area.appendChild(loading);
    getDocs(collection(db, "publicGroupDirectory")).then(snapshot => {
      if (safe(input.value, 80).toLowerCase() !== term) return;
      area.replaceChildren(heading);
      const matches = snapshot.docs.map(item => ({ id: item.id, ...(item.data() || {}) }))
        .filter(group => safe(group.name, 60).toLowerCase().includes(term)).slice(0, 20);
      if (!matches.length) {
        const empty = document.createElement("p");
        empty.textContent = "No matching groups found.";
        area.appendChild(empty);
        return;
      }
      matches.forEach(group => {
        const item = document.createElement("div");
        item.className = "conversationCard";
        const name = document.createElement("strong");
        name.textContent = group.name || "Unnamed group";
        const avatar = document.createElement("span");
        avatar.textContent = "👥";
        if (group.photoURL) {
          const photo = document.createElement("img");
          photo.src = group.photoURL; photo.alt = (group.name || "Group") + " photo"; photo.width = 44; photo.height = 44;
          photo.style.cssText = "width:44px;height:44px;object-fit:cover;border-radius:50%;cursor:pointer;";
          photo.setAttribute("role", "button"); photo.tabIndex = 0;
          photo.addEventListener("click", event => { event.stopPropagation(); window.openIndianPhoto?.(group.photoURL, photo.alt); });
          photo.addEventListener("keydown", event => { if (event.key === "Enter" || event.key === " ") { event.preventDefault(); window.openIndianPhoto?.(group.photoURL, photo.alt); } });
          avatar.replaceChildren(photo);
        }
        const isMember = groupCache.some(joined => joined.id === group.id);
        const previousRequest = outgoingGroupJoinRequests.find(request => request.groupId === group.id);
        const pending = previousRequest?.status === "pending";
        const declined = previousRequest?.status === "declined";
        const accepted = previousRequest?.status === "accepted";
        const button = createActionButton(
          isMember ? "Open Group Chat" : !groupJoinRequestsReady ? "Loading Requests…" :
            pending ? "Request Sent" : declined ? "Request Declined" : accepted ? "Accepted" : "Start Group Chat Request",
          async () => {
            if (isMember) {
              const layout = el("messagesLayout"), results = el("messageUserResults");
              if (layout) layout.style.display = "";
              if (results) { results.hidden = true; results.replaceChildren(); }
              area.hidden = true; input.value = ""; openGroup(group.id);
            } else {
              button.disabled = true;
              try { await sendGroupJoinRequest(group); button.textContent = "Request Sent"; }
              catch(error) { setStatus("Group request nahi bheji gayi: " + safe(error?.message || error, 180)); button.disabled = false; }
            }
          },
          (isMember ? "Open group chat " : "Request to join ") + (group.name || "Unnamed group")
        );
        if (pending || declined || accepted || !groupJoinRequestsReady) button.disabled = true;
        item.append(avatar, name, button);
        area.appendChild(item);
      });
    }).catch(error => {
      loading.textContent = "Group search error: " + safe(error?.message || error, 160);
    });
  }

  function refreshChatList() {
    if (typeof window.renderConversationList === "function") {
      window.renderConversationList();
    } else {
      renderGroupCards();
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    installConversationHooks();
    el("indianCreateGroupButton")?.addEventListener("click", createGroup);
    ensureGroupControls();
    refreshChatList();
  });

  onAuthStateChanged(auth, user => {
    const nextUid = user?.uid || "";
    const previousUid = currentUser?.uid || "";
    if (nextUid !== previousUid) {
      if (groupsUnsubscribe) groupsUnsubscribe();
      groupsUnsubscribe = null;
      groupJoinUnsubscribes.forEach(stop => { try { stop(); } catch (error) {} });
      groupJoinUnsubscribes = [];
      incomingGroupJoinRequests = [];
      outgoingGroupJoinRequests = [];
      incomingGroupJoinReady = false;
      outgoingGroupJoinReady = false;
      groupJoinRequestsReady = false;
      clearGroupMessageListeners();
      closeGroupMode();
      groupCache = [];
      groupMessageRows = [];
      groupMessageSearch = "";
      activeGroup = null;
      activeGroupId = "";
      renderGroupCards();
    }
    currentUser = user || null;
    if (!currentUser) {
      setStatus("Sign in to use group chats.");
      return;
    }

    startGroupJoinListeners(currentUser.uid);
    if (groupsUnsubscribe) groupsUnsubscribe();
    groupsUnsubscribe = null;
    const membershipQuery = query(
      collection(db, "groups"),
      where("members", "array-contains", currentUser.uid)
    );
    groupsUnsubscribe = onSnapshot(membershipQuery, snapshot => {
      const previousGroups = new Map(groupCache.map(group => [group.id, group]));
      groupCache = snapshot.docs.map(item => Object.assign(
        {},
        previousGroups.get(item.id) || {},
        item.data() || {},
        { id: item.id }
      ));
      groupCache.forEach(group => { syncPublicGroupDirectory(group); });
      syncGroupMessageListeners();
      refreshChatList();
      if (activeGroupId) {
        const latest = groupCache.find(item => item.id === activeGroupId);
        if (latest) {
          activeGroup = latest;
          renderGroupHeader();
        }
      }
      setStatus("");
    }, error => {
      console.error("Indian group list read error", error, {
        uid: currentUser?.uid,
        projectId: apps[0]?.options?.projectId
      });
      const uidTail = currentUser?.uid ? currentUser.uid.slice(-6) : "not-signed-in";
      const project = apps[0]?.options?.projectId || "unknown-project";
      setStatus("Groups load error: " + (error?.code || "unknown") + " — " +
        (error?.message || "No details") + " | Account UID ending: " + uidTail +
        " | Firebase project: " + project);
    });
  });
})();
