<div align="center">

# Idola Offline Server (BYOA Preservation Project)

**English** | [简体中文](README.zh-CN.md) | [日本語](README.ja.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Java 8+](https://img.shields.io/badge/Java-8%2B-orange.svg)](server-java/)
[![Mode: BYOA](https://img.shields.io/badge/Assets-BYOA%20Only-green.svg)](docs/BYOA_SETUP.md)

*A clean-room, open-source offline server implementation and protocol reference for studying and preserving the end-of-service mobile RPG **Idola Phantasy Star Saga**.*

</div>

---

## ⚠️ Legal & Preservation Disclaimer (BYOA Only)

- **Zero Copyrighted Assets Included**: This repository contains **only original server source code and technical research documentation**. It does **not** distribute game clients (`.apk` / `.ipa`), AssetBundles, illustrations, audio, scripts, master data tables, or private user saves.
- **Bring Your Own Assets (BYOA)**: Users must supply their own lawfully obtained client cache and local data backed up from their personal devices prior to service termination.
- **Non-Commercial & Educational Use Only**: This project is an unofficial fan preservation and protocol study effort, unaffiliated with SEGA Corporation. All original game trademarks and copyrights belong to their respective owners.

---

## ✨ Implemented Features

- **Zero-Dependency Java 8 HTTP/1.1 + MessagePack Server** (`127.0.0.1` loopback, keep-alive, 16-thread worker pool).
- **Complete New-Player Onboarding Flow**:
  - Randomized 9-digit Player ID, protagonist gender selection (`/api/user/setgender`), nickname registration (`/api/user/updateusername`), and 128-bit tutorial progress bitmask (`/api/tutorial/progress`).
  - Balanced 10-pull EP2 starter gacha (`/api/gacha/tutorialep2`) populating both **Law** and **Chaos** squads so VR Battle 2's **Reverse Rush** tutorial completes smoothly without softlocking.
- **EP1 & EP2 Main Story Progression**:
  - Full quest state machine (`state=2` playable / `state=4` cleared), prerequisite/child-quest unlocking, chapter completion, first-clear Star Diamond rewards, party battles (`/api/quest/start`), and Idola boss battles (`/api/quest/idolastart`).
- **In-Game WebView Control Panel (`/web/notice`)**:
  - Self-contained dark-gold HTML/ES5 control panel opened directly via the in-game **Notice / Info** button (zero external CDN requests).
  - **Non-Destructive Toggles**: independently toggle **Full Encyclopedia** and **Full Story Unlock** on or off at any time without losing genuine progression data.
  - **Save Mode Switching**: reset to a fresh Rank 1 starter profile or switch to a veteran showcase archive on demand.
- **Core Systems Emulation**: Gacha catalogs & history, Character Lock & Goodbye (`/api/character/goodbye`), Party & Strength calculation, Idola Raid bosses & transformation, Idomag Room, Exchange Shops, and Achievements.

---

## 📂 Repository Structure

```text
.
├── README.md                     # English README (this file)
├── README.zh-CN.md               # 简体中文说明
├── README.ja.md                  # 日本語ドキュメント
├── LICENSE                       # MIT License (original code & docs only)
├── docs/
│   ├── ARCHITECTURE.md           # Clean-room server architecture & toggle design
│   ├── PROTOCOL.md               # MessagePack envelope & verified protocol notes
│   └── BYOA_SETUP.md             # Bring-Your-Own-Assets build & run guide
└── server-java/
    ├── README.md                 # Quick Java build & run commands
    └── src/com/idola/offline/    # Pure Java 8 standalone BYOA server source
        ├── DesktopMain.java
        ├── IdolaHttpServer.java
        ├── IdolaApiEngine.java
        ├── InfoPanelHtml.java
        ├── MsgPack.java
        └── StorageBackend.java
```

---

## 🚀 Quick Start (BYOA)

1. Prepare **JDK 8+** and `org.json` (`json.jar`).
2. Place your own locally backed-up `data/` JSON tables and `android_cache/` AssetBundle cache outside the repo (or in the gitignored folders).
3. Compile and start the local server:

```bash
mkdir -p build/classes
javac -encoding UTF-8 -cp lib/json.jar -d build/classes \
  server-java/src/com/idola/offline/*.java

java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain \
  ./data ./android_cache ./save 8080
```

4. Verify health & control panel:
   - Status endpoint: `http://127.0.0.1:8080/status`
   - In-game WebView panel preview: `http://127.0.0.1:8080/web/notice`

See [docs/BYOA_SETUP.md](docs/BYOA_SETUP.md), [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), and [docs/PROTOCOL.md](docs/PROTOCOL.md) for full technical details.
