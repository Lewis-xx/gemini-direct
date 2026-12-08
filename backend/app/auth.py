from __future__ import annotations

import hashlib
import hmac
import secrets
import time
from collections import defaultdict, deque
from dataclasses import dataclass
from typing import Any

from fastapi import Cookie, Depends, Header, HTTPException, Request, status

from .config import Settings
from .db import Database


def hash_token(raw_token: str) -> str:
    return hashlib.sha256(raw_token.encode("utf-8")).hexdigest()


def generate_access_token(prefix: str = "gd") -> str:
    return f"{prefix}_{secrets.token_urlsafe(24)}"


def make_admin_cookie_value(admin_secret: str) -> str:
    return hmac.new(
        admin_secret.encode("utf-8"),
        b"gemini-direct-admin-session-v1",
        hashlib.sha256,
    ).hexdigest()


class SlidingWindowRateLimiter:
    def __init__(self, window_sec: float = 60.0) -> None:
        self.window_sec = window_sec
        self._buckets: dict[int, deque[float]] = defaultdict(deque)

    def check_and_record(self, key: int, limit: int) -> bool:
        now = time.monotonic()
        q = self._buckets[key]
        cutoff = now - self.window_sec
        while q and q[0] < cutoff:
            q.popleft()
        if len(q) >= limit:
            return False
        q.append(now)
        return True


@dataclass
class TokenContext:
    token_id: int
    name: str
    daily_token_limit: int
    daily_image_limit: int
    monthly_token_limit: int
    rpm_limit: int
    today_tokens: int
    today_images: int
    month_tokens: int


def get_db(request: Request) -> Database:
    return request.app.state.db


def get_app_settings(request: Request) -> Settings:
    return request.app.state.settings


async def require_user_token(
    request: Request,
    authorization: str | None = Header(default=None),
    db: Database = Depends(get_db),
) -> TokenContext:
    if not authorization or not authorization.lower().startswith("bearer "):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="缺少访问口令，请在 App 设置中填写专属访问口令。",
        )
    raw = authorization[7:].strip()
    if not raw:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="访问口令为空。",
        )

    record = await db.get_token_by_hash(hash_token(raw))
    if not record or not record["is_active"]:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="访问口令无效或已被管理员停用。",
        )

    token_id = int(record["id"])
    usage = await db.get_token_usage_summary(token_id)

    return TokenContext(
        token_id=token_id,
        name=str(record["name"]),
        daily_token_limit=int(record["daily_token_limit"]),
        daily_image_limit=int(record["daily_image_limit"]),
        monthly_token_limit=int(record["monthly_token_limit"]),
        rpm_limit=int(record["rpm_limit"]),
        today_tokens=usage["today_tokens"],
        today_images=usage["today_images"],
        month_tokens=usage["month_tokens"],
    )


async def enforce_quota_and_rate_limit(
    request: Request,
    ctx: TokenContext,
    *,
    require_image_quota: bool = False,
) -> None:
    limiter: SlidingWindowRateLimiter = request.app.state.rate_limiter
    if not limiter.check_and_record(ctx.token_id, ctx.rpm_limit):
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"请求过于频繁（每分钟上限 {ctx.rpm_limit} 次），请稍后再试。",
        )

    if ctx.today_tokens >= ctx.daily_token_limit:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="今日 Token 额度已用完，明日 UTC 0 点自动重置，或联系管理员调整。",
        )

    if ctx.month_tokens >= ctx.monthly_token_limit:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="本月 Token 额度已用完，请联系管理员调整。",
        )

    if require_image_quota and ctx.today_images >= ctx.daily_image_limit:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="今日生图次数已达上限，请明日再试或联系管理员调整。",
        )

    db: Database = request.app.state.db
    settings: Settings = request.app.state.settings
    global_cap = int(
        await db.get_config("global_daily_token_cap", settings.global_daily_token_cap)
    )
    global_today = await db.get_global_today_tokens()
    if global_today >= global_cap:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="服务端已触发今日全局账单保护熔断上限，请联系管理员。",
        )


async def require_admin(
    request: Request,
    x_admin_secret: str | None = Header(default=None),
    admin_session: str | None = Cookie(default=None),
    settings: Settings = Depends(get_app_settings),
) -> dict[str, Any]:
    secret = settings.admin_secret
    if x_admin_secret and hmac.compare_digest(x_admin_secret, secret):
        return {"role": "admin"}
    expected_cookie = make_admin_cookie_value(secret)
    if admin_session and hmac.compare_digest(admin_session, expected_cookie):
        return {"role": "admin"}
    raise HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="管理员认证失败，请重新登录。",
    )
