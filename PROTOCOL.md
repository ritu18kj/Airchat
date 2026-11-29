# AirChat Open-Source Hybrid Mesh Protocol (`PROTOCOL.md`)

**Version:** 1.0  
**Target Platform:** Android (Kotlin / Jetpack Compose) & Cross-Platform Web Portal  
**Design Philosophy:** Zero-account, offline-first, multi-transport resilient communication ("Offline WhatsApp") with stateless zero-knowledge Cloud Bridge parity.

---

## 1. Transport Hierarchy & Auto-Fallback

AirChat routes structured `MeshPacket` frames simultaneously across four independent transports without calling `ConnectivityManager.bindProcessToNetwork(network)`:

| Layer | Transport | Port / UUID | Range & Bandwidth | Primary Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **L1** | **BLE Mesh & Pulse Beacon** | Service `0xFEAB`, Bridge `0xFEAC` | ~30–100m, Low power | Zero-tap peer discovery, Hotspot SSID/IP/PIN broadcast, multi-hop text/SOS relay |
| **L2** | **Local Wi-Fi TCP Mesh** | TCP `8888` | ~100m LAN, High speed | Full-duplex `NetworkMessage` JSON stream, file vault transfer, canvas, polls, IDE |
| **L3** | **Local Wi-Fi UDP Voice/Video** | UDP `8889` | ~100m LAN, Low latency | Real-time walkie-talkie PTT, 1-on-1 voice & video call frames |
| **L4** | **Stateless E2EE Cloud Bridge** | HTTPS `ntfy` stream | Global (5G/4G/Wi-Fi) | Zero-knowledge 6-digit PIN room relay when local Wi-Fi AP isolation blocks L2/L3 |

---

## 2. Wire Envelope (`MeshRouter.NetworkMessage`)

Every packet routed over BLE, Local Wi-Fi TCP (`8888`), or the 6-digit PIN Cloud Bridge is wrapped in a `NetworkMessage` JSON envelope:

```json
{
  "messageId": "550e8400-e29b-41d4-a716-446655440000",
  "senderId": "a1b2c3d4e5f60718",
  "senderName": "Device_Model",
  "ttl": 3,
  "payload": "{\"type\":\"chat\",\"message\":\"Hello Mesh!\"}",
  "timestamp": 1732450000000,
  "nonce": 8492019283,
  "signature": "MEUCIQD...",
  "publicKey": "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE..."
}
```

### Identity & Authenticity
- **`publicKey`**: X.509-encoded ECDSA P-256 public key persisted in Android Keystore (`EncryptedSharedPreferences`).
- **`senderId`**: First 16 hex characters of `SHA-256(publicKeyBase64)`.
- **`signature`**: `SHA256withECDSA` over `"$messageId:$senderId:$timestamp:$nonce:$payload"`.
- **Deduplication**: Sliding LRU window of `messageId` + per-peer token-bucket rate limiter (`PeerRateLimiter`) prevents broadcast storms.

---

## 3. Stateless Zero-Knowledge 6-Digit PIN Encryption (`E2E1`)

Previous stateful RSA-to-AES room key handshakes failed whenever a peer roamed across transports or reconnected mid-session. AirChat v1.0 uses **stateless deterministic AES-256-GCM** derived directly from the 6-digit Room PIN:

1. **Key Derivation (`CryptoManager.derivePinAesKey`)**:
   - Algorithm: `PBKDF2WithHmacSHA256`
   - Password: 6-digit Room PIN (e.g., `"482910"`)
   - Salt: `UTF8("AirChat-PIN-v1:" + pin)`
   - Iterations: `10,000` -> 256-bit AES key
2. **Encryption Format (`CryptoManager.encryptWithPin`)**:
   - Generates a fresh 96-bit (12-byte) cryptographic random IV per packet.
   - Encrypts UTF-8 payload with `AES/GCM/NoPadding` (128-bit authentication tag).
   - Output string: `"E2E1:" + Base64NoWrap(IV || CiphertextWithTag)`.
3. **Graceful Plaintext Fallback (`CryptoManager.decryptWithPinOrFallback`)**:
   - If an incoming payload starts with `"E2E1:"`, it is decrypted with the active 6-digit PIN.
   - If a web browser guest sends unencrypted JSON on the same PIN topic, it is parsed transparently so chat never breaks.

---

## 4. Core `MeshPacket` Payload Types

Inside `NetworkMessage.payload`, packets use a discriminator `"type"` field:

- **`chat`**: Public room or 1-on-1 DM (`messageId`, `message`, `senderName`, `senderHandle`, `recipientId`, `replyToId`, `attachmentType`, `attachmentData`).
- **`ack`**: End-to-end delivery receipt (`messageId`) upgrading sender ticks from `🕒 PENDING` / `✓ SENT` to `✓✓ DELIVERED`.
- **`voice`**: Base64-encoded compressed audio voice note (`audioData`, `senderName`).
- **`location`**: Offline GPS radar coordinate (`lat`, `lng`, `senderName`).
- **`canvas`**: Real-time vector smartboard stroke (`action`, `pathId`, `colorHex`, `x`, `y`, `strokeWidth`).
- **`poll_start` / `poll_vote` / `poll_close`**: Live room polls.
- **`clipboard_sync`**: Instant cross-device clipboard sync.
- **`sos_beacon` / `sos_cancel`**: High-priority emergency alert with GPS coordinates.

---

## 5. Persistent Delay-Tolerant Networking (DTN) Outbox

Messages composed when `0` peers are connected are persisted immediately to SQLite (`chat_messages` table with `deliveryStatus = "PENDING"`). When any peer connects over BLE, Local Wi-Fi TCP, or the 5G Cloud Bridge—even after an app restart—the DTN outbox automatically flushes pending packets and transitions message ticks to `✓✓ DELIVERED`.
