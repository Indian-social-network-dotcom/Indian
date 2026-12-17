import { getApps } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-app.js";
import { getAuth, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-auth.js";
import { getFirestore, doc, getDoc, setDoc, serverTimestamp } from "https://www.gstatic.com/firebasejs/12.19.0/firebase-firestore.js";

/*
 * Indian E2EE foundation.
 * Private keys are kept in IndexedDB as CryptoKey objects. The server receives
 * only public keys and a recovery-code-encrypted private-key backup.
 * This module intentionally does not silently fall back to plaintext.
 */
(function () {
  "use strict";
  const apps = getApps();
  if (!apps.length || !globalThis.crypto || !crypto.subtle) return;
  const auth = getAuth(apps[0]);
  const db = getFirestore(apps[0]);
  const encoder = new TextEncoder();
  const decoder = new TextDecoder();
  const DB_NAME = "indian-e2ee-v1";
  const STORE = "deviceKeys";
  let currentUser = null;
  let privateKey = null;
  let publicJwk = null;

  const bytes = n => crypto.getRandomValues(new Uint8Array(n));
  const b64 = value => btoa(String.fromCharCode(...new Uint8Array(value)))
    .replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
  const unb64 = value => {
    const text = String(value).replace(/-/g, "+").replace(/_/g, "/");
    const padded = text + "=".repeat((4 - text.length % 4) % 4);
    return Uint8Array.from(atob(padded), c => c.charCodeAt(0));
  };
  const clean = (value, max = 200) => String(value || "").trim().slice(0, max);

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

  async function saveDeviceKey(uid, key, pub) {
    const database = await openKeyDb();
    await new Promise((resolve, reject) => {
      const tx = database.transaction(STORE, "readwrite");
      tx.objectStore(STORE).put({ privateKey: key, publicJwk: pub }, uid);
      tx.oncomplete = resolve;
      tx.onerror = () => reject(tx.error || new Error("Could not save this device key."));
    });
    database.close();
  }

  async function loadDeviceKey(uid) {
    const database = await openKeyDb();
    const result = await new Promise((resolve, reject) => {
      const tx = database.transaction(STORE, "readonly");
      const request = tx.objectStore(STORE).get(uid);
      request.onsuccess = () => resolve(request.result || null);
      request.onerror = () => reject(request.error);
    });
    database.close();
    if (result) {
      privateKey = result.privateKey;
      publicJwk = result.publicJwk;
    }
    return !!result;
  }

  async function deriveBackupKey(code, salt) {
    const material = await crypto.subtle.importKey("raw", encoder.encode(code), "PBKDF2", false, ["deriveKey"]);
    return crypto.subtle.deriveKey(
      { name: "PBKDF2", salt, iterations: 310000, hash: "SHA-256" },
      material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]
    );
  }

  function newRecoveryCode() {
    return b64(bytes(24));
  }

  async function setup() {
    if (!currentUser) throw new Error("Sign in first.");
    if (await loadDeviceKey(currentUser.uid)) return { alreadySetUp: true };
    const pair = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
    const privateJwk = await crypto.subtle.exportKey("jwk", pair.privateKey);
    const pub = await crypto.subtle.exportKey("jwk", pair.publicKey);
    const recoveryCode = newRecoveryCode();
    const salt = bytes(16);
    const iv = bytes(12);
    const backupKey = await deriveBackupKey(recoveryCode, salt);
    const ciphertext = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv }, backupKey, encoder.encode(JSON.stringify(privateJwk))
    );
    const importedPrivate = await crypto.subtle.importKey(
      "jwk", privateJwk, { name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]
    );
    await setDoc(doc(db, "e2eePublicKeys", currentUser.uid), {
      uid: currentUser.uid, algorithm: "ECDH-P256-HKDF-SHA256-AES256GCM",
      publicKey: pub, version: 1, updatedAt: serverTimestamp()
    });
    await setDoc(doc(db, "userEncryptionKeys", currentUser.uid), {
      uid: currentUser.uid, version: 1, kdf: "PBKDF2-SHA256-310000",
      cipher: "AES-256-GCM", salt: b64(salt), iv: b64(iv),
      encryptedPrivateKey: b64(ciphertext), createdAt: serverTimestamp(), updatedAt: serverTimestamp()
    });
    await saveDeviceKey(currentUser.uid, importedPrivate, pub);
    privateKey = importedPrivate;
    publicJwk = pub;
    return { recoveryCode, alreadySetUp: false };
  }

  async function restore(recoveryCode) {
    if (!currentUser) throw new Error("Sign in first.");
    const code = clean(recoveryCode, 100);
    if (code.length < 20) throw new Error("Recovery Code sahi tarah enter karein.");
    const backupSnap = await getDoc(doc(db, "userEncryptionKeys", currentUser.uid));
    if (!backupSnap.exists()) throw new Error("Is account ka encrypted key backup nahi mila.");
    const backup = backupSnap.data();
    const salt = unb64(backup.salt);
    const iv = unb64(backup.iv);
    const key = await deriveBackupKey(code, salt);
    let privateJwk;
    try {
      const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key, unb64(backup.encryptedPrivateKey));
      privateJwk = JSON.parse(decoder.decode(plain));
    } catch (_) {
      throw new Error("Recovery Code galat hai ya backup kharab hai.");
    }
    const publicSnap = await getDoc(doc(db, "e2eePublicKeys", currentUser.uid));
    if (!publicSnap.exists()) throw new Error("Public encryption key nahi mili.");
    const pub = publicSnap.data().publicKey;
    privateKey = await crypto.subtle.importKey(
      "jwk", privateJwk, { name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]
    );
    publicJwk = pub;
    await saveDeviceKey(currentUser.uid, privateKey, publicJwk);
    return { restored: true };
  }

  async function ensureReady() {
    if (!currentUser) throw new Error("Sign in first.");
    if (privateKey) return true;
    return loadDeviceKey(currentUser.uid);
  }

  async function getPublicKey(uid) {
    const snap = await getDoc(doc(db, "e2eePublicKeys", uid));
    if (!snap.exists()) throw new Error("Chat participant ne abhi secure messaging setup nahi kiya hai.");
    return snap.data().publicKey;
  }

  async function wrappingKey(peerPublicJwk, salt) {
    const peer = await crypto.subtle.importKey("jwk", peerPublicJwk, { name: "ECDH", namedCurve: "P-256" }, false, []);
    const bits = await crypto.subtle.deriveBits({ name: "ECDH", public: peer }, privateKey, 256);
    const material = await crypto.subtle.importKey("raw", bits, "HKDF", false, ["deriveKey"]);
    return crypto.subtle.deriveKey(
      { name: "HKDF", hash: "SHA-256", salt, info: encoder.encode("Indian-E2EE-message-key-v1") },
      material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]
    );
  }

  async function encryptForRecipients(payload, recipientUids) {
    if (!(await ensureReady())) throw new Error("Is device par secure key nahi hai. Recovery Code restore karein.");
    const uids = Array.from(new Set([currentUser.uid, ...(recipientUids || [])].map(String)));
    const contentKey = await crypto.subtle.generateKey({ name: "AES-GCM", length: 256 }, true, ["encrypt", "decrypt"]);
    const payloadIv = bytes(12);
    const ciphertext = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv: payloadIv }, contentKey, encoder.encode(JSON.stringify(payload))
    );
    const rawContentKey = await crypto.subtle.exportKey("raw", contentKey);
    const envelopes = {};
    for (const uid of uids) {
      const peerPublic = uid === currentUser.uid ? publicJwk : await getPublicKey(uid);
      const salt = bytes(16);
      const iv = bytes(12);
      const wrapKey = await wrappingKey(peerPublic, salt);
      const wrapped = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, wrapKey, rawContentKey);
      envelopes[uid] = { salt: b64(salt), iv: b64(iv), wrappedKey: b64(wrapped) };
    }
    return {
      version: 1, algorithm: "ECDH-P256-HKDF-SHA256-AES256GCM",
      senderPublicKey: publicJwk, payloadIv: b64(payloadIv),
      ciphertext: b64(ciphertext), keyEnvelopes: envelopes
    };
  }

  async function decryptMessage(e2ee) {
    if (!(await ensureReady())) throw new Error("Is device par secure key nahi hai. Recovery Code restore karein.");
    const envelope = e2ee && e2ee.keyEnvelopes && e2ee.keyEnvelopes[currentUser.uid];
    if (!envelope) throw new Error("Is message ke liye aapka encryption key envelope nahi mila.");
    const salt = unb64(envelope.salt);
    const iv = unb64(envelope.iv);
    const wrapKey = await wrappingKey(e2ee.senderPublicKey, salt);
    const rawKey = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, wrapKey, unb64(envelope.wrappedKey));
    const contentKey = await crypto.subtle.importKey("raw", rawKey, { name: "AES-GCM" }, false, ["decrypt"]);
    const plain = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv: unb64(e2ee.payloadIv) }, contentKey, unb64(e2ee.ciphertext)
    );
    return JSON.parse(decoder.decode(plain));
  }

  window.IndianMessageCrypto = {
    setup, restore, ensureReady, getPublicKey, encryptForRecipients, decryptMessage,
    get isReady() { return !!privateKey; }
  };
  onAuthStateChanged(auth, async user => {
    currentUser = user || null;
    privateKey = null;
    publicJwk = null;
    if (currentUser) {
      try { await loadDeviceKey(currentUser.uid); }
      catch (error) { console.warn("Indian E2EE device key could not load:", error); }
    }
    window.dispatchEvent(new CustomEvent("indian-e2ee-state", {
      detail: { signedIn: !!currentUser, ready: !!privateKey }
    }));
  });
})();
