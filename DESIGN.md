# AirChat Production UI/UX Redesign Specification (`DESIGN.md`)

Distilled directly from your 4 reference documents:
1. **`04-airchat-ui-cheat-sheet.pdf`** (Master Screen Map & Decision Matrix)
2. **`01-bitchat-ui-ux-reference.pdf`** (`permissionlesstech/bitchat-android` Chat Screen Anatomy, 320dp Compact Header, Bubbles, Voice Waveforms, & Hotspot Door)
3. **`02-briar-reticulum-mesh-ui-reference.pdf`** (`briar/briar` + Superbloom UX Review's "3 Always-Visible States" + `liamcottle/reticulum-meshchat` 5-Step Onboarding & Announce Rule)
4. **`03-localsend-wifi-sharing-ui-reference.pdf`** (`localsend/localsend` Zero-Button Auto-Discovery Device List, Metadata-First Accept Flow, Favorites/Manual IP Fallback, & Plain-Words Troubleshooting Table)

---

## 1. Master Screen Architecture (What to Copy, From Where, and What to Cut)

| # | AirChat Screen | Borrow From | Must-Have UI Rules | Current AirChat Clutter We Must Remove |
| :- | :--- | :--- | :--- | :--- |
| **1** | **Onboarding & Identity** | **Reticulum MeshChat + Briar** | Strict 5-step order: **1. Identity (Keypair) → 2. Display Name (`@handle`) → 3. Send Announce (`"No announce = invisible"`) → 4. Discover Peers → 5. Interfaces**. Use Briar's numbered step bubbles joined by lines. | Hidden profile popup buried inside avatar tap; users don't know if they are broadcasting/announcing. |
| **2** | **Chat List / Home** | **Briar + Superbloom Review** | **Unread badge per conversation** + **explicit Connection Status on main screen** (`"Running • 0 peers"` vs `"Connected • 3 peers"`). Pinned `📡 Public Mesh Channel` at top + `👤 1:1 Saved Contacts` below. | Dumping the user straight into the Public Room with no conversation list and no unread badges per contact. |
| **3** | **Chat Screen (Public & 1:1)** | **Bitchat (`ChatUiMode.Bubbles`)** | **Header (readable at 320 dp):** `@nickname` on left, channel indicator (`#mesh` / `@peer`), live peer count (`👥 4`). **List:** reverse-layout, newest at bottom, sender header on alternating rows, 1px stroke separating bubbles from dark background. **Receipts:** delivery + read receipts (`SENT / DELIVERED / READ`) on **1:1 private messages only** (public chat stays receipt-free). **Composer:** bottom-anchored, full border visible, edge-to-edge safe. | **Remove 4 stacked top bars:** Delete the permanent `🔥 Awake — mesh running` bar and delete the 5 scrolling chips (`PIN Lock`, `Cloud Bridge`, `/ask`, `/weather`, `/wiki`) above the chat list. |
| **4** | **Peers & Mesh Topology** | **Reticulum MeshChat** | **Discovered Peers List + Network Visualiser (Topology)**: Auto-discovered peers with alias, device-type icon (Phone / Laptop), transport badge (`BLE` / `Wi-Fi` / `5G PIN`), and last-announce timestamp + explicit **`[Announce Now]`** button. | Separate disconnected Roster dialog vs Radar tab without an explicit `Announce Now` button. |
| **5** | **File Share & Laptop Drop Tile** | **LocalSend** | **Step 1:** Nearby devices & Laptop Drop Tile appear automatically (alias + device-type icon, no scan button). **Step 2:** Pick content (files / photos / clipboard text). **Step 3:** Tap device to send. **Step 4 (Metadata-First Accept):** Receiver sees **sender alias, file name, size, and type** and taps **Accept** before anything is written to disk. **Step 5:** Plain-words **"Device Not Visible?" Troubleshooting Card** (AP Isolation, Windows Public Network, macOS Local Network permission, VPN). | File sharing split across 3 different places (`Chat +`, `Vault Tab`, and `Cross-Platform Utilities Hub -> CDN Files`). |
| **6** | **Hotspot / Wi-Fi Share Door** | **Bitchat (`HotspotActivity.kt`) + LocalSend** | **Dedicated 1-Screen Wi-Fi & Laptop Door** (replaces the 22-button / 3-tab QR maze): Top segmented pill (`🌐 Same-Wi-Fi & Laptop` vs `📡 Offline Hotspot`), **1 QR code at a time**, **1 Copy/Share action**, **Favorites + Manual IP fallback**, and honest trade-off label (`"Browser download path uses local HTTP :8080"`). | **22 buttons across 3 QR tabs** repeating `Copy URL`, `Copy SSID`, `Copy Pwd`, and `Pin to Chat` 3 times. |
| **7** | **Settings & Transport Control** | **Briar Navigation Drawer** | **Identity selector** at top, **Individual Transport Toggles** (`BLE`, `Local Wi-Fi`, `Hotspot`, `5G PIN Bridge`, `Master Sleep`), **Language Picker**, and **Emergency Panic Wipe** (clears identity, Room SQLite outbox, chat history, and metrics). | 9-item Top-Right Overflow Menu (`⋮`) with dead `"Offline Stream & Music"` link and 4 separate security popups. |

---

## 2. Screen-by-Screen Redesign Blueprint

### 2.1 The Bitchat Header & Chat Screen Anatomy (Must Pass 320 dp Width Test)

Look at the real **Bitchat Android screenshot** (`page 2 of 04-airchat-ui-cheat-sheet.pdf`):
* **Why Bitchat looks so clean:** There are **zero** banners, **zero** sleep switches, and **zero** horizontal chip rows between the top bar and the messages.
* **Exact Header Layout (Single 56.dp Bar, Tested Down to 320 dp):**
  ```text
  +----------------------------------------------------------+
  | 💬 /@rituraj                 📡 #mesh   👥 4   [QR]  [⋮] |
  +----------------------------------------------------------+
  ```
  * **Left:** Current identity handle (`/@rituraj`) — tapping opens Identity / Profile & Announce.
  * **Right-Center:** Active Channel or Transport indicator (`📡 #mesh` in green when connected, `⚪ standby` in grey when 0 peers — obeying Briar's rule: *never confuse "app running" with "connected to a peer"*), plus live peer count (`👥 4`) — tapping opens the **Chats / Peers Switcher**.
  * **Right Actions:** Only **2 icons**: `[QR / Connect Door]` and `[⋮ Settings & Tools]`.

* **Exact Bubble & Timeline Rules (From Bitchat + Briar):**
  * **Dark Theme Surface Tokens:**
    * Background: `#0B0F12` (Deep Carbon)
    * Incoming Bubble: `#161F24` with `1.dp` border `#26353D` and sender `@handle + timestamp` header in accent green (`#25D366`) on alternating sender rows.
    * Outgoing Bubble: `#1E2615` / `#102A38` with `1.dp` border `#3B4D28` / `#1E4E68` and right-aligned timestamp (`#E09F3E` / `#38BDF8`).
    * System / Notice Row: Centered subtle pill (`#131C21`, border `#222E35`).
  * **Media & Voice Notes in Timeline:**
    * **Images:** Rounded `14.dp` corners, near-square crop, **never bake UI chrome into the photo**, and require **explicit Accept** before auto-saving large mesh files.
    * **Voice Notes:** Play button + **120-bin real speech audio waveform bars** (never fake identical sine waves) + duration label (`00:02`).
    * **Delivery Receipts:** Show `Pending (🕒) → Sent (✓) → Delivered (✓✓)` **only on 1-on-1 private messages** (and auto-resend from Room SQLite DTN Outbox the moment the recipient broadcasts an Announce).

* **Exact Bottom Composer (Bitchat Edge-to-Edge Style):**
  ```text
  +----------------------------------------------------------+
  |  [+]  | Type a message...                      [📷] [🎤] |
  +----------------------------------------------------------+
  ```
  * Full rounded border (`1.dp` `#26353D`), bottom-anchored, respecting `WindowInsets.navigationBars`.
  * Tapping `[+]` opens a single clean bottom sheet for **File Share (LocalSend flow), Poll, Whiteboard, Live Sync Tool, and `/ask` Smart Gateway**—keeping them 100% out of the top header!

---

### 2.2 The Briar "Three Always-Visible States" & Home Conversation List

Superbloom's UX audit of Briar proved that mesh apps fail when users cannot tell:
1. **Connection State:** Is the radio merely *running*, or am I actually *connected to a peer*?
   * **AirChat Fix:** The header badge explicitly reads:
     * `⚪ Mesh Standby (0 peers)` when running with no peers nearby.
     * `🟢 Connected (3 peers • Wi-Fi/BLE)` when peers are actively reachable.
     * `💤 Sleeping (Radios OFF)` when Master Sleep is enabled.
2. **Delivery State (Per Message):**
   * **AirChat Fix:** Every 1:1 message shows `🕒 Queued (Waiting for peer Announce)` → `✓ Sent` → `✓✓ Delivered`. When a saved contact comes back into BLE/Wi-Fi/PIN range and announces, the Room SQLite DTN Outbox auto-flushes and flips `🕒` to `✓✓`.
3. **Unread State (Main Screen Badge):**
   * **AirChat Fix:** Track unread counts per conversation (`unreadCounts: Map<String, Int>`) so the user sees a badge on the main screen without digging into each contact or tab.

---

### 2.3 The LocalSend File-Sharing & Unified Wi-Fi / Laptop Door (Merging 22 QR Buttons into 1 Clean Flow)

Right now, tapping the QR button opens 3 tabs with **22 buttons** (`Copy URL` 3x, `Copy SSID` 2x, `Copy Pwd` 2x, `Pin to Chat` 2x). Following **LocalSend (`03-localsend-wifi-sharing-ui-reference.pdf`)** and **Bitchat's Hotspot Door**, we merge all duplicate buttons into **ONE unified screen**:

1. **Auto-Discovered Nearby Devices List (No Scan Button, No Pairing Code):**
   * At the top of the Share / Connect screen, immediately list all auto-discovered peers + connected Laptop Drop Tiles with:
     * **Friendly Alias + `@handle`**
     * **Device-Type Icon** (`📱 Android Mesh`, `💻 Laptop Drop Tile`, `🌐 Web Browser`)
     * **⭐ Star / Favorite Button** (Starred devices/IPs are saved and probed directly next time even if multicast/BLE discovery is blocked by the router).
2. **Metadata-First Receive Prompt (Accept Before Write):**
   * When a peer or Laptop sends a file, show a clean incoming request card: **`"💻 Laptop Dock wants to send report.pdf (1.4 MB • PDF)"`** with **`[Accept & Save]`** and **`[Decline]`** buttons.
3. **Unified 2-Mode Wi-Fi & Laptop Card (1 QR Code + 1 Copy Button):**
   * Segmented switch: **`( 🌐 Same-Wi-Fi & Laptop )`** | **`( 📡 Offline Hotspot )`**
   * **Mode A (`🌐 Same-Wi-Fi & Laptop` — Keep Internet Active):**
     * Shows **1 QR Code** for `http://<wifi-ip>:8080/desktop-dock`
     * Shows your sticky 6-Digit PIN (`482-910`) + **1 `[Copy Laptop URL]` button** + **1 `[Share APK]` button**.
     * Honest trade-off note (LocalSend rule): *"Local browser portal uses HTTP on port 8080; 6-digit PIN messages use AES-256-GCM."*
   * **Mode B (`📡 Offline Hotspot` — Zero Internet Needed):**
     * Single **`[Start / Stop Hotspot]`** button.
     * Single QR code (with a 1-tap pill to flip between `Step 1: Join Wi-Fi QR` and `Step 2: Open WebChat QR`).
     * **1 unified `[Copy Wi-Fi & URL]` button** and **1 `[📌 Pin to Chat]` button** (eliminating the 7 redundant copy/share buttons).
4. **Plain-Words Troubleshooting Accordion (`"Device Not Visible? Tap for Fixes"`):**
   * Directly implements LocalSend's #1 UX lesson—never fail silently when a router blocks discovery:
     * **Router AP Isolation:** *"Turn off AP isolation — college/guest Wi-Fi often blocks devices from seeing each other. Turn on the 6-Digit PIN Bridge above to bypass AP isolation while keeping internet active."*
     * **Windows Public Network:** *"Set Wi-Fi network profile to Private in Windows Settings."*
     * **macOS / iOS Local Network:** *"Allow Local Network access for your browser in Privacy Settings."*
     * **VPN Active:** *"Pause VPN or allow local LAN traffic."*
     * **Manual IP Fallback:** 1-line input box (`e.g. 192.168.1.45`) + `[Probe & Favorite]` button.

---

### 2.4 Consolidating the Top-Right Dropdown (`⋮`) from 9 Items → 4 Clean Items

We delete the dead `"Offline Stream & Music"` item and the duplicate `"Connect Laptop"` / `"Invite & Connect"` items from `⋮`, leaving **4 clear items**:
1. **👤 Identity & Announce (`/@handle`)** — Set display name, view cryptographic identity fingerprint, and tap **`[📢 Send Announce Now]`** (with Reticulum's rule: *"Without an announce, you are invisible to nearby peers"*).
2. **🎙️ Voice Room (Mesh Audio Channel)** — Opens the live push-to-talk / voice SFU sheet.
3. **🛡️ Transport & Security Toggles** — Briar-style transport switches in one place:
   * `Bluetooth LE Mesh` (`ON/OFF`)
   * `Local Wi-Fi & Laptop Server (:8080)` (`ON/OFF`)
   * `6-Digit PIN Cloud Bridge` (`ON/OFF` + custom PIN)
   * `Room PIN Lock & Capacity Seal` (`ON/OFF`)
   * `💤 Master Sleep Mode` (All radios off, zero battery drain)
4. **🚨 Emergency SOS & Panic Wipe** — Triggers SOS beacon or runs the Bitchat/Briar **Zero-Trace Panic Wipe** (clears identity, Room SQLite DTN outbox, chat history, shared files, and metrics).

---

## 3. Phased Implementation Plan (Ready to Execute in Code)

1. **Step 1 — Bitchat Chat Screen & Header Redesign (`MainChatScreen.kt` + `ChatComponents.kt`)**:
   * Replace the 4 stacked header bars with the **single 320dp-safe Bitchat Header** (`/@handle`, `📡 #mesh / ⚪ standby`, `👥 peerCount`, `[QR]`, `[⋮]`).
   * Remove the permanent `Awake — mesh running` bar and the 5 scrolling top chips; move `/ask AI`, `/weather`, `/wiki`, `Poll`, `Whiteboard`, and `Tool Creator` into a clean **`[+]` Composer Action Sheet**.
   * Upgrade message bubbles to **Bitchat/Briar dark-theme contrast** (`1.dp` border strokes, alternating sender headers, real 120-bin audio waveform bars on voice notes, and delivery receipts on 1:1 DMs only).
2. **Step 2 — Briar Conversation List + Unread Badges + Reticulum "Announce Now" (`MainChatScreen.kt` + `MeshViewModel.kt`)**:
   * Add a quick Conversation Switcher / Drawer showing **`📡 Public Mesh (#mesh)`** and **`👤 Saved 1:1 Contacts (`known_peers`)`** with **per-conversation unread badges**, live connection state, and an explicit **`[📢 Announce Now]`** button that broadcasts presence and flushes queued DTN outbox messages.
3. **Step 3 — LocalSend Unified Share / Hotspot Door (`LaptopConnectionTab.kt` + `MainChatScreen.kt`)**:
   * Replace the 22-button / 3-tab QR popup with the **Unified Connect & Share Door**: Auto-discovered devices list with **⭐ Favorites**, **2-Mode Toggle (`Same-Wi-Fi & Laptop` vs `Offline Hotspot`)**, **1 QR code + 1 Copy button**, **Metadata-First File Accept prompt**, and the **Plain-Words "Device Not Visible?" Troubleshooting Card**.
