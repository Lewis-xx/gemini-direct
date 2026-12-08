# 零云服务器部署教程：Cloudflare Workers + 免费 D1

本方案**无需购买任何海外 VPS**，**永不休眠**，免费额度每天 10 万次请求 + 免费 SQLite（D1）持久化，**100% 兼容已编译好的 Android APK**（`android/app/build/outputs/apk/debug/app-debug.apk`）。

---

## 准备材料（共 3 样）

1. **Google AI Studio API Key**：在 [aistudio.google.com/apikey](https://aistudio.google.com/apikey) 免费创建。
2. **免费 Cloudflare 账号**：在 [dash.cloudflare.com](https://dash.cloudflare.com/) 注册（免费版即可）。
3. **一个自己的域名**（便宜的 `.top` / `.xyz` 首年仅需 ¥5–15，在 Cloudflare Registrar / Spaceship / Namecheap 购买，并将域名 DNS 托管到你的 Cloudflare 账号）。
   > ⚠️ Cloudflare 默认送的 `*.workers.dev` 在中国大陆被干扰无法直连，**绑定自己的自定义域名后即可免 VPN 直连**（无需国内备案）。

---

## 方式 A：纯网页端部署（推荐，本机无需安装 Node.js）

### 1. 创建免费 D1 数据库
1. 登录 Cloudflare 控制台 → 左侧菜单 **Storage & Databases（存储和数据库）→ D1 SQL Database**。
2. 点击 **Create（创建）**，名称填 `gemini-direct-db`，地区选离亚洲近的 **APAC**，点创建即可。
   > 注：无需手动跑建表 SQL，Worker 首次收到请求时会自动建表并写入默认模型列表。

### 2. 通过 GitHub 导入部署 Worker
1. 在 GitHub 新建一个 **Private（私有）仓库**，把本项目代码 push 上去。
2. 回到 Cloudflare 控制台 → 左侧 **Compute (Workers) → Workers & Pages → Create（创建）** → 选择 **Import a repository（导入 Git 仓库）**，选中你的私有仓库。
3. 配置构建选项：
   - **Project name**：`gemini-direct-gateway`
   - **Build command**：留空（本 Worker 为零依赖纯 JS，无需构建）
   - **Deploy command**：`npx wrangler deploy`
   - **Root directory（根目录）**：填 `cloudflare-worker`
4. 点击 **Save and Deploy** 完成首次部署。

### 3. 绑定 D1 数据库、密钥与自定义域名
进入刚部署好的 Worker 详情页 → **Settings（设置）**：
1. **Bindings（绑定）→ Add（添加）→ D1 database**：
   - Variable name（变量名）必须填：`DB`
   - D1 database 选择刚才创建的 `gemini-direct-db` → 保存。
2. **Variables and Secrets（变量与机密）→ Add**：添加两条 **Secret（机密）**：
   - `GEMINI_API_KEY` = 你的 Google AI Studio API Key
   - `ADMIN_SECRET` = 你自定义的管理后台登录密码（建议 16 位以上随机字符）
3. **Domains & Routes（域和路由）→ Add → Custom Domain（自定义域）**：
   - 填入你的二级域名，例如 `api.yourdomain.com`，点击添加。等待 1–2 分钟自动签发 HTTPS 证书即生效！

---

## 方式 B：命令行 Wrangler 一键部署（如果你电脑装了 Node.js）

```bash
cd cloudflare-worker
npm install
npx wrangler login

# 1. 创建 D1 数据库，并把返回的 database_id 填入 wrangler.toml 取消注释
npx wrangler d1 create gemini-direct-db

# 2. 设置机密环境变量
npx wrangler secret put GEMINI_API_KEY
npx wrangler secret put ADMIN_SECRET

# 3. 执行数据库初始化并部署
npx wrangler d1 migrations apply gemini-direct-db --remote
npx wrangler deploy
```
部署完成后，同样在 Cloudflare 网页端给该 Worker 绑定自定义域名 `api.yourdomain.com`。

---

## 最后一步：生成口令并连上 Android App

1. 手机或电脑（**无需开 VPN**）访问 `https://api.yourdomain.com/v1/health`，看到 `{"status":"ok",...}` 说明直连打通。
2. 浏览器访问 `https://api.yourdomain.com/admin`，用你的 `ADMIN_SECRET` 登录，在「**亲友口令与额度**」里生成口令（`gd_...`）。
3. 手机安装 `app-debug.apk` → 右上角「**设置**」：
   - **主服务器地址**：`https://api.yourdomain.com`
   - **专属访问口令**：粘贴 `gd_...`
   点击「**保存并测试连接**」，同步模型后即可正常对话、发图、传 PDF、Google 联网搜索、AI 生图和语音输入！

> **提示（多线路兜底）**：你可以在同一个 Worker 上绑定两个不同子域名（例如 `api.yourdomain.com` 和 `bak.yourdomain.com`），或在 `/admin` 的「主/备线路列表」里再加一条备用域名，App 遇到波动会自动切换。
