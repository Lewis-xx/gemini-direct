# Gemini Direct — 项目完整交接文档（Handoff）

> **最后更新时间**：2026-12-08（UTC+8）
> **当前状态**：**全链路已上线并实测跑通**（中国大陆手机免 VPN 直连 `https://api.262821.xyz` 调用 **Gemini 4 Neon** 流式思考与中文对话成功；最新 Android 客户端为 **v1.3.1 / versionCode 6**）。

---

## 1. 项目概览与线上架构

### 1.1 目标与约束
- **定位**：面向个人自用与小圈子亲友内测的**中国大陆免 VPN Android Gemini 客户端**。
- **核心原则**：零海外 VPS 月租、Local-First 本地优先存储聊天记录（服务端零对话留存）、完全不依赖国产手机缺失的 Google GMS 服务。

### 1.2 线上实际流量拓扑（已验证可用）

```mermaid
flowchart LR
    APP["Android App v1.3.1 (国内手机, 无需 VPN)"]
    CF["Cloudflare Worker 透明反代\nhttps://api.262821.xyz\n(自动注入 max_output_tokens=8192)"]
    RENDER["Render Free Docker 服务\nhttps://gemini-direct-gateway.onrender.com\n(美国俄勒冈 us-oregon 机房)"]
    OR["OpenRouter API\n(无地区限制新账号 + 余额)"]
    MODELS["Google Gemini 4 Neon / Hydrogen / Carbon\nNano Banana 2.1 生图 / Gemma 4"]

    APP -- "HTTPS / SSE (Universal SSL)" --> CF
    CF -- "流式零缓冲转发" --> RENDER
    RENDER -- "美国节点出口" --> OR
    OR --> MODELS
```

### 1.3 关键架构决策（避免后续重复踩坑）
1. **为什么不用 Cloudflare Workers 直接调 OpenRouter/Google？**
   - 中国大陆访问 Cloudflare Workers 会自动路由到 **香港（HKG）边缘节点**，Google/OpenRouter 对香港出口返回 `This model is not available in your region.`。
   - **解法**：将实际调用上游的 FastAPI 后端部署在 **Render 美国俄勒冈（`us-oregon`）免费节点**，Cloudflare Worker（`api.262821.xyz/*`）仅做透明 HTTPS/SSE 反代，既保留国内免 VPN 直连，又让上游请求稳定从美国发出。
2. **为什么必须在网关设置默认 `max_output_tokens = 8192`？**
   - `google/gemini-4-neon` 等模型最大输出上下文高达几十万/1M Token，若不传 `max_tokens`，OpenRouter 会按最大上限预扣额度，即使充了 \$5 也会报 `This request's maximum cost exceeds your available credits.`。
   - 已在 **Cloudflare Worker 边缘层**（实时生效）与本地 `backend/app/gemini_client.py` 均加入默认 `8192` 上限保护。
3. **Render 免费层临时磁盘如何不丢口令？**
   - `backend/app/db.py` 支持启动时自动读取环境变量 `STATIC_TOKENS`（格式 `名称:gd_xxx,名称2:gd_yyy`）写入 SQLite，免费容器休眠重启后亲友口令永久有效。
4. **本地测试注意**：本机 Windows 若开着代理软件，`api.262821.xyz` 可能被解析为虚拟 IP（如 `198.18.x.x`）；本机命令行验证可加 `--resolve api.262821.xyz:443:104.21.6.117`，手机端关闭 VPN 实测最准确。

---

## 2. 云端资源与凭据清单（不含明文密钥）

| 平台 / 资源 | 标识与地址 | 状态与说明 |
| :--- | :--- | :--- |
| **本地仓库** | `C:\Users\Jiguang\.gemini\antigravity\scratch\gemini-direct` | 建议在新会话中设为 Active Workspace |
| **GitHub 私有仓库** | `https://github.com/Lewis-xx/gemini-direct.git` (`main`) | 已绑定 Render Blueprint 自动同步 |
| **域名注册商** | Dynadot — `262821.xyz`（¥6.80/年） | 已设为 **手动续费**（到期不自动扣费）；NS 已指向 Cloudflare |
| **Cloudflare 账号** | `xym080320@gmail.com` / Account ID: `255521d5d92452461dec0cf7f02b9302` | 已安装并登录 Cloudflare MCP 插件，可直接通过 `cloudflare_cloudflare` 工具操作 |
| **Cloudflare Zone** | `262821.xyz` / Zone ID: `4216da4f61b134870e1ce6e49a0cd8ba` | `active`；NS：`anderson.ns.cloudflare.com`, `brit.ns.cloudflare.com`；通配符 SSL `*.262821.xyz` 已激活 |
| **Cloudflare Worker** | `gemini-direct-gateway` / Route: `api.262821.xyz/*` | 当前运行透明反代脚本 → `https://gemini-direct-gateway.onrender.com`（含 `max_output_tokens=8192` 注入）；DNS 为 Proxied `AAAA api -> 100::` |
| **Cloudflare D1 (备用)** | `gemini-direct-db` / ID: `e6392a9f-e63a-406e-aa79-6cba2fe5c1da` | APAC 亚太区，已建好 5 张表，目前闲置待用（适合后续持久化 APK 版本与统计） |
| **Render 后端服务** | `https://gemini-direct-gateway.onrender.com` | Free 计划 / Oregon 美国西海岸 / Docker（由根目录 `render.yaml` 管理）；闲置约 15 分钟休眠，唤醒约 20–30 秒 |
| **管理后台** | `https://api.262821.xyz/admin` | 凭 Render/Worker 环境变量 `ADMIN_SECRET`（前缀 `adm_971d...`）登录 |
| **主手机访问口令** | 备注 `自用主手机`（前缀 `gd_SASA...`） | 已配置在 Render 环境变量 `STATIC_TOKENS` 中 |
| **上游 API** | OpenRouter（环境变量 `OPENROUTER_API_KEY`，前缀 `sk-or-v1-1caf...`） | 无地区限制新账号，已充余额，实测 `google/gemini-4-neon` 正常吐字 |

