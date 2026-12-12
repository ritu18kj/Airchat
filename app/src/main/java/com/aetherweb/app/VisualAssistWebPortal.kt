package com.aetherweb.app

/**
 * Zero-Install HTML5 Visual Assist Portal served locally at `/assist` (and `/call`).
 *
 * Allows any iPhone, Android, or laptop browser connected over AirChat's offline Wi-Fi
 * Hotspot to view the synced ~25 KB WebP photo, hear live 8 kHz voice audio, and draw
 * two-way vector markup directly back onto the host's screen with 0 MB mobile data.
 */
object VisualAssistWebPortal {

    fun buildAssistHtml(hostName: String): String {
        val safeHost = hostName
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
<title>AirChat Visual Assist — $safeHost</title>
<style>
  :root{--bg:#0B141B;--card:#131C21;--border:#1F2C34;--green:#25D366;--sky:#38BDF8;--text:#E9EDEF;--muted:#8696A0;}
  *{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent;}
  body{background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;height:100dvh;display:flex;flex-direction:column;overflow:hidden;}
  header{background:var(--card);border-bottom:1px solid var(--border);padding:10px 14px;display:flex;align-items:center;justify-content:space-between;gap:10px;}
  .brand{display:flex;flex-direction:column;gap:2px;}
  .brand h1{font-size:15px;font-weight:700;letter-spacing:0.2px;display:flex;align-items:center;gap:6px;}
  .dot{width:8px;height:8px;border-radius:50%;background:#F59E0B;display:inline-block;}
  .dot.on{background:var(--green);box-shadow:0 0 8px var(--green);}
  .sub{font-size:11px;color:var(--muted);}
  .pill{background:#0F2E22;border:1px solid rgba(37,211,102,0.45);color:var(--green);font-size:11px;font-weight:700;padding:5px 10px;border-radius:999px;white-space:nowrap;}
  .audio-btn{background:var(--green);color:#06120B;border:none;font-weight:700;font-size:12px;padding:8px 12px;border-radius:10px;cursor:pointer;}
  .audio-btn.on{background:#1F2C34;color:var(--green);border:1px solid rgba(37,211,102,0.5);}
  main{flex:1;position:relative;display:flex;align-items:center;justify-content:center;padding:10px;overflow:hidden;}
  #stageWrap{position:relative;width:100%;height:100%;max-width:960px;background:#070E13;border:1px solid var(--border);border-radius:16px;overflow:hidden;display:flex;align-items:center;justify-content:center;}
  canvas{width:100%;height:100%;touch-action:none;display:block;}
  #emptyHint{position:absolute;inset:0;display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:24px;color:var(--muted);pointer-events:none;gap:8px;}
  #emptyHint b{color:var(--text);font-size:15px;}
  footer{background:var(--card);border-top:1px solid var(--border);padding:10px 14px;display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap;}
  .swatches{display:flex;gap:8px;align-items:center;}
  .sw{width:28px;height:28px;border-radius:50%;border:2px solid transparent;cursor:pointer;}
  .sw.sel{border-color:#FFF;transform:scale(1.12);}
  .tools{display:flex;gap:8px;}
  .tbtn{background:#1F2C34;color:var(--text);border:1px solid #2A3942;border-radius:10px;padding:7px 12px;font-size:12px;font-weight:600;cursor:pointer;}
</style>
</head>
<body>
<header>
  <div class="brand">
    <h1><span id="dot" class="dot"></span> AirChat Visual Assist</h1>
    <div class="sub">Host: $safeHost • <span id="stats">Connecting...</span></div>
  </div>
  <div style="display:flex;align-items:center;gap:8px;">
    <span id="photoBadge" class="pill">0 KB</span>
    <button id="audioBtn" class="audio-btn">Enable Audio</button>
  </div>
</header>
<main>
  <div id="stageWrap">
    <canvas id="board"></canvas>
    <div id="emptyHint">
      <b>Waiting for 25 KB Photo Snapshot</b>
      <span>Once $safeHost picks a photo, you can see it clearly, hear live voice, and circle areas directly from your browser.</span>
    </div>
  </div>
</main>
<footer>
  <div class="swatches">
    <button class="sw sel" data-c="#00E676" style="background:#00E676"></button>
    <button class="sw" data-c="#FF5252" style="background:#FF5252"></button>
    <button class="sw" data-c="#FFCA28" style="background:#FFCA28"></button>
    <button class="sw" data-c="#38BDF8" style="background:#38BDF8"></button>
  </div>
  <div class="tools">
    <button id="undoBtn" class="tbtn">Undo</button>
    <button id="clearBtn" class="tbtn">Clear</button>
  </div>
</footer>
<script>
(() => {
  const canvas = document.getElementById('board');
  const ctx = canvas.getContext('2d');
  const dot = document.getElementById('dot');
  const stats = document.getElementById('stats');
  const photoBadge = document.getElementById('photoBadge');
  const emptyHint = document.getElementById('emptyHint');
  const audioBtn = document.getElementById('audioBtn');

  let bgImg = null;
  let strokes = [];
  let laser = null;
  let activeColor = '#00E676';
  let drawing = false;
  let currentPts = [];
  let rxBytesWindow = 0;

  // WebAudio 8 kHz playback
  let audioCtx = null;
  let nextPlayTime = 0;
  audioBtn.onclick = () => {
    if (!audioCtx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      audioCtx = new AC({ sampleRate: 8000 });
      nextPlayTime = audioCtx.currentTime;
    }
    if (audioCtx.state === 'suspended') audioCtx.resume();
    audioBtn.textContent = 'Audio Live';
    audioBtn.classList.add('on');
  };

  function playPcm8(b64) {
    if (!audioCtx || audioCtx.state !== 'running') return;
    try {
      const bin = atob(b64);
      const buf = audioCtx.createBuffer(1, bin.length, 8000);
      const ch = buf.getChannelData(0);
      for (let i = 0; i < bin.length; i++) {
        ch[i] = (bin.charCodeAt(i) - 128) / 128.0;
      }
      const src = audioCtx.createBufferSource();
      src.buffer = buf;
      src.connect(audioCtx.destination);
      const now = audioCtx.currentTime;
      if (nextPlayTime < now) nextPlayTime = now + 0.02;
      src.start(nextPlayTime);
      nextPlayTime += buf.duration;
    } catch (_) {}
  }

  function resize() {
    const rect = canvas.parentElement.getBoundingClientRect();
    const dpr = window.devicePixelRatio || 1;
    canvas.width = Math.max(1, Math.floor(rect.width * dpr));
    canvas.height = Math.max(1, Math.floor(rect.height * dpr));
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    render();
  }
  window.addEventListener('resize', resize);

  function getImageRect(cw, ch) {
    if (!bgImg) return { x: 0, y: 0, w: cw, h: ch };
    const ir = bgImg.width / bgImg.height;
    const cr = cw / ch;
    let w = cw, h = ch, x = 0, y = 0;
    if (ir > cr) { h = cw / ir; y = (ch - h) / 2; }
    else { w = ch * ir; x = (cw - w) / 2; }
    return { x, y, w, h };
  }

  function render() {
    const cw = canvas.clientWidth || 1;
    const ch = canvas.clientHeight || 1;
    ctx.clearRect(0, 0, cw, ch);
    const r = getImageRect(cw, ch);
    if (bgImg) {
      ctx.drawImage(bgImg, r.x, r.y, r.w, r.h);
    }
    const drawList = currentPts.length ? strokes.concat([{ c: activeColor, w: 0.008, pts: currentPts }]) : strokes;
    for (const s of drawList) {
      if (!s.pts || s.pts.length < 1) continue;
      ctx.strokeStyle = s.c || '#00E676';
      ctx.lineWidth = Math.max(2.5, (s.w || 0.008) * Math.min(r.w, r.h));
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.beginPath();
      s.pts.forEach((p, idx) => {
        const px = r.x + p[0] * r.w;
        const py = r.y + p[1] * r.h;
        if (idx === 0) ctx.moveTo(px, py); else ctx.lineTo(px, py);
      });
      ctx.stroke();
    }
    if (laser && (Date.now() - laser.ts < 1500)) {
      const lx = r.x + laser.x * r.w;
      const ly = r.y + laser.y * r.h;
      ctx.beginPath();
      ctx.arc(lx, ly, 12, 0, Math.PI * 2);
      ctx.fillStyle = 'rgba(255,82,82,0.32)';
      ctx.fill();
      ctx.beginPath();
      ctx.arc(lx, ly, 5, 0, Math.PI * 2);
      ctx.fillStyle = '#FF5252';
      ctx.fill();
    }
  }

  function toNorm(e) {
    const rect = canvas.getBoundingClientRect();
    const r = getImageRect(rect.width, rect.height);
    const x = ((e.clientX - rect.left) - r.x) / Math.max(1, r.w);
    const y = ((e.clientY - rect.top) - r.y) / Math.max(1, r.h);
    return [Math.max(0, Math.min(1, +x.toFixed(3))), Math.max(0, Math.min(1, +y.toFixed(3)))];
  }

  let ws = null;
  function sendObj(o) {
    if (ws && ws.readyState === 1) ws.send(JSON.stringify(o));
  }

  canvas.addEventListener('pointerdown', (e) => {
    drawing = true;
    currentPts = [toNorm(e)];
    render();
  });
  canvas.addEventListener('pointermove', (e) => {
    if (!drawing) return;
    currentPts.push(toNorm(e));
    render();
  });
  const finishStroke = () => {
    if (!drawing) return;
    drawing = false;
    if (currentPts.length > 0) {
      const st = { t: 's', id: 'w_' + Math.random().toString(36).slice(2, 8), c: activeColor, w: 0.008, pts: currentPts };
      strokes.push(st);
      sendObj(st);
    }
    currentPts = [];
    render();
  };
  canvas.addEventListener('pointerup', finishStroke);
  canvas.addEventListener('pointercancel', finishStroke);

  document.querySelectorAll('.sw').forEach(btn => {
    btn.onclick = () => {
      document.querySelectorAll('.sw').forEach(b => b.classList.remove('sel'));
      btn.classList.add('sel');
      activeColor = btn.dataset.c;
    };
  });
  document.getElementById('undoBtn').onclick = () => { strokes.pop(); sendObj({ t: 'u' }); render(); };
  document.getElementById('clearBtn').onclick = () => { strokes = []; sendObj({ t: 'c' }); render(); };

  function connect() {
    const proto = location.protocol === 'https:' ? 'wss://' : 'ws://';
    ws = new WebSocket(proto + location.host + '/ws-assist');
    ws.onopen = () => { dot.classList.add('on'); stats.textContent = 'Connected (0 MB Data)'; };
    ws.onclose = () => { dot.classList.remove('on'); stats.textContent = 'Reconnecting...'; setTimeout(connect, 1800); };
    ws.onmessage = (ev) => {
      rxBytesWindow += (ev.data || '').length;
      try {
        const m = JSON.parse(ev.data);
        if (m.t === 'photo' && m.b64) {
          const img = new Image();
          img.onload = () => {
            bgImg = img;
            strokes = [];
            emptyHint.style.display = 'none';
            photoBadge.textContent = (m.kb || 25) + ' KB WebP';
            render();
          };
          img.src = 'data:image/webp;base64,' + m.b64;
        } else if (m.t === 's') {
          if (!strokes.some(s => s.id === m.id)) strokes.push(m);
          render();
        } else if (m.t === 'l') {
          laser = m.on ? { x: m.x, y: m.y, ts: Date.now() } : null;
          render();
        } else if (m.t === 'u') {
          strokes.pop();
          render();
        } else if (m.t === 'c') {
          strokes = [];
          laser = null;
          render();
        } else if (m.t === 'a8' && m.d) {
          playPcm8(m.d);
        }
      } catch (_) {}
    };
  }

  setInterval(() => {
    const kbps = ((rxBytesWindow * 8) / 1000).toFixed(1);
    rxBytesWindow = 0;
    if (ws && ws.readyState === 1) {
      stats.textContent = kbps + ' kbps live';
    }
    if (laser && Date.now() - laser.ts > 1500) { laser = null; render(); }
  }, 1000);

  resize();
  connect();
})();
</script>
</body>
</html>
        """.trimIndent()
    }
}
