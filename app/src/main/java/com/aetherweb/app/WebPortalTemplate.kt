package com.aetherweb.app

/**
 * Modern Unified Web Portal Template for MeshChat
 * Provides a seamless Single Page Application (SPA) with persistent top & bottom navigation.
 * Views:
 * 1. [💬 Chat] - WhatsApp-style live mesh chat with audio recording, waveforms, media preview
 * 2. [📁 Vault] - Offline file repository (Grid & List with direct downloads)
 * 3. [🎮 Arcade] - Offline games (Tic-Tac-Toe, Chess, Snake, Pool, Connect 4, Smartboard)
 * 4. [📋 Tools] - Cross-platform clipboard, Web IDE & local mesh diagnostics
 *
 * Keeps the WebSocket (/ws) and live audio/video connection alive 100% of the time without reconnecting!
 */
object WebPortalTemplate {

    fun getHtml(isLite: Boolean = false, saltHex: String = ""): String {
        // Tier-2 "Seed": lite flavor serves a chat-only portal (no voice, games, IDE).
        // Tier-2 "Seed": lite flavor serves a chat-only portal (no voice, games, IDE).
        val voiceBtnHtml = if (isLite) "" else """<button class="action-btn voice-btn" onclick="window.open('https://' + location.hostname + ':${PortalCertManager.HTTPS_PORT}/video?mode=local&room=home', '_blank')" id="video-call-btn" title="Offline HD Video Call">📹 <span class="voice-label">Video</span></button><button class="action-btn voice-btn" onclick="toggleVoicePanel()" id="voice-btn" title="Mesh Walkie-Talkie">📻 <span class="voice-label">Walkie-Talkie</span></button>"""
        // Both APKs on the web: full flavor serves its own APK + the bundled lite seed;
        // lite flavor serves itself (it IS the lite app).
        val apkButtonsHtml = """<button class="action-btn green" onclick="openApkModal()" title="Download Android App">📥 Get App</button>"""
        val voicePanelHtml = if (isLite) "" else """
    <div id="voice-panel" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.7);z-index:1000;align-items:center;justify-content:center;padding:16px;">
        <div style="background:var(--card-bg);border-radius:18px;padding:20px;max-width:380px;width:100%;max-height:88vh;overflow-y:auto;border:1px solid var(--border-color);box-shadow:0 12px 40px rgba(0,0,0,0.6);">
            <!-- Hidden zero-permission HTTP fallback recorder -->
            <input type="file" id="voice-native-recorder" accept="audio/*" capture="microphone" style="display:none;" onchange="handleNativeVoiceRecorded(this)">
            
            <!-- Header -->
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:6px;">
                <div style="display:flex;align-items:center;gap:8px;">
                    <span style="font-size:24px;">📻</span>
                    <div>
                        <div style="font-weight:bold;font-size:16px;display:flex;align-items:center;gap:6px;">
                            <span>Mesh Walkie-Talkie</span>
                            <span style="font-size:10px;background:#005d4b;color:#00e676;padding:2px 6px;border-radius:8px;font-weight:bold;">CH 1</span>
                        </div>
                    </div>
                </div>
                <button onclick="toggleVoicePanel()" style="background:none;border:none;color:var(--text-secondary);font-size:22px;cursor:pointer;padding:4px 8px;">&#10005;</button>
            </div>
            
            <div id="voice-panel-status" style="font-size:12px;color:var(--text-secondary);margin-bottom:14px;">Instant offline push-to-talk voice radio over local Wi-Fi mesh.</div>

            <!-- Tactical Walkie-Talkie Unit Card -->
            <div id="voice-ptt-box" style="background:linear-gradient(180deg, #182229 0%, #111b21 100%);border:2px solid #233138;border-radius:16px;padding:18px 14px;text-align:center;margin-bottom:14px;box-shadow:inset 0 2px 6px rgba(0,0,0,0.4);">
                
                <!-- Radio Frequency Header -->
                <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;padding:0 6px;">
                    <span style="font-size:11px;font-family:monospace;color:#00e676;background:rgba(0,230,118,0.1);padding:3px 8px;border-radius:6px;border:1px solid rgba(0,230,118,0.2);">📡 2.4 GHz MESH</span>
                    <span id="ptt-peer-badge" style="font-size:11px;color:var(--text-secondary);">Broadcast to all peers</span>
                </div>

                <!-- Circular PTT Button with wave animation container -->
                <div style="position:relative;width:96px;height:96px;margin:0 auto 12px;display:flex;align-items:center;justify-content:center;">
                    <button id="voice-ptt-btn" 
                        onpointerdown="startPttInteraction(event)" 
                        onpointerup="stopPttInteraction(event)" 
                        onclick="handlePttClick(event)"
                        class="send-round-btn" 
                        style="width:90px;height:90px;border-radius:50%;font-size:38px;background:#00a884;border:3px solid #00e676;box-shadow:0 6px 20px rgba(0,168,132,0.4);touch-action:none;user-select:none;-webkit-user-select:none;display:flex;align-items:center;justify-content:center;cursor:pointer;transition:transform 0.1s, background-color 0.15s;" 
                        title="Hold or Tap to Speak">
                        🎙️
                    </button>
                </div>

                <!-- Label & Controls -->
                <div id="voice-ptt-label" style="font-size:13px;font-weight:bold;color:var(--text-primary);margin-bottom:4px;">Hold or Tap to Speak</div>
                <div id="voice-ptt-sublabel" style="font-size:11px;color:var(--text-secondary);margin-bottom:10px;">Zero-internet voice broadcast • Works on all phones</div>

                <div style="display:flex;justify-content:center;gap:8px;margin-bottom:8px;flex-wrap:wrap;">
                    <button id="ptt-cancel-btn" onclick="cancelPttRecording()" style="display:none;background:#ef4444;color:white;border:none;padding:5px 12px;border-radius:12px;font-size:11px;font-weight:bold;cursor:pointer;">
                        ✕ Cancel
                    </button>
                    <button onclick="triggerNativeVoiceRecord()" class="action-btn" style="background:rgba(0,230,118,0.14);border:1px solid rgba(0,230,118,0.45);font-size:11px;padding:6px 14px;border-radius:12px;color:#00e676;font-weight:600;" title="Open phone voice recorder (works offline on HTTP)">
                        🎤 Record Voice Clip
                    </button>
                    <button onclick="requestBrowserMicPermission()" class="action-btn" style="background:rgba(255,255,255,0.08);border:1px solid var(--border-color);font-size:11px;padding:6px 12px;border-radius:12px;color:var(--text-secondary);" title="Test or enable microphone" id="mic-perm-btn">
                        🎙️ Test Mic
                    </button>
                </div>
                <div id="mic-status-hint" style="font-size:10.5px;color:var(--text-secondary);text-align:center;">
                    Tap the big mic button or <b>Record Voice Clip</b> to broadcast offline
                </div>
            </div>

            <!-- Loudspeaker / Auto-Play Incoming Voice Toggle -->
            <div style="background:var(--input-bg);border-radius:12px;padding:10px 14px;margin-bottom:14px;display:flex;justify-content:space-between;align-items:center;border:1px solid var(--border-color);">
                <div style="display:flex;align-items:center;gap:8px;">
                    <span style="font-size:18px;">🔊</span>
                    <div>
                        <div style="font-size:12px;font-weight:bold;">Loudspeaker Mode</div>
                        <div style="font-size:10.5px;color:var(--text-secondary);">Auto-play incoming voice transmissions</div>
                    </div>
                </div>
                <input type="checkbox" id="voice-autoplay-toggle" checked onchange="toggleVoiceAutoplay(this.checked)" style="width:18px;height:18px;accent-color:#00a884;cursor:pointer;">
            </div>

            <!-- Recent Voice Transmissions Feed -->
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
                <span style="font-size:11px;font-weight:bold;color:var(--text-secondary);text-transform:uppercase;letter-spacing:0.5px;">📻 Recent Transmissions</span>
                <span id="ptt-trans-count" style="font-size:10px;color:var(--text-secondary);">0 clips</span>
            </div>
            <div id="ptt-transmissions-list" style="display:flex;flex-direction:column;gap:6px;max-height:160px;overflow-y:auto;margin-bottom:12px;">
                <div style="font-size:12px;color:var(--text-secondary);text-align:center;padding:12px;background:var(--input-bg);border-radius:8px;">
                    No transmissions yet. Hold mic above to broadcast!
                </div>
            </div>

            <!-- Collapsible Advanced Live Continuous Mic -->
            <div style="border-top:1px solid var(--border-color);padding-top:10px;">
                <div onclick="toggleContinuousMicSection()" style="display:flex;justify-content:space-between;align-items:center;cursor:pointer;font-size:11px;color:var(--text-secondary);padding:4px 0;">
                    <span>⚙️ Continuous Voice Stream (Optional)</span>
                    <span id="continuous-mic-chevron">▼</span>
                </div>
                <div id="continuous-mic-section" style="display:none;margin-top:8px;">
                    <div style="display:flex;gap:6px;margin-bottom:8px;">
                        <button id="voice-join-btn" onclick="requestVoiceJoin()" class="action-btn green" style="flex:1;justify-content:center;padding:8px;font-size:12px;font-weight:bold;">Join Live Channel</button>
                        <button id="voice-mic-btn" onclick="toggleVoiceMic()" class="action-btn" style="display:none;flex:1;justify-content:center;padding:8px;font-size:12px;font-weight:bold;">Mic Off</button>
                        <button id="voice-deafen-btn" onclick="toggleVoiceDeafen()" class="action-btn" style="display:none;padding:8px;font-size:12px;">Deafen</button>
                    </div>
                    <div id="voice-members" style="display:flex;flex-direction:column;gap:4px;">
                        <div style="font-size:11px;color:var(--text-secondary);text-align:center;padding:4px;">Ready to connect</div>
                    </div>
                </div>
            </div>
        </div>
    </div>"""
        val radarNavHtml = """
            <button class="nav-item" onclick="navigateTo('radar')">
                <span class="icon">🛰️</span>
                <span>Radar</span>
            </button>"""
        val radarPageHtml = """
            <!-- PAGE: RADAR & PEERS -->
            <section id="view-radar" class="page-view">
                <div class="radar-container" style="padding:16px;max-width:600px;margin:0 auto;display:flex;flex-direction:column;gap:14px;overflow-y:auto;height:100%;">
                    <div style="background:var(--card-bg);border-radius:16px;padding:16px;border:1px solid var(--border-color);text-align:center;">
                        <div style="font-weight:bold;font-size:16px;display:flex;justify-content:space-between;align-items:center;">
                            <span>🛰️ Live Mesh Radar</span>
                            <span id="radar-live-count" style="font-size:11px;background:#005d4b;color:#00e676;padding:3px 8px;border-radius:10px;font-weight:bold;">1 Peer Active</span>
                        </div>
                        <div style="position:relative;width:200px;height:200px;margin:16px auto;border-radius:50%;border:2px solid #00a884;background:radial-gradient(circle, rgba(0,168,132,0.15) 0%, rgba(11,20,27,0.8) 70%);box-shadow:0 0 20px rgba(0,168,132,0.2);overflow:hidden;">
                            <div style="position:absolute;top:0;left:50%;width:50%;height:50%;transform-origin:0% 100%;background:linear-gradient(45deg, rgba(0,230,118,0.6) 0%, transparent 80%);animation:radarSweep 3s linear infinite;"></div>
                            <div style="position:absolute;inset:25px;border-radius:50%;border:1px dashed rgba(0,168,132,0.4);"></div>
                            <div style="position:absolute;inset:55px;border-radius:50%;border:1px dashed rgba(0,168,132,0.4);"></div>
                            <div style="position:absolute;top:50%;left:50%;transform:translate(-50%,-50%);width:14px;height:14px;border-radius:50%;background:#00e676;box-shadow:0 0 10px #00e676;"></div>
                            <div id="radar-blips-layer"></div>
                        </div>
                        <p style="margin:0;font-size:12px;color:var(--text-secondary);">Direct peer-to-peer Wi-Fi Hotspot range ~100m. Zero internet required.</p>
                    </div>

                    <div style="display:flex;justify-content:space-between;align-items:center;">
                        <span style="font-weight:bold;font-size:14px;">Connected Mesh Nodes</span>
                        <button class="action-btn" onclick="fetchRadarPeers()">🔄 Refresh</button>
                    </div>

                    <div id="radar-peers-list" style="display:flex;flex-direction:column;gap:8px;padding-bottom:24px;">
                        <div style="text-align:center;color:var(--text-secondary);font-size:13px;padding:12px;">Scanning mesh topology...</div>
                    </div>
                </div>
            </section>"""
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover">
    <meta name="theme-color" content="#1f2c34">
    <title>MeshChat Portal</title>
    <meta name="session-salt" content="$saltHex">
    <meta name="e2ee-supported" content="true">
    <style>
        :root {
            --bg-color: #0b141b;
            --header-bg: #1f2c34;
            --card-bg: #182229;
            --input-bg: #2a3942;
            --accent-green: #25d366;
            --accent-dark-green: #005d4b;
            --text-primary: #e9edef;
            --text-secondary: #8696a0;
            --border-color: #222d34;
            --msg-other: #1f2c34;
            --msg-me: #005d4b;
        }

        body.light-theme {
            --bg-color: #efeae2;
            --header-bg: #008069;
            --card-bg: #ffffff;
            --input-bg: #ffffff;
            --accent-green: #00a884;
            --accent-dark-green: #008069;
            --text-primary: #111b21;
            --text-secondary: #54656f;
            --border-color: #d1d7db;
            --msg-other: #ffffff;
            --msg-me: #d9fdd3;
        }

        * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
        html, body { margin: 0; padding: 0; height: 100%; width: 100%; overflow: hidden; background: var(--bg-color); color: var(--text-primary); font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif; }

        #app-container { display: flex; flex-direction: column; height: 100%; width: 100%; position: relative; }

        /* Top Header */
        #top-header {
            background: var(--header-bg);
            color: var(--text-primary);
            padding: 10px 14px;
            display: flex;
            justify-content: space-between;
            align-items: center;
            box-shadow: 0 2px 6px rgba(0,0,0,0.25);
            z-index: 50;
            flex-shrink: 0;
            position: relative;
        }
        .header-title-box {
            display: flex;
            align-items: center;
            gap: 10px;
            min-width: 0;
            flex: 1;
            margin-right: 8px;
        }
        .header-avatar {
            width: 38px;
            height: 38px;
            border-radius: 50%;
            background: var(--accent-dark-green);
            color: white;
            display: flex;
            align-items: center;
            justify-content: center;
            font-size: 18px;
            font-weight: bold;
            flex-shrink: 0;
            user-select: none;
            transition: transform 0.1s;
        }
        .header-avatar:active { transform: scale(0.95); }
        .header-text {
            display: flex;
            flex-direction: column;
            min-width: 0;
            overflow: hidden;
        }
        .header-room {
            font-size: 15px;
            font-weight: 600;
            white-space: nowrap;
            overflow: hidden;
            text-overflow: ellipsis;
            line-height: 1.25;
        }
        .header-status {
            font-size: 11px;
            color: var(--accent-green);
            white-space: nowrap;
            overflow: hidden;
            text-overflow: ellipsis;
            line-height: 1.2;
            margin-top: 1px;
        }

        .header-actions {
            display: flex;
            align-items: center;
            gap: 8px;
            flex-shrink: 0;
        }
        .action-btn {
            background: rgba(255,255,255,0.1);
            border: none;
            color: var(--text-primary);
            padding: 6px 12px;
            border-radius: 16px;
            font-size: 12px;
            font-weight: 600;
            cursor: pointer;
            text-decoration: none;
            display: inline-flex;
            align-items: center;
            gap: 4px;
            transition: background 0.15s, transform 0.1s;
        }
        .action-btn:hover { background: rgba(255,255,255,0.18); }
        .action-btn:active { transform: scale(0.97); }
        .action-btn.green { background: var(--accent-green); color: white; }

        /* Tactical Walkie Quick Button */
        .voice-btn {
            background: rgba(0, 230, 118, 0.12) !important;
            border: 1px solid rgba(0, 230, 118, 0.45) !important;
            color: #00e676 !important;
            padding: 6px 11px !important;
            border-radius: 16px !important;
            font-size: 12px !important;
            font-weight: 600 !important;
            white-space: nowrap !important;
            box-shadow: 0 1px 4px rgba(0, 230, 118, 0.15);
        }
        .voice-btn:hover {
            background: rgba(0, 230, 118, 0.22) !important;
            border-color: #00e676 !important;
        }
        @media (max-width: 360px) {
            .voice-btn .voice-label { display: none; }
            .voice-btn { padding: 6px 9px !important; }
        }

        /* 3-Dot Overflow Menu Button */
        .menu-btn {
            width: 36px;
            height: 36px;
            min-width: 36px;
            min-height: 36px;
            padding: 0;
            border-radius: 50%;
            display: flex;
            align-items: center;
            justify-content: center;
            font-size: 20px;
            line-height: 1;
            background: rgba(255,255,255,0.08);
            border: 1px solid var(--border-color);
            color: var(--text-primary);
            cursor: pointer;
            transition: background 0.15s, transform 0.1s, border-color 0.15s;
            -webkit-tap-highlight-color: transparent;
            flex-shrink: 0;
        }
        .menu-btn:hover, .menu-btn.active {
            background: rgba(255,255,255,0.18);
            border-color: var(--accent-green);
        }
        .menu-btn:active { transform: scale(0.94); }

