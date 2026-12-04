#!/usr/bin/env python3
"""
Generates a 10-slide 16:9 Widescreen OpenXML PowerPoint (.pptx) presentation
for IGNITE 2.0 Hackathon (PES College of Engineering, Mandya - https://events.ennovateclub.in/)
Team Name: Error 404
Member: Karan Raj
Track: Track 02 - Agentic AI and Web Development (Loki)
Project: AirChat - Zero-Install Hybrid Mesh, Web Portal & Low-Signal Agentic AI Gateway
"""

import os
import zipfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

# 16:9 Widescreen dimensions in EMUs (13.333 in x 7.5 in)
SLIDE_W = 12192000
SLIDE_H = 6858000

def emu(px_on_1280_grid: float) -> int:
    """Converts a 1280x720 logical pixel coordinate to PowerPoint EMUs."""
    return int(round(px_on_1280_grid * (SLIDE_W / 1280.0)))

def pt(points: float) -> int:
    """Converts font size in points to OpenXML hundredths of a point."""
    return int(round(points * 100))

class SlideBuilder:
    def __init__(self, bg_hex="070D19"):
        self.bg_hex = bg_hex
        self.shapes = []
        self._id_counter = 2

    def _next_id(self) -> int:
        val = self._id_counter
        self._id_counter += 1
        return val

    def add_rect(
        self, x, y, w, h,
        fill_hex="111C30",
        border_hex=None,
        border_pt=1.2,
        radius_adj=4000,
        shape_type="roundRect",
        alpha_pct=100
    ):
        sid = self._next_id()
        av_lst = f'<a:avLst><a:gd name="adj" fmla="val {radius_adj}"/></a:avLst>' if shape_type == "roundRect" else "<a:avLst/>"
        alpha_xml = f'<a:alpha val="{int(alpha_pct * 1000)}"/>' if alpha_pct < 100 else ""
        fill_xml = (
            f'<a:solidFill><a:srgbClr val="{fill_hex}">{alpha_xml}</a:srgbClr></a:solidFill>'
            if fill_hex else "<a:noFill/>"
        )
        if border_hex:
            ln_w = int(round(border_pt * 12700))
            ln_xml = f'<a:ln w="{ln_w}"><a:solidFill><a:srgbClr val="{border_hex}"/></a:solidFill></a:ln>'
        else:
            ln_xml = '<a:ln><a:noFill/></a:ln>'

        xml = f"""
        <p:sp>
          <p:nvSpPr>
            <p:cNvPr id="{sid}" name="Shape_{sid}"/>
            <p:cNvSpPr/>
            <p:nvPr/>
          </p:nvSpPr>
          <p:spPr>
            <a:xfrm>
              <a:off x="{emu(x)}" y="{emu(y)}"/>
              <a:ext cx="{emu(w)}" cy="{emu(h)}"/>
            </a:xfrm>
            <a:prstGeom prst="{shape_type}">{av_lst}</a:prstGeom>
            {fill_xml}
            {ln_xml}
          </p:spPr>
          <p:txBody>
            <a:bodyPr/>
            <a:lstStyle/>
            <a:p/>
          </p:txBody>
        </p:sp>
        """
        self.shapes.append(xml)

    def add_text_box(
        self, x, y, w, h,
        paragraphs,
        fill_hex=None,
        border_hex=None,
        border_pt=1.0,
        shape_type="rect",
        radius_adj=4000,
        anchor="t",
        pad_l=10, pad_t=6, pad_r=10, pad_b=6
    ):
        """
        paragraphs: list of dicts or tuples:
          {"text": str, "size": 14, "bold": False, "color": "F8FAFC", "align": "l", "space_after": 4}
          or {"runs": [{"text": "...", "size": 14, "bold": True, "color": "38BDF8"}, ...], "align": "l", "space_after": 4}
        """
        sid = self._next_id()
        av_lst = f'<a:avLst><a:gd name="adj" fmla="val {radius_adj}"/></a:avLst>' if shape_type == "roundRect" else "<a:avLst/>"
        fill_xml = f'<a:solidFill><a:srgbClr val="{fill_hex}"/></a:solidFill>' if fill_hex else "<a:noFill/>"
        if border_hex:
            ln_w = int(round(border_pt * 12700))
            ln_xml = f'<a:ln w="{ln_w}"><a:solidFill><a:srgbClr val="{border_hex}"/></a:solidFill></a:ln>'
        else:
            ln_xml = '<a:ln><a:noFill/></a:ln>'

        p_xml_list = []
        for p in paragraphs:
            align = p.get("align", "l")
            space_after = p.get("space_after", 4)
            space_before = p.get("space_before", 0)
            line_spc = p.get("line_pct", 115)
            p_pr = (
                f'<a:pPr algn="{align}">'
                f'<a:lnSpc><a:spcPct val="{line_spc * 1000}"/></a:lnSpc>'
                f'<a:spcBef><a:spcPts val="{int(space_before * 100)}"/></a:spcBef>'
                f'<a:spcAft><a:spcPts val="{int(space_after * 100)}"/></a:spcAft>'
                f'</a:pPr>'
            )
            runs = p.get("runs")
            if not runs:
                runs = [{
                    "text": p.get("text", ""),
                    "size": p.get("size", 14),
                    "bold": p.get("bold", False),
                    "italic": p.get("italic", False),
                    "color": p.get("color", "F8FAFC"),
                    "font": p.get("font", "Calibri")
                }]
            r_xml_list = []
            for r in runs:
                txt = escape(str(r.get("text", "")))
                sz = pt(r.get("size", 14))
                b_attr = ' b="1"' if r.get("bold", False) else ''
                i_attr = ' i="1"' if r.get("italic", False) else ''
                clr = r.get("color", "F8FAFC")
                fnt = escape(r.get("font", "Calibri"))
                r_xml_list.append(
                    f'<a:r>'
                    f'<a:rPr lang="en-US" sz="{sz}"{b_attr}{i_attr} dirty="0">'
                    f'<a:solidFill><a:srgbClr val="{clr}"/></a:solidFill>'
                    f'<a:latin typeface="{fnt}"/>'
                    f'<a:cs typeface="{fnt}"/>'
                    f'</a:rPr>'
                    f'<a:t>{txt}</a:t>'
                    f'</a:r>'
                )
            p_xml_list.append(f'<a:p>{p_pr}{"".join(r_xml_list)}</a:p>')

        body_pr = (
            f'<a:bodyPr wrap="square" anchor="{anchor}" '
            f'lIns="{emu(pad_l)}" tIns="{emu(pad_t)}" rIns="{emu(pad_r)}" bIns="{emu(pad_b)}"/>'
        )
        xml = f"""
        <p:sp>
          <p:nvSpPr>
            <p:cNvPr id="{sid}" name="TextBox_{sid}"/>
            <p:cNvSpPr txBox="1"/>
            <p:nvPr/>
          </p:nvSpPr>
          <p:spPr>
            <a:xfrm>
              <a:off x="{emu(x)}" y="{emu(y)}"/>
              <a:ext cx="{emu(w)}" cy="{emu(h)}"/>
            </a:xfrm>
            <a:prstGeom prst="{shape_type}">{av_lst}</a:prstGeom>
            {fill_xml}
            {ln_xml}
          </p:spPr>
          <p:txBody>
            {body_pr}
            <a:lstStyle/>
            {"".join(p_xml_list)}
          </p:txBody>
        </p:sp>
        """
        self.shapes.append(xml)

    def add_header(self, slide_num: int, section_tag: str, title: str, subtitle: str):
        # Top accent bar
        self.add_rect(0, 0, 1280, 6, fill_hex="10B981")
        # Section pill
        self.add_text_box(
            48, 22, 520, 28,
            [{"text": f"0{slide_num} • {section_tag}", "size": 11, "bold": True, "color": "10B981"}],
            fill_hex="0D2329", border_hex="10B981", border_pt=1.0,
            shape_type="roundRect", radius_adj=15000, anchor="ctr",
            pad_l=14, pad_t=2, pad_r=14, pad_b=2
        )
        # Right event badge
        self.add_text_box(
            890, 22, 342, 28,
            [{"text": "IGNITE 2.0 • TEAM ERROR 404 • TRACK 02 (LOKI)", "size": 10.5, "bold": True, "color": "38BDF8", "align": "r"}],
            fill_hex="0F1A2E", border_hex="1E3A5F", border_pt=1.0,
            shape_type="roundRect", radius_adj=15000, anchor="ctr",
            pad_l=12, pad_t=2, pad_r=12, pad_b=2
        )
        # Main slide title & subtitle
        self.add_text_box(
            48, 56, 1184, 62,
            [
                {"text": title, "size": 24, "bold": True, "color": "F8FAFC", "space_after": 2},
                {"text": subtitle, "size": 13, "color": "94A3B8", "space_after": 0}
            ],
            pad_l=0, pad_t=0, pad_r=0, pad_b=0
        )
        # Subtle divider line
        self.add_rect(48, 122, 1184, 1.5, fill_hex="1E293B")

    def add_footer(self, slide_num: int, left_note: str = "AirChat: Zero-Install Hybrid Mesh, Web Portal & Low-Signal Agentic AI"):
        self.add_rect(48, 678, 1184, 1, fill_hex="1E293B")
        self.add_text_box(
            48, 684, 800, 24,
            [{"text": left_note, "size": 10, "color": "64748B"}],
            pad_l=0, pad_t=0, pad_r=0, pad_b=0
        )
        self.add_text_box(
            1000, 684, 232, 24,
            [{"text": f"Team Error 404 (Karan Raj)  |  Slide {slide_num} / 10", "size": 10, "bold": True, "color": "94A3B8", "align": "r"}],
            pad_l=0, pad_t=0, pad_r=0, pad_b=0
        )

    def to_xml(self) -> str:
        xml = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
       xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
       xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld>
    <p:bg>
      <p:bgPr>
        <a:solidFill><a:srgbClr val="{self.bg_hex}"/></a:solidFill>
        <a:effectLst/>
      </p:bgPr>
    </p:bg>
    <p:spTree>
      <p:nvGrpSpPr>
        <p:cNvPr id="1" name=""/>
        <p:cNvGrpSpPr/>
        <p:nvPr/>
      </p:nvGrpSpPr>
      <p:grpSpPr>
        <a:xfrm>
          <a:off x="0" y="0"/>
          <a:ext cx="0" cy="0"/>
          <a:chOff x="0" y="0"/>
          <a:chExt cx="0" cy="0"/>
        </a:xfrm>
      </p:grpSpPr>
      {"".join(self.shapes)}
    </p:spTree>
  </p:cSld>
  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
