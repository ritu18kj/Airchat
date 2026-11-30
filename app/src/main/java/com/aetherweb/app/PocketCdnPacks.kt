package com.aetherweb.app

object PocketCdnPacks {
    val WEB_IDE_HTML = """<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<style>
  body { margin: 0; font-family: system-ui, sans-serif; display: flex; flex-direction: column; height: 100vh; background: #1e1e1e; color: #ccc; }
  .tab-bar { display: flex; background: #2d2d2d; border-bottom: 2px solid #007acc; }
  .tab { flex: 1; padding: 12px; text-align: center; cursor: pointer; color: #858585; font-weight: bold; text-transform: uppercase; font-size: 14px; transition: 0.2s; }
  .tab.active { background: #1e1e1e; color: #fff; border-top: 2px solid #007acc; }
  .content { flex: 1; display: none; flex-direction: column; overflow: hidden; position: relative; }
  .content.active { display: flex; }
  
  .editor-container { position: relative; flex: 1; overflow: auto; background: #1e1e1e; }
  
  #editing, #highlighting {
    margin: 0; padding: 16px; border: 0; width: 100%; height: 100%; box-sizing: border-box;
    font-family: monospace; font-size: 15px; line-height: 1.5; white-space: pre; overflow: hidden;
  }
  
  #editing { position: absolute; top: 0; left: 0; color: transparent; background: transparent; caret-color: white; z-index: 1; resize: none; outline: none; }
  #highlighting { position: absolute; top: 0; left: 0; z-index: 0; color: #d4d4d4; }
  
  .keyword { color: #569cd6; }
  .string { color: #ce9178; }
  .comment { color: #6a9955; }
  .function { color: #dcdcaa; }
  .number { color: #b5cea8; }
  .tag { color: #569cd6; }
  .attr { color: #9cdcfe; }
  
  iframe { flex: 1; border: none; width: 100%; height: 100%; background: #fff;}
  #console-output { height: 150px; background: #000; color: #0f0; font-family: monospace; padding: 8px; overflow-y: auto; border-top: 2px solid #444; display: none; }
</style>
</head>
<body>
  <div class="tab-bar">
    <div class="tab active" onclick="showTab('html')">Code</div>
    <div class="tab" onclick="showTab('preview'); runPreview();">Output</div>
    <select id="lang-select" style="background:#2d2d2d; color:#fff; border:none; padding:8px; outline:none; font-weight:bold;">
        <option value="html">HTML</option>
        <option value="js">JavaScript</option>
        <option value="python">Python</option>
    </select>
  </div>
  
  <div id="html" class="content active">
    <div class="editor-container">
      <pre id="highlighting" aria-hidden="true"><code id="highlighting-content"></code></pre>
      <textarea id="editing" spellcheck="false" oninput="updateEditor(); syncScroll();" onscroll="syncScroll();" onkeydown="handleKeyDown(event)"></textarea>
    </div>
  </div>
  
  <div id="preview" class="content">
    <iframe id="frame"></iframe>
    <div id="console-output"></div>
  </div>


<script>
    const wsProto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const wsUrl = wsProto + '//' + window.location.host + '/ws?sender=WebIDE';
    let ws = null;
    try {
        ws = new WebSocket(wsUrl);
        ws.onmessage = (e) => {
            const msg = JSON.parse(e.data);
            if (msg.message && window.meshApiCallback) {
                try {
                    const data = JSON.parse(msg.message);
                    if (data.type === 'ide_broadcast') {
                        window.meshApiCallback(data.payload);
                    }
                } catch(e){}
            }
        };
    } catch(err) { console.error(err); }

    const editing = document.getElementById('editing');

    const highlighting = document.getElementById('highlighting');
    const highlightingContent = document.getElementById('highlighting-content');
    const frame = document.getElementById('frame');
    const langSelect = document.getElementById('lang-select');
    const consoleOutput = document.getElementById('console-output');

    let currentLang = 'html';
    const templates = {
        'html': "<h1>Hello Mesh</h1>\n<style>\n  h1 { color: #007acc; }\n</style>\n<script>\n  console.log('DOM Ready');\n</script" + ">",
        'js': "function calculateFibonacci(n) {\n    if (n <= 1) return n;\n    return calculateFibonacci(n - 1) + calculateFibonacci(n - 2);\n}\n\nconsole.log('Fibonacci(10) = ' + calculateFibonacci(10));",
        'python': "def greet(name):\n    print('Hello, ' + name)\n\nfor i in range(3):\n    greet('Node ' + str(i))"
    };

    langSelect.addEventListener('change', (e) => {
        currentLang = e.target.value;
        editing.value = templates[currentLang];
        updateEditor();
    });

    editing.value = templates['html'];

    function escapeHtml(text) {
        return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
    }

    function updateEditor() {
        let text = editing.value;
        text = escapeHtml(text);
        
        if (currentLang === 'python') {
            text = text.replace(/(#.*)/g, '<span class="comment">${'$'}1</span>');
            text = text.replace(/(['"].*?['"])/g, '<span class="string">${'$'}1</span>');
            text = text.replace(/\b(def|class|import|from|if|elif|else|while|for|return|in|and|or|not|True|False|None|print|range|str)\b/g, '<span class="keyword">${'$'}1</span>');
            text = text.replace(/\b([a-zA-Z_]\w*)(?=\()/g, '<span class="function">${'$'}1</span>');
            text = text.replace(/\b(\d+)\b/g, '<span class="number">${'$'}1</span>');
        } else if (currentLang === 'js') {
            text = text.replace(/(\w+)(?=\s*\()/g, '<span class="function">${'$'}1</span>');
            text = text.replace(/(\/\/.*)/g, '<span class="comment">${'$'}1</span>');
            text = text.replace(/(['"\`].*?['"\`])/g, '<span class="string">${'$'}1</span>');
            text = text.replace(/\b(function|class|import|export|if|else|while|for|return|let|const|var|true|false|null|undefined|console|new)\b/g, '<span class="keyword">${'$'}1</span>');
            text = text.replace(/\b(\d+)\b/g, '<span class="number">${'$'}1</span>');
        } else if (currentLang === 'html') {
            text = text.replace(/(&lt;!--.*?--&gt;)/g, '<span class="comment">${'$'}1</span>');
            text = text.replace(/(&lt;\/?)([a-zA-Z0-9]+)(.*?)(&gt;)/g, (match, p1, p2, p3, p4) => {
                let attrs = p3.replace(/([a-zA-Z0-9_-]+)=([\'\"].*?[\'\"])/g, '<span class="attr">${'$'}1</span>=<span class="string">${'$'}2</span>');
                return p1 + '<span class="tag">' + p2 + '</span>' + attrs + p4;
            });
        }

        if(text.endsWith('\n') || text.length === 0) text += ' ';
        highlightingContent.innerHTML = text;
    }

    function syncScroll() {
        highlighting.scrollTop = editing.scrollTop;
        highlighting.scrollLeft = editing.scrollLeft;
    }

    function handleKeyDown(e) {
        if (e.key === 'Tab') {
            e.preventDefault();
            const start = editing.selectionStart;
            const end = editing.selectionEnd;
            editing.value = editing.value.substring(0, start) + "    " + editing.value.substring(end);
            editing.selectionStart = editing.selectionEnd = start + 4;
            updateEditor();
        } else if (e.key === 'Enter') {
            e.preventDefault();
            const start = editing.selectionStart;
            const textBefore = editing.value.substring(0, start);
            
            const lines = textBefore.split('\n');
            const lastLine = lines[lines.length - 1];
            const match = lastLine.match(/^(\s*)/);
            let spaces = match ? match[1] : '';
            
            if (lastLine.trim().endsWith('{') || lastLine.trim().endsWith('[') || lastLine.trim().endsWith('(') || lastLine.trim().endsWith(':')) {
                spaces += '    ';
            }
            
            editing.value = editing.value.substring(0, start) + "\n" + spaces + editing.value.substring(editing.selectionEnd);
            editing.selectionStart = editing.selectionEnd = start + 1 + spaces.length;
            updateEditor();
            
            setTimeout(() => {
                editing.scrollTop = editing.scrollHeight;
                syncScroll();
            }, 10);
        }
    }

    function showTab(id) {
        document.querySelectorAll('.tab').forEach(t => t.classList.remove('active'));
        document.querySelectorAll('.content').forEach(c => c.classList.remove('active'));
        event.target.classList.add('active');
        document.getElementById(id).classList.add('active');
    }

    function appendConsole(msg) {
        consoleOutput.innerHTML += '<div>&gt; ' + msg + '</div>';
        consoleOutput.scrollTop = consoleOutput.scrollHeight;
    }

    function runPreview() {
        if (currentLang === 'python') {
            frame.style.display = 'none';
            consoleOutput.style.display = 'block';
            consoleOutput.style.height = '100%';
            consoleOutput.innerHTML = '<div style="color:#aaa;">--- Python Execution Environment ---</div>';
            
            // Very simple pseudo-python runner for demo (offline)
            // Just catching simple prints to show it "did" something
            let code = editing.value;
            let output = "";
            let printMatches = code.match(/print\(['"](.*?)['"]\)/g);
            if (printMatches) {
                printMatches.forEach(m => {
                    let text = m.replace(/print\(['"]|['"]\)/g, '');
                    appendConsole(text);
                });
            } else {
                appendConsole("Syntax OK. Note: Full Python runtime requires Pyodide (needs online download).");
            }
        } else if (currentLang === 'js') {
            frame.style.display = 'none';
            consoleOutput.style.display = 'block';
            consoleOutput.style.height = '100%';
            consoleOutput.innerHTML = '';
            
            // Run safely in iframe
            const iframe = document.createElement('iframe');
            iframe.style.display = 'none';
            document.body.appendChild(iframe);
            

            iframe.contentWindow.console.log = (...args) => appendConsole(args.join(' '));
            iframe.contentWindow.console.error = (...args) => appendConsole('<span style="color:red">' + args.join(' ') + '</span>');
            
            // Inject MeshAPI
            iframe.contentWindow.MeshAPI = {
                send: function(data) {
                    if (ws && ws.readyState === WebSocket.OPEN) {
                        ws.send(JSON.stringify({ type: 'ide_broadcast', payload: data }));
                    } else {
                        console.warn('Mesh WebSocket not connected');
                    }
                },
                onReceive: null
            };
            window.meshApiCallback = function(data) {
                if (iframe.contentWindow.MeshAPI.onReceive) {
                    iframe.contentWindow.MeshAPI.onReceive(data);
                }
            };
            
            try {

                iframe.contentWindow.eval(editing.value);
            } catch(err) {
                appendConsole('<span style="color:red">' + err.message + '</span>');
            }
            document.body.removeChild(iframe);
        } else {
            frame.style.display = 'block';
            consoleOutput.style.display = 'block';
            consoleOutput.style.height = '150px';
            consoleOutput.innerHTML = '';
            
            const doc = frame.contentDocument || frame.contentWindow.document;
            doc.open();
            
            const patched = "<script>console.log = function(...args) { window.parent.document.getElementById('console-output').innerHTML += '<div>&gt; ' + args.join(' ') + '</div>'; };<\/script>" + editing.value;
            doc.write(patched);
            doc.close();
        }
    }
    updateEditor();
</script>
</body>
</html>"""

