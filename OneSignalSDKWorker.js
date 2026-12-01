importScripts("https://cdn.onesignal.com/sdks/web/v16/OneSignalSDK.sw.js");

/*
 * Indian app-shell cache.
 * OneSignal continues to own the /Indian/ service-worker scope and push events.
 * Cache the public app shell during installation so a first online visit can
 * still open the basic Home page after the browser is closed and reopened offline.
 */
const INDIAN_APP_CACHE = "indian-app-shell-v2";
const INDIAN_LEGACY_CACHE = "indian-app-shell-v1";
const INDIAN_APP_BASE = new URL("./", self.location.href);

const INDIAN_APP_SHELL_FILES = [
  "./",
  "./index.html",
  "./manifest.webmanifest",
  "./style.css",
  "./site-polish.css",
  "./stories.css",
  "./shorts.css",
  "./uran-social.js",
  "./friend-requests.js",
  "./group-chat.js",
  "./uran-editor.js",
  "./uran-upload-flow.js",
  "./css-test/indian-logo.webp",
  "./css-test/indian-pwa-icon-192.png"
];

function indianAppUrl(relativePath) {
  return new URL(relativePath, INDIAN_APP_BASE).href;
}

async function indianPrecacheAppShell() {
  const cache = await caches.open(INDIAN_APP_CACHE);

  // Each request is best-effort. A temporarily missing optional asset must not
  // prevent OneSignal push notifications or the service worker from installing.
  await Promise.all(INDIAN_APP_SHELL_FILES.map(async function(relativePath) {
    const url = indianAppUrl(relativePath);
    try {
      const response = await fetch(url, { cache: "reload" });
      if (response && response.ok && response.type === "basic") {
        await cache.put(url, response.clone());
      }
    } catch (error) {
      // The normal online visit can still populate this resource through fetch.
    }
  }));
}

self.addEventListener("install", function(event) {
  event.waitUntil((async function() {
    await self.skipWaiting();
    await indianPrecacheAppShell();
  })());
});

self.addEventListener("activate", function(event) {
  event.waitUntil((async function() {
    await self.clients.claim();

    // Retain the previous cache until the new cache has a usable Home page.
    const currentCache = await caches.open(INDIAN_APP_CACHE);
    const cachedHome = await currentCache.match(indianAppUrl("./index.html"))
      || await currentCache.match(indianAppUrl("./"));
    if (cachedHome) {
      await caches.delete(INDIAN_LEGACY_CACHE);
    }
  })());
});

self.addEventListener("fetch", function(event) {
  const request = event.request;
  if (request.method !== "GET") return;

  let url;
  try {
    url = new URL(request.url);
  } catch (error) {
    return;
  }

  if (url.origin !== self.location.origin || !url.pathname.startsWith("/Indian/")) return;
  // Firebase Messaging has its own /Indian/fcm/ worker. Do not intercept it.
  if (url.pathname.includes("/fcm/") || /OneSignalSDKWorker\\.js$/.test(url.pathname)) return;

  const eligible = request.mode === "navigate"
    || ["style", "script", "image", "font", "manifest"].includes(request.destination);
  if (!eligible) return;

  event.respondWith((async function() {
    const cache = await caches.open(INDIAN_APP_CACHE);
    const matchOptions = request.mode === "navigate" ? { ignoreSearch: true } : undefined;

    // Keep the existing network-first policy so online users receive deployed fixes.
    let response = null;
    try {
      response = await fetch(request);
    } catch (error) {
      response = null;
    }

    if (response) {
      if (response.ok && response.type === "basic") {
        try {
          await cache.put(request, response.clone());
        } catch (cacheError) {
          // A cache write failure must not block a successful network response.
        }
      }
      return response;
    }

    // Offline: use the exact cached resource first.
    let cached = await cache.match(request, matchOptions);
    if (cached) return cached;

    // If an older app-shell cache exists, use it while the new cache warms up.
    const cacheNames = await caches.keys();
    if (cacheNames.includes(INDIAN_LEGACY_CACHE)) {
      const legacyCache = await caches.open(INDIAN_LEGACY_CACHE);
      cached = await legacyCache.match(request, matchOptions);
      if (cached) return cached;
    }

    // Any in-scope navigation can fall back to the cached Home document,
    // including links that contain query parameters.
    if (request.mode === "navigate") {
      cached = await cache.match(indianAppUrl("./index.html"))
        || await cache.match(indianAppUrl("./"));
      if (!cached && cacheNames.includes(INDIAN_LEGACY_CACHE)) {
        const legacyCache = await caches.open(INDIAN_LEGACY_CACHE);
        cached = await legacyCache.match(indianAppUrl("./index.html"))
          || await legacyCache.match(indianAppUrl("./"));
      }
      if (cached) return cached;
    }

    return Response.error();
  })());
});
