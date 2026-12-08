from __future__ import annotations

import time
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Request, UploadFile, status

from ..auth import (
    TokenContext,
    enforce_quota_and_rate_limit,
    get_app_settings,
    get_db,
    require_user_token,
)
from ..config import Settings
from ..db import Database
from ..gemini_client import GeminiGateway

router = APIRouter(prefix="/v1", tags=["files"])


@router.post("/files")
async def upload_multimodal_file(
    request: Request,
    file: UploadFile = File(...),
    ctx: TokenContext = Depends(require_user_token),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> dict[str, Any]:
    await enforce_quota_and_rate_limit(request, ctx)

    max_bytes = settings.max_upload_mb * 1024 * 1024
    data = await file.read(max_bytes + 1)
    if len(data) > max_bytes:
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail=f"文件超过最大限制（{settings.max_upload_mb} MB）。",
        )
    if not data:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="上传文件内容为空。",
        )

    mime_type = file.content_type or "application/octet-stream"
    display_name = file.filename or "attachment.bin"
    gateway: GeminiGateway = request.app.state.gateway

    start_ts = time.monotonic()
    try:
        result = await gateway.upload_file(
            file_bytes=data,
            mime_type=mime_type,
            display_name=display_name,
        )
    except Exception as exc:  # noqa: BLE001
        await db.log_usage(
            token_id=ctx.token_id,
            model="files-api",
            request_type="file_upload",
            latency_ms=int((time.monotonic() - start_ts) * 1000),
            status="error",
            error_message=str(exc)[:500],
        )
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"文件上传至上游失败：{exc}",
        ) from exc

    await db.log_usage(
        token_id=ctx.token_id,
        model="files-api",
        request_type="file_upload",
        latency_ms=int((time.monotonic() - start_ts) * 1000),
        status="ok",
    )
    return result