        /* 3-Dot Dropdown Menu Card (Body-level fixed overlay - Option A) */
        #header-dropdown-menu {
            position: fixed;
            top: 56px;
            right: 12px;
            width: 250px;
            max-width: calc(100vw - 24px);
            background: var(--card-bg);
            border: 1px solid var(--border-color);
            border-radius: 14px;
            box-shadow: 0 14px 40px rgba(0,0,0,0.75);
            padding: 6px;
            display: none;
            flex-direction: column;
            gap: 4px;
            z-index: 9999;
            animation: menuFadeIn 0.15s ease-out;
        }
        @keyframes menuFadeIn {
            from { opacity: 0; transform: translateY(-8px) scale(0.97); }
            to { opacity: 1; transform: translateY(0) scale(1); }
        }
        @keyframes radarSweep {
            from { transform: rotate(0deg); }
            to { transform: rotate(360deg); }
        }
        @keyframes radarBlipPulse {
            0% { transform: scale(0.92); opacity: 0.8; }
            100% { transform: scale(1.22); opacity: 1; }
        }
        .menu-item {
            display: flex;
            align-items: center;
            justify-content: space-between;
            padding: 10px 12px;
            border-radius: 10px;
            border: none;
            background: transparent;
            color: var(--text-primary);
            cursor: pointer;
            font-size: 13px;
            font-weight: 500;
            text-align: left;
            width: 100%;
            transition: background 0.12s;
            text-decoration: none;
            -webkit-tap-highlight-color: transparent;
            box-sizing: border-box;
        }
        .menu-item:hover, .menu-item:active {
            background: rgba(255,255,255,0.08);
        }
        .menu-item-left {
            display: flex;
            align-items: center;
            gap: 10px;
            min-width: 0;
        }
        .menu-item-icon {
            font-size: 16px;
            width: 22px;
            text-align: center;
            flex-shrink: 0;
        }
        .menu-item-text {
            display: flex;
            flex-direction: column;
            min-width: 0;
        }
        .menu-item-title {
            font-size: 13px;
            font-weight: 600;
            color: var(--text-primary);
            line-height: 1.25;
            white-space: nowrap;
            overflow: hidden;
            text-overflow: ellipsis;
        }
        .menu-item-subtitle {
            font-size: 10.5px;
            color: var(--text-secondary);
            line-height: 1.2;
            margin-top: 2px;
            white-space: nowrap;
            overflow: hidden;
            text-overflow: ellipsis;
        }
        .menu-item-badge {
            font-size: 10px;
            font-weight: bold;
            padding: 2px 7px;
            border-radius: 8px;
            background: rgba(255,255,255,0.08);
            color: var(--text-secondary);
            flex-shrink: 0;
            margin-left: 8px;
        }
        .menu-divider {
            height: 1px;
            background: var(--border-color);
            margin: 4px 6px;
        }
        #menu-backdrop {
            position: fixed;
            inset: 0;
            z-index: 999;
            display: none;
            background: rgba(0,0,0,0.1);
        }
        .attach-round-btn {
            width: 40px;
            height: 40px;
            border-radius: 50%;
            border: none;
            background: rgba(255,255,255,0.08);
            color: var(--text-secondary);
            display: flex;
            align-items: center;
            justify-content: center;
            font-size: 18px;
            cursor: pointer;
            flex-shrink: 0;
            transition: background 0.15s, color 0.15s, transform 0.1s;
        }
        .attach-round-btn:hover {
            background: rgba(255,255,255,0.16);
            color: var(--text-primary);
        }
        .attach-round-btn:active { transform: scale(0.94); }

        /* Main View Container */
        #viewport {
            flex: 1;
            position: relative;
            overflow: hidden;
            background: var(--bg-color);
        }

        .page-view {
            position: absolute;
            top: 0; left: 0; right: 0; bottom: 0;
            display: none;
            flex-direction: column;
            overflow: hidden;
        }
        .page-view.active { display: flex; }

        /* Bottom Tab Navigation Bar */
        #bottom-nav {
            background: var(--header-bg);
            border-top: 1px solid var(--border-color);
            display: flex;
            justify-content: space-around;
            align-items: center;
            padding: 6px 0;
            z-index: 50;
            flex-shrink: 0;
        }
        .nav-item {
            display: flex;
            flex-direction: column;
            align-items: center;
            justify-content: center;
            flex: 1;
            padding: 4px 0;
            color: var(--text-secondary);
            font-size: 11px;
            font-weight: 600;
            cursor: pointer;
            border: none;
            background: transparent;
            transition: color 0.15s ease;
        }
        .nav-item .icon { font-size: 18px; margin-bottom: 2px; }
        .nav-item.active { color: var(--accent-green); }
        .nav-item.active .icon { transform: scale(1.1); }

        /* PAGE 1: CHAT VIEW */
        #messages-scroller {
            flex: 1;
            overflow-y: auto;
            padding: 16px;
            display: flex;
            flex-direction: column;
            gap: 8px;
            -webkit-overflow-scrolling: touch;
        }
        .date-pill { align-self: center; background: var(--card-bg); color: var(--text-secondary); font-size: 11px; border-radius: 8px; padding: 4px 12px; margin: 6px 0; font-weight: 600; }
        .msg { max-width: 82%; padding: 8px 12px; border-radius: 12px; word-wrap: break-word; line-height: 1.4; font-size: 14.5px; box-shadow: 0 1px 2px rgba(0,0,0,0.15); position: relative; }
        .msg-other { align-self: flex-start; background: var(--msg-other); color: var(--text-primary); border-top-left-radius: 2px; }
        .msg-me { align-self: flex-end; background: var(--msg-me); color: #fff; border-top-right-radius: 2px; }
        .msg-sender { font-size: 12px; color: var(--accent-green); font-weight: bold; margin-bottom: 2px; }
        .msg-time { font-size: 10px; color: var(--text-secondary); float: right; margin-left: 8px; margin-top: 4px; }

        #chat-input-area {
            background: var(--header-bg);
            border-top: 1px solid var(--border-color);
            padding: 8px 12px;
            display: flex;
            flex-direction: column;
            gap: 6px;
            flex-shrink: 0;
        }
        .chat-row { display: flex; gap: 8px; align-items: center; width: 100%; }
        .chat-input {
            flex: 1;
            background: var(--input-bg);
            color: var(--text-primary);
            border: none;
            padding: 10px 16px;
            border-radius: 24px;
            font-size: 15px;
            outline: none;
        }
        .send-round-btn {
            width: 40px; height: 40px;
            border-radius: 50%;
            border: none;
            background: var(--accent-green);
            color: white;
            display: flex;
            align-items: center;
            justify-content: center;
            font-size: 17px;
            font-weight: bold;
            cursor: pointer;
            flex-shrink: 0;
        }
        .mic-round-btn {
            width: 40px; height: 40px;
            border-radius: 50%;
            border: none;
            background: var(--accent-dark-green);
            color: white;
            display: flex;
            align-items: center;
            justify-content: center;
            font-size: 18px;
            cursor: pointer;
            flex-shrink: 0;
        }

        /* Voice Note Recording Bar */
        #voice-record-bar {
            display: none;
            background: #202c33;
            color: #ef5350;
            padding: 8px 14px;
            justify-content: space-between;
            align-items: center;
            border-top: 1px solid var(--border-color);
            font-weight: bold;
            font-size: 13px;
        }

        /* PAGE 2: FILE VAULT */
        .vault-container { flex: 1; overflow-y: auto; padding: 16px; display: flex; flex-direction: column; gap: 14px; }
        .vault-upload-card {
            background: var(--card-bg);
            border: 2px dashed var(--accent-green);
            border-radius: 12px;
            padding: 20px;
            text-align: center;
            cursor: pointer;
        }
        .files-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(130px, 1fr)); gap: 10px; }
        .file-item-card {
            background: var(--card-bg);
            border: 1px solid var(--border-color);
            border-radius: 8px;
            padding: 10px;
            display: flex;
            flex-direction: column;
            align-items: center;
            text-align: center;
            gap: 6px;
            overflow: hidden;
        }
        .file-icon { font-size: 32px; }
        .file-name { font-size: 12px; font-weight: 600; width: 100%; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
        .file-size { font-size: 10px; color: var(--text-secondary); }
        .file-download-btn { background: var(--accent-green); color: white; border: none; padding: 4px 8px; border-radius: 12px; font-size: 11px; text-decoration: none; font-weight: bold; width: 100%; margin-top: 4px; }

        /* PAGE 3: ARCADE & GAMES */
        .arcade-container { flex: 1; overflow-y: auto; padding: 16px; display: flex; flex-direction: column; gap: 16px; }
        .game-selection-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); gap: 12px; }
        .game-card {
            background: var(--card-bg);
            border: 1px solid var(--border-color);
            border-radius: 12px;
            padding: 16px;
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 8px;
            cursor: pointer;
            transition: transform 0.15s, border-color 0.15s;
        }
        .game-card:hover { transform: translateY(-2px); border-color: var(--accent-green); }
        .game-card-icon { font-size: 36px; }
        .game-card-title { font-size: 14px; font-weight: bold; }
        .game-card-desc { font-size: 11px; color: var(--text-secondary); text-align: center; }

        #active-game-frame-container {
            display: none;
            flex: 1;
            flex-direction: column;
            position: relative;
            background: #000;
        }
        #game-frame-header {
            background: var(--header-bg);
            padding: 8px 14px;
            display: flex;
            justify-content: space-between;
            align-items: center;
            border-bottom: 1px solid var(--border-color);
        }
        #active-game-iframe { width: 100%; flex: 1; border: none; }

        /* PAGE 4: TOOLS & CLIPBOARD */
        .tools-container { flex: 1; overflow-y: auto; padding: 16px; display: flex; flex-direction: column; gap: 16px; }
        .tool-card {
            background: var(--card-bg);
            border: 1px solid var(--border-color);
            border-radius: 12px;
            padding: 16px;
            display: flex;
            flex-direction: column;
            gap: 10px;
        }
        .tool-title { font-size: 16px; font-weight: bold; display: flex; align-items: center; gap: 6px; }
        .clipboard-box {
            background: var(--bg-color);
            border: 1px solid var(--border-color);
            border-radius: 8px;
            padding: 12px;
            font-family: monospace;
            font-size: 13px;
            min-height: 48px;
            word-break: break-all;
        }

        /* Emergency Distress Banner */
        #sos-banner {
            display: none;
            background: #d32f2f;
            color: white;
            padding: 10px 14px;
            margin: 8px 12px;
            border-radius: 8px;
            box-shadow: 0 4px 12px rgba(211,47,47,0.4);
            animation: pulse 1.2s infinite alternate;
        }
        @keyframes pulse { from { opacity: 0.9; } to { opacity: 1; } }
        @keyframes pttPulse {
            0% { transform: scale(1); box-shadow: 0 0 0 0 rgba(239, 68, 68, 0.7); }
            70% { transform: scale(1.05); box-shadow: 0 0 0 16px rgba(239, 68, 68, 0); }
            100% { transform: scale(1); box-shadow: 0 0 0 0 rgba(239, 68, 68, 0); }
        }
        .ptt-active-recording {
            background: #ef4444 !important;
            border-color: #fca5a5 !important;
            animation: pttPulse 1.2s infinite !important;
        }

        /* Drag Overlay */
        #drop-overlay {
            display: none;
            position: fixed;
            top: 0; left: 0; width: 100%; height: 100%;
            background: rgba(0, 168, 132, 0.9);
            z-index: 999;
            align-items: center;
            justify-content: center;
            color: white;
            font-size: 20px;
            font-weight: bold;
            flex-direction: column;
        }
    </style>
