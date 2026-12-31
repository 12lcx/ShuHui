# 书荟（ShuHui）

一款面向 Android 13+ 的原生液态玻璃电子书阅读器，由 **Jetpack Compose + Kotlin** 构建，融合沉浸式纸书排版、零剧透 AI 伴读助手「小荟」、本地离线翻译与离线听书、多端找书与网盘同步。

[![Android](https://img.shields.io/badge/Android-13%2B%20(API%2033)-3DDC84?logo=android&logoColor=white)](#快速开始)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)](#技术栈)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material3-4285F4?logo=jetpackcompose&logoColor=white)](#技术栈)
[![License: MIT](https://img.shields.io/badge/License-MIT-amber.svg)](LICENSE)

---

## 界面预览

| 书架首页（宣纸暖釉） | 沉浸式正文阅读 | 小荟荐书 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/bookshelf-day.jpg" width="240" /> | <img src="docs/screenshots/reader-immersive.jpg" width="240" /> | <img src="docs/screenshots/discover-recommend.jpg" width="240" /> |

| 发现与榜单导读 | 夜间深色书架 | 阅读统计 |
| :---: | :---: | :---: |
| <img src="docs/screenshots/discover-rank.jpg" width="240" /> | <img src="docs/screenshots/bookshelf-night.jpg" width="240" /> | <img src="docs/screenshots/stats-night.jpg" width="240" /> |

| 跨书问问 2.0 | | |
| :---: | :---: | :---: |
| <img src="docs/screenshots/cross-book-ask.jpg" width="240" /> | | |

---

## 核心特性

### 沉浸阅读与多格式解析
- **全格式本地解析**：原生支持 `EPUB`、`TXT`、`MOBI`、`AZW3`、`PDF`、`CBZ`、`FB2`、`DOCX`、`MD` 等常见电子书与漫画格式，支持文件或整目录批量导入并按 SHA-256 自动去重。
- **精致中文排版**：支持仿真折页、左右平移、上下连续滚动、逐段专注 4 种阅读模式；内置多套纸张与日/夜主题（含 OLED 纯黑省电），支持字号、字重、行距、字距、段距、页边距、中文避头尾、宽屏双栏及一键排版预设。
- **多引擎听书朗读**：支持微软在线自然语音（Edge TTS）、按需下载的本地离线高品质语音包（Sherpa-ONNX Kokoro 多音色）及系统语音，支持倍速、定时关闭与锁屏/流体云播控。

### AI 伴读助手「小荟」（严守进度零剧透）
- **跨书问问 2.0**：基于本地 SQLite FTS5 + CJK 2-gram 全文索引与 AI 扩词召回，跨整架藏书与划线笔记检索、综合回答、多轮追问，支持直达原书对应段落。
- **章节知识梳理 & 全书脉络**：两阶段流式生成，先出核心摘要与 2 分钟播客稿，再补全知识卡片、脉络流程图与启发思考题；支持全书可缩放思维导图。
- **段落精读、前情提要与人物卡**：阅读中轻点段落即可向小荟提问、总结要点、查前文脉络或句构/古文拆解；隔天重开支持一键无剧透前情提要与已出场人物关系小卡。
- **划线变闪卡 & 读后感草稿**：自动将你的划线转为翻面复习闪卡，或结合划线与已读摘要串联成个人随笔草稿。
- **双通道与自由配置（BYOK）**：支持单通道 / 双通道主备切换或竞速模式，内置 DeepSeek、ModelScope、智谱 GLM、OpenAI、Ollama 等常用预设，支持流式输出与自定义 Header。

### 本地离线隐私能力
- **本地离线划词/选段翻译**：支持按需下载端侧翻译模型（`llama.cpp` + Hy-MT3），断点续传，翻译全程数据不出设备，也可随时切换云端翻译。
- **双语对照与本书术语表**：支持原文 / 双语对照 / 仅译文三档切换与专有名词术语管理。

### 找书、导入与云端同步
- **多通道找书**：集成微信读书榜单与小荟零剧透导读、对话式 AI 荐书、Z-Library 原生书库直连、多站内嵌搜书与自定义书源引擎（零内置盗版书源，支持用户自行导入 Legado 格式规则，支持 CSS / XPath / 轻量 JS）。
- **夸克网盘直连与备份**：支持浏览导入网盘电子书，以及书籍清单与阅读进度的手动/每日定时备份与还原。
- **问题反馈与崩溃诊断**：内置本地崩溃捕获与操作面包屑，一键导出自动脱敏（隐藏 API Key / Cookie / Token）的 Markdown 诊断包。

---

## 快速开始

### 1. 直接安装体验
前往 [Releases](https://github.com/12lcx/ShuHui/releases) 下载最新 `arm64-v8a` 安装包（要求 Android 13 / API 33 及以上）。

> **关于 AI 功能**：开源公开版不包含任何内置私人 API Key。安装后可在 **设置 → AI 与智能** 中填入你自己的 API Key（支持魔搭 ModelScope、智谱 GLM、DeepSeek、OpenAI 及本地 Ollama 等）。

### 2. 本地从源码构建

**环境要求**
- JDK 21
- Android SDK（`compileSdk = 37`, `minSdk = 33`, `targetSdk = 36`）
- Android Studio 或命令行 Gradle

**步骤**
```bash
git clone https://github.com/12lcx/ShuHui.git
cd ShuHui

# 1. 复制本地配置模板并填写你的 Android SDK 路径（可选填签名配置）
cp local.properties.example local.properties

# 2. 构建 Debug 安装包
./gradlew :app:assembleDebug

# 3. 构建 Release 安装包（若未在 local.properties 配置签名信息，将自动回退 debug 签名）
./gradlew :app:assembleRelease
```

如需自定义 Release 签名或为私有构建注入默认 AI Key，请在已加入 `.gitignore` 的 `local.properties`（或系统环境变量）中配置：
```properties
SHUHUI_KEYSTORE_PATH=/path/to/your.keystore
SHUHUI_KEYSTORE_PASSWORD=your_store_password
SHUHUI_KEY_ALIAS=your_alias
SHUHUI_KEY_PASSWORD=your_key_password

# 可选：私有自用构建注入默认通道 Key（公开开源版默认留空）
SHUHUI_BUILTIN_PRIMARY_KEY=
SHUHUI_BUILTIN_BACKUP_KEY=
```

---

## 技术栈

- **UI 与动效**：Kotlin 2.4、Jetpack Compose、Material 3、Miuix 实时液态玻璃模糊、Compose Shapes
- **本地解析与检索**：SQLite FTS5（跨书全文检索）、Jsoup、EPUB/MOBI/AZW3/PDF/CBZ 原生解析器
- **端侧 AI 与语音**：`llama-android`（离线翻译）、`sherpa-onnx`（离线 Kokoro 多音色语音）、OkHttp SSE 流式客户端
- **构建与混淆**：Android Gradle Plugin 9.3、R8 混淆与资源裁剪

---

## 免责声明

- 本项目为本地电子书阅读器与学习辅助工具，**不内置任何盗版网文书源或受版权保护的书籍内容**。
- 软件内的书库导航、自定义书源导入、网盘同步与 AI 接口均由用户自行配置与触发，请遵守所在地法律法规与内容版权协议，仅用于个人学习与合法拥有的电子书阅读。

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