</p:sld>"""
        # Validate well-formedness
        ET.fromstring(xml.encode("utf-8"))
        return xml


def build_all_slides():
    slides = []

    # =========================================================================
    # SLIDE 1: COVER — TEAM & TRACK (Rubric Item 1)
    # =========================================================================
    s1 = SlideBuilder("060B14")
    s1.add_rect(0, 0, 1280, 8, fill_hex="10B981")
    s1.add_rect(48, 36, 1184, 620, fill_hex="0B1324", border_hex="1E293B", border_pt=1.5, radius_adj=2500)

    # Top Event Pill
    s1.add_text_box(
        84, 62, 640, 34,
        [{"text": "IGNITE 2.0  •  PES COLLEGE OF ENGINEERING, MANDYA  •  ROUND 1 PITCH DECK", "size": 11.5, "bold": True, "color": "10B981"}],
        fill_hex="0D2829", border_hex="10B981", border_pt=1.2, shape_type="roundRect", radius_adj=15000, anchor="ctr",
        pad_l=16, pad_t=4, pad_r=16, pad_b=4
    )
    s1.add_text_box(
        930, 62, 266, 34,
        [{"text": "PROTOTYPE STATUS: 100% LIVE", "size": 11, "bold": True, "color": "38BDF8", "align": "ctr"}],
        fill_hex="0F243C", border_hex="38BDF8", border_pt=1.2, shape_type="roundRect", radius_adj=15000, anchor="ctr"
    )

    # Hero Title & Value Prop
    s1.add_text_box(
        84, 116, 1112, 165,
        [
            {"text": "AirChat: Zero-Install Hybrid Mesh, Web Portal", "size": 34, "bold": True, "color": "FFFFFF", "space_after": 2},
            {"text": "& Low-Signal Agentic AI Gateway", "size": 32, "bold": True, "color": "38BDF8", "space_after": 12},
            {"text": "Turning any smartphone into a Zero-QR Laptop-to-Phone File/Clipboard Dock, Multi-Hop BLE + Wi-Fi Mesh Router, and 110-Byte Micro-Packet Agentic AI & Wikipedia RAG Engine that works even in 1-bar or 0% internet.", "size": 14.5, "color": "CBD5E1", "space_after": 0}
        ],
        pad_l=0, pad_t=0, pad_r=0, pad_b=0
    )

    # 3 Structured Rubric Cards for Team & Track
    # Card 1: Team Details
    s1.add_rect(84, 305, 352, 255, fill_hex="111C33", border_hex="38BDF8", border_pt=1.5, radius_adj=4000)
    s1.add_rect(84, 305, 352, 38, fill_hex="162B4D", shape_type="rect")
    s1.add_text_box(
        98, 310, 324, 30,
        [{"text": "01 • TEAM PROFILE", "size": 12.5, "bold": True, "color": "38BDF8"}],
        pad_l=4, pad_t=2
    )
    s1.add_text_box(
        98, 352, 324, 195,
        [
            {"runs": [{"text": "Team Name: ", "size": 13.5, "color": "94A3B8"}, {"text": "Error 404", "size": 16, "bold": True, "color": "FFFFFF"}], "space_after": 10},
            {"runs": [{"text": "Team Lead: ", "size": 13.5, "color": "94A3B8"}, {"text": "Karan Raj", "size": 15, "bold": True, "color": "10B981"}], "space_after": 10},
            {"runs": [{"text": "Team Members: ", "size": 13, "color": "94A3B8"}, {"text": "Karan Raj (+ Team Slots)", "size": 13, "color": "E2E8F0"}], "space_after": 10},
            {"runs": [{"text": "Institution: ", "size": 13, "color": "94A3B8"}, {"text": "[College Name - Editable]", "size": 13, "color": "FBBF24"}], "space_after": 10},
            {"text": "Built & tested with live Android APK + Embedded Ktor Web Server + Standalone HTML Desktop Dock.", "size": 11.5, "color": "94A3B8", "space_after": 0}
        ]
    )

    # Card 2: Chosen Track (Loki)
    s1.add_rect(464, 305, 352, 255, fill_hex="111C33", border_hex="10B981", border_pt=1.5, radius_adj=4000)
    s1.add_rect(464, 305, 352, 38, fill_hex="0F332B", shape_type="rect")
    s1.add_text_box(
        478, 310, 324, 30,
        [{"text": "02 • CHOSEN HACKATHON TRACK", "size": 12.5, "bold": True, "color": "10B981"}],
        pad_l=4, pad_t=2
    )
    s1.add_text_box(
        478, 352, 324, 195,
        [
            {"text": "Track 02: Agentic AI & Web Development (Loki)", "size": 15.5, "bold": True, "color": "10B981", "space_after": 8},
            {"text": "• Autonomous Multi-Branch AI Agent:", "size": 12.5, "bold": True, "color": "FFFFFF", "space_after": 2},
            {"text": "  Dynamically routes /ask & /wiki across 64-bit SimHash cache, LAN Ollama LLMs & 1-bar GZIP micro-packets.", "size": 11.5, "color": "CBD5E1", "space_after": 8},
            {"text": "• Full-Stack Embedded Web Platform:", "size": 12.5, "bold": True, "color": "FFFFFF", "space_after": 2},
            {"text": "  Zero-install :8080 WebChat + AirChat-Drop.html for instant Laptop-to-Phone file cards & 2-way clipboard.", "size": 11.5, "color": "CBD5E1", "space_after": 0}
        ]
    )

    # Card 3: Key Differentiators at a Glance
    s1.add_rect(844, 305, 352, 255, fill_hex="111C33", border_hex="F59E0B", border_pt=1.5, radius_adj=4000)
    s1.add_rect(844, 305, 352, 38, fill_hex="3B2810", shape_type="rect")
    s1.add_text_box(
        858, 310, 324, 30,
        [{"text": "03 • WHY JUDGES WILL LOVE IT", "size": 12.5, "bold": True, "color": "FBBF24"}],
        pad_l=4, pad_t=2
    )
    s1.add_text_box(
        858, 352, 324, 195,
        [
            {"text": "✓ Zero-QR Laptop ↔ Phone Pairing (<1.5s)", "size": 12.5, "bold": True, "color": "F8FAFC", "space_after": 6},
            {"text": "✓ Interactive File Cards + 2-Button Live Clipboard (No WhatsApp-to-self needed)", "size": 12, "color": "CBD5E1", "space_after": 6},
            {"text": "✓ 115-Byte AI & Wikipedia RAG Answers (76-92% data saved on 1-2 bar towers)", "size": 12, "color": "CBD5E1", "space_after": 6},
            {"text": "✓ 0% Internet Local-LLM Harvesting (Auto-discovers Laptop Ollama :11434)", "size": 12, "color": "CBD5E1", "space_after": 6},
            {"text": "✓ Rule 10 Compliant: Complete working APK ready for live 8-hr Grand Finale demo!", "size": 12, "bold": True, "color": "FBBF24", "space_after": 0}
        ]
    )

    # Bottom Callout Strip
    s1.add_text_box(
        84, 582, 1112, 48,
        [{"text": "⚡ Core Thesis: True resilient communication and AI assistance should never fail just because a peer lacks an app install, a QR scanner, or a 5G tower.", "size": 13, "bold": True, "color": "E2E8F0", "align": "ctr"}],
        fill_hex="13203B", border_hex="334155", border_pt=1.0, shape_type="roundRect", radius_adj=10000, anchor="ctr"
    )
    s1.add_footer(1)
    slides.append(s1)

    # =========================================================================
    # SLIDE 2: THE PROBLEM & WHO IT AFFECTS (Rubric Item 2)
    # =========================================================================
    s2 = SlideBuilder()
    s2.add_header(
        2, "PROBLEM STATEMENT",
        "The Problem: 3 Major Failures in Everyday & Last-Mile Connectivity",
        "Why existing file sharing, offline mesh messengers, and cloud AI tools break down in real student, rural & field workflows"
    )

    prob_cards = [
        (
            48, "EF4444", "3A1219",
            "PROBLEM 1: HIGH-FRICTION LAPTOP ↔ PHONE SHARING",
            "Why do we still 'Message Ourselves on WhatsApp'?",
            [
                "• Text & Clipboard Gap: Moving a code snippet, link, or OTP from laptop to phone requires logging into WhatsApp Web, Telegram, or email.",
                "• File Transfer Failures: QuickShare & AirDrop are OS-locked or fail across Windows/Linux/Android subnets; cloud drives waste double bandwidth.",
                "• Privacy Risk: Sensitive passwords, keys & personal files are forced through third-party cloud servers just to travel 20 cm across a desk."
            ]
        ),
        (
            464, "F59E0B", "3A260E",
            "PROBLEM 2: THE MESH APP 'ADOPTION & QR WALL'",
            "Why BitChat & Traditional Offline Mesh Apps Fail in Groups",
            [
                "• The 'Install-First' Deadlock: Traditional P2P mesh apps require EVERY participant to pre-install the native APK before a single message can be sent.",
                "• Laptop & iOS Exclusion: Standard Android mesh apps lock out laptops and iPhones in mixed classrooms or hackathons.",
                "• High Setup Friction: Typing raw IP:Port addresses or scanning camera QR codes creates massive friction when pairing quickly."
            ]
        ),
        (
            880, "38BDF8", "0E293D",
            "PROBLEM 3: AI BLACKOUT IN 1-2 BAR & DEAD ZONES",
            "Cloud LLMs Are Useless When Bandwidth Collapses",
            [
                "• Bloated JSON Payloads: Standard AI APIs demand continuous 4G/5G connections and exchange 4 KB – 15 KB of verbose JSON per turn.",
                "• 1-2 Bar Tower Dropouts: In rural India, crowded college fests, trains, or disaster zones, TCP streams reset mid-response and fail completely.",
                "• Zero Offline Intelligence: Existing mesh tools carry raw text only—offering zero AI reasoning, factual Wikipedia lookup, or translation offline."
            ]
        )
    ]

    for (x, border_c, hdr_c, tag, headline, bullets) in prob_cards:
        s2.add_rect(x, 142, 368, 365, fill_hex="0F172A", border_hex=border_c, border_pt=1.5, radius_adj=3500)
        s2.add_rect(x, 142, 368, 40, fill_hex=hdr_c, shape_type="rect")
        s2.add_text_box(x + 14, 147, 340, 30, [{"text": tag, "size": 11.5, "bold": True, "color": border_c}])
        p_list = [{"text": headline, "size": 14.5, "bold": True, "color": "FFFFFF", "space_after": 10}]
        for b in bullets:
            p_list.append({"text": b, "size": 12, "color": "CBD5E1", "space_after": 8})
        s2.add_text_box(x + 14, 192, 340, 305, p_list)

    # Bottom Section: WHO IT AFFECTS
    s2.add_rect(48, 524, 1184, 138, fill_hex="111C33", border_hex="10B981", border_pt=1.5, radius_adj=3500)
    s2.add_text_box(
        68, 534, 1144, 28,
        [{"text": "WHO DOES THIS AFFECT? (TARGET STAKEHOLDERS & SCALE OF PAIN)", "size": 13, "bold": True, "color": "10B981"}],
        pad_l=0, pad_t=0
    )

    stakeholders = [
        (68, "65M+ College Students & Devs", "Need instant zero-login laptop ↔ phone clipboard, code & file drops in labs and hostels where campus Wi-Fi isolates clients."),
        (456, "400M+ Rural & 1-2 Bar Users", "Live in weak cellular zones (1-2 towers) where standard AI assistants, Wikipedia & weather portals fail to load."),
        (844, "Field Engineers & Disaster Teams", "Operate in mines, treks, floods & congested events where zero-install mesh chat and offline first-aid/technical AI are critical.")
    ]
    for (sx, stitle, sdesc) in stakeholders:
        s2.add_text_box(
            sx, 566, 368, 86,
            [
                {"text": f"▸ {stitle}", "size": 13.5, "bold": True, "color": "38BDF8", "space_after": 4},
                {"text": sdesc, "size": 11.5, "color": "E2E8F0", "space_after": 0}
            ],
            fill_hex="0B1324", border_hex="1E3A5F", border_pt=1.0, shape_type="roundRect", radius_adj=6000
        )

    s2.add_footer(2)
    slides.append(s2)

    # =========================================================================
    # SLIDE 3: THE SOLUTION (Rubric Item 3A)
    # =========================================================================
    s3 = SlideBuilder()
    s3.add_header(
        3, "THE SOLUTION",
        "Our Solution: AirChat — Pocket Web Cloud + Low-Signal Agentic Mesh",
        "One 8.4 MB Android app turns any phone into a Zero-Install Laptop/Web Dock, Multi-Transport Mesh Router & 4-Stage Agentic AI Gateway"
    )

    sol_cards = [
        (
            48, "10B981", "0C2E27",
            "1. ZERO-INSTALL LAPTOP & WEB DOCK",
            "AirChat-Drop.html + :8080 Ktor Web Portal",
            [
                "• 18 KB Standalone HTML Dock: Drop AirChat-Drop.html on any laptop once—connects forever without installing any desktop software.",
                "• 2-Button Live Clipboard: Auto-syncs phone clipboard to laptop in background; features clean '📋 Copy' & '📲 Send to Phone' buttons.",
                "• Interactive File Cards: Shared photos, audio, PDFs & APKs render as rich cards with instant preview, '⬇️ Download File' & '↗️ Open' buttons—never raw text or console logs.",
                "• Hybrid LAN + Cloud PIN Fallback: Uses full-speed local Wi-Fi HTTP (/upload) first; seamlessly falls back to 6-Digit PIN Cloud Bridge PUT across networks."
            ]
        ),
        (
            464, "38BDF8", "0F2942",
            "2. ZERO-QR AUTO-DISCOVERY & BLE MESH",
            "Sub-1.5s Pairing with 0 Camera Scans",
            [
                "• Zero-QR Parallel Subnet Race: Laptop automatically probes saved LAN IPs, Android Hotspot gateways (192.168.43.1 / 49.1) & DHCP subnet neighbors in <1.5 seconds.",
                "• BLE 0xFEAC 1-Tap Bridge: Broadcasts hotspot SSID, password & 6-digit Room PIN over Bluetooth Low Energy GATT so nearby phones auto-join in 1 tap.",
                "• Everyone Can Join (Zero Exclusion): Peers without the APK simply open http://<host-ip>:8080 in Chrome/Safari for full chat, voice room, canvas & file sharing!",
                "• Viral Offline APK Seeding: Host serves its own APK at /download so anyone can install offline."
            ]
        ),
        (
            880, "A855F7", "2B1447",
            "3. 4-STAGE AGENTIC AI & WIKI RAG",
            "Intelligent Answers in 0% to 1-Bar Signal",
            [
                "• Sticky Slash-Command Chips (/ask, /wiki, /weather, /tr): Mode stays pinned so users can ask follow-up questions effortlessly.",
                "• Live Wikipedia CirrusSearch RAG: Full-text search + snippet extraction grounds /ask & /wiki to answer factual queries (e.g., 'captain of Mumbai Indians') accurately.",
                "• 4-Tier Autonomous Agent Routing: Dynamically chooses between (1) 0-Byte SimHash LSH Cache, (2) Offline Laptop LAN Ollama/LM-Studio, (3) 115-Byte GZIP 1-Bar Cellular Micro-Packets, and (4) Dead-Zone Auto-Retry Queue."
            ]
        )
    ]

    for (x, border_c, hdr_c, tag, headline, bullets) in sol_cards:
        s3.add_rect(x, 142, 368, 435, fill_hex="0F172A", border_hex=border_c, border_pt=1.5, radius_adj=3500)
        s3.add_rect(x, 142, 368, 40, fill_hex=hdr_c, shape_type="rect")
        s3.add_text_box(x + 14, 147, 340, 30, [{"text": tag, "size": 11.5, "bold": True, "color": border_c}])
        p_list = [{"text": headline, "size": 14, "bold": True, "color": "FFFFFF", "space_after": 10}]
        for b in bullets:
            p_list.append({"text": b, "size": 11.5, "color": "CBD5E1", "space_after": 8})
        s3.add_text_box(x + 14, 190, 340, 378, p_list)

    # Bottom Summary Strip
    s3.add_text_box(
        48, 594, 1184, 64,
        [
            {"runs": [
                {"text": "Unified Wire Protocol & Clean Chat Experience: ", "size": 13, "bold": True, "color": "10B981"},
                {"text": "All internal control packets (dock_discover, sys_identity, E2E1 encrypted frames, clipboard_sync) are silently handled by the wire unwrapper—keeping the user chat 100% human, clean, and interactive.", "size": 12.5, "color": "F8FAFC"}
            ], "align": "ctr"}
        ],
        fill_hex="111C33", border_hex="10B981", border_pt=1.2, shape_type="roundRect", radius_adj=8000, anchor="ctr"
    )

    s3.add_footer(3)
    slides.append(s3)

    # =========================================================================
    # SLIDE 4: ARCHITECTURE & WORKFLOW DIAGRAM (Rubric Item 3B)
    # =========================================================================
    s4 = SlideBuilder()
    s4.add_header(
        4, "SYSTEM ARCHITECTURE & DATA FLOW",
        "How AirChat Works: Multi-Transport & Agentic AI Flow Diagram",
        "End-to-end architecture connecting Zero-Install Web Clients, Hybrid Mesh Transports, and the 4-Stage Agentic AI Pipeline"
    )

    # Tier 1 Column (Left): Client Edge Layer
    s4.add_rect(48, 140, 310, 515, fill_hex="0D1526", border_hex="38BDF8", border_pt=1.5, radius_adj=3000)
    s4.add_text_box(62, 148, 282, 30, [{"text": "LAYER 1: CLIENT EDGE (ZERO INSTALL)", "size": 12, "bold": True, "color": "38BDF8", "align": "ctr"}])

    edge_nodes = [
        (188, "Laptop Desktop Dock", "AirChat-Drop.html (18 KB)\n• Zero-QR Auto-Discovery (<1.5s)\n• 2-Way Live Clipboard (Copy / Send)\n• Drag & Drop File Cards (/upload)"),
        (336, "Any Phone / Tablet Browser", "http://<phone-ip>:8080\n• Zero-APK Full WebChat Portal\n• Live Voice Room, Polls & Canvas\n• Sticky /ask, /wiki, /weather Chips"),
        (484, "Peer Android Mesh Nodes", "AirChat Native APK\n• BLE 5.0 GATT (0xFEAC) Auto-Join\n• Raw Wi-Fi TCP (:8888) 7-Hop Flood\n• 6-Digit PIN AES-256-GCM Bridge")
    ]
    for (ny, ntitle, ndesc) in edge_nodes:
        s4.add_text_box(
            64, ny, 278, 132,
            [
                {"text": ntitle, "size": 13, "bold": True, "color": "FFFFFF", "space_after": 4},
                {"text": ndesc, "size": 11, "color": "CBD5E1", "space_after": 0}
            ],
            fill_hex="132238", border_hex="2563EB", border_pt=1.0, shape_type="roundRect", radius_adj=5000
        )

    # Arrows Layer 1 -> Layer 2
    for ay in [242, 390, 538]:
        s4.add_text_box(360, ay, 48, 30, [{"text": "⇄", "size": 20, "bold": True, "color": "10B981", "align": "ctr"}], pad_l=0, pad_r=0)

    # Tier 2 Column (Center): Host Phone Mesh & Web Core
    s4.add_rect(410, 140, 360, 515, fill_hex="0D1526", border_hex="10B981", border_pt=1.5, radius_adj=3000)
    s4.add_text_box(424, 148, 332, 30, [{"text": "LAYER 2: HOST PHONE CORE ENGINE", "size": 12, "bold": True, "color": "10B981", "align": "ctr"}])

    core_blocks = [
        (188, "Embedded Ktor CIO Server (:8080)", "• Serves WebPortal, /dock & /download APK\n• Multipart /upload & HTTP Range /files/{name}\n• Private-Network CORS + WebSocket Hub"),
        (308, "MeshRouter & Wire Packet Unwrapper", "• LRU 2,000-ID Deduplication & Token Bucket\n• Filters dock_discover / sys_identity / E2E1\n• Routes structured MeshPacket.Chat(@web/@cloud)"),
        (428, "Dual-NIC Cellular + Wi-Fi Keep-Alive", "• Binds local sockets to Hotspot/LAN while keeping 4G/5G Cellular alive in parallel"),
        (528, "Zero-Knowledge 6-Digit PIN Cloud Bridge", "• PBKDF2 + AES-256-GCM encrypted relay stream\n• Binary PUT file attachment caching to disk")
    ]
    for (cy, ctitle, cdesc) in core_blocks:
        bh = 104 if cy < 420 else (84 if cy == 428 else 108)
        s4.add_text_box(
            426, cy, 328, bh,
            [
                {"text": ctitle, "size": 12.5, "bold": True, "color": "10B981", "space_after": 3},
                {"text": cdesc, "size": 10.8, "color": "E2E8F0", "space_after": 0}
            ],
            fill_hex="11262B", border_hex="10B981", border_pt=1.0, shape_type="roundRect", radius_adj=5000
        )

    # Arrows Layer 2 -> Layer 3
    for ay in [242, 390, 538]:
        s4.add_text_box(772, ay, 48, 30, [{"text": "➔", "size": 20, "bold": True, "color": "F59E0B", "align": "ctr"}], pad_l=0, pad_r=0)

    # Tier 3 Column (Right): 4-Stage Agentic AI Decision Pipeline
    s4.add_rect(822, 140, 410, 515, fill_hex="0D1526", border_hex="F59E0B", border_pt=1.5, radius_adj=3000)
    s4.add_text_box(836, 148, 382, 30, [{"text": "LAYER 3: 4-STAGE AGENTIC AI WORKFLOW", "size": 12, "bold": True, "color": "FBBF24", "align": "ctr"}])

    ai_stages = [
        (188, "FBBF24", "STAGE 1: 64-Bit SimHash + 4-Band LSH Cache", "• Computes 64-bit Charikar SimHash on n-grams\n• Fuzzy-matches paraphrased questions (Hamming ≤ 10)\n• Result: 0.3 ms latency • 0 Bytes Internet Used"),
        (304, "A855F7", "STAGE 2: Offline Laptop Local-LLM Mesh Probe", "• Probes connected LAN peers on :11434 (Ollama) & :1234 (LM Studio) for Q4_K_M models (Qwen/Llama)\n• Result: Full LLM reasoning with 0% Internet"),
        (420, "38BDF8", "STAGE 3: 1-Bar Micro-Packet + Wiki RAG Race", "• Prompt Entropy Quantization (-45% tokens)\n• Live Wikipedia CirrusSearch Full-Text RAG injection\n• RFC 1951 Dict-Deflate (~115B/MTU) + Stream Salvage"),
        (548, "10B981", "STAGE 4: Dead-Zone Watcher & Auto-Flush", "• Queues unanswered queries during 0-bar blackouts\n• Auto-resolves & broadcasts when 1-bar or LAN returns")
    ]
    for (sy, scolor, stitle, sdesc) in ai_stages:
        sh = 104 if sy < 420 else (116 if sy == 420 else 92)
        s4.add_text_box(
            838, sy, 378, sh,
            [
                {"text": stitle, "size": 12, "bold": True, "color": scolor, "space_after": 3},
                {"text": sdesc, "size": 10.5, "color": "E2E8F0", "space_after": 0}
            ],
            fill_hex="1A1829", border_hex=scolor, border_pt=1.0, shape_type="roundRect", radius_adj=5000
        )

    s4.add_footer(4)
    slides.append(s4)

    # =========================================================================
    # SLIDE 5: DEEP-DIVE AGENTIC AI & COMPRESSION MATH (Track 02 Core)
    # =========================================================================
    s5 = SlideBuilder()
    s5.add_header(
        5, "AGENTIC AI & MATHEMATICAL INNOVATION",
        "Under the Hood: Micro-Packet AI Codec & Wikipedia RAG Engine",
        "How we achieve high-intelligence factual & coding answers over 1-2 bar towers or 0% internet (MicroPacketAiCodec.kt)"
    )

    math_cards = [
        (
            48, 142, 576, 240, "38BDF8",
            "1. PROMPT ENTROPY QUANTIZATION & SHANNON TELEMETRY",
            [
                "• Linguistic Stopword & Filler Pruning: Strips zero-entropy conversational prefixes ('can you please explain to me...') while preserving negation, numbers, code operators, and named entities.",
                "• Real-Time Shannon Entropy Measurement: Computes H(X) = -Σ P(x) log₂ P(x) bits/char on every payload.",
                "• Telegraphic Output Constraint: Instructs the model to emit high-density facts or code (≤45 words), cutting raw token count by 60% without losing answer accuracy."
            ]
        ),
        (
            656, 142, 576, 240, "10B981",
            "2. 64-BIT CHARIKAR SIMHASH + 4-BAND LSH SEMANTIC CACHE",
            [
                "• Locality-Sensitive Hashing (LSH): Extracts character 3-grams + stemmed word 2-grams, weights them via FNV-1a 64-bit hashes, and projects into a 64-bit fingerprint.",
                "• 4-Band × 16-Bit Inverted Index: Enables O(1) candidate lookup and matches paraphrased questions within Hamming Distance ≤ 10 (≥84% bit similarity).",
                "• Self-Healing Cache Guard (v3): Automatically blocks error/fallback strings from being cached so transient network drops never poison future lookups."
            ]
        ),
        (
            48, 402, 576, 250, "A855F7",
            "3. LIVE WIKIPEDIA CIRRUSSEARCH RAG GROUNDING",
            [
                "• Beyond Prefix OpenSearch: Standard Wikipedia OpenSearch fails on natural questions like 'captain of mumbai indian'. We implemented Wikipedia's full-text CirrusSearch API (action=query&list=search&srinfo=suggestion).",
                "• Snippet + Summary RAG Injection: Extracts top matching article snippets + REST v1 page summaries and injects them as live grounding context into /ask.",
                "• Zero Hallucination on Current Facts: Even lightweight models answer factual & sports/science queries accurately with verifiable Wikipedia revision timestamps."
            ]
        ),
        (
            656, 402, 576, 250, "F59E0B",
            "4. RFC 1951 DICTIONARY-DEFLATE + 1-BAR STREAM SALVAGE",
            [
                "• Pre-Seeded 1.5 KB Domain Dictionary: Pre-warms Deflater(BEST_COMPRESSION) with common English, programming (fun, val, return, HTTP, TCP) & medical first-aid n-grams.",
                "• Single-MTU Micro-Packets (~110–180 Bytes): Compresses typical AI responses by 76%–92%, fitting inside a single BLE or low-MTU cellular packet.",
                "• Partial-Buffer Stream Recovery: If a weak 1-bar tower resets the TCP stream after delivering ≥40 chars, AirChat salvages the partial buffer instead of throwing an error!"
            ]
        )
    ]

    for (x, y, w, h, color, title, bullets) in math_cards:
        s5.add_rect(x, y, w, h, fill_hex="0F172A", border_hex=color, border_pt=1.5, radius_adj=3500)
        p_list = [{"text": title, "size": 13.5, "bold": True, "color": color, "space_after": 8}]
        for b in bullets:
            p_list.append({"text": b, "size": 11.5, "color": "E2E8F0", "space_after": 6})
        s5.add_text_box(x + 16, y + 14, w - 32, h - 24, p_list)

    s5.add_footer(5)
    slides.append(s5)

    # =========================================================================
    # SLIDE 6: TECH COMPONENTS (Rubric Item 4)
    # =========================================================================
    s6 = SlideBuilder()
    s6.add_header(
        6, "TECH COMPONENTS",
        "Hardware, Software, Tools & AI Models Stack",
        "Complete production-grade stack built natively in Kotlin, Jetpack Compose, Ktor CIO & HTML5 without heavy external dependencies"
    )

    tech_quadrants = [
        (
            48, 142, "38BDF8", "0E293D",
            "1. WEB PLATFORM & FRONTEND STACK",
            [
                "• Embedded Full-Stack Web Portal (WebPortalTemplate.kt): Served at http://<phone-ip>:8080 with zero external CDN dependencies (works 100% offline).",
                "• Standalone Desktop Dock (AirChat-Drop.html): 18 KB single-file HTML5 app with Parallel Subnet Auto-Discovery, WebSockets (/ws), & SSE (EventSource).",
                "• Interactive Media & Collaboration: File/Image/Audio Cards, 2-Way Live Clipboard, HTML5 Multi-User Canvas, Live Polls & Web Audio Voice Rooms."
            ]
        ),
        (
            656, 142, "10B981", "0D2E26",
            "2. ANDROID NATIVE & EMBEDDED SERVER CORE",
            [
                "• Language & UI: 100% Kotlin + Jetpack Compose (Material 3 Dynamic Color, Adaptive Layouts, Edge-to-Edge).",
                "• Embedded Web Server: Ktor CIO Engine (:8080) with Private-Network Access CORS, HTTP Byte-Range streaming & Multipart /upload.",
                "• Local Persistence: Room SQLite Database (MeshChatDatabase) with store-and-forward offline outbox & automatic cache pruning."
            ]
        ),
        (
            48, 396, "A855F7", "26133F",
            "3. AI MODELS, RAG & COMPRESSION CODECS",
            [
                "• Offline Local-LLM Compute Mesh: Direct LAN HTTP integration with Ollama (:11434) & LM Studio (:1234) running quantized Q4_K_M models (Qwen-2.5-3B / Llama-3.2-3B).",
                "• Low-Signal Cloud AI & RAG: OpenAI-compatible POST endpoint + Wikipedia CirrusSearch Full-Text API + Open-Meteo Weather & Multi-Language Translator.",
                "• Custom MicroPacketAiCodec: 64-bit Charikar SimHash, 4-Band LSH index, Shannon Entropy Quantizer & RFC 1951 Preset-Dictionary Deflate."
            ]
        ),
        (
            656, 396, "F59E0B", "38240E",
            "4. HARDWARE RADIOS & CRYPTOGRAPHY",
            [
                "• Hardware Required: Standard Android Smartphones (Android 8.0+) + any Laptop/Browser (100% BYOD—no extra IoT dongles needed).",
                "• Multi-Radio Mesh Stack: Android BLE 5.0 GATT Server & Scanner (0xFEAC custom characteristic), Local-Only Wi-Fi Hotspot, Raw TCP (:8888) & UDP Discovery.",
                "• Dual-NIC Cellular Keep-Alive: ConnectivityManager TRANSPORT_CELLULAR binding.",
                "• Zero-Knowledge Security: PBKDF2-HMAC-SHA256 + AES-256-GCM & Ed25519 signing."
            ]
        )
    ]

    for (x, y, border_c, hdr_c, title, bullets) in tech_quadrants:
        s6.add_rect(x, y, 576, 236, fill_hex="0F172A", border_hex=border_c, border_pt=1.5, radius_adj=3500)
        s6.add_rect(x, y, 576, 36, fill_hex=hdr_c, shape_type="rect")
        s6.add_text_box(x + 14, y + 4, 548, 28, [{"text": title, "size": 12, "bold": True, "color": border_c}])
        p_list = []
        for b in bullets:
            p_list.append({"text": b, "size": 11.5, "color": "E2E8F0", "space_after": 6})
        s6.add_text_box(x + 14, y + 44, 548, 184, p_list)

    # Bottom Tooling Ribbon
    s6.add_text_box(
        48, 642, 1184, 30,
        [{"text": "Build & Verification Toolchain: Gradle Kotlin DSL (AGP) • KSP • ZXing QR Fallback • Robolectric JVM Test Suite • Zero Paid API Keys Required", "size": 11.5, "bold": True, "color": "38BDF8", "align": "ctr"}],
        fill_hex="0D1B2E", border_hex="1E3A5F", border_pt=1.0, shape_type="roundRect", radius_adj=12000, anchor="ctr"
    )

    s6.add_footer(6)
    slides.append(s6)

    # =========================================================================
    # SLIDE 7: WORKING PROTOTYPE & REAL BENCHMARKS (Rule 10 Proof)
    # =========================================================================
    s7 = SlideBuilder()
    s7.add_header(
        7, "WORKING PROTOTYPE & BENCHMARKS",
        "Rule 10 Ready: Live Prototype Verification & Measured Benchmarks",
        "Not just a concept deck—AirChat is compiled, tested across Laptop + Android over Wi-Fi & 5G, and ready for the 8-hour finale"
    )

    # Left Column: Verified Live Features
    s7.add_rect(48, 142, 560, 510, fill_hex="0F172A", border_hex="10B981", border_pt=1.5, radius_adj=3500)
    s7.add_rect(48, 142, 560, 40, fill_hex="0D2E26", shape_type="rect")
    s7.add_text_box(64, 147, 528, 30, [{"text": "WHAT IS BUILT, TESTED & WORKING TODAY", "size": 12.5, "bold": True, "color": "10B981"}])

    proto_items = [
        ("✓ Interactive File Cards (Phone ↔ Laptop)", "Files shared via Local Wi-Fi (/upload) or 6-Digit PIN Cloud Bridge (PUT) render as rich Image/Audio/File Cards with preview, Download & Open actions."),
        ("✓ Zero-QR 2-Way Live Clipboard", "Phone clipboard auto-syncs to AirChat-Drop.html every 2.8s; simplified 2-button UI ('📋 Copy' & '📲 Send to Phone') with zero chat spam."),
        ("✓ Factual Wikipedia RAG + /ask AI", "Verified on live queries like '/wiki captain of mumbai indian' & '/ask captain of mumbai indian' using CirrusSearch full-text snippets + LLM synthesis."),
        ("✓ Wire Packet Sanitization & Deduplication", "Unwraps nested JSON envelopes and filters dock_discover, sys_identity, E2E1 frames & attachment.json so chat stays 100% clean."),
        ("✓ Offline Laptop Ollama (:11434) Auto-Bridge", "Automatically routes mesh /ask queries to any laptop running Ollama or LM Studio on the local hotspot with 0% internet.")
    ]
    py = 192
    for (ptitle, pdesc) in proto_items:
        s7.add_text_box(
            64, py, 528, 84,
            [
                {"text": ptitle, "size": 12.5, "bold": True, "color": "38BDF8", "space_after": 2},
                {"text": pdesc, "size": 11, "color": "CBD5E1", "space_after": 0}
            ],
            fill_hex="132038", border_hex="1E3A5F", border_pt=1.0, shape_type="roundRect", radius_adj=5000
        )
        py += 90

    # Right Column: Quantitative Benchmarks Table
    s7.add_rect(632, 142, 600, 510, fill_hex="0F172A", border_hex="38BDF8", border_pt=1.5, radius_adj=3500)
    s7.add_rect(632, 142, 600, 40, fill_hex="0E293D", shape_type="rect")
    s7.add_text_box(648, 147, 568, 30, [{"text": "MEASURED ENGINEERING BENCHMARKS", "size": 12.5, "bold": True, "color": "38BDF8"}])

    metrics = [
        ("Laptop ↔ Phone Discovery", "< 1.5 Seconds", "Zero-QR Parallel Subnet Probe vs 25s manual QR/IP entry", "10B981"),
        ("AI Response Wire Payload", "115 – 185 Bytes", "76%–92% smaller than 4.5 KB standard JSON API (Fits 1 MTU)", "38BDF8"),
        ("Offline SimHash Cache Hit", "0.3 ms  (0 Bytes)", "64-Bit LSH fuzzy match (Hamming ≤ 10) for paraphrased queries", "FBBF24"),
        ("Local Wi-Fi File Transfer", "25 – 45 MB/s", "Direct Ktor HTTP stream with Private-Network CORS & Range resume", "A855F7"),
        ("6-Digit PIN Cloud Bridge RTT", "180 – 320 ms", "Cross-network fallback with binary PUT attachments & AES-256-GCM", "10B981"),
        ("Total Android APK Footprint", "8.4 MB", "Includes Ktor Server, Web Portal, BLE Mesh, Room DB & AI Codec", "38BDF8")
    ]
    my = 194
    for (mname, mval, msub, mcol) in metrics:
        s7.add_rect(648, my, 568, 68, fill_hex="131F35", border_hex="1E293B", border_pt=1.0, radius_adj=5000)
        s7.add_text_box(
            660, my + 6, 340, 56,
            [
                {"text": mname, "size": 12.5, "bold": True, "color": "F8FAFC", "space_after": 2},
                {"text": msub, "size": 10.2, "color": "94A3B8", "space_after": 0}
            ],
            pad_l=0, pad_t=0
        )
        s7.add_text_box(
            1010, my + 12, 194, 44,
            [{"text": mval, "size": 14, "bold": True, "color": mcol, "align": "ctr"}],
            fill_hex="091220", border_hex=mcol, border_pt=1.2, shape_type="roundRect", radius_adj=8000, anchor="ctr"
        )
        my += 75

    s7.add_footer(7)
    slides.append(s7)

    # =========================================================================
    # SLIDE 8: IMPACT — EXPECTED BENEFIT, COST & SCALE (Rubric Item 5)
    # =========================================================================
    s8 = SlideBuilder()
    s8.add_header(
        8, "IMPACT: BENEFIT, COST & SCALE",
        "Expected Impact: Real-World Benefit, Near-Zero Cost & Viral Scale",
        "Quantifying how AirChat empowers students, rural communities, and emergency responders at ₹0 server infrastructure cost"
    )

    impact_cols = [
        (
            48, "10B981", "0C2E27",
            "1. EXPECTED BENEFIT",
            "Measurable Value Across 3 User Segments",
            [
                "• Academic & Developer Productivity: Saves 15–20 mins/day per student by replacing WhatsApp-to-self and cable transfers with instant Zero-QR clipboard & file cards.",
                "• Digital Inclusion in 1–2 Bar Villages: Enables students and farmers in weak-signal zones to query Wikipedia (/wiki), AI (/ask), weather (/weather) & translations (/tr) where normal websites time out.",
                "• Disaster & Dead-Zone Resilience: Provides autonomous off-grid communication, GPS radar, SOS siren & offline first-aid AI when floods or storms knock out cell towers."
            ],
            "92% Faster Cross-Device Workflow"
        ),
        (
            464, "38BDF8", "0E293D",
            "2. COST EFFICIENCY",
            "Why Our Marginal Infrastructure Cost is ~₹0",
            [
                "• ₹0 Cloud Hosting for Local Mesh & Web Drop: Every smartphone acts as its own Ktor web server (:8080) and mesh relay—eliminating AWS/GCP server bills.",
                "• 90% Reduction in Cellular AI Data Cost: RFC 1951 Dictionary-Deflate + SimHash LSH caching allows 10,000+ AI answers in ~1.5 MB of total mobile data.",
                "• ₹0 Extra Hardware Cost (BYOD): Runs on any existing Android 8.0+ smartphone and any laptop browser without external LoRa or ESP32 dongles.",
                "• Free Offline Compute Harvesting: Uses existing laptop GPUs/CPUs (Ollama) for 0-cost local LLM inference."
            ],
            "₹0 Server Cost • 90% Data Saved"
        ),
        (
            880, "F59E0B", "3A250E",
            "3. VIRAL SCALABILITY",
            "Exponential Deployment Without Internet",
            [
                "• Zero-Internet Viral APK Seeding: Any phone running AirChat serves its own installer at http://<phone-ip>:8080/download—1 seed phone can onboard 50+ devices in a classroom or village in 2 minutes offline.",
                "• Zero-Install Browser Onboarding: Up to 32 web clients can join a single host phone simultaneously via browser without downloading anything.",
                "• Density-Aware 7-Hop Mesh Relay: Probabilistic broadcast thinning scales smoothly from 2 devices on a desk to 200+ peers at a college fest."
            ],
            "1 Phone → 50+ Peers in 2 Mins"
        )
    ]

    for (x, border_c, hdr_c, tag, headline, bullets, badge_txt) in impact_cols:
        s8.add_rect(x, 142, 368, 510, fill_hex="0F172A", border_hex=border_c, border_pt=1.5, radius_adj=3500)
        s8.add_rect(x, 142, 368, 40, fill_hex=hdr_c, shape_type="rect")
        s8.add_text_box(x + 14, 147, 340, 30, [{"text": tag, "size": 12, "bold": True, "color": border_c}])
        p_list = [{"text": headline, "size": 14, "bold": True, "color": "FFFFFF", "space_after": 10}]
        for b in bullets:
            p_list.append({"text": b, "size": 11.5, "color": "CBD5E1", "space_after": 8})
        s8.add_text_box(x + 14, 192, 340, 390, p_list)
        s8.add_text_box(
            x + 18, 594, 332, 42,
            [{"text": badge_txt, "size": 13, "bold": True, "color": border_c, "align": "ctr"}],
            fill_hex="091220", border_hex=border_c, border_pt=1.2, shape_type="roundRect", radius_adj=10000, anchor="ctr"
        )

    s8.add_footer(8)
    slides.append(s8)

    # =========================================================================
    # SLIDE 9: REVENUE MODEL & SUSTAINABILITY (Rubric Item 6)
    # =========================================================================
    s9 = SlideBuilder()
    s9.add_header(
        9, "REVENUE MODEL",
        "Revenue Model: How AirChat Earns Money & Sustains Growth",
        "A pragmatic B2B2C monetization engine with ~88% gross margins powered by edge compute & peer-to-peer bandwidth offloading"
    )

    rev_cards = [
        (
            48, "10B981", "0C2E27",
            "STREAM 1: B2B CAMPUS & FIELD-OPS SAAS (60%)",
            "₹25,000 – ₹75,000 / Year per Organization",
            [
                "• Target Customers: Engineering colleges, hospitals, underground mines, construction sites, remote solar/wind farms & logistics fleets.",
                "• Paid Value-Add: Custom offline Domain-RAG knowledge packs (e.g., site safety SOPs, medical protocols, campus manuals), admin fleet telemetry dashboard & private enterprise encryption keys.",
                "• Why They Pay: Works during internet outages & inside concrete basements with zero recurring cloud token bills."
            ]
        ),
        (
            464, "38BDF8", "0E293D",
            "STREAM 2: 'ZERO-WIFI' EVENT & FEST SUITE (25%)",
            "₹10,000 / Event  or  ₹40,000 / Annual Club Pass",
            [
                "• Target Customers: Hackathons, college cultural/tech fests, large conferences & rural training camps where venue Wi-Fi collapses under 500+ users.",
                "• Paid Value-Add: Branded zero-install :8080 attendee portal for live announcements, instant file/slide drops, real-time polls, Q&A & local AI event assistant.",
                "• Fast Acquisition: Student clubs & hackathon organizers experience the product firsthand and convert into campus ambassadors."
            ]
        ),
        (
            880, "A855F7", "26133F",
            "STREAM 3: FREEMIUM 'AIRCHAT PRO' (15%)",
            "₹99 / Month  (₹799 / Year) for Power Users",
            [
                "• Free Tier Forever: Local Wi-Fi/BLE mesh chat, AirChat-Drop.html file & clipboard sharing, and 1-bar /ask & /wiki gateway remain 100% free.",
                "• Pro Upgrades: Reserved custom 6-Digit Vanity Cloud Rooms, high-capacity encrypted cross-network file relay (up to 1 GB), and persistent multi-laptop clipboard vault.",
                "• High Conversion: Developers & remote workers upgrade for permanent cross-network laptop-to-phone continuity."
            ]
        )
    ]

    for (x, border_c, hdr_c, tag, price, bullets) in rev_cards:
        s9.add_rect(x, 142, 368, 375, fill_hex="0F172A", border_hex=border_c, border_pt=1.5, radius_adj=3500)
        s9.add_rect(x, 142, 368, 40, fill_hex=hdr_c, shape_type="rect")
        s9.add_text_box(x + 14, 147, 340, 30, [{"text": tag, "size": 11, "bold": True, "color": border_c}])
        p_list = [{"text": price, "size": 14, "bold": True, "color": "FBBF24", "space_after": 10}]
        for b in bullets:
            p_list.append({"text": b, "size": 11.5, "color": "CBD5E1", "space_after": 8})
        s9.add_text_box(x + 14, 192, 340, 315, p_list)

    # Bottom Unit Economics & Year-1 Roadmap Box
    s9.add_rect(48, 534, 1184, 126, fill_hex="111C33", border_hex="F59E0B", border_pt=1.5, radius_adj=3500)
    s9.add_text_box(
        68, 542, 1144, 26,
        [{"text": "UNIT ECONOMICS & 12-MONTH GO-TO-MARKET PROJECTION", "size": 12.5, "bold": True, "color": "FBBF24"}],
        pad_l=0, pad_t=0
    )

    econ_boxes = [
        (68, "~88% Gross Margin", "95% of file transfer, web hosting & LLM compute runs on user edge devices (Phones + Laptop Ollama)."),
        (456, "Break-Even: 15 Licenses", "Just 10 college event passes + 5 campus/industrial pilots cover all development & relay server costs."),
        (844, "Year-1 Target: ₹18+ Lakhs ARR", "25 Campus/Industrial sites (₹10L) + 40 Hackathon/Fest licenses (₹4L) + 4,000 Pro users (₹4.5L).")
    ]
    for (ex, etitle, edesc) in econ_boxes:
        s9.add_text_box(
            ex, 572, 368, 76,
            [
                {"text": etitle, "size": 13.5, "bold": True, "color": "10B981", "space_after": 3},
                {"text": edesc, "size": 11, "color": "E2E8F0", "space_after": 0}
            ],
            fill_hex="0B1324", border_hex="1E3A5F", border_pt=1.0, shape_type="roundRect", radius_adj=6000
        )

    s9.add_footer(9)
    slides.append(s9)

    # =========================================================================
    # SLIDE 10: COMPETITIVE MATRIX & 8-HOUR FINALE PLAN
    # =========================================================================
    s10 = SlideBuilder()
    s10.add_header(
        10, "COMPETITIVE EDGE & FINALE ROADMAP",
        "Why AirChat Wins: Competitive Matrix & Grand Finale Live Demo Plan",
        "Combining the best of QuickShare, BitChat Mesh, and Low-Signal Agentic AI into one working platform by Team Error 404"
    )

    # Competitive Comparison Table built with crisp aligned grid cells
    cols = [
        (48, 260, "CAPABILITY / METRIC", "1E293B", "94A3B8"),
        (314, 215, "WhatsApp / QuickShare", "1E293B", "CBD5E1"),
        (535, 215, "BitChat / Briar Mesh", "1E293B", "CBD5E1"),
        (756, 215, "Standard Cloud AI", "1E293B", "CBD5E1"),
        (977, 255, "AirChat (Team Error 404)", "0D332B", "10B981")
    ]
    for (cx, cw, ctitle, cbg, ccol) in cols:
        s10.add_text_box(
            cx, 140, cw, 38,
            [{"text": ctitle, "size": 11.5, "bold": True, "color": ccol, "align": "ctr"}],
            fill_hex=cbg, border_hex=ccol if ccol == "10B981" else "334155", border_pt=1.2, anchor="ctr"
        )

    rows = [
        ("Laptop ↔ Phone Text & File Cards", "Needs Login / OS-Locked", "Not Supported", "Not Supported", "✓ Zero-Install HTML Dock (<1.5s)"),
        ("Works Without Peer App Install", "No (Both need app/login)", "No (Every peer needs APK)", "Browser only (Needs 4G/5G)", "✓ Embedded :8080 Web Portal"),
        ("Onboarding & Pairing Friction", "QR Scan / Account Login", "Manual IP or Camera QR", "Account & API Keys", "✓ Zero-QR Auto-Subnet + BLE 1-Tap"),
        ("AI & Wikipedia in 1-Bar / Offline", "None", "None (Raw text chat only)", "Fails / Times out (<2 bars)", "✓ SimHash + LAN Ollama + 115B RAG"),
        ("Server & Bandwidth Cost", "High Cloud Storage Cost", "₹0 (Offline text only)", "High Token & JSON Bandwidth", "✓ ₹0 Local + 90% Mobile Data Saved")
    ]

    ry = 182
    for (r_cap, r_wa, r_bc, r_ai, r_ac) in rows:
        row_cells = [
            (48, 260, r_cap, "0F172A", "F8FAFC", True, "l"),
            (314, 215, r_wa, "0F172A", "94A3B8", False, "ctr"),
            (535, 215, r_bc, "0F172A", "94A3B8", False, "ctr"),
            (756, 215, r_ai, "0F172A", "94A3B8", False, "ctr"),
            (977, 255, r_ac, "0C2622", "10B981", True, "ctr")
        ]
        for (cx, cw, ctxt, cbg, ccol, cbold, calign) in row_cells:
            s10.add_text_box(
                cx, ry, cw, 46,
                [{"text": ctxt, "size": 11, "bold": cbold, "color": ccol, "align": calign}],
                fill_hex=cbg, border_hex="10B981" if cbg == "0C2622" else "1E293B", border_pt=1.0, anchor="ctr"
            )
        ry += 50

    # Bottom Section: 8-Hour Grand Finale Live Demo Plan at PESCE, Mandya (14 Dec 2026)
    s10.add_rect(48, 444, 1184, 216, fill_hex="111C33", border_hex="38BDF8", border_pt=1.5, radius_adj=3500)
    s10.add_text_box(
        68, 452, 1144, 28,
        [{"text": "GRAND FINALE LIVE DEMO & 8-HOUR SPRINT PLAN AT PESCE, MANDYA (14 DECEMBER 2026)", "size": 12.5, "bold": True, "color": "38BDF8"}],
        pad_l=0, pad_t=0
    )

    finale_steps = [
        (68, "1. Live Judges' Laptop Drop", "We hand judges AirChat-Drop.html on their own laptop—in <1.5s it auto-discovers our phone without QR codes, syncs clipboard & drops live File Cards."),
        (456, "2. 1-Bar & 0-Internet AI Challenge", "We test '/wiki captain of mumbai indian' and '/ask' live—showing 115-byte micro-packet RAG, 0.3ms SimHash cache hits & offline Laptop Ollama failover."),
        (844, "3. 8-Hour Finale Enhancements", "Live voice-to-mesh transcription, multi-hop campus emergency telemetry map for PESCE Mandya & 1-click custom PDF/SOP offline RAG pack loader.")
    ]
    for (fx, ftitle, fdesc) in finale_steps:
        s10.add_text_box(
            fx, 486, 368, 110,
            [
                {"text": ftitle, "size": 13, "bold": True, "color": "FBBF24", "space_after": 4},
                {"text": fdesc, "size": 11.2, "color": "E2E8F0", "space_after": 0}
            ],
            fill_hex="0B1324", border_hex="1E3A5F", border_pt=1.0, shape_type="roundRect", radius_adj=6000
        )

    s10.add_text_box(
        68, 608, 1144, 40,
        [{"text": "THANK YOU!  •  Team Error 404 (Karan Raj)  •  Track 02: Agentic AI & Web Development (Loki)  •  Ready for Live Q&A & Prototype Demo", "size": 12.5, "bold": True, "color": "10B981", "align": "ctr"}],
        fill_hex="0C2824", border_hex="10B981", border_pt=1.0, shape_type="roundRect", radius_adj=10000, anchor="ctr"
    )

    s10.add_footer(10)
    slides.append(s10)

    return slides


def write_pptx(output_path: str):
    slides = build_all_slides()
    num_slides = len(slides)
    assert num_slides == 10, f"Expected exactly 10 slides, got {num_slides}"

    os.makedirs(os.path.dirname(os.path.abspath(output_path)), exist_ok=True)

    with zipfile.ZipFile(output_path, "w", zipfile.ZIP_DEFLATED) as zf:
        # 1. [Content_Types].xml
        slide_ct = "\n".join(
            f'  <Override PartName="/ppt/slides/slide{i}.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>'
            for i in range(1, num_slides + 1)
        )
        content_types = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/>
  <Override PartName="/ppt/presProps.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presProps+xml"/>
  <Override PartName="/ppt/viewProps.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.viewProps+xml"/>
  <Override PartName="/ppt/tableStyles.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.tableStyles+xml"/>
  <Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/>
  <Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/>
  <Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.theme+xml"/>
  <Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
  <Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
{slide_ct}
</Types>"""
        zf.writestr("[Content_Types].xml", content_types)

        # 2. _rels/.rels
        root_rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