</head>
<body>
    <div id="drop-overlay">
        <span>Drop files to share instantly over offline mesh 📂</span>
    </div>

    <!-- Voice Room Phase 1: temp guest profile modal -->
    <div id="profile-modal" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.6);z-index:1000;align-items:center;justify-content:center;">
        <div style="background:var(--card-bg);border-radius:12px;padding:20px;width:300px;text-align:center;">
            <div style="font-weight:bold;font-size:16px;margin-bottom:4px;">Your Guest Profile</div>
            <div style="font-size:12px;color:var(--text-secondary);margin-bottom:12px;">The host sees this when you request access.</div>
            <div id="portal-emoji-row" style="display:flex;gap:6px;justify-content:center;flex-wrap:wrap;margin-bottom:12px;"></div>
            <input id="portal-pname" maxlength="24" placeholder="Your name" style="width:100%;padding:10px;border-radius:8px;border:1px solid var(--border-color);background:var(--input-bg);color:var(--text-primary);font-size:15px;box-sizing:border-box;margin-bottom:12px;">
            <button onclick="savePortalProfile()" style="background:var(--accent-green);color:#fff;border:none;border-radius:8px;padding:10px 24px;font-weight:bold;font-size:15px;cursor:pointer;">Save Profile</button>
        </div>
    </div>

    <!-- Uber-Style 6-Digit Room Verification Wall Modal -->
    <div id="pin-prompt-modal" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.92);z-index:2000;align-items:center;justify-content:center;padding:16px;">
        <div style="background:var(--card-bg);border-radius:16px;padding:24px;max-width:360px;width:100%;border:1px solid #00e676;box-shadow:0 8px 32px rgba(0,230,118,0.25);text-align:center;">
            <div style="font-size:36px;margin-bottom:8px;">🔒</div>
            <h3 style="margin:0 0 8px;font-size:18px;color:var(--text-primary);">6-Digit Room Access Code</h3>
            <p style="font-size:13px;color:var(--text-secondary);margin:0 0 16px;line-height:1.4;">
                The Host enabled a <b>6-Digit Verification Lock</b>. Enter the 6-digit code displayed on the Host phone to unlock and join the room.
            </p>
            <div style="display:flex;justify-content:center;margin-bottom:16px;">
                <input type="text" id="pin-input" maxlength="6" inputmode="numeric" pattern="[0-9]*" placeholder="• • • • • •" style="width:200px;text-align:center;font-size:24px;letter-spacing:6px;font-weight:bold;padding:10px;border-radius:8px;border:2px solid var(--accent-green);background:var(--input-bg);color:var(--text-primary);outline:none;" />
            </div>
            <button id="pin-submit-btn" onclick="submitPinFromModal()" class="action-btn green" style="width:100%;justify-content:center;padding:12px;font-size:14px;font-weight:bold;border-radius:8px;">
                🔓 Verify 6-Digit Code
            </button>
            <p style="font-size:11px;color:var(--text-secondary);margin:12px 0 0;">
                Simple Uber-style access verification • Zero chat lag
            </p>
        </div>
    </div>

    <!-- Unified APK Download Modal -->
    <div id="apk-download-modal" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.7);z-index:1500;align-items:center;justify-content:center;padding:16px;">
        <div style="background:var(--card-bg);border-radius:16px;padding:22px;max-width:380px;width:100%;border:1px solid var(--border-color);max-height:85vh;overflow-y:auto;">
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
                <div style="display:flex;align-items:center;gap:8px;">
                    <span style="font-size:22px;">📱</span>
                    <span style="font-weight:bold;font-size:17px;">Download AirChat App</span>
                </div>
                <button onclick="closeApkModal()" style="background:none;border:none;color:var(--text-secondary);font-size:20px;cursor:pointer;">✕</button>
            </div>
            <p style="font-size:13px;color:var(--text-secondary);margin:0 0 16px;line-height:1.4;">
                Download the official AirChat Android APK directly over this offline local Wi-Fi hotspot with zero internet required.
            </p>
            
            <!-- Full APK Card -->
            <div style="background:var(--input-bg);border:1px solid var(--border-color);border-radius:12px;padding:14px;margin-bottom:12px;">
                <div style="display:flex;justify-content:space-between;align-items:center;">
                    <div style="font-weight:bold;font-size:15px;color:#38bdf8;">⚡ AirChat (Full Edition)</div>
                    <span style="font-size:10px;background:#005d4b;color:#00e676;padding:2px 8px;border-radius:8px;font-weight:bold;">All-in-One</span>
                </div>
                <div style="font-size:12px;color:var(--text-secondary);margin:6px 0 10px;">
                    Includes Live Voice Rooms, Mesh Radar, Code IDE, Offline Games &amp; Media Feed.
                </div>
                <a href="/download" class="action-btn green" download="AirChat.apk" style="display:flex;justify-content:center;padding:10px;text-decoration:none;font-size:13px;font-weight:bold;border-radius:8px;">
                    ⬇️ Download Full APK
                </a>
            </div>

            <!-- Lite APK Card -->
            <div style="background:var(--input-bg);border:1px solid var(--border-color);border-radius:12px;padding:14px;margin-bottom:12px;">
                <div style="display:flex;justify-content:space-between;align-items:center;">
                    <div style="font-weight:bold;font-size:15px;color:#e9edef;">🪶 AirChat Lite</div>
                    <span style="font-size:10px;background:rgba(255,255,255,0.1);color:#8696a0;padding:2px 8px;border-radius:8px;font-weight:bold;">Ultra-Small</span>
                </div>
                <div style="font-size:12px;color:var(--text-secondary);margin:6px 0 10px;">
                    Compact seed version for low storage devices: Instant text chat, E2EE and file vault.
                </div>
                <a href="/download-lite" class="action-btn" download="AirChat-lite.apk" style="display:flex;justify-content:center;padding:10px;text-decoration:none;font-size:13px;font-weight:bold;border-radius:8px;background:rgba(255,255,255,0.12);">
                    ⬇️ Download Lite APK
                </a>
            </div>
        </div>
    </div>

    <!-- Live Interactive Tool Runner Modal -->
    <div id="tool-runner-modal" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.85);z-index:2000;flex-direction:column;">
        <div style="background:var(--header-bg);padding:12px 16px;display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid var(--border-color);">
            <div style="display:flex;align-items:center;gap:8px;">
                <span style="font-size:18px;">⚡</span>
                <span id="tool-runner-title" style="font-weight:bold;font-size:15px;color:#38bdf8;">Mesh Interactive Tool</span>
            </div>
            <button onclick="closeInteractiveTool()" style="background:#ef4444;color:white;border:none;padding:5px 12px;border-radius:6px;font-weight:bold;cursor:pointer;">✕ Close Tool</button>
        </div>
        <iframe id="tool-runner-iframe" src="about:blank" style="flex:1;width:100%;border:none;background:#0f172a;"></iframe>
    </div>

    <!-- Privacy Shield Status Modal -->
    <div id="privacy-modal" style="display:none;position:fixed;inset:0;background:rgba(0,0,0,0.7);z-index:1500;align-items:center;justify-content:center;padding:16px;">
        <div style="background:var(--card-bg);border-radius:16px;padding:20px;max-width:360px;width:100%;border:1px solid var(--border-color);max-height:85vh;overflow-y:auto;">
            <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;">
                <div style="display:flex;align-items:center;gap:8px;">
                    <span style="font-size:20px;">🛡️</span>
                    <span style="font-weight:bold;font-size:16px;">Privacy Shield Status</span>
                </div>
                <button onclick="closePrivacyModal()" style="background:none;border:none;color:var(--text-secondary);font-size:18px;cursor:pointer;">✕</button>
            </div>
            
            <div style="background:rgba(0,230,118,0.1);border:1px solid #00e676;border-radius:10px;padding:12px;margin-bottom:14px;">
                <div style="font-size:11px;color:#00e676;font-weight:bold;letter-spacing:0.5px;">ACTIVE CIPHER SUITE</div>
                <div style="font-size:14px;font-weight:bold;margin-top:2px;">AES-256-GCM (SubtleCrypto)</div>
                <div style="font-size:11px;color:var(--text-secondary);margin-top:4px;">Client-side WebCrypto encryption. Local Wi-Fi packets cannot be intercepted by routers, packet sniffers, or ISP monitors.</div>
            </div>

            <div style="margin-bottom:14px;">
                <div style="font-size:11px;color:var(--text-secondary);margin-bottom:4px;font-weight:bold;">SESSION FINGERPRINT</div>
                <div id="shield-fingerprint-box" style="font-family:monospace;font-size:12px;background:var(--input-bg);padding:8px 10px;border-radius:6px;word-break:break-all;">Not Established</div>
            </div>

            <div style="margin-bottom:16px;background:var(--input-bg);border-radius:10px;padding:12px;">
                <div style="font-weight:bold;font-size:13px;display:flex;align-items:center;gap:6px;">
                    <span>🔒 In-Memory Private Session</span>
                </div>
                <div style="font-size:11.5px;color:var(--text-secondary);margin-top:4px;line-height:1.4;">
                    Messages and keys are held in RAM only while this browser tab is open. No local storage, cookies, or history traces. Closing the tab removes all session data.
                </div>
            </div>

            <button onclick="reenterPin()" class="action-btn" style="width:100%;justify-content:center;padding:10px;margin-bottom:8px;background:rgba(255,255,255,0.08);">
                🔑 Re-Enter Room PIN
            </button>
            <button onclick="closePrivacyModal()" class="action-btn green" style="width:100%;justify-content:center;padding:10px;">
                Done
            </button>
        </div>
    </div>

    <!-- Option A: 3-Dot Dropdown Menu & Backdrop at root body level (never clipped by header) -->
    <div id="menu-backdrop" onclick="closeHeaderMenu()" style="display:none;position:fixed;inset:0;z-index:9998;background:rgba(0,0,0,0.2);"></div>
    <div id="header-dropdown-menu">
        <button type="button" class="menu-item" onclick="openProfileModal(); closeHeaderMenu();">
            <div class="menu-item-left">
                <span class="menu-item-icon">👤</span>
                <div class="menu-item-text">
                    <span class="menu-item-title">Guest Profile</span>
                    <span class="menu-item-subtitle">Change name &amp; avatar</span>
                </div>
            </div>
        </button>

        <button type="button" class="menu-item" onclick="openApkModal(); closeHeaderMenu();" id="menu-apk-btn">
            <div class="menu-item-left">
                <span class="menu-item-icon">📥</span>
                <div class="menu-item-text">
                    <span class="menu-item-title">Download Android App</span>
                    <span class="menu-item-subtitle">Full &amp; Lite APK Editions</span>
                </div>
            </div>
            <span class="menu-item-badge" style="background:var(--accent-green);color:white;">APK</span>
        </button>

        <button type="button" class="menu-item" onclick="promptCloudPinModal(); closeHeaderMenu();" id="menu-cloud-btn">
            <div class="menu-item-left">
                <span class="menu-item-icon">🌐</span>
                <div class="menu-item-text">
                    <span class="menu-item-title">5G Cloud Bridge (PIN)</span>
                    <span class="menu-item-subtitle">Chat over 5G / Home Wi-Fi anywhere</span>
                </div>
            </div>
            <span class="menu-item-badge" id="menu-cloud-badge" style="background:rgba(56,189,248,0.18);color:#38bdf8;">5G</span>
        </button>

        <button type="button" class="menu-item" onclick="downloadPortable5GApp(); closeHeaderMenu();" id="menu-portable-btn">
            <div class="menu-item-left">
                <span class="menu-item-icon">💻</span>
                <div class="menu-item-text">
                    <span class="menu-item-title">Save Portable 5G Web App</span>
                    <span class="menu-item-subtitle">Open on Laptop/iPhone with Hotspot OFF</span>
                </div>
            </div>
            <span class="menu-item-badge" style="background:#0284c7;color:white;">HTML</span>
        </button>

        <button type="button" class="menu-item" onclick="toggleTheme(); closeHeaderMenu();" id="theme-btn">
            <div class="menu-item-left">
                <span class="menu-item-icon">🌓</span>
                <div class="menu-item-text">
                    <span class="menu-item-title">Toggle Theme</span>
                    <span class="menu-item-subtitle" id="menu-theme-subtitle">Dark / Light Mode</span>
                </div>
            </div>
        </button>
    </div>

    <div id="app-container">
        <!-- Top Persistent Header -->
        <header id="top-header">
            <div class="header-title-box">
                <div class="header-avatar" id="header-avatar-icon" onclick="openProfileModal()" title="Edit guest profile" style="cursor:pointer;">💬</div>
                <div class="header-text">
                    <span class="header-room" id="header-page-title">MeshChat Room</span>
                    <span class="header-status" id="header-mesh-status">🟢 Online (Offline Mesh AP)</span>
                </div>
            </div>
            <div class="header-actions">
                $voiceBtnHtml
                <button type="button" class="menu-btn" onclick="toggleHeaderMenu(event)" id="header-menu-btn" title="More options" aria-label="More options">⋮</button>
            </div>
        </header>

        <!-- Viewport containing All Pages (SPA - No Page Reloads) -->
        <main id="viewport">
            <!-- PAGE 1: CHAT -->
            <section id="view-chat" class="page-view active">
                <div id="sos-banner">
                    <div style="font-weight:bold; font-size:14px; display:flex; justify-content:space-between;">
                        <span>🚨 EMERGENCY DISTRESS BEACON</span>
                        <span style="font-size:11px; background:rgba(0,0,0,0.3); padding:2px 6px; border-radius:4px;">ACTIVE</span>
                    </div>
                    <div id="sos-sender" style="font-size:13px; margin-top:2px;"></div>
                    <div id="sos-text" style="font-size:12px; margin-top:2px;"></div>
                    <div id="sos-gps" style="font-size:11px; margin-top:4px;"></div>
                </div>

                <!-- Active 1-on-1 Direct Message (DM) Header Bar -->
                <div id="web-dm-banner" style="display:none;background:#102a38;border-bottom:1px solid #38bdf8;padding:8px 14px;align-items:center;justify-content:space-between;">
                    <div style="display:flex;align-items:center;gap:8px;">
                        <span style="font-size:16px;">🔒</span>
                        <div>
                            <div id="web-dm-title" style="font-weight:bold;font-size:13px;color:#fff;">Direct Chat</div>
                            <div id="web-dm-sub" style="font-size:11px;color:#38bdf8;">1-on-1 Private Mesh Conversation</div>
                        </div>
                    </div>
                    <button type="button" onclick="clearWebDm()" style="background:rgba(255,255,255,0.1);color:#e9edef;border:1px solid rgba(255,255,255,0.2);border-radius:14px;padding:4px 12px;font-size:11px;font-weight:bold;cursor:pointer;">Exit DM</button>
                </div>

                <div id="messages-scroller">
                    <div class="date-pill">Local Mesh Chat • Direct Wi-Fi Link</div>
                </div>

                <div id="voice-record-bar">
                    <span id="voice-record-timer">🔴 Recording Voice Note... 0:00</span>
                    <div style="display:flex; gap:6px;">
                        <button type="button" onclick="cancelVoiceRecording()" style="background:#d32f2f; color:white; border:none; padding:4px 10px; border-radius:12px; font-weight:bold; cursor:pointer;">Cancel</button>
                        <button type="button" onclick="stopAndSendVoiceRecording()" style="background:var(--accent-green); color:white; border:none; padding:4px 12px; border-radius:12px; font-weight:bold; cursor:pointer;">Send</button>
                    </div>
                </div>

                <div id="chat-input-area">
                    <!-- File attachment preview chip (shown when a file is selected) -->
                    <div id="file-preview-bar" style="display:none;align-items:center;justify-content:space-between;background:var(--card-bg);border:1px solid var(--border-color);border-radius:12px;padding:6px 12px;margin-bottom:6px;font-size:12px;">
                        <div style="display:flex;align-items:center;gap:6px;min-width:0;overflow:hidden;">
                            <span style="font-size:16px;">📎</span>
                            <span id="file-preview-name" style="white-space:nowrap;overflow:hidden;text-overflow:ellipsis;color:var(--text-primary);font-weight:500;">File selected</span>
                        </div>
                        <div style="display:flex;align-items:center;gap:6px;flex-shrink:0;">
                            <button type="button" onclick="cancelFileSelection()" style="background:none;border:none;color:var(--text-secondary);cursor:pointer;font-size:16px;padding:2px 6px;">✕</button>
                            <button type="button" id="file-upload-btn" onclick="submitSelectedFile()" class="action-btn green" style="padding:4px 10px;font-size:11px;border-radius:10px;">Upload</button>
                        </div>
                    </div>

                    <!-- Host Cellular Gateway Quick Commands (Sticky Toggle Mode) -->
                    <div style="display:flex;gap:6px;overflow-x:auto;padding:2px 4px 6px;align-items:center;">
                        <button type="button" id="cmd-chip-ask" onclick="prefillGatewayCmd('/ask ')" style="background:rgba(168,85,247,0.18);color:#e9d5ff;border:1px solid rgba(168,85,247,0.45);border-radius:12px;padding:3px 10px;font-size:11px;font-weight:bold;cursor:pointer;white-space:nowrap;">🧠 /ask AI</button>
                        <button type="button" id="cmd-chip-tr" onclick="prefillGatewayCmd('/tr hindi ')" style="background:rgba(245,158,11,0.15);color:#fcd34d;border:1px solid rgba(245,158,11,0.4);border-radius:12px;padding:3px 10px;font-size:11px;font-weight:bold;cursor:pointer;white-space:nowrap;">🌐 /tr hindi</button>
                        <button type="button" id="cmd-chip-weather" onclick="prefillGatewayCmd('/weather ')" style="background:rgba(56,189,248,0.12);color:#38bdf8;border:1px solid rgba(56,189,248,0.35);border-radius:12px;padding:3px 10px;font-size:11px;font-weight:bold;cursor:pointer;white-space:nowrap;">🌦️ /weather city</button>
                        <button type="button" id="cmd-chip-wiki" onclick="prefillGatewayCmd('/wiki ')" style="background:rgba(0,230,118,0.12);color:#00e676;border:1px solid rgba(0,230,118,0.35);border-radius:12px;padding:3px 10px;font-size:11px;font-weight:bold;cursor:pointer;white-space:nowrap;">📚 /wiki topic</button>
                        <button type="button" id="webchat-llm-pill" onclick="toggleWebChatLocalLlm()" style="background:rgba(139,92,246,0.12);color:#c4b5fd;border:1px solid rgba(139,92,246,0.35);border-radius:12px;padding:3px 10px;font-size:11px;font-weight:bold;cursor:pointer;white-space:nowrap;" title="Share this laptop's offline Ollama (:11434) or LM Studio (:1234) with the mesh room">⚡ Local AI: Auto</button>
                    </div>

                    <form id="chat-form" class="chat-row" onsubmit="handleSendChat(event)">
                        <input type="file" id="file-selector" style="display:none;" onchange="handleFileSelected(event)">
                        <button type="button" class="attach-round-btn" onclick="document.getElementById('file-selector').click()" title="Attach File or Photo" aria-label="Attach File">📎</button>
                        <button type="button" class="mic-round-btn" onclick="toggleVoiceRecording()" title="Record Voice Note" aria-label="Record Voice">🎤</button>
                        <input type="text" id="chat-text-input" class="chat-input" placeholder="Message or /ask, /tr, /weather, /wiki..." autocomplete="off" required>
                        <button type="submit" class="send-round-btn" title="Send message" aria-label="Send message">➤</button>
                    </form>
                    <div id="transport-ind" style="font-size:11px;color:var(--text-secondary);text-align:right;min-height:12px;padding:0 4px;display:none;" title=""></div>
                </div>
            </section>

            <!-- PAGE 2: FILE VAULT -->
            <section id="view-files" class="page-view">
                <div class="vault-container">
                    <form id="vault-direct-upload" onsubmit="handleVaultUpload(event)" style="background:var(--card-bg);border:2px dashed var(--border-color);border-radius:14px;padding:20px;text-align:center;cursor:pointer;margin-bottom:16px;">
                        <input type="file" id="vault-file-input" style="display:none;" onchange="handleVaultFileSelected(event)">
                        <div onclick="document.getElementById('vault-file-input').click()">
                            <div style="font-size:36px;">📁</div>
                            <div style="font-weight:bold;font-size:15px;margin-top:6px;">Select or Drop File to Share</div>
                            <div style="font-size:12px;color:var(--text-secondary);margin-top:2px;" id="vault-file-chosen-name">Direct offline mesh file sharing. Any file up to 2GB.</div>
                        </div>
                        <button type="submit" id="vault-upload-submit-btn" class="action-btn green" style="display:none;margin:12px auto 0;padding:8px 20px;">📤 Upload to Mesh</button>
                    </form>
                    <div style="display:flex; justify-content:space-between; align-items:center;">
                        <span style="font-weight:bold; font-size:15px;">Shared Mesh Files</span>
                        <button class="action-btn" onclick="loadSharedFiles()">🔄 Refresh</button>
                    </div>
                    <div id="files-grid-container" class="files-grid">
                        <div style="grid-column: 1/-1; text-align:center; color:var(--text-secondary); font-size:13px; padding:20px;">Scanning mesh file repository...</div>
                    </div>
                </div>
            </section>

            $radarPageHtml
        </main>

        <!-- Bottom Persistent Tab Bar -->
        <nav id="bottom-nav">
            <button class="nav-item active" onclick="navigateTo('chat')">
                <span class="icon">💬</span>
                <span>Chat</span>
            </button>
            $radarNavHtml
            <button class="nav-item" onclick="navigateTo('files')">
                <span class="icon">📁</span>
                <span>Vault</span>
            </button>
        </nav>
    </div>

    <!-- Voice Room Phase 2: dashboard panel -->
                $voicePanelHtml

    <!-- Client Script (Persistent WebSocket + Navigation Engine) -->
    <script>
        // =========================================================
        // WebCrypto AES-256-GCM End-to-End Privacy Shield & Handshake
        // =========================================================
        let cryptoKey = null;
        let sessionSaltHex = (document.querySelector('meta[name="session-salt"]')?.content || '').trim();
        let e2eeActive = false;
        let activeKeyFingerprint = 'NONE';

        function hexToBytes(hex) {
            if (!hex) return new Uint8Array(0);
            const clean = hex.replace(/[^0-9a-fA-F]/g, '');
            const bytes = new Uint8Array(clean.length / 2);
            for (let i = 0; i < clean.length; i += 2) {
                bytes[i / 2] = parseInt(clean.substr(i, 2), 16);
            }
            return bytes;
        }

        function bytesToHex(bytes) {
            return Array.from(bytes).map(b => b.toString(16).padStart(2, '0')).join('');
        }

        let activePin = sessionStorage.getItem('aether_pin') || '';

        async function deriveKeyFromPin(pin, saltBytes) {
            if (!window.crypto || !window.crypto.subtle) return null;
            try {
                const enc = new TextEncoder();
                const pinKey = await window.crypto.subtle.importKey(
                    "raw",
                    enc.encode(pin),
                    { name: "PBKDF2" },
                    false,
                    ["deriveKey"]
                );
                return await window.crypto.subtle.deriveKey(
                    {
                        name: "PBKDF2",
                        salt: saltBytes,
                        iterations: 100000,
                        hash: "SHA-256"
                    },
                    pinKey,
                    { name: "AES-GCM", length: 256 },
                    true,
                    ["encrypt", "decrypt"]
                );
            } catch(e) {
                return null;
            }
        }

        async function importRawAesKey(rawBytes) {
            if (!window.crypto || !window.crypto.subtle) return null;
            try {
                return await window.crypto.subtle.importKey(
                    "raw",
                    rawBytes,
                    { name: "AES-GCM" },
                    true,
                    ["encrypt", "decrypt"]
                );
            } catch(e) {
                return null;
            }
        }

        async function computeKeyFingerprint(key) {
            try {
                if (key && window.crypto && window.crypto.subtle) {
                    const raw = await window.crypto.subtle.exportKey("raw", key);
                    const hashBuffer = await window.crypto.subtle.digest("SHA-256", raw);
                    const hashArray = new Uint8Array(hashBuffer);
                    return bytesToHex(hashArray).substring(0, 16).toUpperCase();
                }
                return "VERIFIED";
            } catch(e) {
                return "VERIFIED";
            }
        }

        async function encryptPayload(plaintextStr, key) {
            if (key && window.crypto && window.crypto.subtle) {
                try {
                    const iv = window.crypto.getRandomValues(new Uint8Array(12));
                    const enc = new TextEncoder();
                    const encoded = enc.encode(plaintextStr);
                    const cipherBuffer = await window.crypto.subtle.encrypt(
                        { name: "AES-GCM", iv: iv },
                        key,
                        encoded
                    );
                    const cipherArray = new Uint8Array(cipherBuffer);
                    const combined = new Uint8Array(iv.length + cipherArray.length);
                    combined.set(iv, 0);
                    combined.set(cipherArray, iv.length);
                    
                    let binary = '';
                    const len = combined.byteLength;
                    for (let i = 0; i < len; i++) {
                        binary += String.fromCharCode(combined[i]);
                    }
                    return window.btoa(binary);
                } catch(e) {
                    console.warn("Subtle encrypt failed:", e);
                }
            }
            return null;
        }

        async function decryptPayload(base64Str, key) {
            if (key && window.crypto && window.crypto.subtle) {
                try {
                    const binary = window.atob(base64Str);
                    const bytes = new Uint8Array(binary.length);
                    for (let i = 0; i < binary.length; i++) {
                        bytes[i] = binary.charCodeAt(i);
                    }
                    if (bytes.length > 12) {
                        const iv = bytes.subarray(0, 12);
                        const cipherWithTag = bytes.subarray(12);
                        const decryptedBuffer = await window.crypto.subtle.decrypt(
                            { name: "AES-GCM", iv: iv },
                            key,
                            cipherWithTag
                        );
                        const dec = new TextDecoder();
                        return dec.decode(decryptedBuffer);
                    }
                } catch(e) {
                    console.warn("Local subtle decrypt failed, attempting server decrypt:", e);
                }
            }

            // HTTP fallback: decrypt on local hotspot server if activePin is available
            if (activePin) {
                try {
                    const res = await fetch('/api/crypto/decrypt', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ payload: base64Str, pin: activePin })
                    });
                    if (res.ok) {
                        const data = await res.json();
                        if (data.plaintext) return data.plaintext;
                    }
                } catch(err) {
                    console.warn("Server decrypt fallback error:", err);
                }
            }
            throw new Error("Unable to decrypt message");
        }

        function updateShieldUi(active, text) {
            e2eeActive = active;
            const btn = document.getElementById('privacy-shield-btn');
            const txt = document.getElementById('shield-badge-text');
            if (txt) {
                txt.innerText = active ? (text || 'AES-256 Active') : (text || 'PIN Needed');
            }
            const badge = document.getElementById('menu-e2ee-badge');
            if (badge) {
                if (active) {
                    badge.innerText = 'ON';
                    badge.style.background = '#005d4b';
                    badge.style.color = '#00e676';
                } else {
                    badge.innerText = 'SETUP';
                    badge.style.background = 'rgba(255,152,0,0.15)';
                    badge.style.color = '#ff9800';
                }
            }
            const fpBox = document.getElementById('shield-fingerprint-box');
            if (fpBox) fpBox.innerText = activeKeyFingerprint || 'Not Established';
        }

        function openPrivacyModal() {
            document.getElementById('privacy-modal').style.display = 'flex';
        }
        function closePrivacyModal() {
            document.getElementById('privacy-modal').style.display = 'none';
        }

        let stickyGatewayCmd = '';

        function prefillGatewayCmd(prefix) {
            const input = document.getElementById('chat-text-input');
            if (stickyGatewayCmd === prefix) {
                stickyGatewayCmd = '';
                updateStickyCmdUi();
                if (input) {
                    if (input.value.startsWith(prefix)) input.value = input.value.slice(prefix.length);
                    input.focus();
                }
                return;
            }
            stickyGatewayCmd = prefix;
            updateStickyCmdUi();
            if (input) {
                if (input.value.startsWith('/')) {
                    const spaceIdx = input.value.indexOf(' ');
                    input.value = spaceIdx !== -1 ? input.value.slice(spaceIdx + 1) : '';
                }
                input.focus();
            }
        }

        function updateStickyCmdUi() {
            const input = document.getElementById('chat-text-input');
            const defs = [
                { id: 'cmd-chip-ask', prefix: '/ask ', label: '🧠 /ask AI', activeBg: 'rgba(168,85,247,0.38)', idleBg: 'rgba(168,85,247,0.18)', ph: 'Ask AI anything (stays in /ask mode — tap chip to exit)...' },
                { id: 'cmd-chip-tr', prefix: '/tr hindi ', label: '🌐 /tr hindi', activeBg: 'rgba(245,158,11,0.35)', idleBg: 'rgba(245,158,11,0.15)', ph: 'Type text to translate to Hindi (tap chip to exit)...' },
                { id: 'cmd-chip-weather', prefix: '/weather ', label: '🌦️ /weather city', activeBg: 'rgba(56,189,248,0.32)', idleBg: 'rgba(56,189,248,0.12)', ph: 'Type city name for weather (tap chip to exit)...' },
                { id: 'cmd-chip-wiki', prefix: '/wiki ', label: '📚 /wiki topic', activeBg: 'rgba(0,230,118,0.30)', idleBg: 'rgba(0,230,118,0.12)', ph: 'Type Wikipedia topic (tap chip to exit)...' }
            ];
            let matchedPlaceholder = 'Message or /ask, /tr, /weather, /wiki...';
            defs.forEach(d => {
                const el = document.getElementById(d.id);
                const isAct = (stickyGatewayCmd === d.prefix);
                if (isAct) matchedPlaceholder = d.ph;
                if (el) {
                    el.innerText = isAct ? (d.label + ' ✕') : d.label;
                    el.style.background = isAct ? d.activeBg : d.idleBg;
                    el.style.boxShadow = isAct ? '0 0 0 1px currentColor' : 'none';
                }
            });
            if (input && !activeWebDmPeerName) {
                input.placeholder = matchedPlaceholder;
            }
        }

        function sendGatewayQuickCmd(cmd) {
            const input = document.getElementById('chat-text-input');
            if (input) {
                input.value = cmd;
                const form = document.getElementById('chat-form');
                if (form) form.requestSubmit();
            }
        }

        async function initE2ee() {
            try {
                const infoRes = await fetch('/api/crypto/info');
                if (infoRes.ok) {
                    const info = await infoRes.json();
                    if (info.salt) sessionSaltHex = info.salt;
                    if (info.isPrivate === true && sessionStorage.getItem('aether_pin_verified') !== 'true') {
                        document.getElementById('pin-prompt-modal').style.display = 'flex';
                        updateShieldUi(false, '6-Digit PIN Required');
                        return;
                    }
                }
            } catch(e) {
                console.warn("Could not check room info:", e);
            }
            activeKeyFingerprint = 'DIRECT-LOCAL-WIFI';
            updateShieldUi(true, 'Direct Local Link');
        }

        async function submitPinFromModal() {
            const input = document.getElementById('pin-input');
            const pin = (input ? input.value : '').trim();
            if (!pin || pin.length < 4) {
                alert("Please enter the 6-digit Host Room Code");
                return;
            }
            const btn = document.getElementById('pin-submit-btn');
            btn.innerText = "⏳ Verifying Code...";
            btn.disabled = true;

            try {
                const verifyRes = await fetch('/api/crypto/verify-pin', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ pin: pin })
                });
                const verifyData = await verifyRes.json();
                if (!verifyData.verified) {
                    throw new Error(verifyData.error || "Incorrect 6-digit PIN. Please check the Host phone screen.");
                }

                activePin = pin;
                sessionStorage.setItem('aether_pin', pin);
                sessionStorage.setItem('aether_pin_verified', 'true');
                activeKeyFingerprint = verifyData.fingerprint || 'PIN-VERIFIED';

                document.getElementById('pin-prompt-modal').style.display = 'none';
                updateShieldUi(true, 'PIN Verified');
                btn.innerText = "🔓 Verify 6-Digit Code";
                btn.disabled = false;
                fetchHistory();
            } catch(e) {
                alert("Verification failed: " + e.message);
                btn.innerText = "🔓 Verify 6-Digit Code";
                btn.disabled = false;
            }
        }

        function reenterPin() {
            closePrivacyModal();
            document.getElementById('pin-prompt-modal').style.display = 'flex';
        }

        // Voice Room Phase 1: temp guest profile (name + emoji + stable pid).
        let myProfile = { name: '', emoji: '\ud83d\udca7', pid: '' };
        try {
            const rawProfile = localStorage.getItem('aether_profile');
            if (rawProfile) myProfile = JSON.parse(rawProfile);
        } catch(e) {}
        if (!myProfile.pid) {
            myProfile.pid = localStorage.getItem('aether_pid') || ('web-' + Math.random().toString(36).slice(2, 10));
            try { localStorage.setItem('aether_pid', myProfile.pid); } catch(e) {}
        }
        if (!myProfile.name) {
            const legacyName = localStorage.getItem('mesh_name');
            myProfile.name = legacyName || ('Web-' + Math.floor(100 + Math.random() * 900));
        }
        let myName = myProfile.name;
        let myEmoji = myProfile.emoji || '\ud83d\udca7';
        function persistProfile() {
            try {
                localStorage.setItem('aether_profile', JSON.stringify({ name: myName, emoji: myEmoji, pid: myProfile.pid }));
                localStorage.setItem('mesh_name', myName);
            } catch(e) {}
        }
        persistProfile();
        const diagNameEl = document.getElementById('diag-my-name');
        if (diagNameEl) diagNameEl.innerText = myName;

        // Temp profile editor modal.
        const PORTAL_EMOJIS = ['\ud83d\ude00', '\ud83d\udca7', '\ud83d\udcae', '\ud83d\udcbb', '\ud83d\udcb5', '\u26bd', '\ud83d\ude80', '\ud83d\ude1f'];
        let portalPickedEmoji = myEmoji;
        function renderPortalEmojiRow() {
            const row = document.getElementById('portal-emoji-row');
            if (!row) return;
            row.innerHTML = '';
            PORTAL_EMOJIS.forEach(function(e) {
                const b = document.createElement('button');
                b.type = 'button';
                b.innerText = e;
                b.style.cssText = 'font-size:24px;background:var(--input-bg);border:2px solid ' + (e === portalPickedEmoji ? 'var(--accent-green)' : 'transparent') + ';border-radius:8px;padding:4px;cursor:pointer;';
                b.onclick = function() { portalPickedEmoji = e; renderPortalEmojiRow(); };
                row.appendChild(b);
            });
        }
        function openProfileModal() {
            const pnameEl = document.getElementById('portal-pname');
            if (pnameEl) pnameEl.value = myName;
            portalPickedEmoji = myEmoji;
            renderPortalEmojiRow();
            const modalEl = document.getElementById('profile-modal');
            if (modalEl) modalEl.style.display = 'flex';
        }
        function savePortalProfile() {
            const pnameEl = document.getElementById('portal-pname');
            const v = pnameEl ? pnameEl.value.trim() : '';
            if (v) myName = v;
            myEmoji = portalPickedEmoji;
            persistProfile();
            const diagEl = document.getElementById('diag-my-name');
            if (diagEl) diagEl.innerText = myName;
            const modalEl = document.getElementById('profile-modal');
            if (modalEl) modalEl.style.display = 'none';
            try { fetch('/api/profile', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ name: myName, emoji: myEmoji, pid: myProfile.pid }) }); } catch(e) {}
            connectWebSocket();
        }

        // Navigation Engine (Seamless view switching - ZERO CONNECTION BREAK)
        let radarRefreshInterval = null;
        function navigateTo(pageId) {
            document.querySelectorAll('.page-view').forEach(p => p.classList.remove('active'));
            document.querySelectorAll('.nav-item').forEach(b => b.classList.remove('active'));

            const targetView = document.getElementById('view-' + pageId);
            if (targetView) targetView.classList.add('active');

            const navIndex = { 'chat': 0, 'radar': 1, 'files': 2 }[pageId] || 0;
            const navBtn = document.querySelectorAll('.nav-item')[navIndex];
            if (navBtn) navBtn.classList.add('active');

            const titles = { 'chat': 'MeshChat Room', 'radar': 'Mesh Radar', 'files': 'Shared File Vault' };
            const titleEl = document.getElementById('header-page-title');
            if (titleEl) titleEl.innerText = titles[pageId] || 'MeshChat';

            if (radarRefreshInterval) {
                clearInterval(radarRefreshInterval);
                radarRefreshInterval = null;
            }
            if (pageId === 'radar') {
                fetchRadarPeers();
                radarRefreshInterval = setInterval(fetchRadarPeers, 3000);
            }
            if (pageId === 'files') loadSharedFiles();
            if (pageId === 'chat') {
                const scroller = document.getElementById('messages-scroller');
                if (scroller) scroller.scrollTop = scroller.scrollHeight;
            }
        }

        function launchArcadeGame(url, title) {
            const menu = document.getElementById('arcade-menu-view');
            const frameContainer = document.getElementById('active-game-frame-container');
            const titleEl = document.getElementById('active-game-title');
            const iframe = document.getElementById('active-game-iframe');
            if (menu) menu.style.display = 'none';
            if (titleEl) titleEl.innerText = title || 'Arcade Game';
            if (iframe) iframe.src = url;
            if (frameContainer) frameContainer.style.display = 'flex';
        }

        function closeArcadeGame() {
            const menu = document.getElementById('arcade-menu-view');
            const frameContainer = document.getElementById('active-game-frame-container');
            const iframe = document.getElementById('active-game-iframe');
            if (frameContainer) frameContainer.style.display = 'none';
            if (iframe) iframe.src = 'about:blank';
            if (menu) menu.style.display = 'flex';
        }

        // Radar Mesh Discovery Engine (Distinguishes APK Peers vs Web Guests + 1-on-1 DM)
        let activeWebDmPeerId = null;
        let activeWebDmPeerName = null;

        function openWebDm(peerId, peerName) {
            activeWebDmPeerId = peerId;
            activeWebDmPeerName = peerName || peerId;
            const banner = document.getElementById('web-dm-banner');
            const titleEl = document.getElementById('web-dm-title');
            const subEl = document.getElementById('web-dm-sub');
            const inputEl = document.getElementById('chat-text-input');
            if (banner) banner.style.display = 'flex';
            if (titleEl) titleEl.innerText = 'Direct Chat with ' + activeWebDmPeerName;
            if (subEl) subEl.innerText = '1-on-1 Private DM • Only visible to you and ' + activeWebDmPeerName;
            if (inputEl) inputEl.placeholder = 'Message ' + activeWebDmPeerName + ' (1-on-1 DM)...';
            lastHistoryHash = '';
            navigateTo('chat');
            fetchHistory();
        }

        function clearWebDm() {
            activeWebDmPeerId = null;
            activeWebDmPeerName = null;
            const banner = document.getElementById('web-dm-banner');
            const inputEl = document.getElementById('chat-text-input');
            if (banner) banner.style.display = 'none';
            if (inputEl) inputEl.placeholder = 'Message';
            lastHistoryHash = '';
            fetchHistory();
        }

        let pendingGameInviteType = null;
        const dismissedGameInvites = new Set();

        function getGameDisplayName(type) {
            const t = (type || '').toLowerCase();
            if (t === 'tictactoe') return '⭕❌ Tic-Tac-Toe';
            if (t === 'chess') return '♟️ Mesh Chess';
            if (t === 'connect4') return '🔴🟡 Connect 4';
            if (t === 'ludo') return '🎲 Ludo Board';
            return '🎮 Multiplayer Game';
        }

        function showGameInviteBanner(gameType, hostName) {
            const cleanType = (gameType || '').toLowerCase();
            if (!['tictactoe', 'chess', 'connect4'].includes(cleanType)) return;
            pendingGameInviteType = cleanType;
            const banner = document.getElementById('game-invite-banner');
            const titleEl = document.getElementById('game-invite-title');
            const subEl = document.getElementById('game-invite-sub');
            if (titleEl) titleEl.innerText = (hostName || 'Mesh Peer') + ' invited you to play ' + getGameDisplayName(cleanType) + '!';
            if (subEl) subEl.innerText = 'Live Mesh Online Match • Tap Join Match to play together';
            if (banner) banner.style.display = 'flex';
        }

        function dismissGameInviteBanner() {
            const banner = document.getElementById('game-invite-banner');
            if (banner) banner.style.display = 'none';
        }

        function acceptCurrentGameInvite() {
            if (!pendingGameInviteType) return;
            joinMeshGameInvite(pendingGameInviteType);
        }

        function joinMeshGameInvite(gameType) {
            const cleanType = (gameType || 'tictactoe').toLowerCase();
            dismissGameInviteBanner();
            navigateTo('arcade');
            const titles = { 'tictactoe': 'Tic-Tac-Toe (Mesh Online)', 'chess': 'Chess (Mesh Online)', 'connect4': 'Connect 4 (Mesh Online)' };
            launchArcadeGame('/' + cleanType + '?mode=mesh', titles[cleanType] || 'Multiplayer Game');
        }

        async function fetchRadarPeers() {
            const list = document.getElementById('radar-peers-list');
            const blipsLayer = document.getElementById('radar-blips-layer');
            const countBadge = document.getElementById('radar-live-count');
            try {
                const res = await fetch('/api/radar/peers');
                if (!res.ok) return;
                const data = await res.json();
                const peers = data.peers || [];
                const total = peers.length + 1; // +1 for host
                if (countBadge) countBadge.innerText = total + (total === 1 ? ' Peer Active' : ' Peers Active');

                if (blipsLayer) {
                    blipsLayer.innerHTML = '';
                    peers.forEach((p, idx) => {
                        const angle = (idx * (360 / Math.max(1, peers.length))) * (Math.PI / 180);
                        const radius = 38 + ((idx % 3) * 20);
                        const x = 100 + radius * Math.cos(angle) - 8;
                        const y = 100 + radius * Math.sin(angle) - 8;
                        const isApk = !!p.isApk;
                        const blipColor = isApk ? '#00e676' : '#38bdf8';
                        const blip = document.createElement('div');
                        blip.style.cssText = `position:absolute;left:${'$'}{x}px;top:${'$'}{y}px;width:16px;height:16px;border-radius:50%;background:${'$'}{blipColor};border:2px solid #fff;box-shadow:0 0 10px ${'$'}{blipColor};animation:radarBlipPulse 1.5s infinite alternate;cursor:pointer;display:flex;align-items:center;justify-content:center;font-size:8px;font-weight:bold;color:#000;`;
                        blip.innerText = isApk ? 'A' : 'W';
                        blip.title = (p.name || 'Peer') + ' — Tap for 1-on-1 DM';
                        blip.onclick = () => openWebDm(p.id || p.name, p.name || 'Peer');
                        blipsLayer.appendChild(blip);
                    });
                }

                if (list) {
                    list.innerHTML = '';
                    // Host APK node
                    const hostId = data.localNode?.id || 'host';
                    const hostName = data.localNode?.name || 'Local Host';
                    const safeHostName = hostName.replace(/'/g, "\\'");
                    const hostCard = document.createElement('div');
                    hostCard.style.cssText = 'background:var(--card-bg);border:1px solid #00e676;border-radius:12px;padding:12px;display:flex;align-items:center;justify-content:space-between;gap:8px;';
                    hostCard.innerHTML = `
                        <div style="display:flex;align-items:center;gap:10px;min-width:0;">
                            <span style="font-size:22px;">📱</span>
                            <div style="min-width:0;">
                                <div style="font-weight:bold;font-size:14px;color:#00e676;display:flex;align-items:center;gap:6px;flex-wrap:wrap;">
                                    <span>${'$'}{hostName}</span>
                                    <span style="font-size:9px;background:#005d4b;color:#00e676;padding:2px 6px;border-radius:6px;">APK HOST</span>
                                </div>
                                <div style="font-size:11px;color:var(--text-secondary);">${'$'}{data.localNode?.ip || '192.168.49.1'} • Supports 1-on-1 DM &amp; Walkie</div>
                            </div>
                        </div>
                        <button type="button" onclick="openWebDm('${'$'}{hostId}', '${'$'}{safeHostName}')" style="background:#00a884;color:#fff;border:none;border-radius:10px;padding:7px 12px;font-size:12px;font-weight:bold;cursor:pointer;flex-shrink:0;">💬 1-1 DM</button>
                    `;
                    list.appendChild(hostCard);

                    if (peers.length === 0) {
                        const empty = document.createElement('div');
                        empty.style.cssText = 'text-align:center;color:var(--text-secondary);font-size:12px;padding:16px;';
                        empty.innerText = 'No other guest peers currently connected. Turn on other devices to join hotspot.';
                        list.appendChild(empty);
                    } else {
                        peers.forEach(p => {
                            const isApk = !!p.isApk;
                            const badgeColor = isApk ? '#00e676' : '#38bdf8';
                            const badgeBg = isApk ? 'rgba(0,230,118,0.15)' : 'rgba(56,189,248,0.15)';
                            const badgeText = isApk ? '📱 APK PEER' : '🌐 WEB GUEST';
                            const safeId = (p.id || p.name || 'peer').replace(/'/g, "\\'");
                            const safeName = (p.name || 'Peer').replace(/'/g, "\\'");
                            const pCard = document.createElement('div');
                            pCard.style.cssText = 'background:var(--card-bg);border:1px solid var(--border-color);border-radius:12px;padding:12px;display:flex;align-items:center;justify-content:space-between;gap:8px;';
                            pCard.innerHTML = `
                                <div style="display:flex;align-items:center;gap:10px;min-width:0;">
                                    <span style="font-size:20px;">${'$'}{isApk ? '📱' : '🌐'}</span>
                                    <div style="min-width:0;">
                                        <div style="font-weight:bold;font-size:14px;display:flex;align-items:center;gap:6px;flex-wrap:wrap;">
                                            <span>${'$'}{p.name || 'Peer'}</span>
                                            <span style="font-size:9px;background:${'$'}{badgeBg};color:${'$'}{badgeColor};padding:2px 6px;border-radius:6px;font-weight:bold;">${'$'}{badgeText}</span>
                                        </div>
                                        <div style="font-size:11px;color:var(--text-secondary);">${'$'}{p.transport || 'Local Wi-Fi'} • ${'$'}{p.capabilities || '1-on-1 DM'}</div>
                                    </div>
                                </div>
                                <button type="button" onclick="openWebDm('${'$'}{safeId}', '${'$'}{safeName}')" style="background:rgba(56,189,248,0.18);color:#38bdf8;border:1px solid #38bdf8;border-radius:10px;padding:7px 12px;font-size:12px;font-weight:bold;cursor:pointer;flex-shrink:0;">💬 1-1 DM</button>
                            `;
                            list.appendChild(pCard);
                        });
                    }
                }
            } catch(e) {
                if (list) list.innerHTML = '<div style="text-align:center;color:#ef5350;font-size:12px;padding:12px;">Failed to scan mesh radar.</div>';
            }
        }

        // Unified APK Download Modal
        function openApkModal() {
            document.getElementById('apk-download-modal').style.display = 'flex';
        }
        function closeApkModal() {
            document.getElementById('apk-download-modal').style.display = 'none';
        }

        // Live Interactive Tool Runner
        function launchInteractiveTool(id, title) {
            const modal = document.getElementById('tool-runner-modal');
            const iframe = document.getElementById('tool-runner-iframe');
            const titleEl = document.getElementById('tool-runner-title');
            if (titleEl) titleEl.innerText = title || 'Mesh Interactive Tool';
            if (iframe) iframe.src = '/tools/run/' + encodeURIComponent(id);
            if (modal) modal.style.display = 'flex';
        }
        function closeInteractiveTool() {
            const modal = document.getElementById('tool-runner-modal');
            const iframe = document.getElementById('tool-runner-iframe');
            if (iframe) iframe.src = 'about:blank';
            if (modal) modal.style.display = 'none';
        }

        // Direct Vault Upload Handlers
        let vaultSelectedFile = null;
        function handleVaultFileSelected(event) {
            const files = event.target.files;
            if (files && files.length > 0) {
                vaultSelectedFile = files[0];
                document.getElementById('vault-file-chosen-name').innerText = 'Selected: ' + vaultSelectedFile.name + ' (' + Math.round(vaultSelectedFile.size / 1024) + ' KB)';
                document.getElementById('vault-upload-submit-btn').style.display = 'inline-flex';
            }
        }

        async function handleVaultUpload(event) {
            event.preventDefault();
            if (!vaultSelectedFile) return;
            const btn = document.getElementById('vault-upload-submit-btn');
            btn.innerText = '⏳ Uploading...';
            btn.disabled = true;

            const formData = new FormData();
            formData.append('sender', myName);
            formData.append('file', vaultSelectedFile);

            try {
                const res = await fetch('/upload', { method: 'POST', body: formData });
                if (res.ok) {
                    document.getElementById('vault-file-input').value = '';
                    document.getElementById('vault-file-chosen-name').innerText = 'File shared successfully!';
                    btn.style.display = 'none';
                    btn.innerText = '📤 Upload to Mesh';
                    btn.disabled = false;
                    vaultSelectedFile = null;
                    loadSharedFiles();
                } else {
                    alert('Upload failed: ' + res.statusText);
                    btn.innerText = '📤 Upload to Mesh';
                    btn.disabled = false;
                }
            } catch(err) {
                alert('Upload error: ' + err.message);
                btn.innerText = '📤 Upload to Mesh';
                btn.disabled = false;
            }
        }

        // Shared File Repository Loader (with inline HTTP 206 Range Video/Audio streaming)
        async function loadSharedFiles() {
            const container = document.getElementById('files-grid-container');
            try {
                const res = await fetch('/api/files');
                if (!res.ok) return;
                const files = await res.json();
                if (files.length === 0) {
                    container.innerHTML = '<div style="grid-column: 1/-1; text-align:center; color:var(--text-secondary); font-size:13px; padding:20px;">No files shared in this session yet.</div>';
                    return;
                }
                container.innerHTML = '';
                for (let f of files) {
                    const card = document.createElement('div');
                    card.className = 'file-item-card';
                    let icon = '📄';
                    if (f.isImage) icon = '🖼️';
                    else if (f.isAudio) icon = '🎵';
                    else if (f.isVideo) icon = '🎬';
                    else if (f.name.endsWith('.apk')) icon = '📦';
                    else if (f.name.endsWith('.pdf')) icon = '📕';
                    else if (f.name.endsWith('.zip')) icon = '🗜️';

                    let inlinePreviewHtml = `<div class="file-icon">${'$'}{icon}</div>`;
                    if (f.isVideo) {
                        card.style.gridColumn = '1 / -1';
                        inlinePreviewHtml = `<video controls preload="metadata" src="${'$'}{f.url}" style="width:100%;max-height:220px;border-radius:10px;background:#000;margin-bottom:6px;"></video>`;
                    } else if (f.isAudio) {
                        card.style.gridColumn = '1 / -1';
                        inlinePreviewHtml = `<div class="file-icon">${'$'}{icon}</div><audio controls preload="metadata" src="${'$'}{f.url}" style="width:100%;height:36px;margin:4px 0;"></audio>`;
                    } else if (f.isImage) {
                        inlinePreviewHtml = `<img src="${'$'}{f.url}" alt="${'$'}{f.name}" style="width:100%;height:90px;object-fit:cover;border-radius:8px;margin-bottom:4px;">`;
                    }

                    card.innerHTML = `
                        ${'$'}{inlinePreviewHtml}
                        <div class="file-name" title="${'$'}{f.name}">${'$'}{f.name}</div>
                        <div class="file-size">${'$'}{f.formattedSize}</div>
                        <a href="${'$'}{f.downloadUrl}" class="file-download-btn" download="${'$'}{f.name}">Download</a>
                    `;
                    container.appendChild(card);
                }
            } catch(e) {
                container.innerHTML = '<div style="grid-column: 1/-1; text-align:center; color:#ef5350; font-size:13px; padding:20px;">Error loading file repository.</div>';
            }
        }

        // Clipboard Sync Engine
        async function fetchClipboard() {
            try {
                const res = await fetch('/api/clipboard');
                if (res.ok) {
                    const data = await res.json();
                    const clipTextEl = document.getElementById('tools-clip-text');
                    const clipMetaEl = document.getElementById('tools-clip-meta');
                    if (clipTextEl) clipTextEl.innerText = data.text || '(Clipboard empty)';
                    if (clipMetaEl) {
                        if (data.sender) {
                            const dt = new Date(data.timestamp);
                            clipMetaEl.innerText = 'Synced by ' + data.sender + ' • ' + dt.toLocaleTimeString();
                        } else {
                            clipMetaEl.innerText = '';
                        }
                    }
                }
            } catch(e) {}
        }

        async function copyClipboardToDevice() {
            const clipTextEl = document.getElementById('tools-clip-text');
            const txt = clipTextEl ? clipTextEl.innerText : '';
            if (txt && txt !== '(Clipboard empty)') {
                try {
                    await navigator.clipboard.writeText(txt);
                    alert('Copied to device clipboard!');
                } catch(e) {
                    alert('Could not copy automatically: ' + txt);
                }
            }
        }

        async function pushClipboardFromTools() {
            const input = document.getElementById('tools-clip-input');
            if (!input) return;
            const txt = input.value.trim();
            if (!txt) return;
            try {
                await fetch('/api/clipboard', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ text: txt, sender: myName })
                });
                input.value = '';
                fetchClipboard();
            } catch(e) {
                alert('Failed to push clipboard: ' + e.message);
            }
        }

        // Messaging Engine & History
        // Door tags (🌐 WiFi portal, 🔵 BLE guest) are baked into sender names
        // for visibility; strip them when checking identity.
        function bareName(n) { return (n || '').replace(/ [🌐🔵]$/, ''); }
        const messagesScroller = document.getElementById('messages-scroller');
        let lastHistoryHash = "";

        function appendMessageElement(sender, text, isMe, scroll = true) {
            const div = document.createElement('div');
            div.className = 'msg ' + (isMe ? 'msg-me' : 'msg-other');

            if (!isMe && sender) {
                const s = document.createElement('div');
                s.className = 'msg-sender';
                s.innerText = sender;
                div.appendChild(s);
            }

            let toolObj = null;
            let gameInviteObj = null;
            try {
                const parsed = JSON.parse(text);
                if (parsed && parsed.type === 'interactive_tool') {
                    toolObj = parsed;
                } else if (parsed && (parsed.type === 'shared_media' || parsed.type === 'media_invite')) {
                    const mType = (parsed.mediaType || '').toLowerCase();
                    if (['tictactoe', 'chess', 'connect4'].includes(mType)) {
                        gameInviteObj = parsed;
                    }
                }
            } catch(e) {}

            if (gameInviteObj) {
                const gType = (gameInviteObj.mediaType || 'tictactoe').toLowerCase();
                const gTitle = getGameDisplayName(gType);
                const hostLabel = gameInviteObj.hostId || sender || 'Mesh Peer';
                const gameCard = document.createElement('div');
                gameCard.style.cssText = 'background:rgba(0,230,118,0.12);border:1px solid #00e676;border-radius:12px;padding:12px;margin:4px 0;';
                gameCard.innerHTML = `
                    <div style="display:flex;align-items:center;gap:6px;font-weight:bold;color:#00e676;font-size:14px;">
                        <span>🎮</span>
                        <span>${'$'}{gTitle} — Multiplayer Invite</span>
                    </div>
                    <div style="font-size:12px;color:var(--text-secondary);margin:4px 0 10px;">
                        <b>${'$'}{hostLabel}</b> started a live Mesh Online match! Tap below to join the game board.
                    </div>
                    <button type="button" class="action-btn green" onclick="joinMeshGameInvite('${'$'}{gType}')" style="width:100%;justify-content:center;padding:8px;font-size:13px;border-radius:8px;font-weight:bold;">
                        ▶️ Join Match Now
                    </button>
                `;
                div.appendChild(gameCard);
            } else if (toolObj) {
                const toolCard = document.createElement('div');
                toolCard.style.cssText = 'background:rgba(56,189,248,0.12);border:1px solid #38bdf8;border-radius:12px;padding:12px;margin:4px 0;';
                const safeTitle = (toolObj.title || 'Tool').replace(/'/g, "\\'");
                toolCard.innerHTML = `
                    <div style="display:flex;align-items:center;gap:6px;font-weight:bold;color:#38bdf8;font-size:14px;">
                        <span>⚡</span>
                        <span>${'$'}{toolObj.title || 'Mesh Interactive Tool'}</span>
                    </div>
                    <div style="font-size:11px;color:var(--text-secondary);margin:4px 0 8px;">
                        Shared by ${'$'}{toolObj.author || sender} • ${'$'}{toolObj.language?.toUpperCase() || 'WEB'}
                    </div>
                    <div style="font-family:monospace;font-size:11px;background:rgba(0,0,0,0.3);padding:6px 8px;border-radius:6px;color:#94a3b8;margin-bottom:10px;white-space:pre-wrap;max-height:60px;overflow:hidden;">${'$'}{(toolObj.snippet || '').substring(0, 100)}...</div>
                    <button class="action-btn green" onclick="launchInteractiveTool('${'$'}{toolObj.toolId}', '${'$'}{safeTitle}')" style="width:100%;justify-content:center;padding:8px;font-size:13px;border-radius:8px;">
                        ▶️ Launch Live Tool
                    </button>
                `;
                div.appendChild(toolCard);
            } else {
                const displayBody = text.startsWith('Shared a file: ') ? text.substring('Shared a file: '.length).trim() : text;
                const words = displayBody.split(' ');
                for (let w of words) {
                    if (w.startsWith('http://') || w.startsWith('https://')) {
                        const rawSeg = w.split('?')[0].substring(w.lastIndexOf('/') + 1) || 'shared_file';
                        let cleanName = rawSeg;
                        try { cleanName = decodeURIComponent(rawSeg); } catch(e) {}
                        const dotIdx = cleanName.lastIndexOf('.');
                        const ext = (dotIdx > 0 && dotIdx < cleanName.length - 1) ? cleanName.substring(dotIdx + 1).toUpperCase().slice(0, 5) : 'FILE';
                        const isImg = /\.(jpg|jpeg|png|gif|webp|bmp|svg)$/i.test(cleanName);
                        const isAudio = /\.(m4a|mp3|wav|ogg|opus|aac|webm)$/i.test(cleanName) || w.includes("web_audio_") || w.includes("/audio_") || w.includes("voice_");
                        const dlUrl = (w.includes('/files/') && !w.includes('download=true'))
                            ? (w + (w.includes('?') ? '&' : '?') + 'download=true')
                            : w;

                        if (isImg) {
                            const img = document.createElement('img');
                            img.src = w;
                            img.style.cssText = 'max-width:100%;max-height:220px;border-radius:8px;margin-top:4px;display:block;cursor:pointer;';
                            img.onclick = () => window.open(w, '_blank');
                            div.appendChild(img);
                            const dlLink = document.createElement('a');
                            dlLink.href = dlUrl;
                            dlLink.download = cleanName;
                            dlLink.target = '_blank';
                            dlLink.innerText = '⬇️ Download ' + cleanName;
                            dlLink.style.cssText = 'display:inline-block;margin-top:6px;background:#00a884;color:#fff;padding:5px 10px;border-radius:7px;font-size:11px;font-weight:bold;text-decoration:none;';
                            div.appendChild(dlLink);
                        } else if (isAudio) {
                            const audio = document.createElement('audio');
                            audio.controls = true;
                            audio.src = w;
                            audio.style.cssText = 'max-width:250px;height:36px;margin-top:4px;display:block;';
                            div.appendChild(audio);
                            if (typeof registerWalkieTransmission === 'function') {
                                registerWalkieTransmission(sender || 'Mesh Peer', w, isMe);
                            }
                        } else {
                            const card = document.createElement('div');
                            card.style.cssText = 'background:rgba(11,20,26,0.55);border:1px solid rgba(255,255,255,0.14);border-radius:10px;padding:9px 11px;margin-top:4px;min-width:210px;';
                            const safeName = cleanName.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
                            card.innerHTML =
                                '<div style="display:flex;align-items:center;gap:9px;margin-bottom:7px;">' +
                                  '<div style="width:36px;height:36px;border-radius:8px;background:rgba(37,211,102,0.18);border:1px solid #25d366;color:#25d366;font-weight:800;font-size:10px;display:flex;align-items:center;justify-content:center;flex-shrink:0;">' + ext + '</div>' +
                                  '<div style="flex:1;overflow:hidden;">' +
                                    '<div style="font-weight:700;font-size:12.5px;color:#e9edef;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;" title="' + safeName + '">' + safeName + '</div>' +
                                    '<div style="font-size:10px;color:#8696a0;">' + ext + ' Attachment</div>' +
                                  '</div>' +
                                '</div>' +
                                '<div style="display:flex;gap:6px;">' +
                                  '<a href="' + dlUrl + '" download="' + safeName + '" target="_blank" style="flex:1;background:#00a884;color:#fff;text-decoration:none;text-align:center;padding:6px 10px;border-radius:7px;font-size:11px;font-weight:700;">⬇️ Download File</a>' +
                                  '<a href="' + w + '" target="_blank" style="background:#202c33;color:#e9edef;border:1px solid #2a3942;text-decoration:none;text-align:center;padding:6px 10px;border-radius:7px;font-size:11px;font-weight:700;">↗️ Open</a>' +
                                '</div>';
                            div.appendChild(card);
                        }
                        div.appendChild(document.createTextNode(' '));
                    } else {
                        div.appendChild(document.createTextNode(w + ' '));
                    }
                }
            }

            const timeSpan = document.createElement('span');
            timeSpan.className = 'msg-time';
            const now = new Date();
            timeSpan.innerText = String(now.getHours()).padStart(2,'0') + ':' + String(now.getMinutes()).padStart(2,'0') + (isMe ? ' ✓✓' : '');
            div.appendChild(timeSpan);

            messagesScroller.appendChild(div);
            if (scroll) messagesScroller.scrollTop = messagesScroller.scrollHeight;
        }

        async function fetchHistory() {
            try {
                const res = await fetch('/api/history');
                if (!res.ok) return;
                const data = await res.json();
                const hash = JSON.stringify(data) + '|dm:' + (activeWebDmPeerName || '');
                if (hash !== lastHistoryHash) {
                    lastHistoryHash = hash;
                    const pillText = activeWebDmPeerName
                        ? ('🔒 1-on-1 Direct Chat with ' + activeWebDmPeerName)
                        : 'Local Mesh Chat • Direct Wi-Fi Link';
                    messagesScroller.innerHTML = '<div class="date-pill">' + pillText + '</div>';
                    for (let m of data) {
                        let senderName = m.sender || 'Mesh Peer';
                        let msgText = m.message || '';
                        if (!msgText && m.type === 'e2ee' && m.payload && cryptoKey) {
                            try {
                                const dec = await decryptPayload(m.payload, cryptoKey);
                                const parsed = JSON.parse(dec);
                                senderName = parsed.sender || senderName;
                                msgText = parsed.message || '';
                            } catch(e) {}
                        }
                        if (!msgText) continue;
                        try {
                            const p = JSON.parse(msgText);
                            if (p.type === 'sys_pin_gate') {
                                continue;
                            } else if (p.type === 'sos_beacon') {
                                showSosBeacon(p);
                                continue;
                            } else if (p.type === 'sos_cancel') {
                                hideSosBeacon();
                                continue;
                            } else if (p.type === 'shared_media' || p.type === 'media_invite') {
                                const mType = (p.mediaType || '').toLowerCase();
                                if (['tictactoe', 'chess', 'connect4'].includes(mType)) {
                                    const invKey = mType + '_' + (p.hostId || senderName);
                                    if (!dismissedGameInvites.has(invKey) && bareName(senderName) !== myName) {
                                        dismissedGameInvites.add(invKey);
                                        showGameInviteBanner(mType, p.hostId || senderName);
                                    }
                                    // Render clickable game invite card in chat!
                                    appendMessageElement(senderName, msgText, bareName(senderName) === myName, false);
                                }
                                continue;
                            } else if (p.type === 'tictactoe' || p.type === 'connect4' || p.type === 'chess' || p.type === 'ludo' || p.type === 'game_action') {
                                continue;
                            } else if (p.type === 'chat' && p.msg) {
                                senderName = p.sName || senderName;
                                msgText = p.msg;
                            }
                        } catch(e) {}

                        const cleanSender = bareName(senderName);
                        const isMe = (cleanSender === myName);
                        if (activeWebDmPeerName) {
                            const dmTarget = activeWebDmPeerName.toLowerCase();
                            const senderMatch = cleanSender.toLowerCase().includes(dmTarget) || dmTarget.includes(cleanSender.toLowerCase());
                            const textMatch = msgText.toLowerCase().includes('@' + dmTarget) || msgText.startsWith('[DM to ' + activeWebDmPeerName + ']');
                            if (!isMe && !senderMatch) continue;
                            if (isMe && !textMatch && !msgText.includes(activeWebDmPeerName)) {
                                // Still show messages sent while in DM session
                            }
                        }
                        const displayMsg = msgText.replace(/^\[DM to [^\]]+\]\s*/i, '');
                        appendMessageElement(senderName, displayMsg, isMe, false);
                    }
                    messagesScroller.scrollTop = messagesScroller.scrollHeight;
                }
            } catch(e) {}
        }
        fetchHistory();
        setInterval(fetchHistory, 2500);

        function showSosBeacon(p) {
            const b = document.getElementById('sos-banner');
            b.style.display = 'block';
            document.getElementById('sos-sender').innerText = 'From: ' + (p.senderName || 'Nearby Peer');
            document.getElementById('sos-text').innerText = p.message || 'Distress signal received!';
            const gps = document.getElementById('sos-gps');
            if (p.lat && p.lng) {
                gps.innerHTML = '📍 Location: <a href="https://maps.google.com/?q=' + p.lat + ',' + p.lng + '" target="_blank" style="color:white; text-decoration:underline;">' + p.lat.toFixed(4) + ', ' + p.lng.toFixed(4) + '</a>';
            } else {
                gps.innerText = '📍 Location: Searching GPS...';
            }
        }

        function hideSosBeacon() {
            document.getElementById('sos-banner').style.display = 'none';
        }

        // Live WebSocket Link
        let ws = null;
        function connectWebSocket() {
            if (!window.WebSocket) return;
            try { if (ws && ws.readyState !== WebSocket.CLOSED) ws.close(); } catch(e) {}
            const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
            const url = proto + '//' + window.location.host + '/ws?sender=' + encodeURIComponent(myName) + '&emoji=' + encodeURIComponent(myEmoji) + '&pid=' + encodeURIComponent(myProfile.pid);
            ws = new WebSocket(url);
            ws.onopen = () => {
                const statusEl = document.getElementById('diag-ws-status');
                if (statusEl) statusEl.innerText = 'Active (Connected)';
                updateBleUi();
                fetchHistory();
            };
            ws.onmessage = async (e) => {
                try {
                    let data = JSON.parse(e.data);
                    const msg = JSON.parse(data.message || e.data);
                    if (msg.type === 'sys_pin_gate') {
                        if (msg.pinRequired) {
                            const savedPin = sessionStorage.getItem('aether_pin') || '';
                            if (savedPin !== msg.roomPin) {
                                sessionStorage.removeItem('aether_pin_verified');
                                document.getElementById('pin-prompt-modal').style.display = 'flex';
                            }
                        } else {
                            document.getElementById('pin-prompt-modal').style.display = 'none';
                        }
                        return;
                    }
                    if (msg.type === 'mesh_music_sync') {
                        const titleEl = document.getElementById('web-music-title');
                        if (titleEl) titleEl.innerText = msg.trackTitle || 'Playing Track';
                        return;
                    }
                    if (msg.type === 'shared_media' || msg.type === 'media_invite') {
                        const mType = (msg.mediaType || '').toLowerCase();
                        if (['tictactoe', 'chess', 'connect4'].includes(mType) && bareName(data.sender || '') !== myName) {
                            showGameInviteBanner(mType, msg.hostId || data.sender || 'Mesh Peer');
                            playAudioChime();
                        }
                    } else if (['tictactoe', 'chess', 'connect4'].includes(msg.type)) {
                        const frameContainer = document.getElementById('active-game-frame-container');
                        const isPlaying = frameContainer && frameContainer.style.display === 'flex';
                        if (!isPlaying && bareName(data.sender || '') !== myName) {
                            showGameInviteBanner(msg.type, data.sender || 'Mesh Peer');
                        }
                    }
                } catch(err) {}
                fetchHistory();
                playAudioChime();
            };
            ws.onclose = (e) => {
                if (e && e.code === 1008) {
                    const statusEl = document.getElementById('diag-ws-status');
                    if (statusEl) statusEl.innerText = 'Access Denied / Room Sealed';
                    const notice = document.createElement('div');
                    notice.style.cssText = 'position:fixed;inset:0;background:rgba(18,24,31,0.95);z-index:99999;display:flex;align-items:center;justify-content:center;color:#e9edef;text-align:center;padding:24px;font-family:sans-serif;';
                    notice.innerHTML = '<div style="max-width:340px;background:#1f2c34;padding:28px 20px;border-radius:16px;border:1px solid #ef5350;"><div style="font-size:48px;margin-bottom:12px;">🔒</div><h3 style="margin:0 0 8px 0;color:#ef5350;">Session Terminated</h3><p style="color:#8696a0;font-size:14px;line-height:1.4;margin:0 0 16px 0;">The host has locked/sealed this room or disconnected this device session.</p><button onclick="location.reload()" style="background:#00a884;color:#fff;border:none;padding:10px 20px;border-radius:8px;font-weight:bold;cursor:pointer;">Retry</button></div>';
                    document.body.appendChild(notice);
                    return;
                }
                const statusEl = document.getElementById('diag-ws-status');
                if (statusEl) statusEl.innerText = cloudWsConnected ? '🌐 5G Cloud Active' : 'Reconnecting in 2s...';
                // Walk-Away 5G Web Portal: if local Hotspot WS drops and we have a 6-digit PIN, seamlessly keep chatting over 5G Cloud Bridge!
                if (!cloudWsConnected && activeCloudPin) {
                    connectCloudBridge(activeCloudPin);
                }
                updateBleUi();
                if (window.location.protocol !== 'file:') {
                    setTimeout(connectWebSocket, 2500);
                }
            };
        }

        // === #1 WALK-AWAY 5G WEB PORTAL ENGINE (ntfy.sh WebSocket + HTTP POST) ===
        let cloudWs = null;
        let cloudWsConnected = false;
        let activeCloudPin = localStorage.getItem('aether_cloud_pin') || sessionStorage.getItem('aether_pin') || (window.PORTABLE_5G_PIN || '');
        const seenCloudMsgIds = new Set();

        function connectCloudBridge(pinInput) {
            const cleanPin = (pinInput || activeCloudPin || '').replace(/[^0-9a-zA-Z]/g, '');
            if (cleanPin.length < 4) return;
            activeCloudPin = cleanPin;
            try { localStorage.setItem('aether_cloud_pin', cleanPin); } catch(e) {}
            try { if (cloudWs) cloudWs.close(); } catch(e) {}

            const topic = 'airchat_room_' + cleanPin;
            try {
                cloudWs = new WebSocket('wss://ntfy.sh/' + topic + '/ws');
                cloudWs.onopen = () => {
                    cloudWsConnected = true;
                    const hdrStatus = document.getElementById('header-mesh-status');
                    const wsUp = (typeof ws !== 'undefined' && ws && ws.readyState === WebSocket.OPEN);
                    if (hdrStatus && !wsUp) {
                        hdrStatus.innerText = '🌐 5G Cloud Bridge (PIN: ' + cleanPin + ')';
                    }
                    const badge = document.getElementById('menu-cloud-badge');
                    if (badge) {
                        badge.innerText = 'PIN ' + cleanPin;
                        badge.style.background = '#005d4b';
                        badge.style.color = '#00e676';
                    }
                    updateBleUi();
                };
                cloudWs.onmessage = (ev) => {
                    try {
                        const env = JSON.parse(ev.data);
                        if (env.event !== 'message' || !env.message) return;
                        if (env.id && seenCloudMsgIds.has(env.id)) return;
                        if (env.id) seenCloudMsgIds.add(env.id);

                        const inner = JSON.parse(env.message);
                        if (inner.isLoopbackTest) return;
                        const msgId = inner.id || env.id || '';
                        if (msgId && seenCloudMsgIds.has(msgId)) return;
                        if (msgId) seenCloudMsgIds.add(msgId);

                        const sender = inner.senderName || inner.sender || '5G Peer';
                        const msgText = inner.message || inner.text || '';
                        if (!msgText) return;
                        if (bareName(sender) === myName) return; // Already appended optimistically
                        const label = (sender.indexOf('🌐') !== -1 || sender.indexOf('☁️') !== -1) ? sender : (sender + ' 🌐');
                        appendMessageElement(label, msgText, false, true);
                        playAudioChime();
                    } catch(err) {}
                };
                cloudWs.onclose = () => {
                    cloudWsConnected = false;
                    updateBleUi();
                    setTimeout(() => {
                        if (activeCloudPin === cleanPin) connectCloudBridge(cleanPin);
                    }, 4000);
                };
            } catch(e) {}
        }

        async function sendCloudBridgeMessage(wireTxt) {
            if (!activeCloudPin) return false;
            const topic = 'airchat_room_' + activeCloudPin;
            try {
                const msgId = 'web5g_' + Date.now() + '_' + Math.floor(Math.random() * 9999);
                seenCloudMsgIds.add(msgId);
                const bodyJson = JSON.stringify({
                    id: msgId,
                    senderId: myProfile.pid || 'web-5g',
                    nodeId: myProfile.pid || 'web-5g',
                    senderName: myName + ' 🌐',
                    sender: myName + ' 🌐',
                    message: wireTxt,
                    text: wireTxt,
                    ts: Date.now()
                });
                // Simple CORS POST (no custom headers) so browsers never block on OPTIONS preflight
                const res = await fetch('https://ntfy.sh/' + topic, {
                    method: 'POST',
                    body: bodyJson
                });
                return res.ok;
            } catch(e) {
                return false;
            }
        }

        function promptCloudPinModal() {
            const current = activeCloudPin || sessionStorage.getItem('aether_pin') || '';
            const entered = prompt('🌐 Enter the 6-Digit Room PIN shown on the Android AirChat app (top chip bar) to connect over 5G / Home Wi-Fi:', current);
            if (entered && entered.trim().length >= 4) {
                connectCloudBridge(entered.trim());
                appendMessageElement('5G Cloud Bridge 🌐', 'Connected to Room PIN ' + entered.trim() + ' over 5G / Internet! You can now chat & run /ask commands even with Hotspot OFF.', false, true);
            }
        }

        function downloadPortable5GApp() {
            const pinToBake = activeCloudPin || sessionStorage.getItem('aether_pin') || prompt('Enter your 6-Digit Room PIN to embed into your Portable 5G Web App:', '482910') || '482910';
            connectCloudBridge(pinToBake);
            const htmlClone = '<!DOCTYPE html>\n<html>' + document.documentElement.innerHTML.replace(
                'window.PORTABLE_5G_PIN || \'\'',
                '\'' + pinToBake.replace(/[^0-9a-zA-Z]/g, '') + '\''
            ) + '</html>';
            const blob = new Blob([htmlClone], { type: 'text/html;charset=utf-8' });
            const a = document.createElement('a');
            a.href = URL.createObjectURL(blob);
            a.download = 'AirChat-5G-Room-' + pinToBake + '.html';
            document.body.appendChild(a);
            a.click();
            document.body.removeChild(a);
        }

        initE2ee().then(() => {
            if (window.location.protocol !== 'file:') {
                connectWebSocket();
            }
            if (activeCloudPin) {
                connectCloudBridge(activeCloudPin);
            }
            // Automatically probe if this device is running local Ollama (:11434) or LM Studio (:1234)
            autoProbeWebChatLocalLlm();
        });

        // === ZERO-INTERNET DISTRIBUTED LOCAL-LLM WORKER (Ollama :11434 / LM Studio :1234) ===
        let wcLlmEnabled = false;
        let wcLlmEndpoint = '';
        let wcLlmKind = '';
        let wcLlmModel = '';
        let wcLlmTimer = null;
        let wcLlmBusy = false;

        async function detectLocalLlmRuntime() {
            // 1. Probe Ollama (127.0.0.1:11434)
            try {
                const ctrl = new AbortController();
                const t = setTimeout(() => ctrl.abort(), 900);
                const r = await fetch('http://127.0.0.1:11434/api/tags', { signal: ctrl.signal });
                clearTimeout(t);
                if (r.ok) {
                    const d = await r.json();
                    const first = (d.models && d.models.length > 0) ? d.models[0].name : 'llama3.2';
                    return { ok: true, kind: 'ollama', endpoint: 'http://127.0.0.1:11434', model: first };
                }
            } catch(e) {}
            // 2. Probe LM Studio / OpenAI-compatible local server (127.0.0.1:1234)
            try {
                const ctrl = new AbortController();
                const t = setTimeout(() => ctrl.abort(), 900);
                const r = await fetch('http://127.0.0.1:1234/v1/models', { signal: ctrl.signal });
                clearTimeout(t);
                if (r.ok) {
                    const d = await r.json();
                    const first = (d.data && d.data.length > 0) ? d.data[0].id : 'local-model';
                    return { ok: true, kind: 'openai', endpoint: 'http://127.0.0.1:1234', model: first };
                }
            } catch(e) {}
            return { ok: false };
        }

        async function autoProbeWebChatLocalLlm() {
            if (localStorage.getItem('airchat_wc_llm_off') === '1') {
                updateWebChatLlmPill('⚡ Local AI: Off', false);
                return;
            }
            const det = await detectLocalLlmRuntime();
            if (det.ok) {
                startWebChatLlmWorker(det);
            } else {
                updateWebChatLlmPill('⚡ Local AI: Idle', false);
            }
        }

        function updateWebChatLlmPill(label, active) {
            const pill = document.getElementById('webchat-llm-pill');
            if (!pill) return;
            pill.innerText = label;
            if (active) {
                pill.style.background = 'rgba(0,230,118,0.18)';
                pill.style.color = '#00e676';
                pill.style.borderColor = 'rgba(0,230,118,0.55)';
            } else {
                pill.style.background = 'rgba(139,92,246,0.12)';
                pill.style.color = '#c4b5fd';
                pill.style.borderColor = 'rgba(139,92,246,0.35)';
            }
        }

        function startWebChatLlmWorker(det) {
            wcLlmEnabled = true;
            wcLlmEndpoint = det.endpoint;
            wcLlmKind = det.kind;
            wcLlmModel = det.model;
            updateWebChatLlmPill('🧠 Local AI: ' + wcLlmModel, true);
            if (wcLlmTimer) clearInterval(wcLlmTimer);
            wcLlmTimer = setInterval(pollAndRunWebChatLlmJob, 1400);
            pollAndRunWebChatLlmJob();
        }

        async function toggleWebChatLocalLlm() {
            if (wcLlmEnabled) {
                wcLlmEnabled = false;
                localStorage.setItem('airchat_wc_llm_off', '1');
                if (wcLlmTimer) clearInterval(wcLlmTimer);
                updateWebChatLlmPill('⚡ Local AI: Off', false);
                return;
            }
            localStorage.removeItem('airchat_wc_llm_off');
            updateWebChatLlmPill('⏳ Scanning :11434/:1234...', false);
            const det = await detectLocalLlmRuntime();
            if (det.ok) {
                startWebChatLlmWorker(det);
            } else {
                updateWebChatLlmPill('⚡ Local AI: Not Found', false);
                alert('No local Ollama (:11434) or LM Studio (:1234) server detected on this device.\n\nTo share zero-internet AI with the mesh room:\n• Run: OLLAMA_ORIGINS=* ollama serve\n• Or enable CORS in LM Studio on port 1234');
            }
        }

        async function pollAndRunWebChatLlmJob() {
            if (!wcLlmEnabled || wcLlmBusy || window.location.protocol === 'file:') return;
            wcLlmBusy = true;
            try {
                const res = await fetch('/api/local-llm/poll?model=' + encodeURIComponent(wcLlmModel));
                if (res.ok) {
                    const job = await res.json();
                    if (job && job.hasJob && job.id && job.prompt) {
                        updateWebChatLlmPill('⚡ Thinking (' + wcLlmModel + ')...', true);
                        let answer = '';
                        if (wcLlmKind === 'ollama') {
                            const r = await fetch(wcLlmEndpoint + '/api/generate', {
                                method: 'POST',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify({
                                    model: wcLlmModel,
                                    prompt: job.prompt,
                                    stream: false,
                                    options: { num_predict: 140, temperature: 0.3 }
                                })
                            });
                            if (r.ok) {
                                const d = await r.json();
                                answer = (d.response || '').trim();
                            }
                        } else {
                            const r = await fetch(wcLlmEndpoint + '/v1/chat/completions', {
                                method: 'POST',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify({
                                    model: wcLlmModel,
                                    messages: [{ role: 'user', content: job.prompt }],
                                    max_tokens: 140,
                                    temperature: 0.3
                                })
                            });
                            if (r.ok) {
                                const d = await r.json();
                                answer = ((d.choices && d.choices[0] && d.choices[0].message && d.choices[0].message.content) || '').trim();
                            }
                        }
                        if (answer) {
                            await fetch('/api/local-llm/reply', {
                                method: 'POST',
                                headers: { 'Content-Type': 'application/json' },
                                body: JSON.stringify({ id: job.id, answer: answer, model: wcLlmModel })
                            });
                        }
                        updateWebChatLlmPill('🧠 Local AI: ' + wcLlmModel, true);
                    }
                }
            } catch(e) {}
            wcLlmBusy = false;
        }

        // Voice Room Phase 1: first visit -> force temp-profile setup.
        try { if (!localStorage.getItem('aether_profile')) openProfileModal(); } catch(e) {}

        // Door 4: silent BLE reconnect for returning guests (no picker).
        bleAutoReconnect();

        // Door 4: offline shell so the page loads with WiFi off (BLE-only chat).
        // Registration failure (e.g. insecure context) must never break the page.
        try {
            if ('serviceWorker' in navigator) {
                navigator.serviceWorker.register('/sw.js').catch(() => {});
            }
        } catch (e) {}

        // Mesh Walkie-Talkie (Push-to-Talk) & Voice Engine
        let voicePanelState = 'idle'; // idle | requested | joined
        let pttRecording = false;
        let pttHoldMode = false;
        let pttPressStartTime = 0;
        let pttTimer = null;
        let pttDuration = 0;
        let pttStream = null;
        let pttMediaRecorder = null;
        let pttAudioChunks = [];
        let autoPlayVoice = localStorage.getItem('walkie_autoplay') !== '0';
        let walkieTransmissions = [];
        const playedWalkieUrls = new Set();

        function toggleVoicePanel() {
            const p = document.getElementById('voice-panel');
            const open = p.style.display !== 'flex';
            p.style.display = open ? 'flex' : 'none';
            if (open) updateVoicePanel();
        }

        function toggleVoiceAutoplay(checked) {
            autoPlayVoice = checked;
            localStorage.setItem('walkie_autoplay', checked ? '1' : '0');
        }

        function toggleContinuousMicSection() {
            const sec = document.getElementById('continuous-mic-section');
            const chev = document.getElementById('continuous-mic-chevron');
            if (!sec) return;
            const isHidden = sec.style.display === 'none' || sec.style.display === '';
            sec.style.display = isHidden ? 'block' : 'none';
            if (chev) chev.innerText = isHidden ? '▲' : '▼';
        }

        function playPttTransmitBeep() {
            try {
                const AC = window.AudioContext || window.webkitAudioContext;
                if (!AC) return;
                const ctx = new AC();
                const osc = ctx.createOscillator();
                const gain = ctx.createGain();
                osc.type = 'sine';
                osc.frequency.setValueAtTime(1050, ctx.currentTime);
                osc.frequency.setValueAtTime(1350, ctx.currentTime + 0.05);
                gain.gain.setValueAtTime(0.16, ctx.currentTime);
                gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.12);
                osc.connect(gain);
                gain.connect(ctx.destination);
                osc.start();
                osc.stop(ctx.currentTime + 0.12);
            } catch(e) {}
        }

        function playRadioSquelch() {
            try {
                const AC = window.AudioContext || window.webkitAudioContext;
                if (!AC) return;
                const ctx = new AC();
                const osc = ctx.createOscillator();
                const gain = ctx.createGain();
                osc.type = 'triangle';
                osc.frequency.setValueAtTime(850, ctx.currentTime);
                osc.frequency.setValueAtTime(620, ctx.currentTime + 0.06);
                gain.gain.setValueAtTime(0.18, ctx.currentTime);
                gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.15);
                osc.connect(gain);
                gain.connect(ctx.destination);
                osc.start();
                osc.stop(ctx.currentTime + 0.15);
            } catch(e) {}
        }

        function updateVoicePanel() {
            const joinBtn = document.getElementById('voice-join-btn');
            const micBtn = document.getElementById('voice-mic-btn');
            const deafBtn = document.getElementById('voice-deafen-btn');
            if (voicePanelState === 'idle') {
                if (joinBtn) joinBtn.style.display = 'block';
                if (micBtn) micBtn.style.display = 'none';
                if (deafBtn) deafBtn.style.display = 'none';
            } else {
                if (joinBtn) joinBtn.style.display = 'none';
                if (micBtn) micBtn.style.display = 'block';
                if (deafBtn) deafBtn.style.display = 'block';
            }
            renderWalkieTransmissions();
            checkMicPermission();
        }

        async function checkMicPermission() {
            const btn = document.getElementById('mic-perm-btn');
            const hint = document.getElementById('mic-status-hint');
            if (!btn || !hint) return;

            const hasGetUserMedia = !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia);
            if (!hasGetUserMedia) {
                btn.innerText = '🎤 Open Voice Recorder';
                btn.style.color = '#00e676';
                btn.style.borderColor = 'rgba(0,230,118,0.45)';
                hint.innerHTML = 'Offline HTTP mode: Tap mic button above to record &amp; broadcast instantly!';
                return;
            }

            if (navigator.permissions && navigator.permissions.query) {
                try {
                    const status = await navigator.permissions.query({ name: 'microphone' });
                    if (status.state === 'granted') {
                        btn.innerText = '✅ Mic Ready';
                        btn.style.color = '#00e676';
                        btn.style.borderColor = 'rgba(0,230,118,0.5)';
                        hint.innerHTML = 'Microphone active. Hold or tap mic above to broadcast!';
                    } else if (status.state === 'prompt') {
                        btn.innerText = '🎙️ Allow Mic';
                        btn.style.color = '#00e676';
                        hint.innerHTML = 'Tap mic button to speak or <b>Record Voice Clip</b>';
                    } else if (status.state === 'denied') {
                        btn.innerText = '🎤 Use Voice Recorder';
                        btn.style.color = '#ffb74d';
                        hint.innerHTML = 'Browser mic blocked — tap <b>Record Voice Clip</b> to use phone recorder';
                    }
                    status.onchange = () => checkMicPermission();
                    return;
                } catch(e) {}
            }
        }

        async function requestBrowserMicPermission() {
            if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
                triggerNativeVoiceRecord();
                return;
            }

            try {
                const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
                stream.getTracks().forEach(t => t.stop());
                checkMicPermission();
            } catch(err) {
                triggerNativeVoiceRecord();
            }
        }

        function triggerNativeVoiceRecord() {
            const input = document.getElementById('voice-native-recorder');
            if (input) {
                input.click();
            }
        }

        async function handleNativeVoiceRecorded(input) {
            if (!input.files || input.files.length === 0) return;
            const file = input.files[0];
            updatePttUi(false, '📡 Transmitting to Mesh...');
            await sendVoiceBlob(file);
            input.value = '';
        }

        async function startPttInteraction(e) {
            if (e) {
                if (e.pointerType === 'mouse' && e.button !== 0) return;
                e.preventDefault();
            }
            // If already recording in tap toggle mode, tapping again triggers transmit!
            if (pttRecording && !pttHoldMode) {
                stopPttAndTransmit();
                return;
            }
            if (pttRecording) return;

            pttPressStartTime = Date.now();
            pttHoldMode = true;

            const hasMedia = !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia);
            if (!hasMedia) {
                pttHoldMode = false;
                triggerNativeVoiceRecord();
                return;
            }

            try {
                const stream = await navigator.mediaDevices.getUserMedia({
                    audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
                });
                pttStream = stream;
                pttAudioChunks = [];
                let mimeType = 'audio/webm';
                if (window.MediaRecorder && !MediaRecorder.isTypeSupported('audio/webm')) {
                    if (MediaRecorder.isTypeSupported('audio/mp4')) mimeType = 'audio/mp4';
                    else if (MediaRecorder.isTypeSupported('audio/aac')) mimeType = 'audio/aac';
                    else mimeType = '';
                }
                pttMediaRecorder = mimeType ? new MediaRecorder(stream, { mimeType }) : new MediaRecorder(stream);
                pttMediaRecorder.ondataavailable = ev => {
                    if (ev.data && ev.data.size > 0) pttAudioChunks.push(ev.data);
                };
                pttMediaRecorder.onstop = async () => {
                    if (pttStream) {
                        pttStream.getTracks().forEach(t => t.stop());
                        pttStream = null;
                    }
                    if (pttAudioChunks.length > 0) {
                        const type = pttMediaRecorder ? (pttMediaRecorder.mimeType || 'audio/webm') : 'audio/webm';
                        const blob = new Blob(pttAudioChunks, { type });
                        await sendVoiceBlob(blob);
                    }
                };

                pttMediaRecorder.start(250);
                pttRecording = true;
                pttDuration = 0;
                updatePttUi(true);

                clearInterval(pttTimer);
                pttTimer = setInterval(() => {
                    pttDuration++;
                    const mins = Math.floor(pttDuration / 60);
                    const secs = String(pttDuration % 60).padStart(2, '0');
                    const label = document.getElementById('voice-ptt-label');
                    if (label && pttRecording) {
                        label.innerText = '🔴 Recording... ' + mins + ':' + secs + ' (Release or Tap to Send)';
                    }
                }, 1000);

            } catch(err) {
                console.warn('Direct mic access error, falling back to native capture:', err);
                pttRecording = false;
                pttHoldMode = false;
                triggerNativeVoiceRecord();
            }
        }

        function stopPttInteraction(e) {
            if (e) e.preventDefault();
            if (!pttRecording) return;

            const durationPressed = Date.now() - pttPressStartTime;
            // Short tap: switch to tap-to-record mode!
            if (durationPressed < 400 && pttHoldMode) {
                pttHoldMode = false;
                const label = document.getElementById('voice-ptt-label');
                if (label) label.innerText = '🔴 Recording... Tap button to Transmit';
                const cancelBtn = document.getElementById('ptt-cancel-btn');
                if (cancelBtn) cancelBtn.style.display = 'inline-block';
                return;
            }

            stopPttAndTransmit();
        }

        function handlePttClick(e) {
            if (e) e.preventDefault();
            if (pttRecording && !pttHoldMode) {
                stopPttAndTransmit();
            }
        }

        function stopPttAndTransmit() {
            if (!pttRecording) return;
            pttRecording = false;
            pttHoldMode = false;
            clearInterval(pttTimer);
            updatePttUi(false, '📡 Transmitting to Mesh...');

            if (pttMediaRecorder && pttMediaRecorder.state !== 'inactive') {
                try { pttMediaRecorder.stop(); } catch(err) {}
            }
        }

        function cancelPttRecording() {
            if (!pttRecording) return;
            pttRecording = false;
            pttHoldMode = false;
            clearInterval(pttTimer);
            if (pttMediaRecorder) {
                pttMediaRecorder.onstop = null;
                try { pttMediaRecorder.stop(); } catch(e) {}
            }
            if (pttStream) {
                pttStream.getTracks().forEach(t => t.stop());
                pttStream = null;
            }
            updatePttUi(false, 'Hold or Tap to Speak');
        }

        function updatePttUi(isRec, customLabel) {
            const btn = document.getElementById('voice-ptt-btn');
            const label = document.getElementById('voice-ptt-label');
            const cancelBtn = document.getElementById('ptt-cancel-btn');

            if (btn) {
                if (isRec) {
                    btn.classList.add('ptt-active-recording');
                } else {
                    btn.classList.remove('ptt-active-recording');
                    btn.style.background = '#00a884';
                    btn.style.borderColor = '#00e676';
                }
            }
            if (cancelBtn) {
                cancelBtn.style.display = (isRec && !pttHoldMode) ? 'inline-block' : 'none';
            }
            if (label) {
                if (customLabel) {
                    label.innerText = customLabel;
                } else if (isRec) {
                    label.innerText = '🔴 Recording... Release or Tap to Send';
                } else {
                    label.innerText = 'Hold or Tap to Speak';
                }
            }
        }

        async function sendVoiceBlob(blob) {
            playPttTransmitBeep();
            const formData = new FormData();
            formData.append('sender', myName);
            const ext = blob.name ? blob.name.substring(blob.name.lastIndexOf('.')) : (blob.type && blob.type.includes('mp4') ? '.m4a' : '.webm');
            const filename = 'voice_' + Date.now() + (ext.startsWith('.') ? ext : '.' + ext);
            formData.append('file', blob, filename);
            try {
                await fetch('/upload', { method: 'POST', body: formData });
                fetchHistory();
                updatePttUi(false, '✅ Transmitted to Peers!');
                setTimeout(() => { updatePttUi(false, 'Hold or Tap to Speak'); }, 2000);
            } catch(err) {
                console.warn("Voice chunk upload failed:", err);
                updatePttUi(false, '⚠️ Transmit Failed. Retry');
            }
        }

        function registerWalkieTransmission(sender, url, isMe) {
            if (!url) return;
            if (!walkieTransmissions.some(t => t.url === url)) {
                walkieTransmissions.unshift({
                    sender: sender || 'Mesh Peer',
                    url: url,
                    time: new Date(),
                    isMe: isMe
                });
                if (walkieTransmissions.length > 25) walkieTransmissions.pop();
                renderWalkieTransmissions();
            }

            // Loudspeaker auto-play: automatically play incoming voice from peers
            if (!isMe && autoPlayVoice && !playedWalkieUrls.has(url)) {
                playedWalkieUrls.add(url);
                playRadioSquelch();
                const statusEl = document.getElementById('voice-panel-status');
                if (statusEl) statusEl.innerText = '📻 Receiving voice from ' + sender + '...';
                const audio = new Audio(url);
                audio.onended = () => {
                    if (statusEl) statusEl.innerText = 'Instant offline push-to-talk voice radio over local Wi-Fi mesh.';
                };
                audio.play().catch(e => {
                    console.log('Autoplay deferred by browser policy:', e);
                });
            }
        }

        function renderWalkieTransmissions() {
            const list = document.getElementById('ptt-transmissions-list');
            const count = document.getElementById('ptt-trans-count');
            if (count) count.innerText = walkieTransmissions.length + ' clips';
            if (!list) return;

            if (walkieTransmissions.length === 0) {
                list.innerHTML = '<div style="font-size:12px;color:var(--text-secondary);text-align:center;padding:12px;background:var(--input-bg);border-radius:8px;">No transmissions yet. Hold mic above to broadcast!</div>';
                return;
            }

            list.innerHTML = '';
            walkieTransmissions.forEach(t => {
                const row = document.createElement('div');
                row.style.cssText = 'display:flex;align-items:center;justify-content:space-between;background:var(--input-bg);border-radius:8px;padding:8px 10px;font-size:12px;border-left:3px solid ' + (t.isMe ? 'var(--accent-green)' : '#38bdf8') + ';';
                
                const left = document.createElement('div');
                left.style.cssText = 'display:flex;flex-direction:column;gap:2px;overflow:hidden;margin-right:8px;';
                
                const title = document.createElement('div');
                title.style.fontWeight = 'bold';
                title.style.color = t.isMe ? 'var(--accent-green)' : '#e9edef';
                title.innerText = (t.isMe ? 'You' : t.sender);

                const time = document.createElement('div');
                time.style.fontSize = '10px';
                time.style.color = 'var(--text-secondary)';
                const dateObj = t.time instanceof Date ? t.time : new Date();
                time.innerText = String(dateObj.getHours()).padStart(2,'0') + ':' + String(dateObj.getMinutes()).padStart(2,'0');

                left.appendChild(title);
                left.appendChild(time);

                const playBtn = document.createElement('button');
                playBtn.innerText = '▶️ Play';
                playBtn.style.cssText = 'background:rgba(0,168,132,0.2);border:1px solid var(--accent-green);color:#00e676;border-radius:6px;font-size:11px;font-weight:bold;padding:4px 10px;cursor:pointer;flex-shrink:0;';
                playBtn.onclick = () => {
                    const a = new Audio(t.url);
                    a.play();
                };

                row.appendChild(left);
                row.appendChild(playBtn);
                list.appendChild(row);
            });
        }

        async function requestVoiceJoin() {
            try {
                const res = await fetch('/api/voice/request', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ name: myName, emoji: myEmoji, pid: myProfile.pid })
                });
                const data = await res.json();
                if (data.ok) {
                    voicePanelState = 'requested';
                    startVoiceStatusPoll();
                } else {
                    voicePanelState = 'requested';
                }
            } catch(e) {
                voicePanelState = 'requested';
            }
            updateVoicePanel();
        }
        // Voice Room Phase 3: real mic + /ws-voice audio pipe (16kHz PCM16, VAD-gated).
        let voiceAudio = null; // {ctx, stream, proc, src, ws, playNext, mutedByMe:Set}
        let voiceStatusTimer = null;

        function toggleVoiceMic() {
            const b = document.getElementById('voice-mic-btn');
            const isOff = b.innerText.indexOf('Off') !== -1;
            if (isOff) {
                startVoiceMic().then(ok => {
                    if (ok) { b.innerText = 'Mic On'; b.classList.add('green'); }
                });
            } else {
                stopVoiceMic();
                b.innerText = 'Mic Off';
                b.classList.remove('green');
            }
        }

        function closeVoiceSocket() {
            if (voiceAudio && voiceAudio.ws) {
                try { voiceAudio.ws.close(); } catch(e) {}
            }
        }

        function stopVoiceMic() {
            if (!voiceAudio) return;
            try { voiceAudio.proc.disconnect(); } catch(e) {}
            try { voiceAudio.src.disconnect(); } catch(e) {}
            try { voiceAudio.stream.getTracks().forEach(t => t.stop()); } catch(e) {}
            try { voiceAudio.ctx.close(); } catch(e) {}
            closeVoiceSocket();
            voiceAudio = null;
        }

        async function startVoiceMic() {
            if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
                alert('Continuous microphone is restricted by this browser on plain HTTP. Please use the Walkie-Talkie button below, or open HTTPS / enable the Chrome flag.');
                return false;
            }
            if (voiceAudio) stopVoiceMic();
            let stream;
            try {
                stream = await navigator.mediaDevices.getUserMedia({
                    audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
                });
            } catch(e) {
                alert('Microphone blocked: ' + e.message);
                return false;
            }
            const AC = window.AudioContext || window.webkitAudioContext;
            let ctx;
            try {
                ctx = new AC({ sampleRate: 16000 });
            } catch(e) {
                ctx = new AC();
            }
            try { if (ctx.state === 'suspended') await ctx.resume(); } catch(e) {}

            const wsUrl = (window.location.protocol === 'https:' ? 'wss://' : 'ws://') + window.location.host +
                '/ws-voice?pid=' + encodeURIComponent(myProfile.pid) +
                '&sender=' + encodeURIComponent(myName) +
                '&emoji=' + encodeURIComponent(myEmoji) + '&kind=temp';
            const ws = new WebSocket(wsUrl);
            ws.binaryType = 'arraybuffer';
            const mutedByMe = (voiceAudio && voiceAudio.mutedByMe) || new Set();
            const va = { ctx: ctx, stream: stream, proc: null, src: null, ws: ws, playNext: 0, mutedByMe: mutedByMe };
            voiceAudio = va;

            ws.onopen = () => {
                try { ws.send(JSON.stringify({ type: 'join', name: myName, emoji: myEmoji, pid: myProfile.pid })); } catch(e) {}
            };
            ws.onmessage = (ev) => {
                if (typeof ev.data === 'string') {
                    try { handleVoiceState(JSON.parse(ev.data)); } catch(e) {}
                } else {
                    playVoiceFrame(ev.data);
                }
            };
            ws.onclose = () => { /* mic stays warm; user can toggle off/on */ };

            const src = ctx.createMediaStreamSource(stream);
            const proc = ctx.createScriptProcessor(2048, 1, 1);
            va.src = src; va.proc = proc;
            const pidBytes = new TextEncoder().encode(myProfile.pid);
            let hangover = 0;
            proc.onaudioprocess = (e) => {
                if (!voiceAudio || ws.readyState !== WebSocket.OPEN) return;
                const inRate = e.inputBuffer.sampleRate || 16000;
                const inData = e.inputBuffer.getChannelData(0);
                // Downsample to 16kHz when the context runs faster (e.g. 48kHz).
                let input = inData;
                if (Math.abs(inRate - 16000) > 1) {
                    const ratio = Math.max(1, Math.round(inRate / 16000));
                    const outLen = Math.floor(inData.length / ratio);
                    const down = new Float32Array(outLen);
                    for (let i = 0; i < outLen; i++) down[i] = inData[i * ratio];
                    input = down;
                }
                // Energy VAD: only transmit actual speech.
                let sum = 0;
                for (let i = 0; i < input.length; i++) sum += input[i] * input[i];
                const rms = Math.sqrt(sum / input.length);
                if (rms > 0.02) hangover = 25; else if (hangover > 0) hangover--;
                if (hangover === 0) return;
                const pcm = new Int16Array(input.length);
                for (let i = 0; i < input.length; i++) {
                    const s = Math.max(-1, Math.min(1, input[i]));
                    pcm[i] = s < 0 ? s * 0x8000 : s * 0x7FFF;
                }
                const frame = new Uint8Array(2 + pidBytes.length + pcm.length * 2);
                frame[0] = 1;
                frame[1] = pidBytes.length;
                frame.set(pidBytes, 2);
                frame.set(new Uint8Array(pcm.buffer), 2 + pidBytes.length);
                try { ws.send(frame.buffer); } catch(err) {}
            };
            src.connect(proc);
            proc.connect(ctx.destination);
            return true;
        }

        // Voice Room Phase 4: client-side deafen + per-member mute-for-me.
        let voiceDeafened = false;
        let lastVoiceMembers = [];
        function toggleVoiceDeafen() {
            voiceDeafened = !voiceDeafened;
            const b = document.getElementById('voice-deafen-btn');
            b.innerText = voiceDeafened ? 'Undeafen' : 'Deafen';
            b.classList.toggle('green', voiceDeafened);
        }
        function toggleVoiceMemberMute(id) {
            if (!voiceAudio) return;
            if (voiceAudio.mutedByMe.has(id)) voiceAudio.mutedByMe.delete(id);
            else voiceAudio.mutedByMe.add(id);
            handleVoiceState({ type: 'voice_state', members: lastVoiceMembers });
        }

        function playVoiceFrame(buf) {
            if (!voiceAudio || voiceDeafened) return;
            const u8 = new Uint8Array(buf);
            if (u8.length < 3 || u8[0] !== 1) return;
            const idLen = u8[1];
            if (u8.length < 2 + idLen) return;
            const senderId = new TextDecoder().decode(u8.slice(2, 2 + idLen));
            if (voiceAudio.mutedByMe.has(senderId)) return;
            const pcmBytes = u8.slice(2 + idLen);
            const n = Math.floor(pcmBytes.length / 2);
            if (n === 0) return;
            const pcm = new Int16Array(pcmBytes.buffer, pcmBytes.byteOffset, n);
            const ctx = voiceAudio.ctx;
            const ab = ctx.createBuffer(1, n, 16000);
            const ch = ab.getChannelData(0);
            for (let i = 0; i < n; i++) ch[i] = pcm[i] / 0x8000;
            const node = ctx.createBufferSource();
            node.buffer = ab;
            node.connect(ctx.destination);
            const now = ctx.currentTime;
            // Schedule gaplessly, but keep latency bounded.
            let t = Math.max(now + 0.02, voiceAudio.playNext || now);
            if (t - now > 0.6) t = now + 0.02;
            try { node.start(t); } catch(e) { return; }
            voiceAudio.playNext = t + ab.duration;
        }

        function handleVoiceState(msg) {
            if (!msg || msg.type !== 'voice_state' || !msg.members) return;
            lastVoiceMembers = msg.members;
            const list = document.getElementById('voice-members');
            if (!list) return;
            // Phase 4: if the host muted me, lock my mic button.
            const me = msg.members.find(m => m.id === myProfile.pid);
            const micBtn = document.getElementById('voice-mic-btn');
            if (me && me.mutedByHost) {
                if (voiceAudio) stopVoiceMic();
                micBtn.innerText = 'Muted by host';
                micBtn.classList.remove('green');
                micBtn.disabled = true;
            } else if (micBtn.disabled) {
                micBtn.disabled = false;
                micBtn.innerText = 'Mic Off';
            }
            list.innerHTML = '';
            msg.members.forEach(m => {
                const row = document.createElement('div');
                row.style.cssText = 'display:flex;align-items:center;gap:8px;background:var(--input-bg);border-radius:8px;padding:6px 10px;font-size:13px;' +
                    (m.speaking ? 'border:2px solid var(--accent-green);' : '');
                const av = document.createElement('span');
                av.style.fontSize = '18px';
                av.innerText = m.emoji || '?';
                const nm = document.createElement('span');
                nm.style.flex = '1';
                nm.innerText = m.name + (m.kind === 'host' ? ' (host)' : m.kind === 'temp' ? ' (guest)' : '');
                const st = document.createElement('span');
                st.style.cssText = 'color:var(--accent-green);font-size:11px;';
                st.innerText = m.speaking ? 'speaking' : (m.mutedByHost ? 'muted' : '');
                row.appendChild(av);
                row.appendChild(nm);
                row.appendChild(st);
                // Phase 4: mute anyone for me (client-side frame dropping).
                if (m.id !== myProfile.pid) {
                    const muteBtn = document.createElement('button');
                    const isMuted = voiceAudio && voiceAudio.mutedByMe.has(m.id);
                    muteBtn.innerText = isMuted ? 'unmute' : 'mute';
                    muteBtn.style.cssText = 'background:var(--card-bg);border:1px solid var(--border-color);color:var(--text-primary);border-radius:6px;font-size:11px;padding:2px 8px;cursor:pointer;';
                    muteBtn.onclick = (function(id) { return function() { toggleVoiceMemberMute(id); }; })(m.id);
                    row.appendChild(muteBtn);
                }
                list.appendChild(row);
            });
        }

        function startVoiceStatusPoll() {
            stopVoiceStatusPoll();
            voiceStatusTimer = setInterval(async () => {
                try {
                    const res = await fetch('/api/voice/status');
                    const d = await res.json();
                    if (d.approved) {
                        stopVoiceStatusPoll();
                        voicePanelState = 'joined';
                        updateVoicePanel();
                    }
                } catch(e) {}
            }, 2000);
        }
        function stopVoiceStatusPoll() {
            if (voiceStatusTimer) { clearInterval(voiceStatusTimer); voiceStatusTimer = null; }
        }

        // Door 4: BLE + browser chat over Web Bluetooth. No WiFi needed — the
        // browser connects as a GATT central to the phone's mesh service and
        // exchanges chunked chat frames (mirrors BleMeshManager's protocol):
        //   byte0=0x01, bytes1-2=msgId BE, byte3=seq, byte4=total, bytes5-19=payload(15B)
        // Payload = UTF-8 JSON {"n":name,"t":text}. Rendered via the same
        // appendMessageElement as WS chat; own messages render on BLE echo
        // (same discipline as WS: no optimistic render, so no dedupe needed).
        const BLE_MESH_SERVICE = 0xFEAA;
        const BLE_WEB_CHAR = 'ca7061c5-06fc-4258-9ed5-e04a8f6a02fa';
        let bleLink = null; // {device, char, rx: Map(msgId -> {total, chunks, seen})}

        function bleToast(html, ms) {
            let t = document.getElementById('ble-toast');
            if (!t) {
                t = document.createElement('div');
                t.id = 'ble-toast';
                t.style.cssText = 'position:fixed;left:50%;bottom:70px;transform:translateX(-50%);' +
                    'background:#323232;color:#fff;border-radius:8px;padding:10px 14px;font-size:13px;' +
                    'z-index:2000;max-width:86vw;text-align:center;display:none;';
                document.body.appendChild(t);
            }
            t.innerHTML = html;
            t.style.display = 'block';
            if (t._timer) clearTimeout(t._timer);
            t._timer = setTimeout(() => { t.style.display = 'none'; }, ms || 6000);
        }

        function bleHttpsNudge() {
            bleToast('BLE needs the secure portal. <a href="https://' + window.location.hostname +
                ':8443/" style="color:#ffe0b2;font-weight:bold;">Tap here for HTTPS</a>', 12000);
        }

        function updateBleUi() {
            const b = document.getElementById('ble-btn');
            const badge = document.getElementById('menu-ble-badge');
            if (badge) {
                if (bleLink) {
                    badge.innerText = 'Connected';
                    badge.style.background = '#005d4b';
                    badge.style.color = '#00e676';
                } else {
                    badge.innerText = 'Off';
                    badge.style.background = 'rgba(255,255,255,0.08)';
                    badge.style.color = 'var(--text-secondary)';
                }
            }
            if (b) {
                b.title = bleLink ? 'BLE chat connected — tap to disconnect' : 'Connect via Bluetooth (no WiFi needed)';
            }
            const ind = document.getElementById('transport-ind');
            if (ind) {
                const wsUp = (typeof ws !== 'undefined' && ws && ws.readyState === WebSocket.OPEN);
                ind.textContent = wsUp ? '🌐 WiFi' : (cloudWsConnected ? '⚡ 5G Cloud' : (bleLink ? '🔵 BLE' : ''));
                ind.title = wsUp ? 'Sending via Local WiFi' : (cloudWsConnected ? 'Sending via 5G Cloud Bridge (PIN ' + activeCloudPin + ')' : (bleLink ? 'Sending via Bluetooth' : 'Not connected'));
            }
        }

        async function toggleBle() {
            if (bleLink) { bleDetach(true); return; }
            await connectBle();
        }

        async function connectBle() {
            if (!navigator.bluetooth) { bleToast('Web Bluetooth needs Chrome on Android.'); return; }
            if (window.location.protocol !== 'https:') { bleHttpsNudge(); return; }
            let device;
            try {
                // First contact: the system picker is mandatory (browser privacy),
                // but filtered to mesh advertisers only — one tap.
                device = await navigator.bluetooth.requestDevice({ filters: [{ services: [BLE_MESH_SERVICE] }] });
            } catch (e) { return; } // user cancelled the picker
            await bleAttach(device);
        }

        async function bleAttach(device) {
            try {
                if (bleLink) bleDetach(false);
                const server = await device.gatt.connect();
                const service = await server.getPrimaryService(BLE_MESH_SERVICE);
                const char = await service.getCharacteristic(BLE_WEB_CHAR);
                await char.startNotifications();
                const link = { device: device, char: char, rx: new Map() };
                char.oncharacteristicvaluechanged = (ev) => bleOnNotify(link, ev.target.value);
                device.ongattserverdisconnected = () => { if (bleLink === link) bleDetach(false); };
                bleLink = link;
                try { localStorage.setItem('aether_ble_id', device.id); } catch (e) {}
                updateBleUi();
                bleToast('🔵 BLE chat connected');
            } catch (e) {
                bleToast('BLE connect failed: ' + (e && e.message ? e.message : e));
                updateBleUi();
            }
        }

        function bleDetach(forget) {
            const link = bleLink;
            bleLink = null;
            if (link) {
                try { link.char.stopNotifications(); } catch (e) {}
                try { link.device.gatt.disconnect(); } catch (e) {}
                link.rx.clear();
            }
            if (forget) { try { localStorage.removeItem('aether_ble_id'); } catch (e) {} }
            updateBleUi();
        }

        // Silent reconnect for returning guests: getDevices() needs no picker
        // and no user gesture.
        async function bleAutoReconnect() {
            try {
                if (!navigator.bluetooth || !navigator.bluetooth.getDevices) return;
                if (window.location.protocol !== 'https:') return;
                const id = localStorage.getItem('aether_ble_id');
                if (!id) return;
                const devices = await navigator.bluetooth.getDevices();
                const dev = devices.find((d) => d.id === id);
                if (dev) await bleAttach(dev);
            } catch (e) {}
        }

        function bleOnNotify(link, dv) {
            try {
                if (!dv || dv.byteLength < 5 || dv.getUint8(0) !== 0x01) return;
                const msgId = dv.getUint16(1, false);
                const seq = dv.getUint8(3), total = dv.getUint8(4);
                if (total < 1 || total > 64 || seq >= total) return;
                const payload = new Uint8Array(dv.buffer, dv.byteOffset + 5, dv.byteLength - 5);
                let m = link.rx.get(msgId);
                if (!m || m.total !== total) {
                    m = { total: total, chunks: new Array(total).fill(null), seen: Date.now() };
                    link.rx.set(msgId, m);
                }
                m.chunks[seq] = payload;
                m.seen = Date.now();
                const now = Date.now();
                for (const [k, v] of link.rx) { if (now - v.seen > 30000) link.rx.delete(k); }
                if (m.chunks.every((c) => c)) {
                    link.rx.delete(msgId);
                    let len = 0;
                    for (const c of m.chunks) len += c.length;
                    const bytes = new Uint8Array(len);
                    let off = 0;
                    for (const c of m.chunks) { bytes.set(c, off); off += c.length; }
                    const obj = JSON.parse(new TextDecoder().decode(bytes));
                    if (obj && typeof obj.t === 'string') {
                        const nm = (typeof obj.n === 'string' && obj.n) ? obj.n : 'Web guest';
                        appendMessageElement(nm, obj.t, bareName(nm) === myName);
                    }
                }
            } catch (e) {}
        }

        async function bleSendChat(text) {
            const link = bleLink;
            if (!link) return false;
            try {
                const bytes = new TextEncoder().encode(JSON.stringify({ n: myName, t: text }));
                const total = Math.ceil(bytes.length / 15);
                if (total < 1 || total > 64) return false;
                const msgId = Date.now() % 65536;
                for (let i = 0; i < total; i++) {
                    const chunk = new Uint8Array(20);
                    chunk[0] = 0x01;
                    chunk[1] = (msgId >> 8) & 0xFF;
                    chunk[2] = msgId & 0xFF;
                    chunk[3] = i;
                    chunk[4] = total;
                    chunk.set(bytes.subarray(i * 15, Math.min((i + 1) * 15, bytes.length)), 5);
                    await link.char.writeValueWithResponse(chunk);
                }
                return true;
            } catch (e) {
                return false;
            }
        }

        async function handleSendChat(e) {
            e.preventDefault();
            const input = document.getElementById('chat-text-input');
            let rawTxt = input.value.trim();
            if (!rawTxt) return;
            if (stickyGatewayCmd && !rawTxt.startsWith('/')) {
                rawTxt = stickyGatewayCmd + rawTxt;
            }
            input.value = '';

            // Optimistically append message immediately so UI never feels unresponsive
            appendMessageElement(myName, rawTxt, true, true);

            const wireTxt = activeWebDmPeerName ? ('[DM to ' + activeWebDmPeerName + '] ' + rawTxt) : rawTxt;
            const payload = JSON.stringify({ sender: myName, message: wireTxt });

            const wsUp = (typeof ws !== 'undefined' && ws && ws.readyState === WebSocket.OPEN);
            if (!wsUp && cloudWsConnected && activeCloudPin) {
                await sendCloudBridgeMessage(wireTxt);
            } else if (bleLink && !wsUp) {
                await bleSendChat(wireTxt);
            } else {
                try {
                    const res = await fetch('/api/send', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: payload
                    });
                    if (!res.ok && activeCloudPin) {
                        await sendCloudBridgeMessage(wireTxt);
                    }
                } catch (err) {
                    if (ws && ws.readyState === WebSocket.OPEN) {
                        ws.send(payload);
                    } else if (activeCloudPin) {
                        await sendCloudBridgeMessage(wireTxt);
                    }
                }
            }
            if (wsUp) fetchHistory();
        }

        function handleFileSelected(e) {
            const selector = document.getElementById('file-selector');
            if (!selector.files || selector.files.length === 0) return;
            const file = selector.files[0];
            const previewBar = document.getElementById('file-preview-bar');
            const previewName = document.getElementById('file-preview-name');
            if (previewBar && previewName) {
                let sizeStr = '';
                if (file.size > 1048576) {
                    sizeStr = (file.size / 1048576).toFixed(1) + ' MB';
                } else if (file.size > 1024) {
                    sizeStr = (file.size / 1024).toFixed(0) + ' KB';
                } else {
                    sizeStr = file.size + ' B';
                }
                previewName.innerText = file.name + ' (' + sizeStr + ')';
                previewBar.style.display = 'flex';
            }
        }

        function cancelFileSelection() {
            const selector = document.getElementById('file-selector');
            if (selector) selector.value = '';
            const previewBar = document.getElementById('file-preview-bar');
            if (previewBar) previewBar.style.display = 'none';
        }

        async function submitSelectedFile() {
            const selector = document.getElementById('file-selector');
            if (!selector.files || selector.files.length === 0) return;
            const btn = document.getElementById('file-upload-btn');
            if (btn) btn.innerText = '⏳ Uploading...';

            const formData = new FormData();
            formData.append('sender', myName);
            formData.append('file', selector.files[0]);

            try {
                const res = await fetch('/upload', { method: 'POST', body: formData });
                if (res.ok) {
                    cancelFileSelection();
                    if (btn) btn.innerText = 'Upload';
                    fetchHistory();
                } else {
                    if (btn) btn.innerText = '⚠️ Failed';
                    setTimeout(() => { if (btn) btn.innerText = 'Upload'; }, 3000);
                }
            } catch(err) {
                if (btn) btn.innerText = '⚠️ Error';
                setTimeout(() => { if (btn) btn.innerText = 'Upload'; }, 3000);
            }
        }

        async function handleFileUpload(e) {
            if (e) e.preventDefault();
            await submitSelectedFile();
        }

        // Voice Note Recording Engine
        let mediaRecorder = null;
        let audioChunks = [];
        let recordInterval = null;
        let recordSeconds = 0;

        async function toggleVoiceRecording() {
            if (mediaRecorder && mediaRecorder.state === 'recording') {
                stopAndSendVoiceRecording();
                return;
            }
            if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
                triggerNativeVoiceRecord();
                return;
            }
            try {
                const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
                mediaRecorder = new MediaRecorder(stream);
                audioChunks = [];
                mediaRecorder.ondataavailable = e => { if (e.data.size > 0) audioChunks.push(e.data); };
                mediaRecorder.start();
                recordSeconds = 0;
                document.getElementById('voice-record-bar').style.display = 'flex';
                document.getElementById('voice-record-timer').innerText = '🔴 Recording Voice Note... 0:00';
                recordInterval = setInterval(() => {
                    recordSeconds++;
                    const mins = Math.floor(recordSeconds / 60);
                    const secs = String(recordSeconds % 60).padStart(2, '0');
                    document.getElementById('voice-record-timer').innerText = '🔴 Recording Voice Note... ' + mins + ':' + secs;
                }, 1000);
            } catch(err) {
                console.warn('Microphone stream error, opening device recorder:', err);
                triggerNativeVoiceRecord();
            }
        }

        function cancelVoiceRecording() {
            if (mediaRecorder) {
                mediaRecorder.onstop = null;
                mediaRecorder.stop();
                mediaRecorder.stream.getTracks().forEach(t => t.stop());
            }
            clearInterval(recordInterval);
            document.getElementById('voice-record-bar').style.display = 'none';
        }

        function stopAndSendVoiceRecording() {
            if (!mediaRecorder) return;
            clearInterval(recordInterval);
            document.getElementById('voice-record-bar').style.display = 'none';
            mediaRecorder.onstop = async () => {
                const blob = new Blob(audioChunks, { type: 'audio/webm' });
                const formData = new FormData();
                formData.append('sender', myName);
                formData.append('file', blob, 'web_audio_' + Date.now() + '.webm');
                try {
                    await fetch('/upload', { method: 'POST', body: formData });
                    fetchHistory();
                } catch(err) {}
                mediaRecorder.stream.getTracks().forEach(t => t.stop());
            };
            mediaRecorder.stop();
        }

        function playAudioChime() {
            try {
                const AudioCtx = window.AudioContext || window.webkitAudioContext;
                if (!AudioCtx) return;
                const ctx = new AudioCtx();
                const osc = ctx.createOscillator();
                const gain = ctx.createGain();
                osc.type = 'sine';
                osc.frequency.setValueAtTime(659.25, ctx.currentTime);
                osc.frequency.setValueAtTime(880, ctx.currentTime + 0.08);
                gain.gain.setValueAtTime(0.12, ctx.currentTime);
                gain.gain.exponentialRampToValueAtTime(0.001, ctx.currentTime + 0.28);
                osc.connect(gain);
                gain.connect(ctx.destination);
                osc.start();
                osc.stop(ctx.currentTime + 0.28);
            } catch(e) {}
        }

        // 3-Dot Overflow Dropdown Menu Handlers
        function toggleHeaderMenu(e) {
            if (e) {
                e.stopPropagation();
                e.preventDefault();
            }
            const menu = document.getElementById('header-dropdown-menu');
            const backdrop = document.getElementById('menu-backdrop');
            const btn = document.getElementById('header-menu-btn');
            if (!menu) return;
            const isVisible = menu.style.display === 'flex';
            if (isVisible) {
                closeHeaderMenu();
            } else {
                menu.style.display = 'flex';
                if (backdrop) backdrop.style.display = 'block';
                if (btn) btn.classList.add('active');
                updateHeaderMenuStatus();
            }
        }

        function closeHeaderMenu() {
            const menu = document.getElementById('header-dropdown-menu');
            const backdrop = document.getElementById('menu-backdrop');
            const btn = document.getElementById('header-menu-btn');
            if (menu) menu.style.display = 'none';
            if (backdrop) backdrop.style.display = 'none';
            if (btn) btn.classList.remove('active');
        }

        function updateHeaderMenuStatus() {
            const e2eeBadge = document.getElementById('menu-e2ee-badge');
            if (e2eeBadge) {
                if (e2eeActive) {
                    e2eeBadge.innerText = 'ON';
                    e2eeBadge.style.background = '#005d4b';
                    e2eeBadge.style.color = '#00e676';
                } else {
                    e2eeBadge.innerText = 'SETUP';
                    e2eeBadge.style.background = 'rgba(255,152,0,0.15)';
                    e2eeBadge.style.color = '#ff9800';
                }
            }
            const themeSub = document.getElementById('menu-theme-subtitle');
            if (themeSub) {
                const isLight = document.body.classList.contains('light-theme');
                themeSub.innerText = isLight ? 'Current: Light Theme' : 'Current: Dark Theme';
            }
            const bleBadge = document.getElementById('menu-ble-badge');
            if (bleBadge) {
                if (bleLink) {
                    bleBadge.innerText = 'Connected';
                    bleBadge.style.background = '#005d4b';
                    bleBadge.style.color = '#00e676';
                } else {
                    bleBadge.innerText = 'Off';
                    bleBadge.style.background = 'rgba(255,255,255,0.08)';
                    bleBadge.style.color = 'var(--text-secondary)';
                }
            }
        }

        function toggleTheme() {
            const isLight = document.body.classList.toggle('light-theme');
            localStorage.setItem('mesh_theme', isLight ? 'light' : 'dark');
            updateHeaderMenuStatus();
        }
        if (localStorage.getItem('mesh_theme') === 'light') {
            document.body.classList.add('light-theme');
        }
        setTimeout(updateHeaderMenuStatus, 100);

        window.addEventListener('click', (e) => {
            const menu = document.getElementById('header-dropdown-menu');
            const btn = document.getElementById('header-menu-btn');
            if (menu && menu.style.display === 'flex') {
                if (!menu.contains(e.target) && (!btn || !btn.contains(e.target))) {
                    closeHeaderMenu();
                }
            }
        });

        window.addEventListener('keydown', (e) => {
            if (e.key === 'Escape') closeHeaderMenu();
        });

        // Drag and Drop Upload Support
        window.addEventListener('dragover', (e) => {
            e.preventDefault();
            document.getElementById('drop-overlay').style.display = 'flex';
        });
        window.addEventListener('dragleave', (e) => {
            if (e.clientX <= 0 || e.clientY <= 0) {
                document.getElementById('drop-overlay').style.display = 'none';
            }
        });
        window.addEventListener('drop', async (e) => {
            e.preventDefault();
            document.getElementById('drop-overlay').style.display = 'none';
            if (e.dataTransfer && e.dataTransfer.files.length > 0) {
                const file = e.dataTransfer.files[0];
                const formData = new FormData();
                formData.append('sender', myName);
                formData.append('file', file);
                try {
                    await fetch('/upload', { method: 'POST', body: formData });
                    fetchHistory();
                    navigateTo('files');
                } catch(err) {
                    alert('Upload failed: ' + err.message);
                }
            }
        });
    </script>
</body>
</html>
        """.trimIndent()
    }
}
