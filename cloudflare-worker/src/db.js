export const DEFAULT_MODELS = [
  {
    id: "gemini-4-neon",
    display_name: "Gemini 4 Neon",
    description: "默认推荐 · Gemini 4 强推理与编程/Agent 主力，接近旗舰水准，1M 上下文",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: true,
    supports_image_gen: false,
    is_default: true,
  },
  {
    id: "gemini-4-hydrogen",
    display_name: "Gemini 4 Hydrogen",
    description: "Gemini 4 极速高效均衡版，响应快、适合日常高频对话与多模态任务",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: true,
    supports_image_gen: false,
    is_default: false,
  },
  {
    id: "gemini-4-carbon",
    display_name: "Gemini 4 Carbon",
    description: "Gemini 4 旗舰最强深度推理模型，适合复杂研究与难题",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: true,
    supports_image_gen: false,
    is_default: false,
  },
  {
    id: "gemini-3.8-flash",
    display_name: "Gemini 3.8 Flash",
    description: "高效快速 · 适合高频日常问答与多模态理解",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: true,
    supports_image_gen: false,
    is_default: false,
  },
  {
    id: "gemini-3.5-flash-lite",
    display_name: "Gemini 3.5 Flash-Lite",
    description: "极速省额度 · 轻量翻译、润色与快速问答",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: false,
    supports_image_gen: false,
    is_default: false,
  },
  {
    id: "gemini-3.1-flash-image-preview",
    display_name: "Gemini 3.1 Flash Image",
    description: "新一代原生生图与多轮改图（Nano Banana 2）",
    supports_vision: true,
    supports_audio: false,
    supports_search: false,
    supports_thinking: false,
    supports_image_gen: true,
    is_default: false,
  },
  {
    id: "gemini-2.5-flash-image",
    display_name: "Gemini 2.5 Flash Image",
    description: "稳定版原生生图与改图（备选）",
    supports_vision: true,
    supports_audio: false,
    supports_search: false,
    supports_thinking: false,
    supports_image_gen: true,
    is_default: false,
  },
  {
    id: "gemini-2.5-flash",
    display_name: "Gemini 2.5 Flash",
    description: "经典稳定版（兼容免费层兜底）",
    supports_vision: true,
    supports_audio: true,
    supports_search: true,
    supports_thinking: true,
    supports_image_gen: false,
    is_default: false,
  },
];

let schemaInitialized = false;

export function utcNowIso() {
  return new Date().toISOString();
}

export function utcDayStartIso() {
  const d = new Date();
  d.setUTCHours(0, 0, 0, 0);
  return d.toISOString();
}

export function utcMonthStartIso() {
  const d = new Date();
  d.setUTCDate(1);
  d.setUTCHours(0, 0, 0, 0);
  return d.toISOString();
}

export function utcMinuteAgoIso() {
  return new Date(Date.now() - 60_000).toISOString();
}

/**
 * 首次请求时自动确保表与默认配置存在，即使在 Cloudflare 网页端部署未手动执行 migration 也能直接运行。
 */
