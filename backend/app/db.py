from __future__ import annotations

import json
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import aiosqlite

from .config import DEFAULT_ENDPOINTS, DEFAULT_MODELS, Settings


SCHEMA_SQL = """
PRAGMA journal_mode=WAL;
PRAGMA foreign_keys=ON;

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

CREATE TABLE IF NOT EXISTS temp_files (
    id TEXT PRIMARY KEY,
    mime_type TEXT NOT NULL,
    display_name TEXT NOT NULL,
    data_base64 TEXT NOT NULL,
    created_at TEXT NOT NULL
);
"""


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def utc_day_start_iso() -> str:
    now = datetime.now(timezone.utc)
    return now.replace(hour=0, minute=0, second=0, microsecond=0).isoformat()


def utc_month_start_iso() -> str:
    now = datetime.now(timezone.utc)
    return now.replace(day=1, hour=0, minute=0, second=0, microsecond=0).isoformat()


class Database:
    def __init__(self, db_path: str) -> None:
        self.db_path = db_path
        Path(db_path).parent.mkdir(parents=True, exist_ok=True)

    @asynccontextmanager
    async def connect(self) -> AsyncIterator[aiosqlite.Connection]:
        async with aiosqlite.connect(self.db_path) as conn:
            conn.row_factory = aiosqlite.Row
            await conn.execute("PRAGMA foreign_keys=ON;")
            yield conn

    async def init(self, settings: Settings) -> None:
        async with self.connect() as conn:
            await conn.executescript(SCHEMA_SQL)
            now = utc_now_iso()
            seed_configs: dict[str, Any] = {
                "models": DEFAULT_MODELS,
                "endpoints": DEFAULT_ENDPOINTS,
                "global_daily_token_cap": settings.global_daily_token_cap,
                "transcribe_model": settings.default_transcribe_model,
                "tts_model": settings.default_tts_model,
                "tts_voice": settings.default_tts_voice,
            }
            for key, value in seed_configs.items():
                await conn.execute(
                    """
                    INSERT OR IGNORE INTO system_config (key, value_json, updated_at)
                    VALUES (?, ?, ?)
                    """,
                    (key, json.dumps(value, ensure_ascii=False), now),
                )

            # Seed permanent static tokens from STATIC_TOKENS env var (survives free-tier container restarts)
            if settings.static_tokens.strip():
                import hashlib

                for idx, entry in enumerate(settings.static_tokens.split(","), start=1):
                    item = entry.strip()
                    if not item:
                        continue
                    if ":" in item:
                        name, raw_tok = item.split(":", 1)
                    else:
                        name, raw_tok = f"预设用户{idx}", item
                    name = name.strip() or f"预设用户{idx}"
                    raw_tok = raw_tok.strip()
                    if not raw_tok:
                        continue
                    tok_hash = hashlib.sha256(raw_tok.encode("utf-8")).hexdigest()
                    await conn.execute(
                        """
                        INSERT OR IGNORE INTO access_tokens (
                            name, token_hash, token_prefix, is_active,
                            daily_token_limit, daily_image_limit, monthly_token_limit,
                            rpm_limit, created_at
                        ) VALUES (?, ?, ?, 1, 500000, 50, 10000000, 60, ?)
                        """,
                        (name, tok_hash, raw_tok[:10], now),
                    )
            await conn.commit()

    # ---------- Temp Files (OpenRouter multimodal relay) ----------

    async def save_temp_file(self, *, file_id: str, mime_type: str, display_name: str, data_base64: str) -> None:
        now = utc_now_iso()
        async with self.connect() as conn:
            await conn.execute(
                """
                INSERT OR REPLACE INTO temp_files (id, mime_type, display_name, data_base64, created_at)
                VALUES (?, ?, ?, ?, ?)
                """,
                (file_id, mime_type, display_name, data_base64, now),
            )
            await conn.commit()

    async def get_temp_file(self, file_id: str) -> dict[str, Any] | None:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT id, mime_type, display_name, data_base64 FROM temp_files WHERE id = ?",
                (file_id,),
            )
            row = await cursor.fetchone()
            return dict(row) if row else None

    # ---------- System Config ----------

    async def get_config(self, key: str, default: Any = None) -> Any:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT value_json FROM system_config WHERE key = ?", (key,)
            )
            row = await cursor.fetchone()
            if not row:
                return default
            return json.loads(row["value_json"])

    async def get_all_config(self) -> dict[str, Any]:
        async with self.connect() as conn:
            cursor = await conn.execute("SELECT key, value_json FROM system_config")
            rows = await cursor.fetchall()
            return {row["key"]: json.loads(row["value_json"]) for row in rows}

    async def set_config(self, key: str, value: Any) -> None:
        async with self.connect() as conn:
            await conn.execute(
                """
                INSERT INTO system_config (key, value_json, updated_at)
                VALUES (?, ?, ?)
                ON CONFLICT(key) DO UPDATE SET
                    value_json = excluded.value_json,
                    updated_at = excluded.updated_at
                """,
                (key, json.dumps(value, ensure_ascii=False), utc_now_iso()),
            )
            await conn.commit()

    # ---------- Access Tokens ----------

    async def create_token(
        self,
        *,
        name: str,
        token_hash: str,
        token_prefix: str,
        daily_token_limit: int,
        daily_image_limit: int,
        monthly_token_limit: int,
        rpm_limit: int,
    ) -> dict[str, Any]:
        now = utc_now_iso()
        async with self.connect() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO access_tokens (
                    name, token_hash, token_prefix, is_active,
                    daily_token_limit, daily_image_limit, monthly_token_limit,
                    rpm_limit, created_at
                )
                VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?)
                """,
                (
                    name,
                    token_hash,
                    token_prefix,
                    daily_token_limit,
                    daily_image_limit,
                    monthly_token_limit,
                    rpm_limit,
                    now,
                ),
            )
            await conn.commit()
            token_id = cursor.lastrowid
            return await self.get_token_by_id(int(token_id))  # type: ignore[arg-type]

    async def get_token_by_hash(self, token_hash: str) -> dict[str, Any] | None:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT * FROM access_tokens WHERE token_hash = ?", (token_hash,)
            )
            row = await cursor.fetchone()
            return dict(row) if row else None

    async def get_token_by_id(self, token_id: int) -> dict[str, Any] | None:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT * FROM access_tokens WHERE id = ?", (token_id,)
            )
            row = await cursor.fetchone()
            return dict(row) if row else None

    async def list_tokens_with_usage(self) -> list[dict[str, Any]]:
        day_start = utc_day_start_iso()
        month_start = utc_month_start_iso()
        async with self.connect() as conn:
            cursor = await conn.execute(
                """
                SELECT
                    t.*,
                    COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.input_tokens + u.output_tokens ELSE 0 END), 0) AS today_tokens,
                    COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.image_count ELSE 0 END), 0) AS today_images,
                    COALESCE(SUM(CASE WHEN u.created_at >= ? THEN u.input_tokens + u.output_tokens ELSE 0 END), 0) AS month_tokens,
                    COALESCE(SUM(CASE WHEN u.created_at >= ? THEN 1 ELSE 0 END), 0) AS today_requests
                FROM access_tokens t
                LEFT JOIN usage_logs u ON u.token_id = t.id
                GROUP BY t.id
                ORDER BY t.id DESC
                """,
                (day_start, day_start, month_start, day_start),
            )
            rows = await cursor.fetchall()
            result = []
            for r in rows:
                d = dict(r)
                d.pop("token_hash", None)
                d["is_active"] = bool(d["is_active"])
                result.append(d)
            return result

    async def update_token(self, token_id: int, fields: dict[str, Any]) -> dict[str, Any] | None:
        allowed = {
            "name",
            "is_active",
            "daily_token_limit",
            "daily_image_limit",
            "monthly_token_limit",
            "rpm_limit",
        }
        updates = {k: v for k, v in fields.items() if k in allowed and v is not None}
        if not updates:
            return await self.get_token_by_id(token_id)
        if "is_active" in updates:
            updates["is_active"] = 1 if updates["is_active"] else 0

        set_clause = ", ".join(f"{k} = ?" for k in updates)
        values = list(updates.values()) + [token_id]
        async with self.connect() as conn:
            await conn.execute(
                f"UPDATE access_tokens SET {set_clause} WHERE id = ?",
                values,
            )
            await conn.commit()
        return await self.get_token_by_id(token_id)

    async def delete_token(self, token_id: int) -> bool:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "DELETE FROM access_tokens WHERE id = ?", (token_id,)
            )
            await conn.commit()
            return cursor.rowcount > 0

    async def touch_token_used(self, token_id: int) -> None:
        async with self.connect() as conn:
            await conn.execute(
                "UPDATE access_tokens SET last_used_at = ? WHERE id = ?",
                (utc_now_iso(), token_id),
            )
            await conn.commit()

    # ---------- Usage Logs & Quotas ----------

    async def log_usage(
        self,
        *,
        token_id: int,
        model: str,
        request_type: str,
        input_tokens: int = 0,
        output_tokens: int = 0,
        image_count: int = 0,
        latency_ms: int = 0,
        status: str = "ok",
        error_message: str | None = None,
    ) -> None:
        now = utc_now_iso()
        async with self.connect() as conn:
            await conn.execute(
                """
                INSERT INTO usage_logs (
                    token_id, model, request_type, input_tokens, output_tokens,
                    image_count, latency_ms, status, error_message, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    token_id,
                    model,
                    request_type,
                    max(0, input_tokens),
                    max(0, output_tokens),
                    max(0, image_count),
                    max(0, latency_ms),
                    status,
                    error_message,
                    now,
                ),
            )
            await conn.execute(
                "UPDATE access_tokens SET last_used_at = ? WHERE id = ?",
                (now, token_id),
            )
            await conn.commit()

    async def get_token_usage_summary(self, token_id: int) -> dict[str, int]:
        day_start = utc_day_start_iso()
        month_start = utc_month_start_iso()
        async with self.connect() as conn:
            cursor = await conn.execute(
                """
                SELECT
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS today_tokens,
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN image_count ELSE 0 END), 0) AS today_images,
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS month_tokens
                FROM usage_logs
                WHERE token_id = ?
                """,
                (day_start, day_start, month_start, token_id),
            )
            row = await cursor.fetchone()
            return {
                "today_tokens": int(row["today_tokens"]),
                "today_images": int(row["today_images"]),
                "month_tokens": int(row["month_tokens"]),
            }

    async def get_global_today_tokens(self) -> int:
        day_start = utc_day_start_iso()
        async with self.connect() as conn:
            cursor = await conn.execute(
                """
                SELECT COALESCE(SUM(input_tokens + output_tokens), 0) AS total
                FROM usage_logs
                WHERE created_at >= ?
                """,
                (day_start,),
            )
            row = await cursor.fetchone()
            return int(row["total"])

    async def get_overview_stats(self) -> dict[str, Any]:
        day_start = utc_day_start_iso()
        month_start = utc_month_start_iso()
        async with self.connect() as conn:
            c1 = await conn.execute(
                """
                SELECT
                    COUNT(*) AS total_tokens,
                    SUM(CASE WHEN is_active = 1 THEN 1 ELSE 0 END) AS active_tokens
                FROM access_tokens
                """
            )
            r1 = await c1.fetchone()

            c2 = await conn.execute(
                """
                SELECT
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN 1 ELSE 0 END), 0) AS today_requests,
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS today_tokens,
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN image_count ELSE 0 END), 0) AS today_images,
                    COALESCE(SUM(CASE WHEN created_at >= ? THEN input_tokens + output_tokens ELSE 0 END), 0) AS month_tokens
                FROM usage_logs
                """,
                (day_start, day_start, day_start, month_start),
            )
            r2 = await c2.fetchone()

            c3 = await conn.execute(
                """
                SELECT
                    model,
                    COUNT(*) AS requests,
                    COALESCE(SUM(input_tokens), 0) AS input_tokens,
                    COALESCE(SUM(output_tokens), 0) AS output_tokens,
                    COALESCE(SUM(image_count), 0) AS images
                FROM usage_logs
                WHERE created_at >= ?
                GROUP BY model
                ORDER BY (input_tokens + output_tokens) DESC
                """,
                (month_start,),
            )
            by_model = [dict(r) for r in await c3.fetchall()]

            return {
                "total_tokens": int(r1["total_tokens"] or 0),
                "active_tokens": int(r1["active_tokens"] or 0),
                "today_requests": int(r2["today_requests"] or 0),
                "today_tokens": int(r2["today_tokens"] or 0),
                "today_images": int(r2["today_images"] or 0),
                "month_tokens": int(r2["month_tokens"] or 0),
                "by_model": by_model,
            }

    # ---------- App Releases ----------

    async def create_release(
        self,
        *,
        version_code: int,
        version_name: str,
        changelog: str,
        apk_url: str,
        sha256: str = "",
        force_update: bool = False,
    ) -> dict[str, Any]:
        now = utc_now_iso()
        async with self.connect() as conn:
            await conn.execute(
                """
                INSERT INTO app_releases (
                    version_code, version_name, changelog, apk_url, sha256, force_update, created_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(version_code) DO UPDATE SET
                    version_name = excluded.version_name,
                    changelog = excluded.changelog,
                    apk_url = excluded.apk_url,
                    sha256 = excluded.sha256,
                    force_update = excluded.force_update,
                    created_at = excluded.created_at
                """,
                (
                    version_code,
                    version_name,
                    changelog,
                    apk_url,
                    sha256,
                    1 if force_update else 0,
                    now,
                ),
            )
            await conn.commit()
        return await self.get_latest_release()  # type: ignore[return-value]

    async def get_latest_release(self) -> dict[str, Any] | None:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT * FROM app_releases ORDER BY version_code DESC LIMIT 1"
            )
            row = await cursor.fetchone()
            if not row:
                return None
            d = dict(row)
            d["force_update"] = bool(d["force_update"])
            return d

    async def list_releases(self) -> list[dict[str, Any]]:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "SELECT * FROM app_releases ORDER BY version_code DESC"
            )
            rows = await cursor.fetchall()
            out = []
            for r in rows:
                d = dict(r)
                d["force_update"] = bool(d["force_update"])
                out.append(d)
            return out

    async def delete_release(self, release_id: int) -> bool:
        async with self.connect() as conn:
            cursor = await conn.execute(
                "DELETE FROM app_releases WHERE id = ?", (release_id,)
            )
            await conn.commit()
            return cursor.rowcount > 0