> **安全提醒**：真实密钥全部保存在 Render 与 Cloudflare Worker 的加密环境变量（Secrets）中，切勿将明文密钥提交到 Git 仓库。

---

## 3. 代码仓库结构与本机开发环境

### 3.1 本机已验证工具链
- **Python**: `3.12.10`（后端虚拟环境在 `backend/.venv/`）
- **JDK**: OpenJDK 21 (`C:\Users\Jiguang\android-toolchain\jdk21`)
- **Gradle**: `8.9` (`E:\AndroidDev\gradle\gradle-8.9\bin\gradle.bat`)
- **Android SDK**: `C:\Users\Jiguang\android-toolchain\sdk`（已装 `android-36`，`build-tools 34/35/36`，`adb` 可用）
- **Node.js / Docker**: 本机未安装（Cloudflare Worker 采用零依赖纯 JS，经 MCP 直接部署；后端由 Render 云端 Docker 构建）

### 3.2 目录与核心文件
- **`backend/`**（当前线上运行在 Render 的核心后端）
  - `app/main.py`、`app/config.py`（模型清单、OpenRouter/AI Studio/Vertex AI 自动切换、`STATIC_TOKENS`）
  - `app/db.py`（SQLite + WAL + `temp_files` 多模态中转表）
  - `app/gemini_client.py`（OpenRouter SSE 流式思考/正文/Web 联网引用/Nano Banana 2.1 生图/语音转写 + Google 原生 SDK 兼容）
  - `app/routers/`（`bootstrap.py`、`chat.py`、`files.py`、`audio.py`、`admin.py`）
  - `app/static/admin.html`（内置单页 Web 管理后台）
  - `Dockerfile`（兼容 Render/Koyeb 动态 `$PORT`）
  - `tests/test_gateway.py`（pytest 3/3 通过；注意 Windows 临时目录权限需用 `.\.venv\Scripts\pytest.exe -v -p no:cacheprovider --basetemp=".\.tmp_pytest"`）
- **`android/`**（Kotlin + Jetpack Compose + Material 3 原生客户端，当前 **v1.3.1 / versionCode 6**）
  - `app/src/main/res/drawable/ic_launcher_foreground.xml` & `mipmap-anydpi-v26/ic_launcher*.xml`：官方同款 Gemini 蓝紫粉渐变四角星芒自适应图标（应用名 `Gemini`）
  - `ui/theme/Theme.kt` & `GeminiSparkle.kt`：官方 Gemini 深色 `#131314`/`#1E1F20`/`#282A2C` 与浅色双主题、动态旋转星芒、Google 四色环头像
  - `ui/chat/ChatScreen.kt`、`MarkdownText.kt`、`GeminiVoiceOverlay.kt`：渐变问候首页、底部悬浮胶囊输入框、BottomSheet 模型与附件面板、可折叠思考过程、横向联网引用卡片、实时麦克风音量 21 段极光声波语音浮层
  - `ui/drawer/DrawerContent.kt`、`ui/assistants/AssistantsScreen.kt`、`ui/settings/SettingsScreen.kt`：侧边栏、Gems 管理器、设置与多线路一键测速
  - `domain/DocumentProcessor.kt`（含单元测试 `DocumentProcessorTest.kt`）：零依赖 ZIP+SAX 解析 `.docx` / `.xlsx` / `.pptx`（及 `.doc`/`.xls`/`.ppt`、PDF、CSV、代码等全格式）
  - `domain/VoiceTools.kt`（无 GMS AAC 录音 + 实时振幅采样 + 系统/后端双模 TTS）
  - `domain/ApkUpdater.kt`（Android 8+ 未知来源安装权限引导 + SHA-256 校验 + `FileProvider` 安装）
  - `data/local/SettingsStore.kt`：预填 `https://api.262821.xyz`，持久化记忆「联网」开关与上次选用模型
  - **最新 APK 产物**：`android/app/build/outputs/apk/debug/app-debug.apk`（v1.3.1, 18.56 MB）
