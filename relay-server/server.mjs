import http from 'node:http';
import { WebSocketServer } from 'ws';

/**
 * AirChat Blind Zero-Knowledge WebSocket Relay & Store-and-Forward Mailbox.
 *
 * - Compatible with HybridInternetRelayClient.kt envelopes: { v: 1, room, iv, ct }.
 * - Never inspects or logs plaintext content — keys never leave client devices.
 * - Buffers up to MAX_MAILBOX_PER_ROOM encrypted envelopes per room for TTL_MS so
 *   offline-to-online Data-Mule uploads reach friends who reconnect later.
 * - Also forwards opaque WebRTC signaling messages for cross-network calls.
 */

const PORT = Number(process.env.PORT || 8787);
const MAX_PAYLOAD_BYTES = 64 * 1024;
const MAX_ROOMS = 500;
const MAX_MAILBOX_PER_ROOM = 100;
const MAILBOX_TTL_MS = 24 * 60 * 60 * 1000; // 24 hours
const RATE_LIMIT_WINDOW_MS = 10_000;
const RATE_LIMIT_MAX_MSGS = 60;
const SAFE_ROOM_RE = /^[a-zA-Z0-9._:-]{1,64}$/;

/** @type {Map<string, Set<import('ws').WebSocket>>} */
const rooms = new Map();
/** @type {Map<string, Array<{ ts: number, raw: string }>>} */
const mailbox = new Map();

function sanitizeRoom(raw) {
  const cleaned = String(raw || 'global-drop').trim();
  return SAFE_ROOM_RE.test(cleaned) ? cleaned : 'global-drop';
}

function pruneMailbox() {
  const cutoff = Date.now() - MAILBOX_TTL_MS;
  for (const [room, entries] of mailbox.entries()) {
    const fresh = entries.filter((e) => e.ts >= cutoff);
    if (fresh.length === 0) {
      mailbox.delete(room);
    } else if (fresh.length !== entries.length) {
      mailbox.set(room, fresh);
    }
  }
}

setInterval(pruneMailbox, 60 * 60 * 1000).unref();

const server = http.createServer((req, res) => {
  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);

  if (req.method === 'GET' && url.pathname === '/health') {
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end(
      JSON.stringify({
        ok: true,
        service: 'airchat-blind-relay',
        activeRooms: rooms.size,
        mailboxRooms: mailbox.size,
        uptimeSec: Math.round(process.uptime())
      })
    );
    return;
  }

  res.writeHead(200, { 'content-type': 'text/plain; charset=utf-8' });
  res.end('AirChat Blind Relay is running. Connect via wss:// WebSocket.\n');
});

const wss = new WebSocketServer({
  server,
  maxPayload: MAX_PAYLOAD_BYTES
});

function joinRoom(room, ws) {
  if (!rooms.has(room)) {
    if (rooms.size >= MAX_ROOMS) return false;
    rooms.set(room, new Set());
  }
  rooms.get(room).add(ws);
  return true;
}

function leaveAllRooms(ws) {
  for (const [room, set] of rooms.entries()) {
    set.delete(ws);
    if (set.size === 0) rooms.delete(room);
  }
}

function replayMailbox(room, ws) {
  const entries = mailbox.get(room);
  if (!entries || entries.length === 0) return;
  const cutoff = Date.now() - MAILBOX_TTL_MS;
  for (const entry of entries) {
    if (entry.ts >= cutoff && ws.readyState === 1) {
      ws.send(entry.raw);
    }
  }
}

function bufferEnvelope(room, raw) {
  if (!mailbox.has(room)) {
    if (mailbox.size >= MAX_ROOMS) return;
    mailbox.set(room, []);
  }
  const list = mailbox.get(room);
  list.push({ ts: Date.now(), raw });
  if (list.length > MAX_MAILBOX_PER_ROOM) {
    list.splice(0, list.length - MAX_MAILBOX_PER_ROOM);
  }
}

function broadcast(room, raw, sender) {
  const peers = rooms.get(room);
  if (!peers) return;
  for (const client of peers) {
    if (client !== sender && client.readyState === 1) {
      client.send(raw);
    }
  }
}

wss.on('connection', (ws, req) => {
  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  let currentRoom = sanitizeRoom(url.searchParams.get('room'));
  let windowStart = Date.now();
  let msgCount = 0;

  if (!joinRoom(currentRoom, ws)) {
    ws.close(1013, 'Server busy');
    return;
  }

  replayMailbox(currentRoom, ws);

  ws.on('message', (data, isBinary) => {
    if (isBinary) return;

    const now = Date.now();
    if (now - windowStart > RATE_LIMIT_WINDOW_MS) {
      windowStart = now;
      msgCount = 0;
    }
    if (++msgCount > RATE_LIMIT_MAX_MSGS) {
      ws.close(1008, 'Rate limit exceeded');
      return;
    }

    const raw = data.toString('utf8');
    let parsed;
    try {
      parsed = JSON.parse(raw);
    } catch {
      return;
    }

    const targetRoom = parsed && typeof parsed.room === 'string'
      ? sanitizeRoom(parsed.room)
      : currentRoom;

    if (targetRoom !== currentRoom) {
      leaveAllRooms(ws);
      currentRoom = targetRoom;
      if (!joinRoom(currentRoom, ws)) {
        ws.close(1013, 'Server busy');
        return;
      }
      replayMailbox(currentRoom, ws);
    }

    // Store only encrypted HybridRelayCrypto envelopes ({ v: 1, room, iv, ct })
    if (
      parsed &&
      parsed.v === 1 &&
      typeof parsed.iv === 'string' &&
      typeof parsed.ct === 'string'
    ) {
      bufferEnvelope(targetRoom, raw);
    }

    broadcast(targetRoom, raw, ws);
  });

  ws.on('close', () => {
    leaveAllRooms(ws);
  });

  ws.on('error', () => {
    leaveAllRooms(ws);
  });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`AirChat Blind Relay listening on :${PORT} (/health ready)`);
});

function shutdown() {
  for (const client of wss.clients) {
    client.close(1001, 'Server shutting down');
  }
  wss.close(() => {
    server.close(() => process.exit(0));
  });
}

process.on('SIGTERM', shutdown);
process.on('SIGINT', shutdown);