export async function ensureDbReady(db, env) {
  if (schemaInitialized) return;

  await db.batch([
    db.prepare(`CREATE TABLE IF NOT EXISTS access_tokens (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      name TEXT NOT NULL,
      token_hash TEXT NOT NULL UNIQUE,
      token_prefix TEXT NOT NULL,
      is_active INTEGER NOT NULL DEFAULT 1,
      daily_token_limit INTEGER NOT NULL DEFAULT 200000,
      daily_image_limit INTEGER NOT NULL DEFAULT 20,
      monthly_token_limit INTEGER NOT NULL DEFAULT 3000000,
      rpm_limit INTEGER NOT NULL DEFAULT 30,
      created_at TEXT NOT NULL,
      last_used_at TEXT
    )`),
    db.prepare(`CREATE TABLE IF NOT EXISTS usage_logs (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      token_id INTEGER NOT NULL,
      model TEXT NOT NULL,
      request_type TEXT NOT NULL,
      input_tokens INTEGER NOT NULL DEFAULT 0,
      output_tokens INTEGER NOT NULL DEFAULT 0,
      image_count INTEGER NOT NULL DEFAULT 0,
      latency_ms INTEGER NOT NULL DEFAULT 0,
      status TEXT NOT NULL DEFAULT 'ok',
      error_message TEXT,
      created_at TEXT NOT NULL,
      FOREIGN KEY (token_id) REFERENCES access_tokens(id) ON DELETE CASCADE
    )`),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_usage_logs_token_created ON usage_logs(token_id, created_at)`
    ),
    db.prepare(
      `CREATE INDEX IF NOT EXISTS idx_usage_logs_created ON usage_logs(created_at)`
    ),
    db.prepare(`CREATE TABLE IF NOT EXISTS system_config (
      key TEXT PRIMARY KEY,
      value_json TEXT NOT NULL,
      updated_at TEXT NOT NULL
    )`),
    db.prepare(`CREATE TABLE IF NOT EXISTS app_releases (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      version_code INTEGER NOT NULL UNIQUE,
      version_name TEXT NOT NULL,
      changelog TEXT NOT NULL DEFAULT '',
      apk_url TEXT NOT NULL,
      sha256 TEXT NOT NULL DEFAULT '',
      force_update INTEGER NOT NULL DEFAULT 0,
      created_at TEXT NOT NULL
    )`),
    db.prepare(`CREATE TABLE IF NOT EXISTS temp_files (
      id TEXT PRIMARY KEY,
      mime_type TEXT NOT NULL,
      display_name TEXT NOT NULL,
      data_base64 TEXT NOT NULL,
      created_at TEXT NOT NULL
    )`),
  ]);

  const now = utcNowIso();
  const seeds = {
    models: DEFAULT_MODELS,
    endpoints: [],
    global_daily_token_cap: Number(env.GLOBAL_DAILY_TOKEN_CAP || 10000000),
    transcribe_model: env.DEFAULT_TRANSCRIBE_MODEL || "gemini-2.5-flash",
    tts_model: env.DEFAULT_TTS_MODEL || "gemini-2.5-flash-preview-tts",
    tts_voice: env.DEFAULT_TTS_VOICE || "Kore",
  };

  await db.batch(
    Object.entries(seeds).map(([k, v]) =>
      db
        .prepare(
          `INSERT OR IGNORE INTO system_config (key, value_json, updated_at) VALUES (?, ?, ?)`
        )
        .bind(k, JSON.stringify(v), now)
    )
  );

  schemaInitialized = true;
}

export async function getConfig(db, key, fallback = null) {
  const row = await db
    .prepare(`SELECT value_json FROM system_config WHERE key = ?`)
    .bind(key)
    .first();
  if (!row) return fallback;
  try {
    return JSON.parse(row.value_json);
  } catch {
    return fallback;
  }
}

export async function getAllConfig(db) {
  const { results } = await db
    .prepare(`SELECT key, value_json FROM system_config`)
    .all();
  const out = {};
  for (const row of results || []) {
    try {
      out[row.key] = JSON.parse(row.value_json);
    } catch {
      out[row.key] = row.value_json;
    }
  }
  return out;
}

export async function setConfig(db, key, value) {
  await db
    .prepare(
      `INSERT INTO system_config (key, value_json, updated_at)
       VALUES (?, ?, ?)
       ON CONFLICT(key) DO UPDATE SET
         value_json = excluded.value_json,
         updated_at = excluded.updated_at`
    )
    .bind(key, JSON.stringify(value), utcNowIso())
    .run();
}

export async function getTokenByHash(db, tokenHash) {
  return await db
    .prepare(`SELECT * FROM access_tokens WHERE token_hash = ?`)
    .bind(tokenHash)
    .first();
}

export async function getTokenUsageSummary(db, tokenId) {
  const dayStart = utcDayStartIso();
  const monthStart = utcMonthStartIso();
  const minAgo = utcMinuteAgoIso();
  const row = await db
    .prepare(
      `SELECT
        COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS today_tokens,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN image_count ELSE 0 END), 0) AS today_images,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS month_tokens,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END), 0) AS recent_minute_requests
       FROM usage_logs
       WHERE token_id = ?`
    )
    .bind(dayStart, dayStart, monthStart, minAgo, tokenId)
    .first();

  return {
    today_tokens: Number(row?.today_tokens || 0),
    today_images: Number(row?.today_images || 0),
    month_tokens: Number(row?.month_tokens || 0),
    recent_minute_requests: Number(row?.recent_minute_requests || 0),
  };
}

export async function getGlobalTodayTokens(db) {
  const row = await db
    .prepare(
      `SELECT COALESCE(SUM(input_tokens + output_tokens), 0) AS total
       FROM usage_logs
       WHERE created_at >= ?`
    )
    .bind(utcDayStartIso())
    .first();
  return Number(row?.total || 0);
}

export async function logUsage(
  db,
  {
    tokenId,
    model,
    requestType,
    inputTokens = 0,
    outputTokens = 0,
    imageCount = 0,
    latencyMs = 0,
    status = "ok",
    errorMessage = null,
  }
) {
  const now = utcNowIso();
  await db.batch([
    db
      .prepare(
        `INSERT INTO usage_logs (
          token_id, model, request_type, input_tokens, output_tokens,
          image_count, latency_ms, status, error_message, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
      )
      .bind(
        tokenId,
        model,
        requestType,
        Math.max(0, Number(inputTokens || 0)),
        Math.max(0, Number(outputTokens || 0)),
        Math.max(0, Number(imageCount || 0)),
        Math.max(0, Number(latencyMs || 0)),
        status,
        errorMessage ? String(errorMessage).slice(0, 500) : null,
        now
      ),
    db
      .prepare(`UPDATE access_tokens SET last_used_at = ? WHERE id = ?`)
      .bind(now, tokenId),
  ]);
}

