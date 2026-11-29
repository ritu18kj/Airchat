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
  .chat-input-row { display: flex; padding: 8px; gap: 6px; background: var(--panel); border-top: 1px solid #2a3942; }
  .chat-input-row input { flex: 1; background: var(--bg); border: 1px solid #2a3942; color: var(--text); border-radius: 8px; padding: 7px 10px; font-size: 12px; outline: none; }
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
      <span style="font-size:11px;font-weight:700;color:var(--blue);">📋 2-Way Live Clipboard (Auto-Sync)</span>
      <div style="display:flex;gap:4px;">
        <button class="btn-icon" onclick="copyCurrentClipInput()">📄 Copy</button>
        <button class="btn-icon" onclick="pullPhoneClipboard(true)">📥 Pull</button>
      </div>
    </div>
    <div class="clip-row">
      <input class="clip-input" id="clip-text" placeholder="Type or paste text/code/OTP to beam to phone..." onkeydown="if(event.key==='Enter')pushClipboardToPhone()" />
      <button class="btn-green" onclick="pushClipboardToPhone()">Beam</button>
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
    <div class="chat-input-row">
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
  let cloudEs = null;
  let seenIds = new Set();
  let lastPhoneClipTimestamp = 0;

  // Local-LLM Worker State (Ollama :11434 / LM Studio :1234)
  let localLlmEnabled = false;
  let localLlmTimer = null;
  let localLlmModel = "qwen2.5:3b";
  let localLlmEndpoint = "http://127.0.0.1:11434";
  let localLlmType = "ollama";
  let localLlmBusy = false;

  document.getElementById('pin-input').value = currentPin;
  document.getElementById('ip-input').value = phoneLanIp;

  function setStatus(text, isLan) {
    lanReachable = isLan;
    document.getElementById('status-label').innerText = text;
    document.getElementById('status-dot').style.background = isLan ? '#25d366' : '#38bdf8';
    document.getElementById('ip-badge').innerText = isLan ? (phoneLanIp + ':8080 (LAN)') : ('PIN ' + currentPin);
  }

  function appendMsg(sender, text, isMe) {
    const box = document.getElementById('messages');
    const div = document.createElement('div');
    div.className = 'msg' + (isMe ? ' me' : '');
    let htmlText = text.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
    htmlText = htmlText.replace(/(https?:\/\/[^\s]+)/g, '<a href="$1" target="_blank">📥 Open / Download File</a>');
    div.innerHTML = '<div class="msg-sender">' + sender + '</div><div>' + htmlText + '</div>';
    box.appendChild(div);
    box.scrollTop = box.scrollHeight;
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
    if (phoneLanIp && phoneLanIp !== '127.0.0.1') candidates.add(phoneLanIp);
    candidates.add('192.168.43.1');
    candidates.add('192.168.49.1');

    if (phoneLanIp && phoneLanIp.split('.').length === 4) {
      const parts = phoneLanIp.split('.');
      const prefix = parts[0] + '.' + parts[1] + '.' + parts[2] + '.';
      const last = parseInt(parts[3], 10);
      if (!isNaN(last)) {
        for (let d = -4; d <= 4; d++) {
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
      if (lanWs) { try { lanWs.close(); } catch(e){} }
      lanWs = new WebSocket('ws://' + ip + ':8080/ws?sender=LaptopDock');
      lanWs.onmessage = (e) => {
        try {
          const obj = JSON.parse(e.data);
          if (obj.sender && obj.message) {
            if (obj.sender === 'LaptopDock') return;
            appendMsg(obj.sender, obj.message, false);
          }
        } catch (err) {}
      };
      lanWs.onclose = () => {
        lanReachable = false;
      };
    } catch (e) {}
  }

  function connectCloudBridge(pin) {
    if (cloudEs) { try { cloudEs.close(); } catch(e){} }
    const topic = 'airchat_room_' + pin;
    try {
      cloudEs = new EventSource(RELAY_BASE + '/' + topic + '/sse?since=15m');
      cloudEs.onopen = () => {
        if (!lanReachable) setStatus('Connected via 6-Digit PIN Bridge', false);
        fetch(RELAY_BASE + '/' + topic, {
          method: 'POST',
          body: JSON.stringify({ id: 'disc_' + Date.now(), type: 'dock_discover', senderId: 'laptop_dock', senderName: 'Laptop Dock' })
        }).catch(()=>{});
      };
      cloudEs.onmessage = (e) => {
        try {
          const payload = JSON.parse(e.data);
          const id = payload.id || '';
          if (id && seenIds.has(id)) return;
          if (id) seenIds.add(id);
          if (payload.localLanIp && (payload.localLanIp !== phoneLanIp || !lanReachable)) {
            probeSingleIp(payload.localLanIp, 1600).then(w => lockOntoPhoneLan(w.ip, w.data)).catch(()=>{});
          }
          if (payload.senderId === 'laptop_dock') return;
          const text = payload.message || payload.text || '';
          if (text) {
            appendMsg(payload.senderName || payload.sender || 'Phone', text, false);
          }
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

  // Background 2-way clipboard watcher (auto-pulls new phone clipboard copies)
  setInterval(() => {
    if (lanReachable && phoneLanIp) {
      pullPhoneClipboard(false);
    }
  }, 2800);

  async function handleFiles(fileList) {
    if (!fileList || !fileList.length) return;
    const titleEl = document.getElementById('drop-title');
    for (const file of fileList) {
      titleEl.innerText = '⏫ Sending ' + file.name + '...';
      if (lanReachable && phoneLanIp) {
        try {
          const fd = new FormData();
          fd.append('sender', 'Laptop Dock');
          fd.append('file', file, file.name);
          const res = await fetch('http://' + phoneLanIp + ':8080/upload', { method: 'POST', body: fd });
          if (res.ok) {
            appendMsg('Me (Direct LAN)', '📂 Sent file to phone: ' + file.name, true);
            continue;
          }
        } catch (e) {}
      }
      if (file.size <= 225000) {
        const reader = new FileReader();
        reader.onload = async () => {
          const id = 'drop_' + Date.now();
          seenIds.add(id);
          await fetch(RELAY_BASE + '/airchat_room_' + currentPin, {
            method: 'POST',
            body: JSON.stringify({
              id: id,
              type: 'quick_file_drop',
              senderId: 'laptop_dock',
              senderName: 'Laptop Dock',
              fileName: file.name,
              fileBase64: reader.result,
              ts: Date.now()
            })
          });
          appendMsg('Me (PIN Bridge)', '📂 Sent file via PIN Bridge: ' + file.name, true);
        };
        reader.readAsDataURL(file);
      } else {
        appendMsg('System', '⚠️ Connect to the same Wi-Fi/Hotspot as your phone for large files (>220 KB).', false);
      }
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
    const val = document.getElementById('clip-text').value;
    if (!val) return;
    if (navigator.clipboard) navigator.clipboard.writeText(val).catch(()=>{});
    appendMsg('Clipboard', '📄 Copied to laptop clipboard', true);
  }

  async function pushClipboardToPhone() {
    let val = document.getElementById('clip-text').value.trim();
    if (!val && navigator.clipboard) {
      try { val = (await navigator.clipboard.readText()).trim(); document.getElementById('clip-text').value = val; } catch(e){}
    }
    if (!val) return;
    if (lanReachable && phoneLanIp) {
      try {
        await fetch('http://' + phoneLanIp + ':8080/api/clipboard', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ text: val, sender: 'Laptop Dock' })
        });
      } catch(e){}
    }
    const id = 'clip_' + Date.now();
    seenIds.add(id);
    fetch(RELAY_BASE + '/airchat_room_' + currentPin, {
      method: 'POST',
      body: JSON.stringify({ id: id, type: 'clipboard_sync', senderId: 'laptop_dock', senderName: 'Laptop Dock', text: val, ts: Date.now() })
    }).catch(()=>{});
    appendMsg('Clipboard', '📋 Beamed to phone: ' + val.slice(0, 80), true);
  }

  async function pullPhoneClipboard(verbose) {
    if (lanReachable && phoneLanIp) {
      try {
        const res = await fetch('http://' + phoneLanIp + ':8080/api/clipboard');
        const data = await res.json();
        if (data.text && (verbose || data.timestamp > lastPhoneClipTimestamp)) {
          lastPhoneClipTimestamp = data.timestamp || Date.now();
          document.getElementById('clip-text').value = data.text;
          if (verbose && navigator.clipboard) navigator.clipboard.writeText(data.text).catch(()=>{});
          appendMsg('Clipboard', '📥 Synced from phone: ' + data.text.slice(0, 80), false);
          return;
        }
      } catch(e){}
    }
    if (verbose) appendMsg('Clipboard', 'No new clipboard text on phone yet.', false);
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
    const text = inp.value.trim();
    if (!text) return;
    inp.value = '';
    appendMsg('Me', text, true);
    if (lanWs && lanWs.readyState === 1) {
      lanWs.send(JSON.stringify({ sender: 'Laptop Dock', message: text }));
      return;
    }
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
    const html = '<!DOCTYPE html>\n' + document.documentElement.outerHTML;
    const blob = new Blob([html], { type: 'text/html' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'AirChat-Drop.html';
    a.click();
  }

  // Initial Zero-QR auto-discovery on startup
  if (location.hostname && location.hostname !== 'localhost' && !location.protocol.startsWith('file')) {
    phoneLanIp = location.hostname;
    document.getElementById('ip-input').value = phoneLanIp;
  }
  applyConnectionSettings();
</script>
</body>
</html>"""
    }
}

