# AirChat — Offline Local Chat, File Drop, Walkie-Talkie & HD Video

<p align="center">
  <strong>BitChat + LocalSend, without the chicken-and-egg problem.</strong><br>
  Zero-cloud BLE Mesh &amp; Wi-Fi LAN messaging, uncompressed file drops, walkie-talkie voice, and HD video — joinable from any phone or laptop browser with <strong>only 1 device needing the app</strong>.
</p>

<p align="center">
  <a href="https://github.com/karanraj-ux/AirChat/actions/workflows/android.yml">
    <img src="https://github.com/karanraj-ux/AirChat/actions/workflows/android.yml/badge.svg" alt="Android Build Status">
  </a>
  <a href="https://github.com/karanraj-ux/AirChat/releases/latest">
    <img src="https://img.shields.io/github/v/release/karanraj-ux/AirChat?label=Download%20APK&color=25D366" alt="Download Latest APK">
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-25D366.svg" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Cloud%20Servers-0-38BDF8.svg" alt="Zero Cloud">
  <img src="https://img.shields.io/badge/Wi--Fi%20Internet%20Impact-Zero-25D366.svg" alt="Zero Wi-Fi Disruption">
  <img src="https://img.shields.io/badge/License-MIT-blue.svg" alt="MIT License">
</p>

> **100% Pure Local-First.** AirChat never touches cloud servers, never requires accounts or phone numbers, and **stays passively on your existing Wi-Fi router** so both your phone's and laptop's normal internet stay 100% unaffected.

---

## 📱 Real App Screens

*Captured directly from the Jetpack Compose UI (`docs/screenshots/`):*

| Side-Rail Browser QR & Offline Controls | Walkie-Talkie, Voice & Local HD Video | Direct Local Wi-Fi Ringing |
| :---: | :---: | :---: |
| <img src="docs/screenshots/01_network_browser_qr.png" width="230" alt="Side-Rail Browser QR and Network Tab"> | <img src="docs/screenshots/02_voice_video_hub.png" width="230" alt="Walkie-Talkie, Local HD Video and Nearby Mesh"> | <img src="docs/screenshots/03_incoming_room_ring.png" width="230" alt="Incoming Direct Local Call"> |
| **Zero-Install Side-Rail Portal** (`http://<ip>:8080`), **1-Tap Offline APK Seeder**, Private Room Passcode, Direct Hub IP fallback, and No-Router Hotspot. | **Hold-to-Talk Walkie-Talkie** (headset-aware + echo-cancelled), **Local HD WebRTC Video**, **Group Voice Room**, and direct peer calling. | Instant room-to-room ringing across local Wi-Fi with full-screen Answer/Decline controls — **0 MB internet, zero SIM required**. |

---

## 🎯 The Real Problem AirChat Solves

Every offline messenger (like **BitChat** or **Bridgefy**) hits the same wall in real life:

1. **The Chicken-and-Egg Trap:** When the internet goes down — or when you want to chat and drop files with a classmate, coworker, or your own laptop right now — nobody else has the app installed, and there is no Play Store available offline.
2. **Text-Only Bluetooth Bottlenecks:** Pure BLE mesh is great when there is no router, but Bluetooth cannot transfer a 200 MB raw video, stream HD video calls, or carry instant multi-room walkie-talkie audio.
3. **Wi-Fi Disruption:** Many P2P apps hijack Wi-Fi Direct or force hotspots, killing internet access on your phone and laptop just to send a file or message.

### How AirChat Breaks All Three Limits

- **1 Phone Is Enough (Zero-Install Side-Rail Web Portal):** Open `http://<phone-ip>:8080` in **Chrome, Safari, Edge, or Firefox** on any Mac, Windows, Linux laptop, or iPhone. Zero SSL browser warnings. Snap the window to a **340 px side-rail** on the left edge of your screen for live local chat, drag-and-drop uncompressed files, and 2-way clipboard sync — while keeping full internet on both devices.
- **1-Tap Offline APK Seeder (`/download-apk`):** During an internet outage or in an offline hostel/office, flip the QR toggle to **Seed APK Offline**. Anyone nearby scans and downloads the signed `AirChat.apk` directly from your phone over local Wi-Fi with zero internet.
- **Higher-Level Local Networking Stack:** Automatically uses **Same-Router Wi-Fi LAN** (full speed, zero internet disruption) + **BLE Mesh Eco Standby** (when off-router) + **Optional No-Router Hotspot** (only when you explicitly tap it) + **Manual Direct Hub IP** (for strict college/office routers that block UDP multicast).

