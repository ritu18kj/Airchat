# 📡 AirChat
### *The Failure-Proof Offline Mesh Network. Zero Internet. Zero Cloud. Zero Install for Guests.*

[![Platform](https://img.shields.io/badge/Platform-Android_14+-brightgreen.svg?style=for-the-badge&logo=android)](https://github.com/karanraj-ux/AirChat)
[![Offline](https://img.shields.io/badge/Video_Calls_•_Chat_•_Media-100%25_Offline-orange.svg?style=for-the-badge)](https://github.com/karanraj-ux/AirChat)
[![Mesh](https://img.shields.io/badge/Transport-BLE_Mesh_+_Wi--Fi_Handoff-blueviolet.svg?style=for-the-badge)](https://github.com/karanraj-ux/AirChat)
[![Zero Install](https://img.shields.io/badge/Cross--Platform-Instant_Web_Guest_Portal-blue.svg?style=for-the-badge)](https://github.com/karanraj-ux/AirChat)
[![Privacy](https://img.shields.io/badge/Encryption-Zero_Cloud_•_Zero_Metadata-success.svg?style=for-the-badge)](https://github.com/karanraj-ux/AirChat)

> **When cell towers go dark, internet is censored, or you are off the grid — your phone becomes the cell tower, the encrypted server, and the router.**
> 
> Works during total blackouts, flights, underground transit, stadium network congestions, protests, and wilderness expeditions.

---

## ⚡ The Core Problem: Why Offline Chat Failed in the Past (And How We Fix It)

Every existing offline mesh app suffers from one of three fatal flaws:

1. **The "Walled Garden" Barrier (BitChat, Bridgefy, Briar)**: If your friends don't already have the exact APK installed before cell reception disappears, they are completely locked out. You cannot install an app from Google Play when there is no internet!
2. **The "Text-Only" Bottleneck (BitChat, FireChat)**: Operating strictly on Bluetooth LE limits users to slow text and IRC-like terminal interfaces. Modern users expect WhatsApp-grade voice notes, HD video calls, photos, and file transfers.
3. **Flawed Security & Surveillance Risks**: Legacy mesh apps leaked MAC addresses, unencrypted broadcast metadata, or required phone numbers and SMS confirmations.

### 💡 The Solution: Hybrid Radio + Instant Web Guest Bridge
- **Whisper-Light BLE Discovery & Multi-Hop Relay**: Discovers nearby phones passively in the background without draining battery, routing packets across multiple hops.
- **Autonomous Wi-Fi Direct / Hotspot Handoff**: When bandwidth-heavy traffic starts (1080p video calls, high-res photos, voice calls, music streaming), nodes dynamically negotiate high-speed local sockets (up to 50+ Mbps) through thin air.
- **Instant Web Guest Portal (Zero-Install Magic)**: Your Android phone hosts a lightweight, local HTTP server. Anyone nearby with an **iPhone, iPad, Mac, Windows, or Linux** device scans your QR code and joins the live room instantly in Safari or Chrome. **No APK, no App Store, no account creation.**

---

## 🥊 Head-to-Head: Why This is Superior to BitChat, Bridgefy & Briar

| Feature | **AirChat** | **BitChat** | **Bridgefy** | **Briar** |
|:---|:---:|:---:|:---:|:---:|
| **Zero-Install Guest Mode** | 🟢 **Yes (Any browser via QR)** | 🔴 No (App required) | 🔴 No (App required) | 🔴 No (App required) |
| **P2P Video Calls Offline** | 🟢 **Yes (Low-latency WebRTC/Direct)** | 🔴 No | 🔴 No | 🔴 No |
| **Voice Calling & Voice Notes** | 🟢 **Yes (Ultra-low latency)** | 🔴 No (Text only) | 🔴 No | 🔴 No (Text/Forum only) |
| **High-Speed File & Photo Sharing** | 🟢 **Yes (Wi-Fi Handoff 50+ Mbps)** | 🔴 Micro-payloads only | 🔴 Slow BLE transfers | 🟡 Wi-Fi LAN only |
| **Multi-Hop Mesh Relay** | 🟢 **Yes (Dynamic routing engine)** | 🟢 Yes (BLE flood) | 🟡 Proprietary / closed | 🟢 Yes (Tor/BTP) |
| **Store-and-Forward (DTN)** | 🟢 **Yes (Epidemic sync)** | 🟡 Limited queue | 🟡 Proprietary | 🟢 Yes |
| **Synchronized Media & Arcade** | 🟢 **Yes (Silent disco + Chess + Canvas)** | 🔴 None | 🔴 None | 🔴 None |
| **Anti-Infiltration Room Seal** | 🟢 **Yes (Cap limits + Room Locks)** | 🔴 No | 🔴 No | 🔴 No |
| **Emergency SOS Beacon** | 🟢 **Yes (Audio siren + GPS ping)** | 🔴 No | 🟡 Broadcast only | 🔴 No |
| **Cloud Independence** | 🟢 **100% Zero-Cloud / No Logins** | 🟢 Zero-Cloud | 🔴 Cloud-dependent servers | 🟢 Zero-Cloud |

---

## 📱 Dual Operational Modes: AirChat Lite vs. AirChat Full

AirChat provides two switchable operational experiences (configurable instantly in app settings or via build configuration):

1. **AirChat Lite Mode (Pure Offline Messenger)**:
   - Built for zero clutter, ultra-low battery consumption, and zero-noise messaging.
   - Features: **Clean Encrypted Chat (Text, Voice Notes, File Attachments)** + **P2P Audio Calling & Voice Channels** + **Peer Discovery Radar**.
   - Eliminates non-essential tabs and web servers for maximum speed and tactical privacy.

2. **AirChat Full Mode (Complete P2P Ecosystem)**:
   - The full-featured offline mesh suite for social gatherings, off-grid work, and cross-platform sharing.
   - Adds: **Autonomous Web Guest Portal**, **Synchronized Media Stream & Silent Disco**, **Real-Time Collaborative Code IDE**, **Truth & Dare**, **Cyber Chess & Arcade**, and **Live Canvas Board**.

---

## 🎯 Real-World Scenarios

### ✊ 1. Protests & Network Blackouts
State authorities shut down cellular towers and jam mobile data. Your community mesh remains indestructible. Multi-hop routing relays emergency messages, incident alerts, and medical dispatch coordinates from phone to phone across kilometers without a single cell tower.

### ✈️ 2. Flights, Cruises & High-Speed Trains
Mid-flight at 35,000 feet with airplane mode on. Play live multiplayer Chess, share photos, and enjoy synchronized music listening with your travel companions across the cabin with zero expensive in-flight Wi-Fi fees.

### 🏕️ 3. Off-Grid Wilderness & Disaster Relief
Floods, hurricanes, or earthquakes knock down power grids and fiber lines. Tap the **SOS Beacon** to broadcast your GPS coordinates and acoustic distress pulse to all nearby search-and-rescue devices. Coordinate shelter supply lists and medical needs instantly.

### 🎪 4. Stadiums, Festivals & Crowded Concerts
80,000 fans simultaneously crush the local 5G cell towers. WhatsApp and iMessage spin endlessly. With peer-to-peer radio, your direct messages and calls connect cleanly through local Bluetooth and Wi-Fi, completely immune to cellular congestion.

---

## 🚀 Key Features

* 💬 **Encrypted Mesh Chat**: Clean, modern WhatsApp-inspired interface. Single/double delivery ticks, direct 1-on-1 private DMs, and persistent room encryption.
* 📹 **Peer-to-Peer Video & Voice Calls**: Direct hardware-accelerated video streaming offline between connected nodes.
* 🌐 **Autonomous Web Portal**: One-tap Wi-Fi Hotspot mode + embedded Netty HTTP engine. Non-Android or non-app users simply scan your screen QR code to chat, upload files, and stream.
* 📻 **Synchronized Music Jukebox**: Stream local audio files simultaneously across every connected device for an off-grid silent disco.
* 🎨 **Live Collaborative Canvas**: Sketch emergency maps, tactical diagrams, or art in real time across the mesh.
* ♟️ **Offline Arcade**: Play live multiplayer Chess and mini-games without an internet connection.
* 🛡️ **Anti-Infiltration Controls**: Cap room capacity (e.g., 5-peer tactical groups) and seal the room with one tap to block new nodes from eavesdropping or joining.
* 👻 **Burner Mode & Ghost Presence**: Ephemeral auto-purging messages, burner room self-destruct timers, and invisible passive mesh sniffing.

---

## 🛠️ Architecture & Under the Hood

```
+-------------------------------------------------------------+
|                     Jetpack Compose UI                      |
|       (Chat • Voice Room • Media Stream • Radar • Canvas)   |
+-------------------------------------------------------------+
|                      MeshViewModel                          |
|             (StateFlow • Room DB Persistence)               |
+-------------------------------------------------------------+
|                 Mesh Network Coordinator                    |
|                                                             |
|   +-----------------------+     +-----------------------+   |
|   |    BLE Mesh Engine    |     |   Local Wi-Fi Handoff |   |
|   | • Advertisements      |     | • Wi-Fi Direct / AP   |   |
|   | • GATT Server/Client  |     | • High-Throughput     |   |
|   | • Multi-Hop Routing   |     | • Embedded Netty Web  |   |
|   +-----------------------+     +-----------------------+   |
+-------------------------------------------------------------+
|               Hardware Radio (BLE 5.0+ / Wi-Fi)             |
+-------------------------------------------------------------+
```

* **Kotlin & Modern Android**: 100% Kotlin with Jetpack Compose (Material 3), Navigation Compose, Coroutines, and Flow.
* **BLE Mesh Router**: Custom packet framing protocol with deterministic hop-count decay (TTL), message deduplication, and epidemic store-and-forward outbox.
* **Cryptographic Layer**: End-to-end ephemeral key agreements, payload signature verification, and zero-knowledge node IDs.
* **Low Battery Footprint**: Intelligent duty-cycling of BLE discovery and advertising intervals to preserve battery during 24+ hour emergencies.

---

## 📥 Installation

1. Grab the latest `.apk` from the **Releases** tab.
2. Install directly on any Android 8.0+ device (optimized for Android 14+).
3. Open the app, grant Bluetooth & Nearby Devices permissions, and your mesh is live immediately.

---

## 📜 Philosophy & License

Communication is a fundamental human right. Whether during grid collapses, natural disasters, or state censorship, no third party should hold the power to turn off your voice.

*Built for resilience. Zero servers. Zero compromises.* 🛰️