export async function listTokensWithUsage(db) {
  const dayStart = utcDayStartIso();
  const monthStart = utcMonthStartIso();
  const { results } = await db
    .prepare(
      `SELECT
        t.id, t.name, t.token_prefix, t.is_active,
        t.daily_token_limit, t.daily_image_limit, t.monthly_token_limit,
        t.rpm_limit, t.created_at, t.last_used_at,
        COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.input_tokens + u.output_tokens ELSE 0 END), 0) AS today_tokens,
        COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.image_count ELSE 0 END), 0) AS today_images,
        COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.input_tokens + u.output_tokens ELSE 0 END), 0) AS month_tokens,
        COALESCE(SUM(CASE WHEN u.created_at >= ? THEN 1 ELSE 0 END), 0) AS today_requests
       FROM access_tokens t
       LEFT JOIN usage_logs u ON u.token_id = t.id
       GROUP BY t.id
       ORDER BY t.id DESC`
    )
    .bind(dayStart, dayStart, monthStart, dayStart)
    .all();

  return (results || []).map((r) => ({
    ...r,
    is_active: Boolean(r.is_active),
  }));
}

export async function getOverviewStats(db) {
  const dayStart = utcDayStartIso();
  const monthStart = utcMonthStartIso();

  const r1 = await db
    .prepare(
      `SELECT COUNT(*) AS total_tokens,
              SUM(CASE WHEN is_active = 1 THEN 1 ELSE 0 END) AS active_tokens
       FROM access_tokens`
    )
    .first();

  const r2 = await db
    .prepare(
      `SELECT
        COALESCE(SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END), 0) AS today_requests,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS today_tokens,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN image_count ELSE 0 END), 0) AS today_images,
        COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS month_tokens
       FROM usage_logs`
    )
    .bind(dayStart, dayStart, dayStart, monthStart)
    .first();

  const { results: byModel } = await db
    .prepare(
      `SELECT model,
              COUNT(*) AS requests,
              COALESCE(SUM(input_tokens), 0) AS input_tokens,
              COALESCE(SUM(output_tokens), 0) AS output_tokens,
              COALESCE(SUM(image_count), 0) AS images
       FROM usage_logs
       WHERE created_at >= ?
       GROUP BY model
       ORDER BY (input_tokens + output_tokens) DESC`
    )
    .bind(monthStart)
    .all();

  return {
    total_tokens: Number(r1?.total_tokens || 0),
    active_tokens: Number(r1?.active_tokens || 0),
    today_requests: Number(r2?.today_requests || 0),
    today_tokens: Number(r2?.today_tokens || 0),
    today_images: Number(r2?.today_images || 0),
    month_tokens: Number(r2?.month_tokens || 0),
    by_model: byModel || [],
  };
}

export async function getLatestRelease(db) {
  const row = await db
    .prepare(`SELECT * FROM app_releases ORDER BY version_code DESC LIMIT 1`)
    .first();
  if (!row) return null;
  return { ...row, force_update: Boolean(row.force_update) };
}

export async function listReleases(db) {
  const { results } = await db
    .prepare(`SELECT * FROM app_releases ORDER BY version_code DESC`)
    .all();
  return (results || []).map((r) => ({ ...r, force_update: Boolean(r.force_update) }));
}