---

## ✨ Core Capabilities (Zero Bloat, 3 Focused Tabs)

### 1. 💬 `Nearby` — Fast Local Chat & Uncompressed File Drop
- **Reliability-First Local Messaging:** Open LAN discovery and plain HTTP `:8080` for zero dropped handshakes and zero SSL warnings, with optional **Passcode-Locked Rooms** enforced across the browser portal and intercom channels. Messages carry Room SQLite Delay-Tolerant Networking (DTN store-and-forward).
- **Zero-Compression File Sharing:** Drop RAW photos, PDFs, APKs, or large videos uncompressed at full Wi-Fi LAN speed (Data Saver compression stays strictly opt-in; 1 GB auto-managed local cache with 24 h cleanup).

### 2. 🎙️ `Voice & Video` — Walkie-Talkie, Group Audio & Local HD Video
- **Push-to-Talk Walkie-Talkie:** 16 kHz IMA-ADPCM voice with hardware `AcousticEchoCanceler`, automatic headset/Bluetooth routing, and locked-screen background readiness via `MeshForegroundService`.
- **Private Room Passcode Isolation:** Set an optional room passcode on shared hostel/office Wi-Fi — enforced via SHA-256 channel tags on intercom beacons, rings, and audio packets plus a passcode gate on the browser portal (`:8080`).
- **Local HD WebRTC Video (`:8443/video`):** Full-duplex 720p/480p/240p local video calls (`iceServers: []`, zero cloud STUN/relay) between Android apps and any desktop/iOS browser, upgraded cleanly to on-device TLS only when you launch video.
- **1-Tap Direct Room Ringing:** Ring discovered devices directly over local Wi-Fi with zero SIM or cloud signaling.

### 3. 📡 `Network` — Zero-Disruption Radio, Side-Rail Portal & APK Seeder
- **Pure Offline Local Stack:** Displays active Same-Router Wi-Fi LAN IP and BLE Mesh status with zero background cloud connections.
- **Responsive Side-Rail Web Portal (`http://<ip>:8080`):** Pure local HTML/CSS/JS served directly from Android with zero external CDNs — live WebSocket chat, unread tab badge & chime, full-window drag-and-drop file uploader with progress bar, shared file downloads, and 2-way Phone ↔ Laptop clipboard sync.
- **Strict-Router Escape Hatch:** Enter a peer's LAN IP directly (`Direct Peer / Hub IP`) to bypass router AP-isolation/multicast blocks.
- **OEM Battery Keep-Alive:** Opens Android's standard battery optimization settings so background local voice & chat survive aggressive OEM killers.

---

## 📊 How AirChat Compares

| Capability | **AirChat** | BitChat / Bridgefy | LocalSend | WhatsApp / Phone Link |
| :--- | :---: | :---: | :---: | :---: |
| **100% Zero-Cloud / Zero-Account** | ✅ Yes | ✅ Yes | ✅ Yes | ❌ Cloud & account required |
| **Works If Only 1 Person Has the App** | ✅ Browser Side-Rail + APK Seeder | ❌ Everyone must install | ❌ Everyone must install | ❌ Everyone must install |
| **Zero Impact on Phone & Laptop Internet** | ✅ Same-Router LAN default | ✅ BLE only | ✅ Same-Router LAN | ✅ Internet only |
| **Fast Local Chat + Clipboard Sync** | ✅ App & Side-Rail Browser | ⚠️ BLE text only | ❌ Files/text drop only | ⚠️ Requires internet |
| **Uncompressed High-Speed File Drop** | ✅ Full Wi-Fi LAN speed | ❌ BLE too slow | ✅ Full Wi-Fi LAN | ❌ Compressed / cloud |
| **Walkie-Talkie Voice + Local HD Video** | ✅ 0 MB LAN Audio & WebRTC | ❌ No audio/video | ❌ No audio/video | ❌ Requires internet |
| **Room Passcode Isolation on Shared Wi-Fi** | ✅ SHA-256 channel tag | ⚠️ Public broadcast | ⚠️ PIN per send | ✅ Account-based |

