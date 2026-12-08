from __future__ import annotations

import time
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Request, UploadFile, status
from fastapi.responses import Response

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
from ..schemas import TtsRequest

router = APIRouter(prefix="/v1/audio", tags=["audio"])


@router.post("/transcribe")
async def transcribe_audio(
    request: Request,
    file: UploadFile = File(...),
    ctx: TokenContext = Depends(require_user_token),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> dict[str, Any]:
    await enforce_quota_and_rate_limit(request, ctx)

    max_bytes = 10 * 1024 * 1024
    audio_bytes = await file.read(max_bytes + 1)
    if len(audio_bytes) > max_bytes:
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail="音频文件不能超过 10 MB。",
        )
    if not audio_bytes:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="音频内容为空。",
        )

    mime_type = file.content_type or "audio/mp4"
    model = str(await db.get_config("transcribe_model", settings.default_transcribe_model))
    gateway: GeminiGateway = request.app.state.gateway

    start_ts = time.monotonic()
    try:
        text, in_tok, out_tok = await gateway.transcribe_audio(
            audio_bytes=audio_bytes,
            mime_type=mime_type,
            model=model,
        )
    except Exception as exc:  # noqa: BLE001
        await db.log_usage(
            token_id=ctx.token_id,
            model=model,
            request_type="transcribe",
            latency_ms=int((time.monotonic() - start_ts) * 1000),
            status="error",
            error_message=str(exc)[:500],
        )
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"语音转写失败：{exc}",
        ) from exc

    await db.log_usage(
        token_id=ctx.token_id,
        model=model,
        request_type="transcribe",
        input_tokens=in_tok,
        output_tokens=out_tok,
        latency_ms=int((time.monotonic() - start_ts) * 1000),
        status="ok",
    )
    return {"text": text, "model": model}


@router.post("/tts")
async def synthesize_tts(
    req: TtsRequest,
    request: Request,
    ctx: TokenContext = Depends(require_user_token),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> Response:
    await enforce_quota_and_rate_limit(request, ctx)

    model = str(await db.get_config("tts_model", settings.default_tts_model))
    voice = req.voice_name or str(await db.get_config("tts_voice", settings.default_tts_voice))
    gateway: GeminiGateway = request.app.state.gateway

    start_ts = time.monotonic()
    try:
        audio_bytes, mime_type, in_tok, out_tok = await gateway.synthesize_tts(
            text=req.text,
            voice_name=voice,
            model=model,
        )
    except Exception as exc:  # noqa: BLE001
        await db.log_usage(
            token_id=ctx.token_id,
            model=model,
            request_type="tts",
            latency_ms=int((time.monotonic() - start_ts) * 1000),
            status="error",
            error_message=str(exc)[:500],
        )
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"后端语音合成失败：{exc}",
        ) from exc

    await db.log_usage(
        token_id=ctx.token_id,
        model=model,
        request_type="tts",
        input_tokens=in_tok,
        output_tokens=out_tok,
        latency_ms=int((time.monotonic() - start_ts) * 1000),
        status="ok",
    )
    return Response(content=audio_bytes, media_type=mime_type)
