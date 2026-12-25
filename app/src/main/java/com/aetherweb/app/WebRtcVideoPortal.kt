package com.aetherweb.app

/**
 * Browser-First Offline & Long-Distance WebRTC HD Video + Walkie-Talkie Suite (`/video`).
 *
 * Runs cleanly in Chrome, Safari (iPhone/iPad), Edge, Firefox, and Android WebView with ZERO install:
 * - **Local Wi-Fi / Hotspot P2P**: `iceServers: []` + `/ws-rtc` -> <300ms HD video & audio with 0 MB internet.
 * - **Smart HTTP->HTTPS Upgrade Banner**: One tap switches insecure `http://:8080/video` to `https://:8443/video` so camera/mic always unlock.
 * - **Bandwidth & Audio-Only Switcher**: HD 720p / 480p / Low 240p / Audio-Only (`?audioOnly=1`).
 * - **P2P WebRTC DataChannel Chat**: Instant live in-call text chat with zero server relay.
 * - **Built-in Floor Intercom PTT (`/ws-intercom`)**: Browser guests can hear & talk directly to Android 3-floor intercom speakers!
 */
object WebRtcVideoPortal {

    fun buildVideoRoomHtml(defaultHostName: String, @Suppress("UNUSED_PARAMETER") standaloneRemoteOnly: Boolean = false): String {
        val safeHost = defaultHostName
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        return """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"/>
<title>AirChat Video Room — $safeHost</title>
<style>
  :root{--bg:#070E13;--card:#131C21;--border:#1F2C34;--green:#25D366;--sky:#38BDF8;--amber:#F59E0B;--red:#EF4444;--text:#E9EDEF;--muted:#8696A0;}
  *{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent;}
  body{background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;height:100dvh;display:flex;flex-direction:column;overflow:hidden;}
  #httpsBanner{display:none;background:#2D1E07;border-bottom:1px solid var(--amber);padding:10px 12px;align-items:center;justify-content:space-between;gap:10px;font-size:12px;}
  #httpsBanner button{background:var(--amber);color:#000;border:none;border-radius:10px;padding:7px 12px;font-weight:800;font-size:12px;cursor:pointer;white-space:nowrap;}
  #topBar{background:rgba(19,28,33,0.96);border-bottom:1px solid var(--border);padding:8px 12px;display:flex;align-items:center;justify-content:space-between;gap:8px;z-index:10;flex-wrap:wrap;}
  .status{display:flex;align-items:center;gap:7px;font-size:12px;font-weight:600;}
  .dot{width:8px;height:8px;border-radius:50%;background:var(--amber);}
  .dot.ok{background:var(--green);box-shadow:0 0 8px var(--green);}
  .topRight{display:flex;align-items:center;gap:6px;}
  .badge{background:#0F2E22;border:1px solid rgba(37,211,102,0.45);color:var(--green);padding:3px 9px;border-radius:999px;font-size:11px;font-weight:700;}
  select.qual{background:#1A252C;color:#E9EDEF;border:1px solid #2A3942;border-radius:8px;padding:4px 7px;font-size:11px;font-weight:600;}
  #grid{flex:1;display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:8px;padding:8px;overflow:hidden;position:relative;}
  .tile{position:relative;background:#0F1920;border:1px solid var(--border);border-radius:16px;overflow:hidden;display:flex;align-items:center;justify-content:center;min-height:140px;}
  video{width:100%;height:100%;object-fit:cover;background:#000;}
  .avatarFallback{display:none;flex-direction:column;align-items:center;gap:8px;color:var(--muted);font-size:13px;font-weight:600;}
  .avatarCircle{width:64px;height:64px;border-radius:50%;background:rgba(37,211,102,0.18);border:2px solid var(--green);display:flex;align-items:center;justify-content:center;font-size:26px;color:#FFF;font-weight:800;}
  .label{position:absolute;left:10px;bottom:10px;background:rgba(0,0,0,0.66);padding:4px 9px;border-radius:8px;font-size:11.5px;font-weight:600;backdrop-filter:blur(4px);}
  #emptyOverlay{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:24px;color:var(--muted);gap:8px;pointer-events:none;}
  #emptyOverlay b{color:var(--text);font-size:15px;}
  #chatDrawer{display:none;position:fixed;right:10px;bottom:82px;width:min(320px,calc(100vw - 20px));max-height:46vh;background:rgba(19,28,33,0.97);border:1px solid #2A3942;border-radius:16px;flex-direction:column;overflow:hidden;z-index:25;box-shadow:0 12px 32px rgba(0,0,0,0.65);}
  #chatDrawer.open{display:flex;}
  #chatLog{flex:1;overflow-y:auto;padding:10px;display:flex;flex-direction:column;gap:6px;min-height:120px;font-size:12.5px;}
  .cmsg{background:#1F2C34;padding:6px 9px;border-radius:10px;max-width:90%;word-break:break-word;}
  .cmsg.me{align-self:flex-end;background:#0F3B2E;}
  .cmsg b{font-size:10.5px;color:var(--sky);display:block;margin-bottom:2px;}
  #chatForm{display:flex;gap:6px;padding:8px;border-top:1px solid var(--border);}
  #chatInput{flex:1;background:#0B141B;border:1px solid #2A3942;border-radius:10px;color:#FFF;padding:7px 10px;font-size:13px;}
  #chatSend{background:var(--green);color:#000;border:none;border-radius:10px;padding:0 12px;font-weight:800;cursor:pointer;}
  #controls{background:rgba(19,28,33,0.98);border-top:1px solid var(--border);padding:10px 12px;display:flex;justify-content:center;align-items:center;gap:10px;flex-wrap:wrap;}
  .cbtn{min-width:46px;height:46px;padding:0 12px;border-radius:999px;border:1px solid #2A3942;background:#1F2C34;color:#FFF;font-size:16px;font-weight:700;cursor:pointer;display:flex;align-items:center;justify-content:center;gap:6px;}
  .cbtn.off{background:#3B1D22;border-color:var(--red);color:#FCA5A5;}
  .cbtn.ptt{background:#0F2E22;border-color:var(--green);color:var(--green);font-size:12px;user-select:none;}
  .cbtn.ptt.active{background:var(--green);color:#000;}
  .cbtn.end{background:var(--red);border-color:var(--red);color:#FFF;}
</style>
</head>
<body>
<div id="httpsBanner">
  <span>🔒 Camera &amp; Mic need secure local HTTPS (:8443) in this browser.</span>
  <button id="goHttpsBtn">Enable Camera &amp; Mic</button>
</div>
<div id="topBar">
  <div class="status"><span id="dot" class="dot"></span><span id="statusText">Starting media...</span></div>
  <div class="topRight">
    <select id="qualSel" class="qual" title="Video Quality">
      <option value="480">Smooth 480p</option>
      <option value="720">HD 720p</option>
      <option value="240">Low Data 240p</option>
      <option value="audio">Audio Only</option>
    </select>
    <span id="modeBadge" class="badge">Local Wi-Fi P2P</span>
  </div>
</div>
<div id="grid">
  <div class="tile" id="localTile">
    <video id="localVideo" autoplay playsinline muted></video>
    <div id="localFallback" class="avatarFallback">
      <div class="avatarCircle" id="localInitial">Y</div>
      <span>Voice Connected</span>
    </div>
    <div class="label" id="localLabel">You</div>
  </div>
  <div id="emptyOverlay">
    <b>Waiting for another room or browser</b>
    <span id="waitHint">Same Wi-Fi router or hotspot — video links peer-to-peer with 0 MB internet.</span>
  </div>
</div>
<div id="chatDrawer">
  <div id="chatLog"></div>
  <form id="chatForm">
    <input id="chatInput" placeholder="Send live P2P message..." autocomplete="off"/>
    <button id="chatSend" type="submit">Send</button>
  </form>
</div>
<div id="controls">
  <button id="micBtn" class="cbtn" title="Mute / Unmute">🎙</button>
  <button id="camBtn" class="cbtn" title="Camera On / Off">📹</button>
  <button id="flipBtn" class="cbtn" title="Switch Camera">🔄</button>
  <button id="screenBtn" class="cbtn" title="Share Screen" style="display:none">🖥</button>
  <button id="relayBtn" class="cbtn" title="Help Relay Video to Others" style="font-size:12px">⇄ Relay</button>
  <button id="clipBtn" class="cbtn" title="Record &amp; Save Low-Data Clip">⏺</button>
  <button id="chatBtn" class="cbtn" title="In-Call P2P Chat">💬</button>
  <button id="pttBtn" class="cbtn ptt" title="Hold to Talk to Floor Intercoms">📻 Floor PTT</button>
</div>
<script>
(() => {
  const qs = new URLSearchParams(location.search);
  const room = (qs.get('room') || 'airchat').replace(/[^a-zA-Z0-9_-]/g, '') || 'airchat';
  const myName = qs.get('name') || '$safeHost';
  const startAudioOnly = qs.get('audioOnly') === '1';
  const myId = 'p_' + Math.random().toString(36).slice(2, 9);

  const httpsBanner = document.getElementById('httpsBanner');
  const goHttpsBtn = document.getElementById('goHttpsBtn');
  const dot = document.getElementById('dot');
  const statusText = document.getElementById('statusText');
  const modeBadge = document.getElementById('modeBadge');
  const qualSel = document.getElementById('qualSel');
  const grid = document.getElementById('grid');
  const localVideo = document.getElementById('localVideo');
  const localFallback = document.getElementById('localFallback');
  const localInitial = document.getElementById('localInitial');
  const localLabel = document.getElementById('localLabel');
  const emptyOverlay = document.getElementById('emptyOverlay');
  const waitHint = document.getElementById('waitHint');
  const micBtn = document.getElementById('micBtn');
  const camBtn = document.getElementById('camBtn');
  const flipBtn = document.getElementById('flipBtn');
  const screenBtn = document.getElementById('screenBtn');
  const relayBtn = document.getElementById('relayBtn');
  const clipBtn = document.getElementById('clipBtn');
  const chatBtn = document.getElementById('chatBtn');
  const chatDrawer = document.getElementById('chatDrawer');
  const chatLog = document.getElementById('chatLog');
  const chatForm = document.getElementById('chatForm');
  const chatInput = document.getElementById('chatInput');
  const pttBtn = document.getElementById('pttBtn');

  const isRemoteMode = ${if (standaloneRemoteOnly) "true" else "false"} || qs.get('mode') === 'remote' || qs.get('stun') === '1';
  localLabel.textContent = myName + ' (You)';
  localInitial.textContent = (myName || 'Y').slice(0, 1).toUpperCase();
  if (startAudioOnly) qualSel.value = 'audio';
  modeBadge.textContent = (isRemoteMode ? 'Internet • ' : 'Wi-Fi • ') + room;

  // Detect insecure HTTP browser context (Chrome/Safari require HTTPS on non-localhost IPs for camera/mic)
  const isLocalhost = location.hostname === '127.0.0.1' || location.hostname === 'localhost';
  if (location.protocol === 'http:' && !isLocalhost) {
    httpsBanner.style.display = 'flex';
    goHttpsBtn.onclick = () => {
      location.href = 'https://' + location.hostname + ':${PortalCertManager.HTTPS_PORT}' + location.pathname + location.search;
    };
  }

  let localStream = null;
  let screenStream = null;
  let primaryRemoteStream = null;
  let isRelayHelper = qs.get('relay') === '1';
  let clipRecorder = null;
  let clipChunks = [];
  let facingMode = 'user';
  let micEnabled = true;
  let camEnabled = !startAudioOnly;
  const pcs = new Map();
  const dataChannels = new Map();
  let ws = null;
  let intercomWs = null;
  let audioCtx = null;

  if (navigator.mediaDevices && navigator.mediaDevices.getDisplayMedia) {
    screenBtn.style.display = 'flex';
  }
  function syncRelayBtn() {
    relayBtn.style.borderColor = isRelayHelper ? '#25D366' : '#2A3942';
    relayBtn.style.color = isRelayHelper ? '#25D366' : '#FFF';
    relayBtn.textContent = isRelayHelper ? '⇄ Relay ON' : '⇄ Relay';
  }
  syncRelayBtn();

  function activeOutgoingStream() {
    if (localStream && localStream.getTracks().length > 0) return localStream;
    if (isRelayHelper && primaryRemoteStream) return primaryRemoteStream;
    return null;
  }

  // Local Wi-Fi/Hotspot uses zero STUN (0 MB internet); remote/cross-network mode enables STUN fallback
  const rtcConfig = isRemoteMode
    ? { iceServers: [{ urls: 'stun:stun.l.google.com:19302' }, { urls: 'stun:stun1.l.google.com:19302' }] }
    : { iceServers: [] };

  function videoConstraintsForQuality(q) {
    if (q === 'audio') return false;
    if (q === '720') return { facingMode, width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 24, max: 30 } };
    if (q === '240') return { facingMode, width: { ideal: 320 }, height: { ideal: 240 }, frameRate: { ideal: 15, max: 18 } };
    return { facingMode, width: { ideal: 640 }, height: { ideal: 480 }, frameRate: { ideal: 20, max: 24 } };
  }

  function refreshLocalVideoUi() {
    const hasLiveVideo = localStream && localStream.getVideoTracks().some(t => t.enabled && t.readyState === 'live');
    localVideo.style.display = hasLiveVideo ? 'block' : 'none';
    localFallback.style.display = hasLiveVideo ? 'none' : 'flex';
    camBtn.classList.toggle('off', !camEnabled);
  }

  async function initMedia() {
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      statusText.textContent = 'Tap Enable Camera & Mic above';
      connectLocalSignaling();
      return;
    }
    try {
      const vCons = videoConstraintsForQuality(qualSel.value);
      localStream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
        video: vCons
      });
      localVideo.srcObject = localStream;
      camEnabled = !!vCons;
      refreshLocalVideoUi();
      statusText.textContent = vCons ? 'Camera ready — linking...' : 'Voice ready — linking...';
    } catch (e) {
      try {
        localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
        camEnabled = false;
        refreshLocalVideoUi();
        statusText.textContent = 'Audio-only ready';
      } catch (e2) {
        camEnabled = false;
        refreshLocalVideoUi();
        statusText.textContent = 'Watching live — mic/cam off';
      }
    }
    if (localStream) {
      pcs.forEach((pc) => {
        const senders = pc.getSenders ? pc.getSenders() : [];
        localStream.getTracks().forEach((track) => {
          if (!senders.some((s) => s.track && s.track.id === track.id)) {
            try { pc.addTrack(track, localStream); } catch (_) {}
          }
        });
      });
    }
    connectLocalSignaling();
    connectIntercomBridge();
  }

  function sendSignal(msg) {
    msg.from = myId;
    msg.name = myName;
    msg.room = room;
    if (ws && ws.readyState === 1) {
      ws.send(JSON.stringify(msg));
    }
  }

  function connectLocalSignaling() {
    if (location.protocol === 'file:') {
      statusText.textContent = 'Open via AirChat Wi-Fi URL';
      return;
    }
    const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
    const passParam = qs.get('passcode') || qs.get('pin') || '';
    const extraAuth = passParam ? '&passcode=' + encodeURIComponent(passParam) : '';
    ws = new WebSocket(proto + location.host + '/ws-rtc?room=' + encodeURIComponent(room) + '&id=' + encodeURIComponent(myId) + '&name=' + encodeURIComponent(myName) + extraAuth);
    ws.onopen = () => {
      dot.classList.add('ok');
      statusText.textContent = 'Live Link Ready (' + (proto === 'wss://' ? 'WSS' : 'WS') + ')';
      sendSignal({ type: 'join' });
    };
    ws.onerror = () => {
      dot.classList.remove('ok');
      if (location.protocol === 'https:') {
        statusText.textContent = 'TLS/WSS error — trust :${PortalCertManager.HTTPS_PORT} cert & retry';
      } else {
        statusText.textContent = 'Call signaling unreachable — check Wi-Fi';
      }
    };
    ws.onclose = (ev) => {
      dot.classList.remove('ok');
      if (ev && ev.code === 1008) {
        statusText.textContent = 'Room locked — unlock passcode on :8080 first';
        return;
      }
      statusText.textContent = 'Reconnecting...';
      setTimeout(connectLocalSignaling, 2000);
    };
    ws.onmessage = (ev) => {
      try { handleSignal(JSON.parse(ev.data)); } catch (_) {}
    };
  }

  function wireDataChannel(peerId, peerName, dc) {
    dataChannels.set(peerId, dc);
    dc.onmessage = (ev) => {
      appendChat(peerName || 'Peer', ev.data, false);
      if (!chatDrawer.classList.contains('open')) {
        chatBtn.style.borderColor = '#38BDF8';
      }
    };
  }

  function appendChat(sender, text, isMe) {
    const el = document.createElement('div');
    el.className = 'cmsg' + (isMe ? ' me' : '');
    const b = document.createElement('b');
    b.textContent = sender;
    const span = document.createElement('span');
    span.textContent = text;
    el.appendChild(b);
    el.appendChild(span);
    chatLog.appendChild(el);
    chatLog.scrollTop = chatLog.scrollHeight;
  }

  function ensurePeerConnection(peerId, peerName, createDc) {
    if (pcs.has(peerId)) return pcs.get(peerId);
    const pc = new RTCPeerConnection(rtcConfig);
    pcs.set(peerId, pc);

    const outStream = activeOutgoingStream();
    if (outStream) {
      outStream.getTracks().forEach(t => pc.addTrack(t, outStream));
    }
    if (createDc) {
      try { wireDataChannel(peerId, peerName, pc.createDataChannel('airchat')); } catch (_) {}
    }
    pc.ondatachannel = (ev) => wireDataChannel(peerId, peerName, ev.channel);

    pc.onicecandidate = (e) => {
      if (e.candidate) sendSignal({ type: 'ice', to: peerId, candidate: e.candidate });
    };
    pc.ontrack = (e) => {
      const stream = e.streams[0];
      if (stream) {
        if (!primaryRemoteStream) primaryRemoteStream = stream;
        attachRemoteTile(peerId, peerName || 'Room Peer', stream);
      }
    };
    pc.onconnectionstatechange = () => {
      if (pc.connectionState === 'connected') {
        statusText.textContent = isRemoteMode ? 'Call Connected' : 'Connected Offline (0 MB Data)';
      } else if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected' || pc.connectionState === 'closed') {
        removePeer(peerId);
      }
    };
    return pc;
  }

  async function handleSignal(msg) {
    if (!msg || msg.from === myId) return;
    if (msg.to && msg.to !== myId) return;

    if (msg.type === 'peers' && Array.isArray(msg.peers)) {
      // Deterministic tie-breaker: only the peer with the larger ID sends the initial offer
      // so both sides never glare simultaneously.
      for (const p of msg.peers) {
        if (p.id && p.id !== myId) {
          if (myId > p.id) await createOfferTo(p.id, p.name);
          else sendSignal({ type: 'hello', to: p.id });
        }
      }
    } else if (msg.type === 'join') {
      if (myId > msg.from) await createOfferTo(msg.from, msg.name);
      else sendSignal({ type: 'hello', to: msg.from });
    } else if (msg.type === 'hello') {
      if (myId > msg.from) await createOfferTo(msg.from, msg.name);
    } else if (msg.type === 'offer') {
      const pc = ensurePeerConnection(msg.from, msg.name, false);
      try {
        if (pc.signalingState !== 'stable') {
          await pc.setLocalDescription({ type: 'rollback' });
        }
        await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
        const answer = await pc.createAnswer();
        await pc.setLocalDescription(answer);
        sendSignal({ type: 'answer', to: msg.from, sdp: answer });
      } catch (e) {
        statusText.textContent = 'Negotiation retry...';
      }
    } else if (msg.type === 'answer') {
      const pc = pcs.get(msg.from);
      if (pc && pc.signalingState === 'have-local-offer') {
        try { await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp)); } catch (_) {}
      }
    } else if (msg.type === 'ice' && msg.candidate) {
      const pc = pcs.get(msg.from);
      if (pc) { try { await pc.addIceCandidate(new RTCIceCandidate(msg.candidate)); } catch (_) {} }
    } else if (msg.type === 'leave') {
      removePeer(msg.from);
    }
  }

  async function createOfferTo(peerId, peerName) {
    const pc = ensurePeerConnection(peerId, peerName, true);
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    sendSignal({ type: 'offer', to: peerId, sdp: offer });
  }

  function attachRemoteTile(peerId, peerName, stream) {
    emptyOverlay.style.display = 'none';
    let tile = document.getElementById('tile_' + peerId);
    if (!tile) {
      tile = document.createElement('div');
      tile.className = 'tile';
      tile.id = 'tile_' + peerId;
      const vid = document.createElement('video');
      vid.autoplay = true;
      vid.playsInline = true;
      vid.id = 'vid_' + peerId;
      const lbl = document.createElement('div');
      lbl.className = 'label';
      lbl.textContent = peerName;
      tile.appendChild(vid);
      tile.appendChild(lbl);
      grid.appendChild(tile);
    }
    const vid = document.getElementById('vid_' + peerId);
    if (vid && vid.srcObject !== stream) {
      vid.srcObject = stream;
      vid.play().catch(() => {
        statusText.textContent = 'Tap screen to start live audio';
        document.body.addEventListener('click', () => { vid.play().catch(() => {}); }, { once: true });
      });
    }
  }

  function removePeer(peerId) {
    const pc = pcs.get(peerId);
    if (pc) { try { pc.close(); } catch (_) {} pcs.delete(peerId); }
    dataChannels.delete(peerId);
    const tile = document.getElementById('tile_' + peerId);
    if (tile) tile.remove();
    if (pcs.size === 0) emptyOverlay.style.display = 'flex';
  }

  // Bidirectional Browser <-> Android 3-Floor Intercom WebSocket (/ws-intercom)
  function connectIntercomBridge() {
    if (location.protocol === 'file:') return;
    try {
      const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
      intercomWs = new WebSocket(proto + location.host + '/ws-intercom?name=' + encodeURIComponent(myName));
      intercomWs.onmessage = (ev) => {
        try {
          const msg = JSON.parse(ev.data);
          if (msg.t === 'ptt' && msg.d) {
            playIntercomPcm8(msg.d);
            statusText.textContent = '🔊 Floor Intercom: ' + (msg.room || 'Room');
          }
        } catch (_) {}
      };
    } catch (_) {}
  }

  function playIntercomPcm8(b64) {
    try {
      if (!audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 8000 });
      if (audioCtx.state === 'suspended') audioCtx.resume();
      const bin = atob(b64);
      const buf = audioCtx.createBuffer(1, bin.length, 8000);
      const ch = buf.getChannelData(0);
      for (let i = 0; i < bin.length; i++) ch[i] = (bin.charCodeAt(i) - 128) / 128.0;
      const src = audioCtx.createBufferSource();
      src.buffer = buf;
      src.connect(audioCtx.destination);
      src.start();
    } catch (_) {}
  }

  let pttNode = null;
  let pttSource = null;
  function startBrowserPtt() {
    if (!localStream || !intercomWs || intercomWs.readyState !== 1) return;
    pttBtn.classList.add('active');
    try {
      if (!audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 8000 });
      if (audioCtx.state === 'suspended') audioCtx.resume();
      pttSource = audioCtx.createMediaStreamSource(localStream);
      pttNode = audioCtx.createScriptProcessor(1024, 1, 1);
      pttNode.onaudioprocess = (e) => {
        if (!pttBtn.classList.contains('active')) return;
        const input = e.inputBuffer.getChannelData(0);
        const step = Math.max(1, Math.round(audioCtx.sampleRate / 8000));
        const len = Math.floor(input.length / step);
        let bin = '';
        for (let i = 0; i < len; i++) {
          const s = Math.max(-1, Math.min(1, input[i * step]));
          bin += String.fromCharCode(((s * 127) + 128) | 0);
        }
        intercomWs.send(JSON.stringify({ t: 'ptt', room: myName, d: btoa(bin) }));
      };
      pttSource.connect(pttNode);
      pttNode.connect(audioCtx.destination);
    } catch (_) {}
  }
  function stopBrowserPtt() {
    pttBtn.classList.remove('active');
    try { if (pttSource) pttSource.disconnect(); } catch (_) {}
    try { if (pttNode) pttNode.disconnect(); } catch (_) {}
    pttSource = null; pttNode = null;
  }
  pttBtn.addEventListener('pointerdown', (e) => { e.preventDefault(); startBrowserPtt(); });
  pttBtn.addEventListener('pointerup', stopBrowserPtt);
  pttBtn.addEventListener('pointerleave', stopBrowserPtt);
  pttBtn.addEventListener('pointercancel', stopBrowserPtt);

  qualSel.onchange = async () => {
    const q = qualSel.value;
    if (!localStream || !navigator.mediaDevices) return;
    if (q === 'audio') {
      camEnabled = false;
      localStream.getVideoTracks().forEach(t => t.enabled = false);
      refreshLocalVideoUi();
      return;
    }
    try {
      const next = await navigator.mediaDevices.getUserMedia({ video: videoConstraintsForQuality(q), audio: false });
      const newTrack = next.getVideoTracks()[0];
      localStream.getVideoTracks().forEach(t => { t.stop(); localStream.removeTrack(t); });
      localStream.addTrack(newTrack);
      localVideo.srcObject = localStream;
      camEnabled = true;
      refreshLocalVideoUi();
      pcs.forEach(pc => {
        const sender = pc.getSenders().find(s => s.track && s.track.kind === 'video');
        if (sender) sender.replaceTrack(newTrack);
      });
    } catch (_) {}
  };

  micBtn.onclick = () => {
    micEnabled = !micEnabled;
    if (localStream) localStream.getAudioTracks().forEach(t => t.enabled = micEnabled);
    micBtn.classList.toggle('off', !micEnabled);
  };
  camBtn.onclick = () => {
    camEnabled = !camEnabled;
    if (localStream) localStream.getVideoTracks().forEach(t => t.enabled = camEnabled);
    refreshLocalVideoUi();
  };
  flipBtn.onclick = async () => {
    facingMode = facingMode === 'user' ? 'environment' : 'user';
    if (qualSel.value === 'audio') return;
    try {
      const next = await navigator.mediaDevices.getUserMedia({ video: videoConstraintsForQuality(qualSel.value), audio: false });
      const newTrack = next.getVideoTracks()[0];
      if (localStream) {
        localStream.getVideoTracks().forEach(t => { t.stop(); localStream.removeTrack(t); });
        localStream.addTrack(newTrack);
        localVideo.srcObject = localStream;
      }
      pcs.forEach(pc => {
        const sender = pc.getSenders().find(s => s.track && s.track.kind === 'video');
        if (sender) sender.replaceTrack(newTrack);
      });
    } catch (_) {}
  };
  async function stopScreenShare() {
    if (screenStream) {
      screenStream.getTracks().forEach(t => t.stop());
      screenStream = null;
    }
    screenBtn.classList.remove('off');
    if (qualSel.value !== 'audio' && navigator.mediaDevices) {
      try {
        const cam = await navigator.mediaDevices.getUserMedia({ video: videoConstraintsForQuality(qualSel.value), audio: false });
        const camTrack = cam.getVideoTracks()[0];
        if (localStream) {
          localStream.getVideoTracks().forEach(t => { t.stop(); localStream.removeTrack(t); });
          localStream.addTrack(camTrack);
          localVideo.srcObject = localStream;
        }
        pcs.forEach(pc => {
          const sender = pc.getSenders().find(s => s.track && s.track.kind === 'video');
          if (sender) sender.replaceTrack(camTrack);
        });
        camEnabled = true;
        refreshLocalVideoUi();
      } catch (_) {}
    }
  }
  screenBtn.onclick = async () => {
    if (screenStream) { await stopScreenShare(); return; }
    if (!navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia) return;
    try {
      screenStream = await navigator.mediaDevices.getDisplayMedia({ video: true, audio: false });
      const sTrack = screenStream.getVideoTracks()[0];
      sTrack.onended = () => { stopScreenShare(); };
      screenBtn.classList.add('off');
      if (localStream) {
        localStream.getVideoTracks().forEach(t => localStream.removeTrack(t));
        localStream.addTrack(sTrack);
        localVideo.srcObject = localStream;
      } else {
        localVideo.srcObject = screenStream;
      }
      camEnabled = true;
      refreshLocalVideoUi();
      pcs.forEach(pc => {
        const sender = pc.getSenders().find(s => s.track && s.track.kind === 'video');
        if (sender) sender.replaceTrack(sTrack);
        else try { pc.addTrack(sTrack, screenStream); } catch (_) {}
      });
      statusText.textContent = 'Sharing screen live';
    } catch (_) {}
  };
  relayBtn.onclick = () => {
    isRelayHelper = !isRelayHelper;
    syncRelayBtn();
    const outStream = activeOutgoingStream();
    if (isRelayHelper && outStream) {
      pcs.forEach(async (pc, peerId) => {
        const senders = pc.getSenders ? pc.getSenders() : [];
        let added = false;
        outStream.getTracks().forEach(t => {
          if (!senders.some(s => s.track && s.track.id === t.id)) {
            try { pc.addTrack(t, outStream); added = true; } catch (_) {}
          }
        });
        if (added && pc.signalingState === 'stable') {
          try {
            const offer = await pc.createOffer();
            await pc.setLocalDescription(offer);
            sendSignal({ type: 'offer', to: peerId, sdp: offer });
          } catch (_) {}
        }
      });
      statusText.textContent = 'Helping relay stream to others';
    }
  };
  clipBtn.onclick = () => {
    if (clipRecorder && clipRecorder.state === 'recording') {
      clipRecorder.stop();
      clipBtn.classList.remove('off');
      clipBtn.textContent = '⏺';
      return;
    }
    const target = localStream || primaryRemoteStream;
    if (!target || typeof MediaRecorder === 'undefined') {
      statusText.textContent = 'No stream to record yet';
      return;
    }
    try {
      clipChunks = [];
      const opts = { videoBitsPerSecond: 350000, audioBitsPerSecond: 32000 };
      try {
        clipRecorder = new MediaRecorder(target, opts);
      } catch (_) {
        clipRecorder = new MediaRecorder(target);
      }
      clipRecorder.ondataavailable = (ev) => { if (ev.data && ev.data.size > 0) clipChunks.push(ev.data); };
      clipRecorder.onstop = () => {
        const blob = new Blob(clipChunks, { type: clipRecorder.mimeType || 'video/webm' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = 'airchat-clip-' + Date.now() + '.webm';
        a.click();
        setTimeout(() => URL.revokeObjectURL(url), 5000);
        const kb = Math.round(blob.size / 1024);
        appendChat('Clip Saved', 'Low-data clip (' + kb + ' KB) ready to share offline or later.', true);
      };
      clipRecorder.start();
      clipBtn.classList.add('off');
      clipBtn.textContent = '⏹';
      statusText.textContent = 'Recording low-data clip…';
    } catch (_) {
      statusText.textContent = 'Clip recording unsupported here';
    }
  };
  chatBtn.onclick = () => {
    chatDrawer.classList.toggle('open');
    chatBtn.style.borderColor = '#2A3942';
  };
  chatForm.onsubmit = (e) => {
    e.preventDefault();
    const txt = chatInput.value.trim();
    if (!txt) return;
    chatInput.value = '';
    appendChat('You', txt, true);
    dataChannels.forEach(dc => { if (dc.readyState === 'open') dc.send(txt); });
  };

  window.addEventListener('beforeunload', () => {
    sendSignal({ type: 'leave' });
    if (intercomWs) intercomWs.close();
  });

  initMedia();
})();
</script>
</body>
</html>
        """.trimIndent()
    }
}