- **`cloudflare-worker/`**：独立零服务器 Cloudflare Worker + D1 完整版源码（当前线上 Worker 改跑精简反代指向 Render，此目录保留完整备份）
- **`deploy/`**：海外自建 VPS 的 `docker-compose.yml` + `Caddyfile` + 备用 CF Worker 脚本
- **`render.yaml`**：Render 一键蓝图配置

---

## 4. 当前已上线模型清单（Render `DEFAULT_MODELS`）

1. `google/gemini-4-neon`（默认 · Gemini 4 强推理与编程/Agent 主力）
2. `google/gemini-4-hydrogen`（Gemini 4 极速高效均衡版）
3. `google/gemini-4-carbon`（Gemini 4 旗舰最强深度推理）
4. `google/gemini-3.8-flash`（高性价比多模态/音频/联网，兼语音转写默认模型）
5. `google/gemini-3.5-flash-lite`（超快省额度）
6. `google/gemini-nano-banana-2.1`（新一代原生生图与改图）
7. `google/gemma-4-31b-it:free`（Google 开源免费模型）
8. `nvidia/nemotron-3.5-lightning:free`（免费高速思考模型）

---

## 5. 未提交变更与后续待办（Next Steps）

### 5.1 立即需要处理（Git 同步）
本地有以下 4 个文件在首次提交后做了修改，**尚未 commit & push 到 GitHub**（推送后 Render 会自动重新部署，使 `max_tokens=8192` 原生生效而不只依赖 Cloudflare 边缘注入）：
- `backend/app/gemini_client.py`（新增默认 `max_tokens = 8192`）
- `android/app/build.gradle.kts`（升级至 `versionCode = 6`, `versionName = "1.3.1"`）
- `android/app/src/main/java/com/geminidirect/app/data/local/SettingsStore.kt`（持久化联网开关与模型）
- `android/app/src/main/java/com/geminidirect/app/ui/chat/MainViewModel.kt`（启动恢复联网开关与模型）

可在 PowerShell 执行：
```powershell
cd C:\Users\Jiguang\.gemini\antigravity\scratch\gemini-direct
git add .
git commit -m "feat: default max_tokens 8192 for OpenRouter and persist search/model toggle (v1.3.1)"
git push
```

### 5.2 推荐后续迭代 Backlog
1. **永久化 App 内更新分发（高优先级）**：
   - 目前上传到 Render 的 `gemini-direct-1.3.1.apk` 存在容器临时磁盘，Render 休眠重启后会清空。
   - **最佳实践**：后续新版 APK 上传到 GitHub Releases（或开启 Cloudflare R2），并让 Cloudflare Worker 绑定已建好的 **D1 `gemini-direct-db`** 在 `/v1/bootstrap` 合并持久化 `latest_release` + 代理下载 APK，彻底不受 Render 休眠影响。
2. **生成固定正式签名密钥（`release.jks`）**：
   - 目前发的是 `app-debug.apk`（受本机 debug keystore 绑定）；给亲友大规模分发前建议生成并备份统一 `release.jks`，确保以后换电脑打包也能无损覆盖安装。
3. **优化 Render 休眠体验（可选）**：
   - 免费 Render 闲置 15 分钟会休眠（首句等 20–30 秒）；若介意冷启动，可在 App 设置页/对话页对 502/超时自动展示友好提示“服务正在唤醒中…”，或迁移至付费低配美西/日本 VPS（直接用 `deploy/docker-compose.yml`）。
4. **v2 演进规划 — Gemini Live 实时全双工语音通话**：
   - 扩展 WebSocket 双向音频中继 + Android `AudioRecord`/`AudioTrack` + 硬件回声消除（`AcousticEchoCanceler`）。

---

## 6. 常用命令速查

```powershell
# 1. 编译新版 Android APK（约 45 秒）
cd C:\Users\Jiguang\.gemini\antigravity\scratch\gemini-direct\android
gradle assembleDebug --no-daemon

# 2. 运行 Android Office 解析单元测试
gradle testDebugUnitTest --no-daemon

# 3. 运行后端 pytest 测试
cd C:\Users\Jiguang\.gemini\antigravity\scratch\gemini-direct\backend
.\.venv\Scripts\pytest.exe -v -p no:cacheprovider --basetemp=".\.tmp_pytest"

# 4. 本机验证线上健康检查（绕开本机代理假 IP）
curl.exe -sS --resolve api.262821.xyz:443:104.21.6.117 https://api.262821.xyz/v1/health
```
