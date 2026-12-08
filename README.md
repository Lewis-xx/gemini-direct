# Gemini Direct — 中国大陆免 VPN 直连 Android Gemini 客户端

面向个人自用与小圈子亲友内测的本地优先（Local-First）Android Gemini 应用与海外轻量中转网关。

## 项目结构

- `cloudflare-worker/`：**【零云服务器推荐】**纯 JS Cloudflare Workers + 免费 D1（SQLite）无服务器后端，**100% 兼容 Android APK**，见 [cloudflare-worker/DEPLOY_CN.md](cloudflare-worker/DEPLOY_CN.md)
- `backend/`：Python + FastAPI + Google 官方 `google-genai` SDK 中转网关 + SQLite 限额统计 + 内置 Web 管理后台（`/admin`），适合自建海外 VPS
- `android/`：Kotlin + Jetpack Compose + Material 3 原生 Android 客户端（无 GMS 依赖）
- `deploy/`：海外 VPS `docker-compose.yml` + Caddy 自动 HTTPS（SSE 零缓冲）+ Cloudflare Workers 免费备用反代脚本

---

## 一、海外后端一键部署

1. 准备一台海外 VPS（建议日本东京 / 新加坡 / 美西对国内直连友好线路，1C1G 即可）和一个解析到该 VPS 的域名（如 `api.yourdomain.com`）。
2. 复制环境变量模板并填写密钥：
   ```bash
   cd deploy
   cp .env.example .env
   # 编辑 .env，填入 DOMAIN、GEMINI_API_KEY 与强密码 ADMIN_SECRET
   ```
3. 启动服务：
   ```bash
   docker compose up -d --build
   ```
4. 浏览器访问 `https://api.yourdomain.com/admin`，输入 `ADMIN_SECRET` 登录管理后台：
   - 在「亲友口令与额度」生成每位亲友的专属口令（`gd_...`）。
   - 在「模型与备用线路」可热更新可用模型列表与备用域名。
   - 在「APK 版本发布」可直接上传新版 APK 供 App 内检查更新。

### 可选：添加免费 Cloudflare Workers 备用线路
若担心主 VPS 晚高峰偶发波动，可将 `deploy/cf-worker-fallback.js` 部署到 Cloudflare Workers，配置环境变量 `UPSTREAM_ORIGIN=https://api.yourdomain.com`，绑定自定义二级域名（如 `bak.yourdomain.com`），再在 `/admin` 的「主/备线路列表」中添加即可。

### 本地运行后端测试
```bash
cd backend
python -m venv .venv
.\.venv\Scripts\pip.exe install -e ".[dev]"
.\.venv\Scripts\pytest.exe -v
```

---

## 二、Android 客户端编译与安装

1. 在 `android/` 目录下执行构建：
   ```bash
   cd android
   gradle assembleDebug
   ```
   生成的安装包位于：`android/app/build/outputs/apk/debug/app-debug.apk`
2. 发给亲友安装后，点击右上角「设置」，填写：
   - **主服务器地址**：`https://api.yourdomain.com`
   - **专属访问口令**：管理员在 `/admin` 生成的 `gd_...`
   点击「保存并测试连接」即可自动同步模型列表与备用线路，全程无需 VPN，国产无 GMS 手机亦可正常使用语音输入与朗读。

> 提示：正式向亲友长期分发时，请使用 Android Studio 或 `keytool` 生成并妥善备份统一的签名密钥（`release.jks`），确保后续新版 APK 覆盖安装时不丢失本地 Room 聊天记录。