</Relationships>"""
        zf.writestr("_rels/.rels", root_rels)

        # 3. docProps/core.xml & docProps/app.xml
        core_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties"
                   xmlns:dc="http://purl.org/dc/elements/1.1/"
                   xmlns:dcterms="http://purl.org/dc/terms/"
                   xmlns:dcmitype="http://purl.org/dc/dcmitype/"
                   xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <dc:title>AirChat - IGNITE 2.0 Hackathon Pitch Deck (Team Error 404)</dc:title>
  <dc:subject>Track 02: Agentic AI and Web Development (Loki)</dc:subject>
  <dc:creator>Team Error 404 - Karan Raj</dc:creator>
  <dc:description>10-Slide Round 1 Hackathon Submission for IGNITE 2.0 at PES College of Engineering, Mandya</dc:description>
  <dcterms:created xsi:type="dcterms:W3CDTF">2026-11-30T08:50:00Z</dcterms:created>
  <dcterms:modified xsi:type="dcterms:W3CDTF">2026-11-30T08:50:00Z</dcterms:modified>
</cp:coreProperties>"""
        zf.writestr("docProps/core.xml", core_xml)

        app_xml = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"
            xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">
  <Application>Microsoft Office PowerPoint</Application>
  <PresentationFormat>Widescreen</PresentationFormat>
  <Slides>{num_slides}</Slides>
  <Notes>0</Notes>
  <HiddenSlides>0</HiddenSlides>
  <MMClips>0</MMClips>
  <ScaleCrop>false</ScaleCrop>
  <Company>Team Error 404</Company>
  <LinksUpToDate>false</LinksUpToDate>
  <SharedDoc>false</SharedDoc>
  <HyperlinksChanged>false</HyperlinksChanged>
  <AppVersion>16.0000</AppVersion>
