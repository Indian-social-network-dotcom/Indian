import { getApps } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import { getAuth, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";

/*
 * Read-only compatibility for messages encrypted by the previous E2EE version.
 * This module never creates keys, writes key backups, or encrypts new messages.
 * Old messages can be decrypted only on a device that already has its original
 * private CryptoKey in IndexedDB.
 */
(function () {
  "use strict";
  const apps = getApps();
  if (!apps.length || !globalThis.crypto || !crypto.subtle) return;
  const auth = getAuth(apps[0]);
  const encoder = new TextEncoder();
  const decoder = new TextDecoder();
  const DB_NAME = "indian-e2ee-v1";
  const STORE = "deviceKeys";
  let currentUser = null;
  let privateKey = null;
  let publicJwk = null;

  const unb64 = value => {
    const text = String(value || "").replace(/-/g, "+").replace(/_/g, "/");
    const padded = text + "=".repeat((4 - text.length % 4) % 4);
    return Uint8Array.from(atob(padded), c => c.charCodeAt(0));
  };

  function openKeyDb() {
    return new Promise((resolve, reject) => {
      const request = indexedDB.open(DB_NAME, 1);
      request.onupgradeneeded = () => {
        if (!request.result.objectStoreNames.contains(STORE)) request.result.createObjectStore(STORE);
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error || new Error("Device key storage unavailable."));
    });
  }

  async function loadDeviceKey(uid) {
    const database = await openKeyDb();
    const result = await new Promise((resolve, reject) => {
      const tx = database.transaction(STORE, "readonly");
      const request = tx.objectStore(STORE).get(uid);
      request.onsuccess = () => resolve(request.result || null);
      request.onerror = () => reject(request.error || new Error("Device key could not be read."));
    });
    database.close();
    if (result && result.privateKey) {
      privateKey = result.privateKey;
      publicJwk = result.publicJwk || null;
      return true;
    }
    return false;
  }

  async function ensureLocalKey() {
    if (!currentUser && auth.currentUser) currentUser = auth.currentUser;
    if (!currentUser) throw new Error("Sign in first.");
    if (privateKey) return true;
    const ready = await loadDeviceKey(currentUser.uid);
    if (!ready) throw new Error("Is device par purani encryption key nahi mili. Purani encrypted chat ke liye Recovery Code ki zaroorat ho sakti hai.");
    return true;
  }

  async function wrappingKey(peerPublicJwk, salt) {
    const peer = await crypto.subtle.importKey(
      "jwk", peerPublicJwk, { name: "ECDH", namedCurve: "P-256" }, false, []
    );
    const bits = await crypto.subtle.deriveBits(
      { name: "ECDH", public: peer }, privateKey, 256
    );
    const material = await crypto.subtle.importKey("raw", bits, "HKDF", false, ["deriveKey"]);
    return crypto.subtle.deriveKey(
      { name: "HKDF", hash: "SHA-256", salt, info: encoder.encode("Indian-E2EE-message-key-v1") },
      material, { name: "AES-GCM", length: 256 }, false, ["decrypt"]
    );
  }

  async function decryptMessage(e2ee) {
    await ensureLocalKey();
    if (!e2ee || e2ee.version !== 1 || e2ee.algorithm !== "ECDH-P256-HKDF-SHA256-AES256GCM") {
      throw new Error("Encrypted message format supported nahi hai.");
    }
    const envelope = e2ee.keyEnvelopes && e2ee.keyEnvelopes[currentUser.uid];
    if (!envelope) throw new Error("Is message ke liye aapki purani encryption key nahi mili.");
    const wrapKey = await wrappingKey(e2ee.senderPublicKey, unb64(envelope.salt));
    const rawKey = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(envelope.iv) }, wrapKey, unb64(envelope.wrappedKey)
    );
    const contentKey = await crypto.subtle.importKey(
      "raw", rawKey, { name: "AES-GCM" }, false, ["decrypt"]
    );
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(e2ee.payloadIv) }, contentKey, unb64(e2ee.ciphertext)
    );
    return JSON.parse(decoder.decode(plain));
  }

  async function decryptAttachment(metadata, url) {
    await ensureLocalKey();
    if (!metadata || metadata.version !== 1 || !url ||
        !/^https:\/\/res\.cloudinary\.com\//.test(String(url))) {
      throw new Error("Encrypted attachment details valid nahi hain.");
    }
    const envelope = metadata.keyEnvelopes && metadata.keyEnvelopes[currentUser.uid];
    if (!envelope) throw new Error("Is attachment ke liye aapki purani encryption key nahi mili.");
    const response = await fetch(url, { credentials: "omit", cache: "no-store" });
    if (!response.ok) throw new Error("Encrypted attachment download nahi ho saka.");
    const encryptedBytes = await response.arrayBuffer();
    const wrapKey = await wrappingKey(metadata.senderPublicKey, unb64(envelope.salt));
    const rawKey = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(envelope.iv) }, wrapKey, unb64(envelope.wrappedKey)
    );
    const contentKey = await crypto.subtle.importKey(
      "raw", rawKey, { name: "AES-GCM" }, false, ["decrypt"]
    );
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(metadata.iv) }, contentKey, encryptedBytes
    );
    return new Blob([plain], { type: String(metadata.mimeType || "application/octet-stream").slice(0, 120) });
  }

  window.IndianMessageCrypto = {
    decryptMessage,
    decryptAttachment,
    get isReady() { return !!privateKey; }
  };

  onAuthStateChanged(auth, async user => {
    currentUser = user || null;
    privateKey = null;
    publicJwk = null;
    if (currentUser) {
      try { await loadDeviceKey(currentUser.uid); }
      catch (error) { console.warn("Indian legacy message key could not load:", error); }
    }
    window.dispatchEvent(new CustomEvent("indian-e2ee-state", {
      detail: { signedIn: !!currentUser, ready: !!privateKey, legacyOnly: true }
    }));
  });
})();
