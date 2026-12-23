package com.aetherweb.app

/**
 * Self-hosted, zero-CDN Offline Progressive Web App (PWA) bundle served from `:8080`.
 *
 * Allows any Android/iPhone/Windows/Mac browser that joins AirChat's local hotspot ONCE
 * to cache the portal shell permanently offline (Service Worker + Web App Manifest + SVG icon),
 * eliminating the cold-start "need internet to install" wall.
 */
object OfflinePwaAssets {
    const val CACHE_VERSION = "airchat-pwa-v1"

    fun buildManifestJson(appName: String = "AirChat"): String {
        val safeName = appName.replace("\\", "\\\\").replace("\"", "\\\"")
        return """{
  "name": "$safeName Offline Mesh",
  "short_name": "$safeName",
  "description": "Infrastructure-free local chat, uncompressed file share, clipboard, and P2P video over local Wi-Fi.",
  "start_url": "/",
  "scope": "/",
  "display": "standalone",
  "orientation": "portrait-primary",
  "background_color": "#0b141a",
  "theme_color": "#0b141a",
  "icons": [
    {
      "src": "/pwa-icon.svg",
      "sizes": "any",
      "type": "image/svg+xml",
      "purpose": "any maskable"
    }
  ]
}"""
    }

    fun buildIconSvg(): String = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 192 192">
  <rect width="192" height="192" rx="40" fill="#0b141a"/>
  <circle cx="96" cy="96" r="64" fill="none" stroke="#25d366" stroke-width="6" stroke-opacity="0.35"/>
  <circle cx="96" cy="96" r="42" fill="none" stroke="#38bdf8" stroke-width="6" stroke-opacity="0.65"/>
  <circle cx="96" cy="96" r="16" fill="#25d366"/>
  <circle cx="52" cy="70" r="8" fill="#38bdf8"/>
  <circle cx="140" cy="70" r="8" fill="#38bdf8"/>
  <circle cx="96" cy="142" r="8" fill="#25d366"/>
  <line x1="96" y1="96" x2="52" y2="70" stroke="#38bdf8" stroke-width="4" stroke-opacity="0.7"/>
  <line x1="96" y1="96" x2="140" y2="70" stroke="#38bdf8" stroke-width="4" stroke-opacity="0.7"/>
  <line x1="96" y1="96" x2="96" y2="142" stroke="#25d366" stroke-width="4" stroke-opacity="0.8"/>
</svg>"""

    fun buildServiceWorkerJs(): String = """const CACHE_NAME = '$CACHE_VERSION';
const PRECACHE_URLS = ['/', '/manifest.webmanifest', '/pwa-icon.svg', '/offline.html'];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME)
      .then((cache) => cache.addAll(PRECACHE_URLS))
      .then(() => self.skipWaiting())
      .catch(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);

  // Never intercept WebSockets, APK streams, or large file downloads/uploads
  if (
    url.pathname.startsWith('/ws') ||
    url.pathname.startsWith('/upload') ||
    url.pathname.startsWith('/download') ||
    url.pathname.startsWith('/apk') ||
    url.pathname.startsWith('/files/')
  ) {
    return;
  }

  // Cache-first for static app shell icon & manifest
  if (url.pathname === '/pwa-icon.svg' || url.pathname === '/manifest.webmanifest') {
    event.respondWith(
      caches.match(req).then((cached) => cached || fetch(req).then((res) => {
        const clone = res.clone();
        caches.open(CACHE_NAME).then((c) => c.put(req, clone)).catch(() => {});
        return res;
      }))
    );
    return;
  }

  // Network-first with offline cache fallback for HTML & lightweight JSON history/files
  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res && res.status === 200) {
          const clone = res.clone();
          caches.open(CACHE_NAME).then((c) => c.put(req, clone)).catch(() => {});
        }
        return res;
      })
      .catch(() => caches.match(req).then((cached) => cached || (req.mode === 'navigate' ? caches.match('/offline.html') : undefined)))
  );
});
"""

    fun buildOfflineFallbackHtml(): String = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="theme-color" content="#0b141a">
<title>AirChat · Out of Range</title>
<style>
  body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center; background:#0b141a; color:#eef3f6; font-family:system-ui,-apple-system,sans-serif; padding:20px; }
  .card { max-width:360px; background:#111c23; border:1px solid #23333d; border-radius:20px; padding:24px; text-align:center; }
  h1 { font-size:19px; margin:0 0 8px; }
  p { font-size:13.5px; color:#8b9fa9; line-height:1.5; margin:0 0 18px; }
  button { background:#25d366; color:#062111; border:none; border-radius:12px; padding:12px 18px; font-weight:800; font-size:14px; cursor:pointer; width:100%; }
</style>
</head>
<body>
  <div class="card">
    <h1>AirChat Host Out of Range</h1>
    <p>This app shell is cached offline on your device. Move back into range of the AirChat hotspot and reconnect to resume live chat, files, and video.</p>
    <button onclick="location.href='/'">Retry Local Connection</button>
  </div>
</body>
</html>"""
}
