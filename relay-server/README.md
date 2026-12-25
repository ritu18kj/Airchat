# AirChat Blind `wss://` Relay Server

A tiny, zero-knowledge WebSocket relay and 24-hour encrypted store-and-forward mailbox for AirChat.
The server **never sees keys or plaintext** — it only routes `{ v: 1, room, iv, ct }` AES-256-GCM envelopes (plus opaque WebRTC signaling messages for cross-network calls).

## Run locally
```bash
cd relay-server
npm install
npm start
```
Health check: `http://localhost:8787/health`

## Deploy with automatic trusted HTTPS (`wss://`)
- **Render / Railway:** Point a new Web Service at `relay-server/`, start command `npm start`, copy the generated `wss://<your-app>.onrender.com` URL into AirChat's relay setting.
- **Fly.io:** `cd relay-server && fly launch --dockerfile Dockerfile && fly deploy`
- **Own VPS + Caddy:** Run the container on port `8787` and proxy `relay.yourdomain.com -> localhost:8787` in Caddy for automatic Let's Encrypt TLS.

## Connect from AirChat
Use `wss://<your-domain>` (or `wss://<your-domain>?room=<roomId>`) with a shared room passphrase. Offline-to-online Data-Mule uploads will automatically flush through this relay and replay to peers who reconnect within 24 hours.
