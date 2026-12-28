# System Architecture

This document describes the clean-room offline server architecture developed to preserve and study the end-of-service mobile RPG *Idola Phantasy Star Saga* (JP `2.13.0`) under a strict **Bring Your Own Assets (BYOA)** model.

## 1. High-Level Design

```
┌──────────────────────────────────────────────────────────┐
│  User's Own Game Client (Unity / IL2CPP)                 │
│  - Endpoints routed to http://127.0.0.1:8080             │
│  - Sends MsgPack POST to /api/*                          │
│  - Fetches cached AssetBundles via GET /res/*            │
│  - Opens in-game WebView on GET /web/notice              │
└──────────────────────────┬───────────────────────────────┘
                           │ HTTP/1.1 Keep-Alive (127.0.0.1)
                           ▼
┌──────────────────────────────────────────────────────────┐
│  IdolaHttpServer (Pure Java 8, zero framework deps)      │
│  ├── /api/*        ──► IdolaApiEngine (MsgPack <-> JSON) │
│  ├── /web/*        ──► InfoPanelHtml + /web/api/settings │
│  ├── /res/*        ──► User-supplied local cache folder  │
│  └── /status       ──► Health & hit-rate diagnostics     │
└──────────────────────────┬───────────────────────────────┘
                           │
                           ▼
┌──────────────────────────────────────────────────────────┐
│  Local JSON Persistence (save_data.json / achievements)  │
│  - Atomic temp-file write + fsync                        │
│  - Non-destructive Encyclopedia & Story toggle overlay   │
└──────────────────────────────────────────────────────────┘
```

## 2. Core Components (`server-java/src/com/idola/offline/`)

| File | Responsibility |
| :--- | :--- |
| `DesktopMain.java` | Standalone JVM entry point; wires local `data/`, `android_cache/`, and `save/` directories to `StorageBackend`. |
| `IdolaHttpServer.java` | Lightweight HTTP/1.1 keep-alive server bound strictly to `127.0.0.1`. Handles MessagePack API requests, static BYOA AssetBundle streaming, and `/web/*` control panel routes. |
| `IdolaApiEngine.java` | Stateful game logic emulator covering authentication, protagonist creation, EP2 onboarding, EP1/EP2 story progression, battle waves, Idola Raid bosses, Idomag room, Gacha, Exchange Shop, and Achievements. |
| `MsgPack.java` | Minimal zero-dependency MessagePack encoder/decoder bridging `org.json` objects with the client's binary wire protocol. |
| `InfoPanelHtml.java` | Self-contained dark-gold HTML/ES5 control panel rendered inside the client's native `UIWebViewDialog` (`/web/notice`) with zero external CDN dependencies. |
| `StorageBackend.java` | Clean storage interface separating read-only master JSON tables, writable save persistence, and local AssetBundle cache roots. |

## 3. Non-Destructive Feature Toggles

A key design goal was allowing returning players to experience authentic Rank-1 progression while still being able to inspect the complete encyclopedia or story archives on demand:

- **Encyclopedia Toggle (`opt_all_encyclopedia`)**:
  - When `false` (default): `/api/user/login` returns only `known_character_id_list` and `known_symbol_id_list` genuinely earned through onboarding, story, or gacha.
  - When `true`: returns the full catalog (`479` character forms / `432` symbols) as a read-only view **without mutating** the underlying earned arrays in `save_data.json`.
- **Story Unlock Toggle (`opt_all_story`)**:
  - When `false` (default): `quest_list`, `clear_chapter_id_list`, and `read_scenario_id_list` reflect exact live quest progression starting from EP1 Prologue-1 (`11000100`) and EP2 Record 1-1 (`12010100`).
  - When `true`: returns all `2,992` quests, `28` chapters, and `530` recollection scenarios while preserving the player's true progress underneath.
- Turning either toggle back `OFF` immediately restores the player's exact real progress with zero data loss.

## 4. Local Asset Serving (BYOA)

The server never ships or redistributes game assets. When the client requests `/res/<hash>` (or `Android` / `assetbundle.index`), `IdolaHttpServer` resolves the filename safely against the user's local cache directory (`resolveExternalAsset`, blocking path traversal `..`) and streams the file with standard `Content-Length` headers.
