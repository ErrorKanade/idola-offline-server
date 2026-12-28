# Bring Your Own Assets (BYOA) Setup Guide

This repository contains **only original server source code and technical documentation**. No game clients, AssetBundles, master tables, illustrations, audio, or personal save files are included.

## 1. Prerequisites

- **JDK 8+** (`javac` and `java`)
- **org.json** (`json-20231013.jar` or any compatible `org.json` JAR from Maven Central)
- **Your own lawfully obtained game cache** (from your personal device backup before service shutdown):
  - AssetBundle cache folder (e.g., `android_cache/` containing hashed bundles, `Android` manifest, and `assetbundle.index`)
  - Extracted JSON metadata tables placed in a local `data/` directory (`starter_save.json`, `quest_master.json`, `gacha_banners.json`, `char_gacha_pool.json`, `symbol_gacha_pool.json`, `symbol_master.json`, `shop_data.json`, `idola_map.json`, `achievements.json`, `special_quests.json`, `api_schemas.json`).
  - Note: Even if optional JSON tables are omitted, `IdolaApiEngine` falls back safely to minimal defaults so you can inspect the server and API responses immediately.

## 2. Compile the Java Server

```bash
mkdir -p build/classes
javac -encoding UTF-8 -cp lib/json.jar -d build/classes \
  server-java/src/com/idola/offline/*.java
```

## 3. Run Locally on Loopback (`127.0.0.1`)

```bash
java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain \
  ./data ./android_cache ./save 8080
```

*(On Windows PowerShell, use `;` instead of `:` in `-cp`.)*

Verify the server is running:

```bash
curl http://127.0.0.1:8080/status
# {"ok":true,"api":0,"hits":0}
```

Open the built-in control panel in your browser:

```
http://127.0.0.1:8080/web/notice
```

## 4. Client Routing Concept (Research Notes)

For local offline testing on an emulator or test device:
- Ensure the client's API base endpoint resolves to your local loopback server (`http://127.0.0.1:8080` or your LAN host IP if running on PC while testing on an Android emulator via `adb reverse tcp:8080 tcp:8080`).
- `/api/app/init` dynamically returns `url`, `res_url`, and all `weburl_*` URLs derived from the incoming HTTP `Host` header, so no hardcoded LAN IP is required on the server side.
- Clearing client-side local auth state (`LocalSave` hex files, `tutorialparty@`, and Unity `PlayerPrefs`) while keeping the AssetBundle cache allows re-running the full fresh onboarding flow without re-downloading assets.
