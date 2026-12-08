-- Cloudflare D1 (SQLite) Schema for Gemini Direct

CREATE TABLE IF NOT EXISTS access_tokens (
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
);

CREATE TABLE IF NOT EXISTS usage_logs (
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
);

CREATE INDEX IF NOT EXISTS idx_usage_logs_token_created
    ON usage_logs(token_id, created_at);

CREATE INDEX IF NOT EXISTS idx_usage_logs_created
    ON usage_logs(created_at);

CREATE TABLE IF NOT EXISTS system_config (
    key TEXT PRIMARY KEY,
    value_json TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS app_releases (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    version_code INTEGER NOT NULL UNIQUE,
    version_name TEXT NOT NULL,
    changelog TEXT NOT NULL DEFAULT '',
    apk_url TEXT NOT NULL,
    sha256 TEXT NOT NULL DEFAULT '',
    force_update INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL
);