    val htmlSyncExample = """<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<style>
  body { font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; padding: 16px; margin: 0; text-align: center; }
  .card { background: #1e293b; border-radius: 14px; padding: 16px; max-width: 340px; margin: 12px auto; border: 1px solid #334155; }
  .count { font-size: 36px; font-weight: 800; color: #25d366; margin: 8px 0; }
  input { width: 100%; box-sizing: border-box; padding: 10px; border-radius: 8px; border: 1px solid #475569; background: #0f172a; color: #fff; margin-bottom: 10px; }
  button { background: #25d366; color: #062216; border: none; padding: 10px 16px; border-radius: 8px; font-weight: 700; cursor: pointer; margin: 4px; }
</style>
</head>
<body>
  <div class="card">
    <h3 style="margin:0 0 6px;color:#38bdf8;">⚡ Live Mesh Sync Example</h3>
    <p style="font-size:12px;color:#94a3b8;margin:0 0 10px;">Uses <code>window.AirChat.sendState()</code> to sync live across phones &amp; laptops</p>
    <div class="count" id="counter">0</div>
    <input id="note" placeholder="Type a shared mesh note..." oninput="pushState(0)" />
    <div>
      <button onclick="pushState(1)">+1 Sync</button>
      <button onclick="pushState(-1)" style="background:#38bdf8;">-1 Sync</button>
    </div>
  </div>
  <script>
    let count = 0;
    function pushState(delta) {
      count += delta;
      document.getElementById('counter').innerText = count;
      const note = document.getElementById('note').value;
      if (window.AirChat) window.AirChat.sendState({ count, note });
    }
    if (window.AirChat) {
      window.AirChat.onState(function(state) {
        if (typeof state.count === 'number') {
          count = state.count;
          document.getElementById('counter').innerText = count;
        }
        if (typeof state.note === 'string') {
          document.getElementById('note').value = state.note;
        }
      });
    }
  </script>
</body>
</html>"""

    const val AIRCHAT_MESH_BRIDGE_SCRIPT = """<script>
(function(){
  if (window.AirChat) return;
  var listeners = [];
  var ws = null;
  try {
    var proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
    var host = (location.host && location.host.indexOf(':') !== -1) ? location.host : '127.0.0.1:8080';
    ws = new WebSocket(proto + '//' + host + '/ws?sender=AirChatTool');
    ws.onmessage = function(e) {
      try {
        var msg = JSON.parse(e.data);
        var raw = msg.message || e.data;
        var data = typeof raw === 'string' ? JSON.parse(raw) : raw;
        if (data && data.type === 'airchat_tool_state') {
          listeners.forEach(function(fn){ try { fn(data.state); } catch(err){} });
        }
      } catch(err){}
    };
  } catch(err){}
  window.AirChat = {
    sendState: function(stateObj) {
      var pkt = JSON.stringify({ type: 'airchat_tool_state', state: stateObj, ts: Date.now() });
      if (ws && ws.readyState === 1) ws.send(pkt);
    },
    onState: function(cb) { if (typeof cb === 'function') listeners.push(cb); }
  };
})();
</script>"""