---

## 🛠️ Technical Architecture

```text
┌─────────────────────────────────────────────────────────────────────────┐
│                    Jetpack Compose UI (Material 3)                      │
│           Nearby (Chat)  ·  Voice & Video  ·  Network (QR/LAN)          │
├─────────────────────────────────────────────────────────────────────────┤
│                    MeshForegroundService (Pure Local)                   │
│  ┌─────────────────────┐ ┌─────────────────────┐ ┌───────────────────┐  │
│  │   IntercomEngine    │ │  WebServerManager   │ │ WifiSocketManager │  │
│  │ UDP Multicast + NSD │ │ Ktor HTTP :8080     │ │ Passive LAN TCP   │  │
│  │ Unicast + Hub IP    │ │ SideRailWebPortal   │ │ Direct Hub IP     │  │
│  │ SHA-256 Passcode    │ │ /download-apk       │ │ Soft 90s Discovery│  │
│  │ 16k ADPCM + AEC     │ │ On-demand TLS :8443 │ │                   │  │
│  └──────────┬──────────┘ └──────────┬──────────┘ └─────────┬─────────┘  │
├─────────────┴───────────────────────┴──────────────────────┴────────────┤
│       BleMeshManager (Eco Standby) · Room SQLite DTN · PortalCert       │
└─────────────────────────────────────────────────────────────────────────┘
```

- **100% Native Kotlin & Jetpack Compose** — MVVM + `StateFlow` architecture with zero external telemetry or cloud SDKs.
- **Embedded Ktor Netty Server (`SideRailWebPortal`)** — zero-CDN, zero-SSL-warning HTTP `:8080` portal for chat, streaming multipart file transfers, clipboard sync, optional room passcode gating, and live APK seeding directly from `applicationInfo.sourceDir`.
- **On-Demand Local TLS (`PortalCertManager`)** — self-signed LAN IP SAN certificate (auto-refreshed when your Wi-Fi IP changes) used exclusively on `:8443/video` when launching browser WebRTC camera/microphone sessions.
- **Room SQLite + KSP** — offline-first persistence for local conversations, DTN store-and-forward queues, and call history.

---

## 📥 Download & Quick Start

Every push to `main` and every version tag (`v*`) automatically builds and publishes a signed release APK via GitHub Actions:

👉 **[Download Latest `AirChat-release.apk` from GitHub Releases](https://github.com/karanraj-ux/AirChat/releases/latest)**

### Use It in 10 Seconds
1. Open **AirChat** on your Android phone while connected to your normal home, hostel, or office Wi-Fi (your internet stays 100% intact).
2. Open the **Network** tab and scan or type `http://<your-ip>:8080` on any laptop or iPhone browser — snap it to the side of your desktop for instant local chat, clipboard sync, and drag-and-drop file sharing.
3. Want another Android phone on the mesh offline? Switch the QR pill to **Seed APK Offline** so they can install AirChat straight from your phone with zero internet.
4. Open **Voice & Video** for locked-screen Push-to-Talk Walkie-Talkie, Group Voice Rooms, or 0 MB Local HD Video.

---

## 🧑‍💻 Build From Source

```bash
git clone https://github.com/karanraj-ux/AirChat.git
cd AirChat
./gradlew :app:assembleRelease
```

To regenerate the Jetpack Compose UI screenshots in `docs/screenshots/`:
```bash
./gradlew :app:recordRoborazziDebug --tests "com.aetherweb.app.ReadmeScreenshotsTest"
```

---

## 📜 License

Released under the [MIT License](LICENSE). Built for fast, private, zero-cloud local communication and file sharing that works whether the internet is up or completely gone.