</Properties>"""
        zf.writestr("docProps/app.xml", app_xml)

        # 4. ppt/presentation.xml & ppt/_rels/presentation.xml.rels
        sld_id_entries = "\n".join(
            f'    <p:sldId id="{255 + i}" r:id="rId{i + 5}"/>'
            for i in range(1, num_slides + 1)
        )
        presentation_xml = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                saveSubsetFonts="1">
  <p:sldMasterIdLst>
    <p:sldMasterId id="2147483648" r:id="rId1"/>
  </p:sldMasterIdLst>
  <p:sldIdLst>
{sld_id_entries}
  </p:sldIdLst>
  <p:sldSz cx="{SLIDE_W}" cy="{SLIDE_H}"/>
  <p:notesSz cx="{SLIDE_H}" cy="{SLIDE_W}"/>
  <p:defaultTextStyle>
    <a:defPPr><a:defRPr lang="en-US"/></a:defPPr>
  </p:defaultTextStyle>
</p:presentation>"""
        zf.writestr("ppt/presentation.xml", presentation_xml)

        slide_rel_entries = "\n".join(
            f'  <Relationship Id="rId{i + 5}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide{i}.xml"/>'
            for i in range(1, num_slides + 1)
        )
        presentation_rels = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/presProps" Target="presProps.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/viewProps" Target="viewProps.xml"/>
  <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="theme/theme1.xml"/>
  <Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/tableStyles" Target="tableStyles.xml"/>
{slide_rel_entries}
</Relationships>"""
        zf.writestr("ppt/_rels/presentation.xml.rels", presentation_rels)

        # 5. ppt/presProps.xml, ppt/viewProps.xml, ppt/tableStyles.xml
        zf.writestr(
            "ppt/presProps.xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presPr xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
          xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"/>"""
        )
        zf.writestr(
            "ppt/viewProps.xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:viewPr xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
          xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"/>"""
        )
        zf.writestr(
            "ppt/tableStyles.xml",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:tblStyleLst xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" def="{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}"/>"""
        )

        # 6. ppt/theme/theme1.xml
        theme_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="AirChatDarkTheme">
  <a:themeElements>
    <a:clrScheme name="AirChatColors">
      <a:dk1><a:srgbClr val="070D19"/></a:dk1>
      <a:lt1><a:srgbClr val="F8FAFC"/></a:lt1>
      <a:dk2><a:srgbClr val="0F172A"/></a:dk2>
      <a:lt2><a:srgbClr val="CBD5E1"/></a:lt2>
      <a:accent1><a:srgbClr val="10B981"/></a:accent1>
      <a:accent2><a:srgbClr val="38BDF8"/></a:accent2>
      <a:accent3><a:srgbClr val="A855F7"/></a:accent3>
      <a:accent4><a:srgbClr val="F59E0B"/></a:accent4>
      <a:accent5><a:srgbClr val="EF4444"/></a:accent5>
      <a:accent6><a:srgbClr val="3B82F6"/></a:accent6>
      <a:hlink><a:srgbClr val="38BDF8"/></a:hlink>
      <a:folHlink><a:srgbClr val="A855F7"/></a:folHlink>
    </a:clrScheme>
    <a:fontScheme name="AirChatFonts">
      <a:majorFont>
        <a:latin typeface="Calibri"/>
        <a:ea typeface=""/>
        <a:cs typeface=""/>
      </a:majorFont>
      <a:minorFont>
        <a:latin typeface="Calibri"/>
        <a:ea typeface=""/>
        <a:cs typeface=""/>
      </a:minorFont>
    </a:fontScheme>
    <a:fmtScheme name="AirChatFmt">
      <a:fillStyleLst>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
      </a:fillStyleLst>
      <a:lnStyleLst>
        <a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln>
        <a:ln w="19050"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln>
        <a:ln w="25400"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln>
      </a:lnStyleLst>
      <a:effectStyleLst>
        <a:effectStyle><a:effectLst/></a:effectStyle>
        <a:effectStyle><a:effectLst/></a:effectStyle>
        <a:effectStyle><a:effectLst/></a:effectStyle>
      </a:effectStyleLst>
      <a:bgFillStyleLst>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
        <a:solidFill><a:schemeClr val="phClr"/></a:solidFill>
      </a:bgFillStyleLst>
    </a:fmtScheme>
  </a:themeElements>
  <a:objectDefaults/>
  <a:extraClrSchemeLst/>
