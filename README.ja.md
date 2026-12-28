<div align="center">

# Idola オフライン模擬サーバー（BYOA 保存・技術研究プロジェクト）

[English](README.md) | [简体中文](README.zh-CN.md) | **日本語**

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Java 8+](https://img.shields.io/badge/Java-8%2B-orange.svg)](server-java/)
[![Mode: BYOA](https://img.shields.io/badge/Assets-BYOA%20Only-green.svg)](docs/BYOA_SETUP.md)

*サービス終了済みスマートフォンRPG『**イドラ ファンタシースターサーガ**』のオフライン動作研究およびプロトコル解析を目的とした、クリーンルーム実装サーバー＆技術ドキュメント（BYOA 方式）。*

</div>

---

## ⚠️ 法的免責事項・著作権について（BYOA 専用）

- **著作権保護対象のアセットは一切含まれません**：本リポジトリは独自に実装したサーバーソースコードおよび技術調査ドキュメントのみを公開しています。ゲームクライアント（`.apk` / `.ipa`）、AssetBundle、立ち絵・画像、音声、シナリオデータ、マスターデータ、個人セーブデータ等は一切配布していません。
- **BYOA（Bring Your Own Assets）方式**：利用者はサービス終了前に自身の端末から正当にバックアップしたキャッシュおよびローカルデータを各自で用意する必要があります。
- **非営利・研究目的限定**：本プロジェクトは非公式のファンによる保存・技術学習プロジェクトであり、株式会社セガとは一切関係ありません。原著作物および商標に関する権利はすべて権利者に帰属します。

---

## ✨ 主な実装機能

- **軽量・フレームワーク非依存の Java 8 サーバー**：HTTP/1.1 Keep-Alive サーバーと自前 `MessagePack` コーデックを内蔵し、ローカルループバック（`127.0.0.1`）のみで動作します。
- **新規プレイ開始〜チュートリアル完走対応**：
  - ランダム 9 桁プレイヤー ID 生成、主人公性別選択（`/api/user/setgender`）、プレイヤー名登録（`/api/user/updateusername`）、128-bit チュートリアル進行ビットマスク（`/api/tutorial/progress`）。
  - EP2 チュートリアルガチャ（`/api/gacha/tutorialep2`）にて **ロウ（Law）・カオス（Chaos）** 両陣営の初期メンバーを含む 10 連を返すことで、VR バトル 2 の「リバースラッシュ」チュートリアルでの進行不能を解消。
- **EP1 / EP2 メインストーリー進行エンジン**：
  - クエスト状態遷移（`state=2` プレイ可能新規 / `state=4` クリア済み）、前提クエスト判定、次節・次章の自動解放、初回クリア報酬、通常バトル（`/api/quest/start`）、イドラ戦（`/api/quest/idolastart`）に対応。
- **ゲーム内 WebView コントロールパネル（`/web/notice`）**：
  - ゲーム内「お知らせ」ボタンから直接開ける外部 CDN 非依存のコントロール画面を内蔵。
  - **非破壊トグル機能**：「全図鑑モード」「全ストーリー解放」をいつでも ON/OFF 可能。OFF に戻すと実際の進行・収集データがそのまま復元されます。
- **主要ゲームシステムの再現**：ガチャ・履歴、キャラロック・お別れ（`/api/character/goodbye`）、パーティー戦力再計算、イドラバトル・イドラ化、イドマグ、交換ショップ、実績システム。

---

## 📂 リポジトリ構成

```text
.
├── README.md                     # 英語ドキュメント
├── README.zh-CN.md               # 簡体字中国語ドキュメント
├── README.ja.md                  # 日本語ドキュメント（本ファイル）
├── LICENSE                       # MIT ライセンス（独自コード・文書のみ対象）
├── docs/
│   ├── ARCHITECTURE.md           # サーバー設計と非破壊トグル機構
│   ├── PROTOCOL.md               # MessagePack 仕様および検証済みプロトコル知見
│   └── BYOA_SETUP.md             # BYOA 環境構築・ビルド手順
└── server-java/
    ├── README.md                 # Java ビルド・起動クイックガイド
    └── src/com/idola/offline/    # Java 8 スタンドアロン BYOA サーバーソース
        ├── DesktopMain.java
        ├── IdolaHttpServer.java
        ├── IdolaApiEngine.java
        ├── InfoPanelHtml.java
        ├── MsgPack.java
        └── StorageBackend.java
```

---

## 🚀 クイックスタート（BYOA）

1. **JDK 8+** および `org.json`（`json.jar`）を用意します。
2. 各自でバックアップした `data/`（JSON テーブル）および `android_cache/`（ローカル AssetBundle キャッシュ）をリポジトリ外または `.gitignore` 対象フォルダに配置します。
3. コンパイルしてローカル起動します：

```bash
mkdir -p build/classes
javac -encoding UTF-8 -cp lib/json.jar -d build/classes \
  server-java/src/com/idola/offline/*.java

# Windows PowerShell の場合は : を ; に置き換えてください
java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain \
  ./data ./android_cache ./save 8080
```

4. ブラウザで疎通確認を行います：
   - ステータス確認：`http://127.0.0.1:8080/status`
   - ゲーム内設定パネル確認：`http://127.0.0.1:8080/web/notice`

詳細な設計やプロトコル知見については [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)、[docs/PROTOCOL.md](docs/PROTOCOL.md)、[docs/BYOA_SETUP.md](docs/BYOA_SETUP.md) をご参照ください。
