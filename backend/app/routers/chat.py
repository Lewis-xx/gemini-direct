from __future__ import annotations

import asyncio
import json
import time
from collections.abc import AsyncIterator
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import StreamingResponse

from ..auth import (
    TokenContext,
    enforce_quota_and_rate_limit,
    get_app_settings,
    get_db,
    require_user_token,
)
from ..config import DEFAULT_MODELS, Settings
from ..db import Database
from ..gemini_client import GeminiGateway
from ..schemas import ChatStreamRequest

router = APIRouter(prefix="/v1", tags=["chat"])


def _format_sse(event: str, data: dict[str, Any]) -> str:
    payload = json.dumps(data, ensure_ascii=False)
    return f"event: {event}\ndata: {payload}\n\n"


@router.post("/chat/stream")
async def chat_stream(
    req: ChatStreamRequest,
    request: Request,
    ctx: TokenContext = Depends(require_user_token),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> StreamingResponse:
    models = await db.get_config("models", DEFAULT_MODELS)
    model_meta = None
    for m in models:
        if not isinstance(m, dict) or "id" not in m:
            continue
        mid = str(m["id"])
        if mid == req.model or mid == f"google/{req.model}" or mid.removeprefix("google/") == req.model:
            model_meta = m
            req.model = mid
            break
    if model_meta is None:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"模型 {req.model} 未在服务端启用，请在 App 中刷新模型列表。",
        )
    want_image = req.enable_image_gen or bool(model_meta.get("supports_image_gen", False))
    await enforce_quota_and_rate_limit(request, ctx, require_image_quota=want_image)

    gateway: GeminiGateway = request.app.state.gateway
    ping_interval = max(5, settings.sse_ping_interval_sec)

    async def event_generator() -> AsyncIterator[str]:
        start_ts = time.monotonic()
        input_tokens = 0
        output_tokens = 0
        images_generated = 0
        status_label = "ok"
        error_msg: str | None = None

        queue: asyncio.Queue[tuple[str, Any]] = asyncio.Queue()

        async def producer() -> None:
            try:
                async for item in gateway.stream_chat(req, model_meta=model_meta):
                    await queue.put(("item", item))
            except Exception as exc:  # noqa: BLE001
                await queue.put(("error", exc))
            finally:
                await queue.put(("end", None))

        task = asyncio.create_task(producer())
        try:
            while True:
                if await request.is_disconnected():
                    status_label = "cancelled"
                    break
                try:
                    kind, payload = await asyncio.wait_for(
                        queue.get(), timeout=ping_interval
                    )
                except asyncio.TimeoutError:
                    yield ": ping\n\n"
                    continue

                if kind == "end":
                    break
                if kind == "error":
                    exc = payload
                    status_label = "error"
                    error_msg = str(exc)[:500]
                    yield _format_sse("error", {"message": f"上游模型调用失败：{error_msg}"})
                    break

                ev_name = payload["event"]
                ev_data = payload["data"]
                if ev_name == "usage":
                    input_tokens = int(ev_data.get("input_tokens", 0))
                    output_tokens = int(ev_data.get("output_tokens", 0))
                    images_generated = int(ev_data.get("images_generated", 0))
                yield _format_sse(ev_name, ev_data)
        except asyncio.CancelledError:
            status_label = "cancelled"
            raise
        finally:
            if not task.done():
                task.cancel()
                try:
                    await task
                except BaseException:  # noqa: BLE001
                    pass
            latency_ms = int((time.monotonic() - start_ts) * 1000)
            await db.log_usage(
                token_id=ctx.token_id,
                model=req.model,
                request_type="image" if images_generated > 0 else "chat",
                input_tokens=input_tokens,
                output_tokens=output_tokens,
                image_count=images_generated,
                latency_ms=latency_ms,
                status=status_label,
                error_message=error_msg,
            )

    return StreamingResponse(
        event_generator(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )
