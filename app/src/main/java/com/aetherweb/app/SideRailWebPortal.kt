package com.aetherweb.app

/**
 * Zero-Warning, Responsive Side-Rail Web Portal + Offline APK Seeder (`http://<phone-ip>:8080`).
 *
 * - Designed to work cleanly snapped to a 340px–420px side rail on any Windows/Mac/Linux laptop
 *   AND full-screen on any iPhone/Android mobile browser.
 * - Zero login, zero external CDN links, zero cloud servers, zero scary SSL warnings on HTTP
 *   for Chat, Drag-and-Drop Uncompressed File Share, Clipboard Sync, and 1-Tap Offline APK Seeding.
 * - Transitions cleanly to HTTPS :8443 ONLY when the user explicitly clicks Live Video Call.
 */
object SideRailWebPortal {

    fun buildHtml(hostName: String = "AirChat", roomPasscodeActive: Boolean = false): String {
        val safeHost = hostName.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val lockBadge = if (roomPasscodeActive) """<span class="chip lock">🔒 Private LAN</span>""" else """<span class="chip live">⚡ Local Wi-Fi · 0 MB</span>"""

        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no,viewport-fit=cover">
<meta name="theme-color" content="#0b141a">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<link rel="manifest" href="/manifest.webmanifest">
<link rel="icon" type="image/svg+xml" href="/pwa-icon.svg">
<link rel="apple-touch-icon" href="/pwa-icon.svg">
<title>AirChat · $safeHost</title>
<style>
  :root {
    --bg: #0b141a;
    --panel: #111c23;
    --card: #16232b;
    --border: #23333d;
    --green: #25d366;
    --cyan: #38bdf8;
    --text: #eef3f6;
    --muted: #8b9fa9;
    --danger: #f87171;
  }
  * { box-sizing: border-box; }
  html, body {
    margin: 0; padding: 0; height: 100%; width: 100%;
    background: var(--bg); color: var(--text);
    font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
    overflow: hidden;
  }
  .shell {
    display: flex; flex-direction: column; height: 100%; width: 100%;
    max-width: 720px; margin: 0 auto;
    border-left: 1px solid rgba(255,255,255,0.04);
    border-right: 1px solid rgba(255,255,255,0.04);
  }
  .topbar {
    background: var(--panel); border-bottom: 1px solid var(--border);
    padding: 10px 12px; display: flex; align-items: center; justify-content: space-between; gap: 8px;
    flex-shrink: 0;
  }
  .brand { display: flex; align-items: center; gap: 8px; min-width: 0; }
  .dot {
    width: 9px; height: 9px; border-radius: 50%; background: var(--green);
    box-shadow: 0 0 10px var(--green); flex-shrink: 0;
  }
  .dot.offline { background: var(--danger); box-shadow: none; }
  .brand-title { font-weight: 800; font-size: 14.5px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .brand-sub { font-size: 11px; color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .top-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
  .pill-btn {
    border: 1px solid var(--border); background: var(--card); color: var(--text);
    border-radius: 999px; padding: 6px 10px; font-size: 11.5px; font-weight: 700;
    cursor: pointer; text-decoration: none; display: inline-flex; align-items: center; gap: 4px;
    white-space: nowrap;
  }
  .pill-btn.green { background: rgba(37,211,102,0.16); border-color: rgba(37,211,102,0.55); color: #7ef2a9; }
  .pill-btn.cyan { background: rgba(56,189,248,0.14); border-color: rgba(56,189,248,0.45); color: #7dd3fc; }
  .pill-btn:hover { filter: brightness(1.12); }

  .substrip {
    background: #0e181f; border-bottom: 1px solid var(--border);
    padding: 6px 12px; display: flex; align-items: center; justify-content: space-between; gap: 8px;
    flex-shrink: 0;
  }
  .tabs { display: flex; gap: 6px; }
  .tab {
    background: transparent; border: 1px solid transparent; color: var(--muted);
    padding: 5px 11px; border-radius: 999px; font-size: 12px; font-weight: 700; cursor: pointer;
  }
  .tab.active { background: var(--card); border-color: var(--border); color: var(--text); }
  .chip { font-size: 10.5px; font-weight: 700; padding: 3px 8px; border-radius: 999px; white-space: nowrap; }
  .chip.live { background: rgba(37,211,102,0.12); color: #6ee7b7; border: 1px solid rgba(37,211,102,0.3); }
  .chip.lock { background: rgba(56,189,248,0.14); color: #7dd3fc; border: 1px solid rgba(56,189,248,0.35); }

  .pane { flex: 1; display: none; flex-direction: column; min-height: 0; overflow: hidden; }
  .pane.active { display: flex; }

  .messages {
    flex: 1; overflow-y: auto; padding: 12px; display: flex; flex-direction: column; gap: 8px;
  }
  .msg {
    max-width: 90%; background: var(--card); border: 1px solid var(--border);
    border-radius: 14px; padding: 8px 11px; align-self: flex-start; position: relative;
    word-break: break-word;
  }
  .msg.mine { background: #103227; border-color: rgba(37,211,102,0.4); align-self: flex-end; }
  .msg-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; margin-bottom: 3px; }
  .msg-sender { font-size: 11px; font-weight: 800; color: var(--cyan); }
  .msg.mine .msg-sender { color: #7ef2a9; }
  .copy-mini {
    background: transparent; border: none; color: var(--muted); font-size: 10.5px; cursor: pointer; padding: 0 2px;
  }
  .copy-mini:hover { color: var(--text); }
  .msg-body { font-size: 13.5px; line-height: 1.4; white-space: pre-wrap; }
  .msg img.preview { max-width: 100%; max-height: 220px; border-radius: 10px; margin-top: 6px; display: block; }
  .file-link {
    display: inline-flex; align-items: center; gap: 6px; margin-top: 6px;
    background: rgba(56,189,248,0.14); border: 1px solid rgba(56,189,248,0.4);
    color: #bae6fd; text-decoration: none; font-weight: 700; font-size: 12px;
    padding: 6px 10px; border-radius: 10px;
  }

  .upload-bar {
    display: none; background: #0f261d; border-top: 1px solid rgba(37,211,102,0.4);
    padding: 8px 12px; font-size: 12px; color: #86efac; align-items: center; justify-content: space-between; gap: 8px;
  }
  .upload-bar.show { display: flex; }

  .composer {
    background: var(--panel); border-top: 1px solid var(--border);
    padding: 8px 10px; display: flex; align-items: center; gap: 6px; flex-shrink: 0;
  }
  .icon-btn {
    width: 38px; height: 38px; border-radius: 12px; border: 1px solid var(--border);
    background: var(--card); color: var(--text); font-size: 16px; cursor: pointer;
    display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0;
  }
  .icon-btn:hover { border-color: var(--cyan); }
  .msg-input {
    flex: 1; min-width: 0; height: 38px; border-radius: 12px;
    border: 1px solid var(--border); background: #0c151b; color: var(--text);
    padding: 0 12px; font-size: 13.5px; outline: none;
  }
  .msg-input:focus { border-color: var(--green); }
  .send-btn {
    height: 38px; padding: 0 14px; border-radius: 12px; border: none;
    background: var(--green); color: #052010; font-weight: 800; font-size: 13px; cursor: pointer; flex-shrink: 0;
  }

  .scroll-pane { flex: 1; overflow-y: auto; padding: 12px; display: flex; flex-direction: column; gap: 12px; }
  .card {
    background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 12px;
  }
  .card h3 { margin: 0 0 6px; font-size: 13.5px; display: flex; align-items: center; justify-content: space-between; }
  .card p { margin: 0 0 10px; font-size: 12px; color: var(--muted); line-height: 1.45; }
  .cta-full {
    display: flex; align-items: center; justify-content: center; gap: 6px; width: 100%;
    padding: 10px 12px; border-radius: 11px; border: none; font-weight: 800; font-size: 13px;
    cursor: pointer; text-decoration: none;
  }
  .cta-full.green { background: var(--green); color: #062111; }
  .cta-full.cyan { background: rgba(56,189,248,0.18); color: #bae6fd; border: 1px solid rgba(56,189,248,0.45); }
  .clip-row { display: flex; gap: 6px; }
  .clip-box {
    width: 100%; min-height: 60px; background: #0b141a; color: var(--text);
    border: 1px solid var(--border); border-radius: 10px; padding: 8px; font-size: 12.5px;
    resize: vertical; font-family: inherit; margin-bottom: 8px;
  }
  .file-row {
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    padding: 8px 10px; background: #0e1920; border: 1px solid var(--border); border-radius: 11px;
  }
  .file-meta { min-width: 0; }
  .file-name { font-size: 12.5px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .file-size { font-size: 11px; color: var(--muted); }

  .drop-overlay {
    display: none; position: fixed; inset: 0; z-index: 99;
    background: rgba(11, 20, 26, 0.9); border: 3px dashed var(--green);
    align-items: center; justify-content: center; flex-direction: column; gap: 8px;
    text-align: center; padding: 24px; pointer-events: none;
  }
  .drop-overlay.show { display: flex; }
  .drop-overlay .big { font-size: 38px; }
  .drop-overlay .title { font-size: 18px; font-weight: 800; color: var(--green); }
  .drop-overlay .sub { font-size: 13px; color: var(--muted); }
</style>
</head>
<body>
<div class="drop-overlay" id="dropOverlay">
  <div class="big">📂</div>
  <div class="title">Drop any file to send uncompressed</div>
  <div class="sub">Streams over local Wi-Fi at full LAN speed · 0 MB internet · Uncompressed</div>
</div>

<div class="shell">
  <div class="topbar">
    <div class="brand">
      <div class="dot" id="connDot"></div>
      <div style="min-width:0;">
        <div class="brand-title">AirChat · $safeHost</div>
        <div class="brand-sub" id="statusSub">Connected · Side-Rail Portal</div>
      </div>
    </div>
    <div class="top-actions">
      <a class="pill-btn green" href="/download-apk" download="AirChat.apk" title="Install Android APK offline">📥 APK</a>
      <button class="pill-btn cyan" id="videoBtn" title="Open Local HD Video Call">📹 Video</button>
      <button class="pill-btn" id="soundBtn" title="Toggle chime">🔔</button>
    </div>
  </div>

  <div class="substrip">
    <div class="tabs">
      <button class="tab active" data-tab="chat">💬 Chat &amp; Drop</button>
      <button class="tab" data-tab="files">📁 Files &amp; APK</button>
    </div>
    $lockBadge
  </div>

  <!-- TAB 1: LIVE CHAT + DRAG-AND-DROP FILE SHARE -->
  <div class="pane active" id="pane-chat">
    <div class="messages" id="messages"></div>
    <div class="upload-bar" id="uploadBar">
      <span id="uploadLabel">Uploading...</span>
      <span id="uploadPct">0%</span>
    </div>
    <div class="composer">
      <input type="file" id="fileInput" multiple style="display:none">
      <button class="icon-btn" id="attachBtn" title="Send uncompressed file">📎</button>
      <input class="msg-input" id="msgInput" placeholder="Message or drop any file here..." autocomplete="off">
      <button class="send-btn" id="sendBtn">Send</button>
    </div>
  </div>

  <!-- TAB 2: FILES, CLIPBOARD & OFFLINE APK SEEDER -->
  <div class="pane" id="pane-files">
    <div class="scroll-pane">
      <div class="card" style="border-color:rgba(37,211,102,0.45);background:#0f241c;">
        <h3>📲 Seed AirChat Offline (No Internet)</h3>
        <p>No Play Store needed. Download the Android APK directly from this host phone over local Wi-Fi in 3 seconds to join the native BLE + Wi-Fi mesh.</p>
        <a class="cta-full green" href="/download-apk" download="AirChat.apk">⬇ Download AirChat.apk (Offline)</a>
      </div>

      <div class="card">
        <h3>📋 Phone ↔ Laptop Clipboard <button class="copy-mini" id="refreshClipBtn" style="font-size:11.5px;color:#38bdf8;">Refresh</button></h3>
        <textarea class="clip-box" id="clipBox" placeholder="Paste links, OTPs, or notes to sync instantly with the phone..."></textarea>
        <div class="clip-row">
          <button class="cta-full cyan" id="copyClipBtn" style="flex:1;">Copy</button>
          <button class="cta-full green" id="pushClipBtn" style="flex:1;">Send to Phone</button>
        </div>
      </div>

      <div class="card">
        <h3>📂 Shared Files (Uncompressed) <button class="copy-mini" id="refreshFilesBtn" style="font-size:11.5px;color:#38bdf8;">Refresh</button></h3>
        <p>Drag &amp; drop files anywhere on this window or click below — streamed straight to disk with zero compression.</p>
        <button class="cta-full cyan" id="pickFileBtn" style="margin-bottom:10px;">+ Choose File from Device</button>
        <div id="filesList" style="display:flex;flex-direction:column;gap:8px;"></div>
      </div>

      <div class="card">
        <h3>👤 Your Display Name</h3>
        <div class="clip-row">
          <input class="msg-input" id="nameInput" placeholder="Laptop / iPhone / Guest">
          <button class="send-btn" id="saveNameBtn">Save</button>
        </div>
      </div>
    </div>
  </div>
</div>

<script>
(function() {
  const DEFAULT_TITLE = 'AirChat · $safeHost';
  let myName = localStorage.getItem('airchat_guest_name') || ('Browser_' + Math.random().toString(36).slice(2, 6));
  let chimeOn = localStorage.getItem('airchat_chime') !== '0';
  let unread = 0;
  let ws = null;
  const seenKeys = new Set();

  const messagesEl = document.getElementById('messages');
  const msgInput = document.getElementById('msgInput');
  const sendBtn = document.getElementById('sendBtn');
  const attachBtn = document.getElementById('attachBtn');
  const pickFileBtn = document.getElementById('pickFileBtn');
  const fileInput = document.getElementById('fileInput');
  const uploadBar = document.getElementById('uploadBar');
  const uploadLabel = document.getElementById('uploadLabel');
  const uploadPct = document.getElementById('uploadPct');
  const connDot = document.getElementById('connDot');
  const statusSub = document.getElementById('statusSub');
  const soundBtn = document.getElementById('soundBtn');
  const videoBtn = document.getElementById('videoBtn');
  const nameInput = document.getElementById('nameInput');
  const saveNameBtn = document.getElementById('saveNameBtn');
  const filesList = document.getElementById('filesList');
  const clipBox = document.getElementById('clipBox');
  const dropOverlay = document.getElementById('dropOverlay');

  nameInput.value = myName;
  soundBtn.textContent = chimeOn ? '🔔' : '🔕';

  // Tab switching
  document.querySelectorAll('.tab').forEach(btn => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.tab').forEach(b => b.classList.remove('active'));
      document.querySelectorAll('.pane').forEach(p => p.classList.remove('active'));
      btn.classList.add('active');
      document.getElementById('pane-' + btn.dataset.tab).classList.add('active');
      if (btn.dataset.tab === 'files') {
        loadFiles();
        loadClipboard();
      }
    });
  });

  window.addEventListener('focus', () => {
    unread = 0;
    document.title = DEFAULT_TITLE;
  });

  soundBtn.onclick = () => {
    chimeOn = !chimeOn;
    localStorage.setItem('airchat_chime', chimeOn ? '1' : '0');
    soundBtn.textContent = chimeOn ? '🔔' : '🔕';
  };

  videoBtn.onclick = () => {
    const url = 'https://' + location.hostname + ':${PortalCertManager.HTTPS_PORT}/video?mode=local&room=airchat&name=' + encodeURIComponent(myName);
    window.open(url, '_blank');
  };

  saveNameBtn.onclick = () => {
    const v = nameInput.value.trim().slice(0, 24);
    if (!v) return;
    myName = v;
    localStorage.setItem('airchat_guest_name', myName);
    connectWs();
    saveNameBtn.textContent = 'Saved ✓';
    setTimeout(() => saveNameBtn.textContent = 'Save', 1400);
  };

  function playChime() {
    if (!chimeOn) return;
    try {
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sine';
      osc.frequency.value = 880;
      gain.gain.setValueAtTime(0.06, ctx.currentTime);
      gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + 0.14);
      osc.connect(gain); gain.connect(ctx.destination);
      osc.start(); osc.stop(ctx.currentTime + 0.15);
    } catch (_) {}
  }

  function escapeHtml(s) {
    return (s || '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  function appendMessage(sender, text, isHistory) {
    if (!text) return;
    // Hide raw internal JSON protocol packets from human chat stream
    const trimmed = text.trim();
    if (trimmed.startsWith('{') && trimmed.endsWith('}') && trimmed.includes('"type"')) return;

    const dedupKey = sender + '|' + trimmed;
    if (isHistory && seenKeys.has(dedupKey)) return;
    seenKeys.add(dedupKey);

    const mine = sender.replace(' 🌐', '').trim() === myName;
    const div = document.createElement('div');
    div.className = 'msg' + (mine ? ' mine' : '');

    let bodyHtml = escapeHtml(trimmed);
    const fileMatch = trimmed.match(/Shared a file:\s*(https?:\/\/\S+|\/files\/\S+)/i);
    if (fileMatch) {
      let rawUrl = fileMatch[1];
      let relPath = rawUrl;
      try {
        const u = new URL(rawUrl, location.origin);
        relPath = u.pathname + u.search;
      } catch (_) {}
      const fileName = decodeURIComponent(relPath.split('/').pop().split('?')[0] || 'file');
      const isImg = /\.(png|jpe?g|gif|webp)$/i.test(fileName);
      const dlSep = relPath.includes('?') ? '&' : '?';
      bodyHtml = (isImg ? '<img class="preview" src="' + relPath + '" loading="lazy">' : '') +
        '<a class="file-link" href="' + relPath + dlSep + 'download=true" download>⬇ ' + escapeHtml(fileName) + '</a>';
    }

    div.innerHTML =
      '<div class="msg-head">' +
        '<span class="msg-sender">' + escapeHtml(sender) + '</span>' +
        '<button class="copy-mini" title="Copy text">Copy</button>' +
      '</div>' +
      '<div class="msg-body">' + bodyHtml + '</div>';

    div.querySelector('.copy-mini').onclick = (e) => {
      navigator.clipboard?.writeText(trimmed).catch(() => {});
      e.target.textContent = 'Copied ✓';
      setTimeout(() => e.target.textContent = 'Copy', 1200);
    };

    messagesEl.appendChild(div);
    messagesEl.scrollTop = messagesEl.scrollHeight;

    if (!isHistory && !mine) {
      playChime();
      if (!document.hasFocus()) {
        unread++;
        document.title = '(' + unread + ') ' + DEFAULT_TITLE;
      }
      if (fileMatch) loadFiles();
    }
  }

  async function loadHistory() {
    try {
      const res = await fetch('/api/history');
      if (!res.ok) return;
      const arr = await res.json();
      messagesEl.innerHTML = '';
      seenKeys.clear();
      if (!arr.length) {
        appendMessage('AirChat', 'Ready on local Wi-Fi. Send a message or drop any file here — zero internet used.', true);
      } else {
        arr.forEach(m => appendMessage(m.sender || 'Peer', m.message || '', true));
      }
    } catch (_) {}
  }

  function connectWs() {
    if (ws) { try { ws.close(); } catch (_) {} }
    const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
    ws = new WebSocket(proto + location.host + '/ws?sender=' + encodeURIComponent(myName));
    ws.onopen = () => {
      connDot.classList.remove('offline');
      statusSub.textContent = 'Live · Local Wi-Fi (0 MB Internet)';
    };
    ws.onmessage = (ev) => {
      try {
        const obj = JSON.parse(ev.data);
        appendMessage(obj.sender || 'Peer', obj.message || '', !!obj.isHistory);
      } catch (_) {
        appendMessage('Peer', ev.data, false);
      }
    };
    ws.onclose = () => {
      connDot.classList.add('offline');
      statusSub.textContent = 'Reconnecting to phone...';
      setTimeout(connectWs, 2500);
    };
  }

  async function sendText() {
    const val = msgInput.value.trim();
    if (!val) return;
    msgInput.value = '';
    if (ws && ws.readyState === 1) {
      ws.send(JSON.stringify({ sender: myName, message: val }));
    } else {
      await fetch('/api/send', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ sender: myName, message: val })
      }).catch(() => {});
    }
  }

  sendBtn.onclick = sendText;
  msgInput.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      sendText();
    }
  });

  function uploadFiles(fileList) {
    if (!fileList || !fileList.length) return;
    Array.from(fileList).forEach(file => {
      const form = new FormData();
      form.append('sender', myName);
      form.append('file', file, file.name);
      const xhr = new XMLHttpRequest();
      uploadBar.classList.add('show');
      uploadLabel.textContent = 'Sending ' + file.name + '...';
      uploadPct.textContent = '0%';
      xhr.upload.onprogress = (ev) => {
        if (ev.lengthComputable) {
          uploadPct.textContent = Math.round((ev.loaded / ev.total) * 100) + '%';
        }
      };
      xhr.onload = () => {
        uploadBar.classList.remove('show');
        loadFiles();
      };
      xhr.onerror = () => {
        uploadLabel.textContent = 'Upload failed — check Wi-Fi';
        setTimeout(() => uploadBar.classList.remove('show'), 2500);
      };
      xhr.open('POST', '/upload');
      xhr.send(form);
    });
  }

  attachBtn.onclick = () => fileInput.click();
  pickFileBtn.onclick = () => fileInput.click();
  fileInput.onchange = () => {
    uploadFiles(fileInput.files);
    fileInput.value = '';
  };

  // Full-window Drag & Drop (ShareBuddy / AirDrop feel on laptop side rail)
  let dragDepth = 0;
  window.addEventListener('dragenter', (e) => { e.preventDefault(); dragDepth++; dropOverlay.classList.add('show'); });
  window.addEventListener('dragover', (e) => { e.preventDefault(); });
  window.addEventListener('dragleave', (e) => { e.preventDefault(); dragDepth = Math.max(0, dragDepth - 1); if (!dragDepth) dropOverlay.classList.remove('show'); });
  window.addEventListener('drop', (e) => {
    e.preventDefault(); dragDepth = 0; dropOverlay.classList.remove('show');
    if (e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files.length) {
      uploadFiles(e.dataTransfer.files);
    }
  });

  async function loadFiles() {
    try {
      const res = await fetch('/api/files');
      const arr = await res.json();
      filesList.innerHTML = '';
      if (!arr.length) {
        filesList.innerHTML = '<div style="font-size:12px;color:#8b9fa9;text-align:center;padding:12px;">No shared files yet. Drop any file here to beam it instantly.</div>';
        return;
      }
      arr.forEach(f => {
        const row = document.createElement('div');
        row.className = 'file-row';
        row.innerHTML =
          '<div class="file-meta">' +
            '<div class="file-name">' + escapeHtml(f.name) + '</div>' +
            '<div class="file-size">' + escapeHtml(f.formattedSize || '') + '</div>' +
          '</div>' +
          '<a class="pill-btn green" href="' + f.downloadUrl + '" download>⬇ Save</a>';
        filesList.appendChild(row);
      });
    } catch (_) {}
  }

  async function loadClipboard() {
    try {
      const res = await fetch('/api/clipboard');
      const obj = await res.json();
      if (obj && typeof obj.text === 'string') {
        clipBox.value = obj.text;
      }
    } catch (_) {}
  }

  document.getElementById('refreshFilesBtn').onclick = loadFiles;
  document.getElementById('refreshClipBtn').onclick = loadClipboard;
  document.getElementById('copyClipBtn').onclick = (e) => {
    navigator.clipboard?.writeText(clipBox.value || '').catch(() => {});
    e.target.textContent = 'Copied ✓';
    setTimeout(() => e.target.textContent = 'Copy', 1200);
  };
  document.getElementById('pushClipBtn').onclick = async (e) => {
    const text = clipBox.value.trim();
    if (!text) return;
    await fetch('/api/clipboard', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ text, sender: myName })
    }).catch(() => {});
    e.target.textContent = 'Sent ✓';
    setTimeout(() => e.target.textContent = 'Send to Phone', 1200);
  };

  // Offline PWA registration + 1-tap Install button
  let deferredInstallPrompt = null;
  const installBtn = document.createElement('button');
  installBtn.className = 'pill-btn cyan';
  installBtn.textContent = '📲 Save Offline';
  installBtn.style.display = 'none';
  installBtn.onclick = async () => {
    if (!deferredInstallPrompt) return;
    deferredInstallPrompt.prompt();
    try { await deferredInstallPrompt.userChoice; } catch (_) {}
    deferredInstallPrompt = null;
    installBtn.style.display = 'none';
  };
  document.querySelector('.top-actions')?.prepend(installBtn);

  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    deferredInstallPrompt = e;
    installBtn.style.display = 'inline-flex';
  });

  if ('serviceWorker' in navigator) {
    window.addEventListener('load', () => {
      navigator.serviceWorker.register('/sw.js', { scope: '/' }).catch(() => {});
    });
  }

  loadHistory();
  connectWs();
})();
</script>
</body>
</html>"""
    }
}