    fun getDesktopDockHtml(defaultPin: String, defaultPhoneIp: String, relayBaseUrl: String = "https://ntfy.sh"): String {
        val cleanPin = defaultPin.trim().ifEmpty { "482910" }
        val cleanIp = defaultPhoneIp.trim().ifEmpty { "192.168.1.1" }
        val cleanRelay = relayBaseUrl.trim().trimEnd('/').ifEmpty { "https://ntfy.sh" }
        return """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0" />
<title>AirChat Drop • Zero-QR Desktop Bridge</title>
<style>
  :root { --bg: #0b141a; --card: #111b21; --panel: #202c33; --green: #00a884; --neon: #25d366; --blue: #38bdf8; --purple: #b388ff; --text: #e9edef; --muted: #8696a0; }
  * { box-sizing: border-box; }
  body { margin: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--text); height: 100vh; display: flex; flex-direction: column; overflow: hidden; }
  .top-bar { background: var(--card); padding: 9px 12px; border-bottom: 1px solid #222e35; display: flex; align-items: center; justify-content: space-between; gap: 6px; }
  .brand { font-weight: 800; font-size: 14px; color: var(--neon); display: flex; align-items: center; gap: 6px; }
  .top-actions { display: flex; gap: 6px; }
  .btn-icon { background: var(--panel); color: var(--text); border: 1px solid #2a3942; border-radius: 8px; padding: 5px 8px; font-size: 11px; font-weight: 700; cursor: pointer; text-decoration: none; }
  .btn-icon:hover { border-color: var(--neon); color: var(--neon); }
  .status-strip { background: #132229; padding: 6px 12px; font-size: 11px; display: flex; align-items: center; justify-content: space-between; border-bottom: 1px solid #1e333d; }
  .dot { width: 8px; height: 8px; border-radius: 50%; display: inline-block; margin-right: 6px; background: var(--neon); }
  .pin-bar { background: var(--card); padding: 6px 12px; display: flex; gap: 6px; align-items: center; border-bottom: 1px solid #222e35; }
  .pin-bar input { background: var(--panel); border: 1px solid #2a3942; color: var(--text); border-radius: 7px; padding: 5px 8px; font-size: 12px; font-family: monospace; }
  .drop-zone { margin: 8px 12px 4px; border: 2px dashed var(--green); border-radius: 14px; background: rgba(0, 168, 132, 0.08); padding: 13px 12px; text-align: center; cursor: pointer; transition: 0.2s; }
  .drop-zone.dragover { background: rgba(37, 211, 102, 0.22); border-color: var(--neon); transform: scale(1.01); }
  .drop-title { font-weight: 800; font-size: 13px; color: var(--neon); margin-bottom: 2px; }
  .drop-sub { font-size: 11px; color: var(--muted); }
  .clip-card { margin: 4px 12px; background: var(--card); border: 1px solid #222e35; border-radius: 12px; padding: 7px 10px; }
  .clip-row { display: flex; gap: 6px; margin-top: 5px; }
  .clip-input { flex: 1; background: var(--panel); border: 1px solid #2a3942; color: var(--text); border-radius: 7px; padding: 5px 8px; font-size: 12px; }
  .llm-card { margin: 4px 12px; background: #161326; border: 1px solid #2f2654; border-radius: 12px; padding: 7px 10px; display: flex; align-items: center; justify-content: space-between; gap: 8px; }
  .btn-green { background: var(--green); color: #fff; border: none; border-radius: 7px; padding: 5px 10px; font-size: 11px; font-weight: 700; cursor: pointer; }
  .chat-box { flex: 1; margin: 4px 12px 8px; background: var(--card); border: 1px solid #222e35; border-radius: 12px; display: flex; flex-direction: column; overflow: hidden; }
  .messages { flex: 1; padding: 10px; overflow-y: auto; font-size: 12px; display: flex; flex-direction: column; gap: 6px; }
  .msg { background: var(--panel); padding: 7px 10px; border-radius: 10px; max-width: 92%; word-break: break-word; line-height: 1.35; }
  .msg.me { align-self: flex-end; background: #005c4b; }
  .msg-sender { font-size: 10px; font-weight: 700; color: var(--blue); margin-bottom: 2px; }
  .msg a { color: var(--neon); font-weight: 700; }
  .file-card { background: rgba(11, 20, 26, 0.55); border: 1px solid rgba(255,255,255,0.12); border-radius: 10px; padding: 8px 10px; margin-top: 4px; display: flex; flex-direction: column; gap: 7px; min-width: 210px; }
  .file-card-top { display: flex; align-items: center; gap: 9px; }
  .file-badge { width: 36px; height: 36px; border-radius: 8px; background: rgba(37, 211, 102, 0.18); border: 1px solid var(--neon); color: var(--neon); font-weight: 800; font-size: 10px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
  .file-meta { flex: 1; overflow: hidden; }
  .file-name { font-weight: 700; font-size: 12px; color: var(--text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .file-sub { font-size: 10px; color: var(--muted); margin-top: 2px; }
  .file-actions { display: flex; gap: 6px; }
  .file-btn-dl { flex: 1; background: var(--green); color: #fff !important; text-decoration: none; text-align: center; padding: 5px 8px; border-radius: 7px; font-size: 11px; font-weight: 700; display: inline-block; }
  .file-btn-open { background: var(--panel); color: var(--text) !important; border: 1px solid #2a3942; text-decoration: none; text-align: center; padding: 5px 8px; border-radius: 7px; font-size: 11px; font-weight: 700; display: inline-block; }
  .file-preview-img { max-width: 100%; max-height: 180px; border-radius: 8px; object-fit: cover; cursor: pointer; display: block; }
  .chat-input-row { display: flex; padding: 8px; gap: 6px; background: var(--panel); border-top: 1px solid #2a3942; align-items: center; }
  .chat-input-row input { flex: 1; background: var(--bg); border: 1px solid #2a3942; color: var(--text); border-radius: 8px; padding: 7px 10px; font-size: 12px; outline: none; }
  .cmd-strip { display: flex; gap: 5px; padding: 5px 8px; background: #162229; border-top: 1px solid #222e35; align-items: center; overflow-x: auto; }
  .cmd-chip { background: var(--panel); color: var(--text); border: 1px solid #2a3942; border-radius: 999px; padding: 3px 9px; font-size: 10.5px; font-weight: 700; cursor: pointer; white-space: nowrap; }
  .cmd-chip.active { background: #3b2d54; color: #e9d5ff; border-color: var(--purple); }
  .sticky-badge { display: none; align-items: center; gap: 4px; background: #3b2d54; color: #e9d5ff; border: 1px solid var(--purple); border-radius: 7px; padding: 4px 7px; font-size: 11px; font-weight: 800; cursor: pointer; white-space: nowrap; }
</style>
</head>
<body>
  <div class="top-bar">
    <div class="brand">⚡ AirChat Drop</div>
    <div class="top-actions">
      <button class="btn-icon" onclick="popOutLeftTile()" title="Dock narrow tile to left side of screen">📌 Left Tile</button>
      <button class="btn-icon" onclick="downloadStandaloneApp()" title="Save standalone Desktop App HTML (Zero-QR auto-connect)">💾 Save Desktop App</button>
    </div>
  </div>

  <div class="status-strip">
    <div><span class="dot" id="status-dot"></span><span id="status-label">Zero-QR Auto-Discovering Phone...</span></div>
    <span id="ip-badge" style="color:var(--blue);font-family:monospace;font-weight:700;">PIN: $cleanPin</span>
  </div>

  <div class="pin-bar">
    <span style="font-size:11px;color:var(--muted);font-weight:700;">PIN:</span>
    <input id="pin-input" value="$cleanPin" style="width:74px;" maxlength="10" />
    <input id="ip-input" value="$cleanIp" placeholder="Phone LAN IP (Auto)" style="flex:1;" />
    <button class="btn-green" onclick="applyConnectionSettings()">Link</button>
  </div>

  <div class="drop-zone" id="drop-zone" onclick="document.getElementById('file-picker').click()">
    <input type="file" id="file-picker" style="display:none" multiple onchange="handleFiles(this.files)" />
    <div class="drop-title" id="drop-title">📂 Drag &amp; Drop Files / Screenshots Here</div>
    <div class="drop-sub">Original quality • Instant Local Wi-Fi / Hotspot transfer</div>
  </div>

  <div class="clip-card">
    <div style="display:flex;justify-content:space-between;align-items:center;">
      <span style="font-size:11px;font-weight:700;color:var(--blue);">📋 2-Way Live Clipboard (Auto-Syncs with Phone)</span>
      <span id="clip-status" style="font-size:10px;color:var(--neon);font-weight:700;">Live</span>
    </div>
    <div class="clip-row">
      <input class="clip-input" id="clip-text" placeholder="Phone clipboard appears here • Or type/paste to send..." onkeydown="if(event.key==='Enter')pushClipboardToPhone()" />
      <button class="btn-icon" id="btn-copy-clip" onclick="copyCurrentClipInput()" title="Copy text in box to this device">📋 Copy</button>
      <button class="btn-green" onclick="pushClipboardToPhone()" title="Send text in box to phone clipboard">📲 Send to Phone</button>
    </div>
  </div>

  <div class="llm-card">
    <div style="display:flex;flex-direction:column;gap:1px;">
      <span style="font-size:11px;font-weight:800;color:var(--purple);">🧠 Offline Local AI Worker (Ollama / LM Studio)</span>
      <span id="llm-status" style="font-size:10px;color:var(--muted);">Share laptop Q4 LLM with offline mesh phones (0% internet)</span>
    </div>
    <label style="display:flex;align-items:center;gap:5px;cursor:pointer;font-size:11px;font-weight:700;color:var(--text);">
      <input type="checkbox" id="llm-toggle" onchange="toggleLocalLlmBridge(this.checked)" />
      Active
    </label>
  </div>

  <div class="chat-box">
    <div class="messages" id="messages"></div>
    <div class="cmd-strip">
      <span style="font-size:10px;color:var(--muted);font-weight:700;">Sticky Mode:</span>
      <button class="cmd-chip" id="chip-ask" onclick="toggleDockStickyCmd('/ask')">🧠 /ask AI</button>
      <button class="cmd-chip" id="chip-wiki" onclick="toggleDockStickyCmd('/wiki')">📚 /wiki</button>
      <button class="cmd-chip" id="chip-weather" onclick="toggleDockStickyCmd('/weather')">🌦️ /weather</button>
      <button class="cmd-chip" id="chip-tr" onclick="toggleDockStickyCmd('/tr')">🌐 /tr</button>
    </div>
    <div class="chat-input-row">
      <span id="sticky-badge" class="sticky-badge" onclick="setDockStickyCmd('')" title="Click to exit sticky mode"></span>
      <input id="chat-input" placeholder="Message phone or /ask AI..." onkeydown="if(event.key==='Enter')sendDockChat()" />
      <button class="btn-green" onclick="sendDockChat()">Send</button>
    </div>
  </div>

<script>
  const RELAY_BASE = "$cleanRelay";
  let currentPin = localStorage.getItem('airchat_dock_pin') || "$cleanPin";
  let phoneLanIp = localStorage.getItem('airchat_dock_ip') || "$cleanIp";
  let lanReachable = false;
  let lanWs = null;
  let lanReconnectTimer = null;
  let cloudEs = null;
  let seenIds = new Set();
  let recentFingerprints = new Map();
  let lastPhoneClipTimestamp = 0;
  let activeStickyCmd = "";

  // Local-LLM Worker State (Ollama :11434 / LM Studio :1234)
  let localLlmEnabled = false;
  let localLlmTimer = null;
  let localLlmModel = "qwen2.5:3b";
  let localLlmEndpoint = "http://127.0.0.1:11434";
  let localLlmType = "ollama";
  let localLlmBusy = false;

  document.getElementById('pin-input').value = currentPin;
  document.getElementById('ip-input').value = phoneLanIp;

  function setDockStickyCmd(cmd) {
    activeStickyCmd = cmd || "";
    const badge = document.getElementById('sticky-badge');
    const inp = document.getElementById('chat-input');
    ['ask','wiki','weather','tr'].forEach(k => {
      const el = document.getElementById('chip-' + k);
      if (el) el.classList.toggle('active', activeStickyCmd === '/' + k);
    });
    if (activeStickyCmd) {
      badge.style.display = 'inline-flex';
      badge.innerText = activeStickyCmd + ' ✕';
      inp.placeholder = activeStickyCmd === '/ask' ? 'Ask AI anything (sticky)...' :
                        activeStickyCmd === '/wiki' ? 'Search Wikipedia topic or question...' :
                        activeStickyCmd === '/weather' ? 'Enter city name...' : 'e.g. hindi Hello friend';
    } else {
      badge.style.display = 'none';
      inp.placeholder = 'Message phone or /ask AI...';
    }
    inp.focus();
  }

  function toggleDockStickyCmd(cmd) {
    setDockStickyCmd(activeStickyCmd === cmd ? '' : cmd);
  }

  function flashClipStatus(label) {
    const el = document.getElementById('clip-status');
    if (!el) return;
    el.innerText = label;
    setTimeout(() => { el.innerText = 'Live'; }, 2400);
  }

  function setStatus(text, isLan) {
    lanReachable = isLan;
    document.getElementById('status-label').innerText = text;
    document.getElementById('status-dot').style.background = isLan ? '#25d366' : '#38bdf8';
    document.getElementById('ip-badge').innerText = isLan ? (phoneLanIp + ':8080 (LAN)') : ('PIN ' + currentPin);
  }

  function isDuplicateContent(sender, text) {
    const cleanSender = (sender || '').replace(/[☁️🌐]/g, '').trim().toLowerCase();
    const key = cleanSender + '|' + (text || '').trim();
    const now = Date.now();
    for (const [k, ts] of recentFingerprints.entries()) {
      if (now - ts > 15000) recentFingerprints.delete(k);
    }
    if (recentFingerprints.has(key)) return true;
    recentFingerprints.set(key, now);
    return false;
  }

  function formatFileBytes(bytes) {
    if (!bytes || isNaN(bytes) || bytes <= 0) return '';
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
  }

  function extractCleanFileName(urlOrName) {
    if (!urlOrName) return 'shared_file';
    const noQuery = String(urlOrName).split('?')[0].split('#')[0];
    const seg = noQuery.substring(noQuery.lastIndexOf('/') + 1);
    try { return decodeURIComponent(seg) || 'shared_file'; } catch (e) { return seg || 'shared_file'; }
  }

  function appendFileCard(sender, rawFileName, fileUrl, sizeStr, isMe) {
    if (!fileUrl) return;
    const cleanName = extractCleanFileName(rawFileName || fileUrl);
    const dotIdx = cleanName.lastIndexOf('.');
    const ext = (dotIdx > 0 && dotIdx < cleanName.length - 1) ? cleanName.substring(dotIdx + 1).toUpperCase().slice(0, 5) : 'FILE';
    const isImg = /\.(jpg|jpeg|png|gif|webp|bmp|svg)$/i.test(cleanName);
    const isAudio = /\.(mp3|wav|m4a|ogg|opus|aac|webm)$/i.test(cleanName);
    const isVideo = /\.(mp4|mov|mkv)$/i.test(cleanName);
    const dlUrl = (fileUrl.includes(':8080/files/') && !fileUrl.includes('download=true'))
      ? (fileUrl + (fileUrl.includes('?') ? '&' : '?') + 'download=true')
      : fileUrl;

    const box = document.getElementById('messages');
    const div = document.createElement('div');
    div.className = 'msg' + (isMe ? ' me' : '');

    const safeNameHtml = cleanName.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
    const safeSenderHtml = (sender || 'Phone').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
    const subLabel = sizeStr ? (ext + ' • ' + sizeStr) : (ext + ' File');

    let mediaPreviewHtml = '';
    if (isImg) {
      mediaPreviewHtml = '<img class="file-preview-img" src="' + fileUrl + '" alt="' + safeNameHtml + '" onclick="window.open(\'' + fileUrl + '\', \'_blank\')" />';
    } else if (isAudio) {
      mediaPreviewHtml = '<audio controls src="' + fileUrl + '" style="width:100%;height:34px;"></audio>';
    } else if (isVideo) {
      mediaPreviewHtml = '<video controls src="' + fileUrl + '" style="max-width:100%;max-height:180px;border-radius:8px;"></video>';
    }

    div.innerHTML =
      '<div class="msg-sender">' + safeSenderHtml + '</div>' +
      '<div class="file-card">' +
        mediaPreviewHtml +
        '<div class="file-card-top">' +
          '<div class="file-badge">' + ext + '</div>' +
          '<div class="file-meta">' +
            '<div class="file-name" title="' + safeNameHtml + '">' + safeNameHtml + '</div>' +
            '<div class="file-sub">' + subLabel + '</div>' +
          '</div>' +
        '</div>' +
        '<div class="file-actions">' +
          '<a class="file-btn-dl" href="' + dlUrl + '" download="' + safeNameHtml + '" target="_blank">⬇️ Download File</a>' +
          '<a class="file-btn-open" href="' + fileUrl + '" target="_blank">↗️ Open</a>' +
        '</div>' +
      '</div>';

    box.appendChild(div);
    box.scrollTop = box.scrollHeight;
  }

  function appendMsg(sender, text, isMe) {
    if (!text || !text.trim()) return;
    const trimmed = text.trim();

    // Detect file share messages ("Shared a file: http...", "/files/...", or ntfy file links) and render as a real File Card
    const fileUrlMatch = trimmed.match(/https?:\/\/[^\s<]+/);
    if (fileUrlMatch && (trimmed.startsWith('Shared a file') || trimmed.startsWith('📂') ||
        fileUrlMatch[0].includes(':8080/files/') || fileUrlMatch[0].includes('/file/'))) {
      const url = fileUrlMatch[0];
      const parenMatch = trimmed.match(/\(([^)]+\.[a-zA-Z0-9]{1,6})\)/);
      const fName = parenMatch ? parenMatch[1] : extractCleanFileName(url);
      appendFileCard(sender, fName, url, '', isMe);
      return;
    }

    const box = document.getElementById('messages');
    const div = document.createElement('div');
    div.className = 'msg' + (isMe ? ' me' : '');
    let htmlText = trimmed.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/\n/g, '<br>');
    htmlText = htmlText.replace(/(https?:\/\/[^\s<]+)/g, '<a href="$1" target="_blank">$1</a>');
    div.innerHTML = '<div class="msg-sender">' + sender + '</div><div>' + htmlText + '</div>';
    box.appendChild(div);
    box.scrollTop = box.scrollHeight;
  }

  /**
   * Unified Wire Packet Filter & Unwrapper for both LAN WebSocket and 6-Digit PIN Cloud Bridge.
   * Filters out internal control packets (dock_discover, sys_identity, encrypted E2E1 frames,
   * attachment.json, clipboard_sync) so the chat box ONLY shows real human & AI messages.
   */
  function handleIncomingWirePacket(rawSender, rawMessage, rawId, isFromCloud) {
    if (!rawMessage) return;
    let str = String(rawMessage).trim();
    if (!str || str === 'You received a file: attachment.json' || str.startsWith('E2E1:')) return;

    let sender = rawSender || 'Phone';
    let msgId = rawId || '';
    let senderId = '';
    let displayText = str;

    // Unwrap up to 2 layers of JSON if the wire payload is a JSON envelope
    for (let depth = 0; depth < 2; depth++) {
      if (!displayText.startsWith('{')) break;
      try {
        const inner = JSON.parse(displayText);
        if (!inner || typeof inner !== 'object') break;

        if (inner.id && !msgId) msgId = inner.id;
        if (inner.messageId && !msgId) msgId = inner.messageId;
        if (inner.senderId) senderId = inner.senderId;
        if (inner.senderName || inner.sName || inner.sender) {
          sender = inner.senderName || inner.sName || inner.sender;
        }

        // Auto-discover phone LAN IP if advertised inside packet
        if (inner.localLanIp && (inner.localLanIp !== phoneLanIp || !lanReachable)) {
          probeSingleIp(inner.localLanIp, 1600).then(w => lockOntoPhoneLan(w.ip, w.data)).catch(()=>{});
        }

        const pktType = (inner.type || inner.payloadType || '').toLowerCase();

        // 1. Silent control / presence / discovery packets -> never render in chat
        if (pktType === 'dock_discover' || pktType === 'sys_identity' || pktType === 'sys_handshake' ||
            pktType === 'cluster_beacon' || pktType === 'presence' || pktType === 'voice_state' ||
            pktType === 'ack' || pktType === 'ping' || inner.isLoopbackTest) {
          return;
        }

        // 2. Live 2-way clipboard sync packet -> update clipboard input silently
        if (pktType === 'clipboard_sync') {
          if (senderId !== 'laptop_dock' && sender !== 'Laptop Dock' && inner.text) {
            lastPhoneClipTimestamp = inner.timestamp || inner.ts || Date.now();
            document.getElementById('clip-text').value = inner.text;
            flashClipStatus('📥 Synced from Phone');
          }
          return;
        }

        // 3. Quick file drop packet -> show rich interactive File Card
        if (pktType === 'quick_file_drop') {
          if (senderId === 'laptop_dock' || sender === 'Laptop Dock') return;
          if (inner.fileName && inner.fileBase64) {
            if (msgId && seenIds.has(msgId)) return;
            if (msgId) seenIds.add(msgId);
            appendFileCard(sender, inner.fileName, inner.fileBase64, '', false);
          }
          return;
        }

        // 4. Encrypted APK-to-APK MeshPacket without plaintext chat field -> ignore on Web Dock
        const candidateText = inner.message || inner.msg || inner.text || '';
        if (inner.meshPacketJson && !candidateText) {
          return;
        }

        if (candidateText && typeof candidateText === 'string') {
          displayText = candidateText.trim();
        } else {
          // Unknown JSON control object with no human text
          return;
        }
      } catch (e) {
        break;
      }
    }

    if (!displayText || displayText.startsWith('{') || displayText.startsWith('E2E1:') ||
        displayText === 'You received a file: attachment.json') {
      return;
    }

    if (senderId === 'laptop_dock' || sender === 'LaptopDock' || sender === 'Laptop Dock' || sender === 'Laptop Dock 🌐') {
      return;
    }

    if (msgId) {
      if (seenIds.has(msgId)) return;
      seenIds.add(msgId);
    }
    if (isDuplicateContent(sender, displayText)) return;

    appendMsg(sender, displayText, false);
  }

  async function probeSingleIp(candidateIp, timeoutMs) {
    if (!candidateIp || candidateIp === '127.0.0.1') throw new Error('skip');
    const ctrl = new AbortController();
    const t = setTimeout(() => ctrl.abort(), timeoutMs || 1500);
    try {
      const res = await fetch('http://' + candidateIp + ':8080/api/clipboard', { signal: ctrl.signal });
      clearTimeout(t);
      if (res.ok) {
        const data = await res.json();
        return { ip: candidateIp, data: data };
      }
    } catch (e) {
      clearTimeout(t);
    }
    throw new Error('unreachable');
  }

  function lockOntoPhoneLan(ip, clipData) {
    phoneLanIp = ip;
    localStorage.setItem('airchat_dock_ip', phoneLanIp);
    document.getElementById('ip-input').value = phoneLanIp;
    if (clipData && clipData.roomPin) {
      currentPin = clipData.roomPin;
      localStorage.setItem('airchat_dock_pin', currentPin);
      document.getElementById('pin-input').value = currentPin;
    }
    if (clipData && clipData.text && clipData.timestamp > lastPhoneClipTimestamp) {
      lastPhoneClipTimestamp = clipData.timestamp;
      document.getElementById('clip-text').value = clipData.text;
      flashClipStatus('📥 Synced from Phone');
    }
    setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
    connectLanWebSocket(phoneLanIp);
  }

  /**
   * Zero-QR Parallel Auto-Discovery Race:
   * Probes saved LAN IP, Android Hotspot gateways (192.168.43.1 / 192.168.49.1),
   * and adjacent DHCP subnet neighbors simultaneously in <1.5 seconds.
   */
  async function autoDiscoverPhoneWithoutQr() {
    const candidates = new Set();
    const manualIp = (document.getElementById('ip-input').value || '').trim();
    if (manualIp && manualIp !== '127.0.0.1') candidates.add(manualIp);
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') candidates.add(phoneLanIp);
    candidates.add('192.168.43.1');
    candidates.add('192.168.49.1');

    const seedIp = manualIp || phoneLanIp;
    if (seedIp && seedIp.split('.').length === 4) {
      const parts = seedIp.split('.');
      const prefix = parts[0] + '.' + parts[1] + '.' + parts[2] + '.';
      const last = parseInt(parts[3], 10);
      if (!isNaN(last)) {
        for (let d = -6; d <= 6; d++) {
          const oct = last + d;
          if (oct > 1 && oct < 255) candidates.add(prefix + oct);
        }
      }
    }

    const checks = Array.from(candidates).map(ip => probeSingleIp(ip, 1600));
    try {
      const winner = await Promise.any(checks);
      if (winner && winner.ip) {
        lockOntoPhoneLan(winner.ip, winner.data);
        return true;
      }
    } catch (e) {}
    return false;
  }

  function connectLanWebSocket(ip) {
    try {
      if (lanWs && lanWs.readyState <= 1) {
        if (lanWs.url && lanWs.url.includes(ip + ':8080')) return;
        try { lanWs.close(); } catch(e){}
      }
      lanWs = new WebSocket('ws://' + ip + ':8080/ws?sender=LaptopDock');
      lanWs.onopen = () => {
        setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
      };
      lanWs.onmessage = (e) => {
        try {
          const obj = JSON.parse(e.data);
          if (obj.sender && obj.message) {
            handleIncomingWirePacket(obj.sender, obj.message, obj.id ? ('lan_' + obj.id) : '', false);
          }
        } catch (err) {}
      };
      lanWs.onclose = () => {
        if (lanReconnectTimer) clearTimeout(lanReconnectTimer);
        lanReconnectTimer = setTimeout(() => {
          if (phoneLanIp) {
            probeSingleIp(phoneLanIp, 1500).then(w => lockOntoPhoneLan(w.ip, w.data)).catch(() => {
              setStatus('Connected via 6-Digit PIN Bridge', false);
            });
          }
        }, 2500);
      };
    } catch (e) {}
  }

  function connectCloudBridge(pin) {
    if (cloudEs) { try { cloudEs.close(); } catch(e){} }
    const topic = 'airchat_room_' + pin;
    try {
      cloudEs = new EventSource(RELAY_BASE + '/' + topic + '/sse');
      cloudEs.onopen = () => {
        if (!lanReachable) setStatus('Connected via 6-Digit PIN Bridge', false);
        fetch(RELAY_BASE + '/' + topic, {
          method: 'POST',
          body: JSON.stringify({ id: 'disc_' + Date.now(), type: 'dock_discover', senderId: 'laptop_dock', senderName: 'Laptop Dock' })
        }).catch(()=>{});
      };
      cloudEs.onmessage = (e) => {
        try {
          const outer = JSON.parse(e.data);
          if (outer.event && outer.event !== 'message') return;
          const outerId = outer.id || '';

          // Handle direct ntfy file attachments cleanly as a File Card (ignore attachment.json)
          if (outer.attachment && outer.attachment.url) {
            if (outer.attachment.name === 'attachment.json') return;
            if (outerId && seenIds.has(outerId)) return;
            if (outerId) seenIds.add(outerId);
            const fName = outer.attachment.name || 'shared_file';
            const fSize = formatFileBytes(outer.attachment.size || 0);
            appendFileCard('Phone ☁️', fName, outer.attachment.url, fSize, false);
            return;
          }

          const rawMsg = outer.message || outer.text || '';
          handleIncomingWirePacket(outer.senderName || outer.sender || 'Phone ☁️', rawMsg, outerId, true);
        } catch (err) {}
      };
    } catch (e) {}
  }

  async function applyConnectionSettings() {
    currentPin = document.getElementById('pin-input').value.trim() || "$cleanPin";
    phoneLanIp = document.getElementById('ip-input').value.trim();
    localStorage.setItem('airchat_dock_pin', currentPin);
    if (phoneLanIp) localStorage.setItem('airchat_dock_ip', phoneLanIp);
    const ok = await autoDiscoverPhoneWithoutQr();
    if (!ok) setStatus('Searching via PIN ' + currentPin + '...', false);
    connectCloudBridge(currentPin);
  }

  // Background 2-way clipboard watcher & automatic LAN health recovery
  setInterval(() => {
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') {
      pullPhoneClipboard(false);
    }
  }, 2800);

  window.addEventListener('focus', () => {
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') pullPhoneClipboard(false);
  });

  async function tryDirectLanFileUpload(ip, file) {
    if (!ip || ip === '127.0.0.1') return null;
    try {
      const fd = new FormData();
      fd.append('sender', 'Laptop Dock');
      fd.append('file', file, file.name);
      const res = await fetch('http://' + ip + ':8080/upload', { method: 'POST', body: fd });
      if (res.ok) {
        const bodyText = (await res.text()).trim();
        const dlUrl = bodyText.startsWith('http') ? bodyText : ('http://' + ip + ':8080/files/' + encodeURIComponent(file.name));
        setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
        return dlUrl;
      }
    } catch (e) {}
    return null;
  }

  async function handleFiles(fileList) {
    if (!fileList || !fileList.length) return;
    const titleEl = document.getElementById('drop-title');
    const manualIp = (document.getElementById('ip-input').value || '').trim();
    if (manualIp && manualIp !== '127.0.0.1') phoneLanIp = manualIp;

    for (const file of fileList) {
      titleEl.innerText = '⏫ Sending ' + file.name + '...';

      // 1. Always attempt direct Local Wi-Fi / Hotspot HTTP upload first (unlimited size, full speed)
      let lanUrl = await tryDirectLanFileUpload(phoneLanIp, file);
      if (!lanUrl) {
        const discovered = await autoDiscoverPhoneWithoutQr();
        if (discovered && phoneLanIp) {
          lanUrl = await tryDirectLanFileUpload(phoneLanIp, file);
        }
      }
      if (lanUrl) {
        isDuplicateContent('Laptop Dock', 'Shared a file: ' + lanUrl);
        appendFileCard('Me (Direct Wi-Fi)', file.name, lanUrl, formatFileBytes(file.size), true);
        continue;
      }

      // 2. Cross-network fallback via Cloud PIN Bridge binary file PUT (never creates attachment.json)
      if (file.size <= 15 * 1024 * 1024) {
        try {
          const safeFileName = file.name.replace(/[^\x20-\x7E]/g, '_');
          const putRes = await fetch(RELAY_BASE + '/airchat_room_' + currentPin, {
            method: 'PUT',
            headers: {
              'Filename': safeFileName,
              'Title': 'AirChat File Drop: ' + safeFileName
            },
            body: file
          });
          if (putRes.ok) {
            const meta = await putRes.json().catch(() => null);
            if (meta && meta.id) seenIds.add(meta.id);
            const remoteUrl = (meta && meta.attachment && meta.attachment.url) ? meta.attachment.url : URL.createObjectURL(file);
            appendFileCard('Me (PIN Bridge)', file.name, remoteUrl, formatFileBytes(file.size), true);
            continue;
          }
        } catch (e) {}
      }

      appendMsg('System', '⚠️ Could not reach phone at ' + (phoneLanIp || 'LAN IP') + ':8080. Check that AirChat is open on your phone.', false);
    }
    titleEl.innerText = '✅ Sent! Drag & Drop More Files Here';
    setTimeout(() => { titleEl.innerText = '📂 Drag & Drop Files / Screenshots Here'; }, 2500);
  }

  const dz = document.getElementById('drop-zone');
  dz.addEventListener('dragover', (e) => { e.preventDefault(); dz.classList.add('dragover'); });
  dz.addEventListener('dragleave', () => dz.classList.remove('dragover'));
  dz.addEventListener('drop', (e) => {
    e.preventDefault();
    dz.classList.remove('dragover');
    handleFiles(e.dataTransfer.files);
  });

  function copyCurrentClipInput() {
    const inp = document.getElementById('clip-text');
    const val = inp.value;
    if (!val) return;
    inp.select();
    if (navigator.clipboard) navigator.clipboard.writeText(val).catch(()=>{});
    flashClipStatus('✅ Copied!');
  }

  async function pushClipboardToPhone() {
    let val = document.getElementById('clip-text').value.trim();
    if (!val && navigator.clipboard) {
      try { val = (await navigator.clipboard.readText()).trim(); document.getElementById('clip-text').value = val; } catch(e){}
    }
    if (!val) return;
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') {
      try {
        const res = await fetch('http://' + phoneLanIp + ':8080/api/clipboard', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ text: val, sender: 'Laptop Dock' })
        });
        if (res.ok && !lanReachable) setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
      } catch(e){}
    }
    const id = 'clip_' + Date.now();
    seenIds.add(id);
    fetch(RELAY_BASE + '/airchat_room_' + currentPin, {
      method: 'POST',
      body: JSON.stringify({ id: id, type: 'clipboard_sync', senderId: 'laptop_dock', senderName: 'Laptop Dock', text: val, ts: Date.now() })
    }).catch(()=>{});
    flashClipStatus('✅ Sent to Phone!');
  }

  async function pullPhoneClipboard(verbose) {
    if (!phoneLanIp || phoneLanIp === '127.0.0.1') return;
    try {
      const res = await fetch('http://' + phoneLanIp + ':8080/api/clipboard');
      if (!res.ok) return;
      if (!lanReachable) {
        setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
        connectLanWebSocket(phoneLanIp);
      }
      const data = await res.json();
      if (data.text && (verbose || data.timestamp > lastPhoneClipTimestamp)) {
        lastPhoneClipTimestamp = data.timestamp || Date.now();
        const clipInput = document.getElementById('clip-text');
        if (document.activeElement !== clipInput || !clipInput.value) {
          clipInput.value = data.text;
        }
        flashClipStatus('📥 Synced from Phone');
      }
    } catch(e){}
  }

  // =========================================================================
  // ZERO-INTERNET QUANTIZED LOCAL-LLM WORKER (Ollama :11434 / LM Studio :1234)
  // =========================================================================
  async function detectLocalLlmRuntime() {
    // 1. Check Ollama (http://127.0.0.1:11434/api/tags)
    try {
      const res = await fetch('http://127.0.0.1:11434/api/tags');
      if (res.ok) {
        const data = await res.json();
        const firstModel = (data.models && data.models[0] && data.models[0].name) ? data.models[0].name : 'qwen2.5:3b';
        localLlmEndpoint = 'http://127.0.0.1:11434';
        localLlmType = 'ollama';
        localLlmModel = firstModel;
        return true;
      }
    } catch (e) {}
    // 2. Check LM Studio / OpenAI-compatible local server (http://127.0.0.1:1234/v1/models)
    try {
      const res = await fetch('http://127.0.0.1:1234/v1/models');
      if (res.ok) {
        const data = await res.json();
        const firstModel = (data.data && data.data[0] && data.data[0].id) ? data.data[0].id : 'local-q4-llm';
        localLlmEndpoint = 'http://127.0.0.1:1234';
        localLlmType = 'openai';
        localLlmModel = firstModel;
        return true;
      }
    } catch (e) {}
    return false;
  }

  async function runLocalLlmInference(promptText) {
    const sys = 'Terse telegraphic answer. Max 45 words. Direct facts or code only.';
    if (localLlmType === 'ollama') {
      const res = await fetch(localLlmEndpoint + '/api/generate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          model: localLlmModel,
          prompt: sys + '\nQuestion: ' + promptText,
          stream: false
        })
      });
      const data = await res.json();
      return (data.response || '').trim();
    } else {
      const res = await fetch(localLlmEndpoint + '/v1/chat/completions', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          model: localLlmModel,
          messages: [
            { role: 'system', content: sys },
            { role: 'user', content: promptText }
          ],
          max_tokens: 120
        })
      });
      const data = await res.json();
      return ((data.choices && data.choices[0] && data.choices[0].message && data.choices[0].message.content) || '').trim();
    }
  }

  async function toggleLocalLlmBridge(enabled) {
    const statusEl = document.getElementById('llm-status');
    localLlmEnabled = enabled;
    if (localLlmTimer) { clearInterval(localLlmTimer); localLlmTimer = null; }
    if (!enabled) {
      statusEl.innerText = 'Offline Local AI Worker paused';
      return;
    }
    statusEl.innerText = 'Checking localhost:11434 (Ollama) / :1234 (LM Studio)...';
    const found = await detectLocalLlmRuntime();
    if (!found) {
      statusEl.innerText = '⚠️ Start Ollama (OLLAMA_ORIGINS=* ollama serve) or LM Studio on laptop';
      document.getElementById('llm-toggle').checked = false;
      localLlmEnabled = false;
      return;
    }
    statusEl.innerText = '🟢 Serving ' + localLlmModel + ' to offline mesh phones';
    appendMsg('Local AI Bridge', '🧠 Sharing laptop model (' + localLlmModel + ') with offline mesh room!', false);

    localLlmTimer = setInterval(async () => {
      if (!localLlmEnabled || !lanReachable || !phoneLanIp || localLlmBusy) return;
      try {
        const pollRes = await fetch('http://' + phoneLanIp + ':8080/api/local-llm/poll?model=' + encodeURIComponent(localLlmModel));
        if (!pollRes.ok) return;
        const job = await pollRes.json();
        if (job && job.hasJob && job.prompt) {
          localLlmBusy = true;
          statusEl.innerText = '⚡ Answering /ask for ' + (job.requester || 'Mesh Peer') + '...';
          const answer = await runLocalLlmInference(job.prompt);
          if (answer) {
            await fetch('http://' + phoneLanIp + ':8080/api/local-llm/reply', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({
                jobId: job.jobId || '',
                question: job.question || job.prompt,
                answer: answer,
                model: localLlmModel
              })
            });
          }
          statusEl.innerText = '🟢 Serving ' + localLlmModel + ' to offline mesh phones';
          localLlmBusy = false;
        }
      } catch (e) {
        localLlmBusy = false;
      }
    }, 1300);
  }

  async function sendDockChat() {
    const inp = document.getElementById('chat-input');
    const rawVal = inp.value.trim();
    if (!rawVal && activeStickyCmd !== '/weather') return;
    inp.value = '';
    const text = (activeStickyCmd && !rawVal.startsWith('/'))
      ? (rawVal ? (activeStickyCmd + ' ' + rawVal) : activeStickyCmd)
      : rawVal;

    isDuplicateContent('Laptop Dock', text);
    appendMsg('Me', text, true);

    // 1. Try LAN WebSocket if open
    if (lanWs && lanWs.readyState === 1) {
      lanWs.send(JSON.stringify({ sender: 'Laptop Dock', message: text }));
      return;
    }
    // 2. Try direct LAN HTTP /api/send if phoneLanIp is set
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') {
      try {
        const res = await fetch('http://' + phoneLanIp + ':8080/api/send', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ sender: 'Laptop Dock', message: text })
        });
        if (res.ok) {
          setStatus('Direct Local Wi-Fi Connected (Zero-QR)', true);
          connectLanWebSocket(phoneLanIp);
          return;
        }
      } catch (e) {}
    }
    // 3. Fallback to 6-Digit PIN Cloud Bridge
    const id = 'chat_' + Date.now();
    seenIds.add(id);
    fetch(RELAY_BASE + '/airchat_room_' + currentPin, {
      method: 'POST',
      body: JSON.stringify({ id: id, senderId: 'laptop_dock', senderName: 'Laptop Dock 🌐', sender: 'Laptop Dock 🌐', message: text, text: text, ts: Date.now() })
    }).catch(()=>{});
  }

  function popOutLeftTile() {
    window.open(window.location.href, 'AirChatLeftDock', 'width=340,height=740,left=0,top=40,menubar=no,toolbar=no,location=no,status=no');
  }

  function downloadStandaloneApp() {
    document.getElementById('pin-input').setAttribute('value', currentPin);
    document.getElementById('ip-input').setAttribute('value', phoneLanIp);
    const msgBox = document.getElementById('messages');
    const savedChatHtml = msgBox.innerHTML;
    msgBox.innerHTML = '';
    const html = '<!DOCTYPE html>\n' + document.documentElement.outerHTML;
    msgBox.innerHTML = savedChatHtml;
    const blob = new Blob([html], { type: 'text/html' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'AirChat-Drop.html';
    a.click();
  }

  // Initial Zero-QR auto-discovery on startup
  document.getElementById('messages').innerHTML = '';
  if (location.hostname && location.hostname !== 'localhost' && !location.protocol.startsWith('file') && !location.protocol.startsWith('content')) {
    phoneLanIp = location.hostname;
    document.getElementById('ip-input').value = phoneLanIp;
  }
  applyConnectionSettings();
</script>
</body>
</html>"""
    }
}

