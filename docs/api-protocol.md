# Gemini Direct 前后端接口协议

所有 `/v1/*` 业务接口（除 `/v1/health` 与 `/v1/updates/{filename}` 外）均需携带请求头：

```http
Authorization: Bearer <user_access_token>
X-Client-Version: 1.0.0
```

## 1. 健康探活 `GET /v1/health`
用于 App 多线路测速与自动容灾切换。
```json
{ "status": "ok", "region": "tokyo", "ts": 1764670000 }
```

## 2. 初始化同步 `GET /v1/bootstrap`
返回用户当前额度、动态模型列表、主备线路列表与最新 APK 版本：
```json
{
  "region": "tokyo",
  "quota": {
    "user_name": "张三",
    "today_tokens": 1200,
    "daily_token_limit": 200000,
    "today_images": 1,
    "daily_image_limit": 20,
    "month_tokens": 18000,
    "monthly_token_limit": 3000000
  },
  "models": [ ... ],
  "endpoints": [
    { "name": "CF备用线路", "base_url": "https://bak.example.com", "priority": 2 }
  ],
  "latest_release": {
    "version_code": 2,
    "version_name": "1.0.1",
    "changelog": "优化流式渲染",
    "apk_url": "/v1/updates/gemini-direct-1.0.1.apk",
    "sha256": "...",
    "force_update": false
  }
}
```

## 3. 流式对话 `POST /v1/chat/stream`
响应类型为 `text/event-stream`，服务端每隔 15 秒发送 `: ping` 保活心跳。

事件类型：
- `event: thinking` -> `{"delta": "..."}`
- `event: delta` -> `{"delta": "..."}`
- `event: grounding` -> `{"queries": [...], "sources": [{"title": "...", "url": "..."}]}`
- `event: image` -> `{"mime_type": "image/png", "base64": "..."}`
- `event: usage` -> `{"input_tokens": 120, "output_tokens": 80, "images_generated": 0}`
- `event: done` -> `{"finish_reason": "STOP"}`
- `event: error` -> `{"message": "..."}`

## 4. 多模态大文件上传 `POST /v1/files`
`multipart/form-data` 上传 `file`，流式转存至 Google Gemini Files API（48 小时有效），返回 `file_uri`。

## 5. 无 GMS 语音接口
- `POST /v1/audio/transcribe`：`multipart/form-data` 上传 `file`（如 `.m4a`），返回 `{"text": "...", "model": "..."}`。
- `POST /v1/audio/tts`：JSON `{"text": "...", "voice_name": "Kore"}`，返回 `audio/wav` 二进制流。

## 6. 管理后台 `/admin` 与 `/admin/api/*`
支持浏览器 Cookie 会话登录或 `X-Admin-Secret` 请求头认证：
- `GET /admin/api/overview`
- `GET/POST /admin/api/tokens`、`PATCH/DELETE /admin/api/tokens/{id}`
- `GET/PUT /admin/api/config`
- `GET/POST /admin/api/releases`、`POST /admin/api/releases/upload`、`DELETE /admin/api/releases/{id}`