</a:theme>"""
        zf.writestr("ppt/theme/theme1.xml", theme_xml)

        # 7. ppt/slideMasters/slideMaster1.xml & rels
        slide_master_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
             xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
             xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
  <p:cSld>
    <p:bg>
      <p:bgRef idx="1001"><a:schemeClr val="dk1"/></p:bgRef>
    </p:bg>
    <p:spTree>
      <p:nvGrpSpPr>
        <p:cNvPr id="1" name=""/>
        <p:cNvGrpSpPr/>
        <p:nvPr/>
      </p:nvGrpSpPr>
      <p:grpSpPr>
        <a:xfrm>
          <a:off x="0" y="0"/>
          <a:ext cx="0" cy="0"/>
          <a:chOff x="0" y="0"/>
          <a:chExt cx="0" cy="0"/>
        </a:xfrm>
      </p:grpSpPr>
    </p:spTree>
  </p:cSld>
  <p:clrMap bg1="dk1" tx1="lt1" bg2="dk2" tx2="lt2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
  <p:sldLayoutIdLst>
    <p:sldLayoutId id="2147483649" r:id="rId1"/>
  </p:sldLayoutIdLst>
</p:sldMaster>"""
        zf.writestr("ppt/slideMasters/slideMaster1.xml", slide_master_xml)
        zf.writestr(
            "ppt/slideMasters/_rels/slideMaster1.xml.rels",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/>
</Relationships>"""
        )

        # 8. ppt/slideLayouts/slideLayout1.xml & rels
        slide_layout_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
             xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
             xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
             type="blank" preserve="1">
  <p:cSld name="Blank">
    <p:spTree>
      <p:nvGrpSpPr>
        <p:cNvPr id="1" name=""/>
        <p:cNvGrpSpPr/>
        <p:nvPr/>
      </p:nvGrpSpPr>
      <p:grpSpPr>
        <a:xfrm>
          <a:off x="0" y="0"/>
          <a:ext cx="0" cy="0"/>
          <a:chOff x="0" y="0"/>
          <a:chExt cx="0" cy="0"/>
        </a:xfrm>
      </p:grpSpPr>
    </p:spTree>
  </p:cSld>
  <p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>
</p:sldLayout>"""
        zf.writestr("ppt/slideLayouts/slideLayout1.xml", slide_layout_xml)
        zf.writestr(
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels",
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/>
</Relationships>"""
        )

        # 9. Slides 1..10
        slide_rel_template = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>
</Relationships>"""
        for idx, s in enumerate(slides, start=1):
            zf.writestr(f"ppt/slides/slide{idx}.xml", s.to_xml())
            zf.writestr(f"ppt/slides/_rels/slide{idx}.xml.rels", slide_rel_template)

    print(f"Successfully generated {output_path} ({os.path.getsize(output_path)} bytes, {num_slides} slides)")


if __name__ == "__main__":
    write_pptx("IGNITE_2.0_Error_404_AirChat.pptx")
    write_pptx("app/src/main/assets/IGNITE_2.0_Error_404_AirChat.pptx")
