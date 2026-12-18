/* Indian chat screen-reader announcements.
   The message history stays aria-live="off"; only one concise message is announced. */
(function () {
  "use strict";

  function install() {
    const box = document.getElementById("chatMessages");
    if (!box || box.dataset.indianAnnouncementsInstalled === "true") return;
    box.dataset.indianAnnouncementsInstalled = "true";

    let live = document.getElementById("indianChatMessageAnnouncement");
    if (!live) {
      live = document.createElement("div");
      live.id = "indianChatMessageAnnouncement";
      live.setAttribute("role", "status");
      live.setAttribute("aria-live", "polite");
      live.setAttribute("aria-atomic", "true");
      live.style.cssText = "position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0;";
      box.insertAdjacentElement("afterend", live);
    }

    let pendingInitialAnnouncement = false;
    let knownIds = new Set();
    let lastAnnouncedId = "";
    let conversationKey = "";

    function isChatOpen() {
      return document.body.classList.contains("indian-chat-open") ||
        document.body.classList.contains("indian-chat-group");
    }

    function currentConversationKey() {
      const title = document.getElementById("chatTitle")?.textContent?.trim() || "";
      const group = document.body.classList.contains("indian-chat-group");
      const personId = window.indianSelectedConversationPersonId;
      return (group ? "group:" : "personal:") + (group ? title : String(personId || title));
    }

    function messageNodes() {
      return Array.from(box.querySelectorAll(".chatMessage[data-message-id], .messageBubble[data-message-id]"));
    }

    function messageId(node) {
      return String(node.dataset.messageId || "");
    }

    function messageAnnouncement(node, initial) {
      const clone = node.cloneNode(true);
      clone.querySelectorAll("button, a, details, small, .messageReactionBar, .messageReactions, .chatMessageMore, .chatMessageTime").forEach(item => item.remove());
      const authorNode = clone.querySelector(".chatMessageAuthor, strong");
      const author = (authorNode?.textContent || "").trim();
      if (authorNode) authorNode.remove();
      const content = (clone.textContent || "").replace(/\s+/g, " ").trim();
      const body = content.slice(0, 350) || "an attachment";
      const mine = node.classList.contains("mine") || node.classList.contains("sent");
      if (initial) return mine
        ? "Latest message you sent: " + body
        : "Latest message from " + (author || "the other person") + ": " + body;
      return mine
        ? "You sent: " + body
        : "New message from " + (author || "the other person") + ": " + body;
    }

    function announce(node, initial) {
      const text = messageAnnouncement(node, initial);
      live.textContent = "";
      window.setTimeout(() => { live.textContent = text; }, 40);
    }

    function inspect(records) {
      if (!isChatOpen()) return;
      const key = currentConversationKey();
      if (key !== conversationKey) {
        conversationKey = key;
        pendingInitialAnnouncement = true;
        knownIds = new Set();
        lastAnnouncedId = "";
      }

      for (const record of records) {
        if (record.type === "attributes" &&
            record.attributeName === "data-indian-chat-initialized") {
          pendingInitialAnnouncement = true;
          knownIds = new Set();
          lastAnnouncedId = "";
        }
      }

      if (box.dataset.indianChatInitialized !== "true") {
        pendingInitialAnnouncement = true;
        return;
      }

      const nodes = messageNodes();
      if (!nodes.length) {
        pendingInitialAnnouncement = false;
        knownIds = new Set();
        lastAnnouncedId = "";
        return;
      }
      const ids = nodes.map(messageId).filter(Boolean);
      const latest = nodes[nodes.length - 1];
      const latestId = messageId(latest);

      if (pendingInitialAnnouncement) {
        pendingInitialAnnouncement = false;
        knownIds = new Set(ids);
        lastAnnouncedId = latestId;
        announce(latest, true);
        return;
      }

      const latestIsNew = !!latestId && !knownIds.has(latestId);
      ids.forEach(id => knownIds.add(id));
      if (latestIsNew && latestId !== lastAnnouncedId) {
        lastAnnouncedId = latestId;
        announce(latest, false);
      } else if (latestId) {
        lastAnnouncedId = latestId;
      }
    }

    const observer = new MutationObserver(inspect);
    observer.observe(box, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeOldValue: true,
      attributeFilter: ["data-indian-chat-initialized"]
    });

    // Cover a chat that was already open when this module finished loading.
    inspect([]);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", install, { once: true });
  } else {
    install();
  }
})();
