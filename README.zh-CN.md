<div align="center">

# Idola 离线模拟服务端（BYOA 技术保存计划）

[English](README.md) | **简体中文** | [日本語](README.ja.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Java 8+](https://img.shields.io/badge/Java-8%2B-orange.svg)](server-java/)
[![Mode: BYOA](https://img.shields.io/badge/Assets-BYOA%20Only-green.svg)](docs/BYOA_SETUP.md)

*面向已停服手游《**Idola Phantasy Star Saga（伊多拉 梦幻之星传奇）**》的纯自研离线模拟服务端源码与协议技术分享文档（严格遵循 BYOA 原则）。*

</div>

---

## ⚠️ 法律与版权声明（仅限 BYOA 模式）

- **本仓库不包含任何官方版权素材**：仅发布原创自研的服务端源码与技术研究文档，**严禁也不提供**任何游戏客户端安装包（`.apk` / `.ipa`）、AssetBundle 资源包、立绘、音频、剧本、官方数据表或个人存档文件。
- **BYOA（Bring Your Own Assets）原则**：使用者需自行准备停服前合法备份自个人设备的客户端缓存与本地数据。
- **非商业学习交流**：本项目为非官方粉丝技术保存与协议研究项目，与 SEGA（世嘉）无任何关联，原游戏全部商标与版权归原权利方所有，严禁用于任何商业用途。

---

## ✨ 核心实现特性

- **零第三方框架依赖的纯 Java 8 服务端**：内置轻量级 HTTP/1.1 Keep-Alive 服务器与 `MessagePack` 编解码器，仅监听本机回环 `127.0.0.1`。
- **完整新手开荒流程还原**：
  - 支持随机 9 位玩家 ID 初始化、男女主人公切换（`/api/user/setgender`）、昵称注册（`/api/user/updateusername`）以及 128-bit 教学进度掩码（`/api/tutorial/progress`）。
  - 针对 EP2 初始自选召唤（`/api/gacha/tutorialep2`）返回包含 **Law + Chaos** 双阵营同伴的平衡十连，彻底避免教学战 2 中「リバースラッシュ（换队合击）」因缺少 Chaos 队员而灰掉卡死的问题。
- **EP1 / EP2 主线剧情逐节推进**：
  - 完整还原任务状态机（`state=2` 可玩新关卡 / `state=4` 已通关）、前置依赖判定、子关卡与章节自动解锁、首通星钻奖励、普通编队战斗（`/api/quest/start`）及星兽战（`/api/quest/idolastart`）。
- **游戏内原生 WebView 中文设置中心（`/web/notice`）**：
  - 零外链自包含暗金主题控制面板，可在游戏主城「お知らせ」界面直接打开。
  - **无损开关机制**：「全图鉴模式」与「全剧情解锁」均为只读视图叠加，随时关闭均可**无损恢复**玩家真实开荒收集与推图进度。
  - **存档模式切换**：支持随时「初始化新号」或切换收藏展示档。
- **核心玩法接口全覆盖**：卡池召唤与抽取记录、角色锁定与诀别（`/api/character/goodbye`）、队伍战力重算、星兽讨伐与星兽化、麻古房间、交换商店与成就系统。

---

## 📂 仓库目录结构

```text
.
├── README.md                     # 英文说明（主入口）
├── README.zh-CN.md               # 简体中文说明（本文件）
├── README.ja.md                  # 日文说明
├── LICENSE                       # MIT 开源协议（仅针对原创源码与文档）
├── docs/
│   ├── ARCHITECTURE.md           # 离线服务端架构与无损开关设计
│   ├── PROTOCOL.md               # MessagePack 通信格式与关键协议踩坑笔记
│   └── BYOA_SETUP.md             # BYOA 本地编译与运行指引
└── server-java/
    ├── README.md                 # Java 编译与启动速查
    └── src/com/idola/offline/    # 纯 Java 8 独立服务端源码
        ├── DesktopMain.java
        ├── IdolaHttpServer.java
        ├── IdolaApiEngine.java
        ├── InfoPanelHtml.java
        ├── MsgPack.java
        └── StorageBackend.java
```

---

## 🚀 快速开始（BYOA）

1. 准备 **JDK 8+** 环境以及 `org.json`（`json.jar`）。
2. 将你自己合法备份的 `data/` 配置目录与 `android_cache/` 本地资源缓存放置于仓库外（或 `.gitignore` 忽略目录中）。
3. 编译并启动本地回环服务端：

```bash
mkdir -p build/classes
javac -encoding UTF-8 -cp lib/json.jar -d build/classes \
  server-java/src/com/idola/offline/*.java

# Windows PowerShell 请将下方冒号 : 改为分号 ;
java -cp build/classes:lib/json.jar com.idola.offline.DesktopMain \
  ./data ./android_cache ./save 8080
```

4. 启动后可在浏览器访问以下地址验证运行状态：
   - 运行状态检查：`http://127.0.0.1:8080/status`
   - 游戏内设置面板预览：`http://127.0.0.1:8080/web/notice`

详细架构解析、关键协议踩坑笔记与配置说明请查阅：[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)、[docs/PROTOCOL.md](docs/PROTOCOL.md) 和 [docs/BYOA_SETUP.md](docs/BYOA_SETUP.md)。
