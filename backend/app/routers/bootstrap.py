from __future__ import annotations

import time
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import FileResponse

from ..auth import TokenContext, get_app_settings, get_db, require_user_token
from ..config import DEFAULT_ENDPOINTS, DEFAULT_MODELS, Settings
from ..db import Database
from ..schemas import BootstrapResponse, QuotaSnapshot

router = APIRouter(prefix="/v1", tags=["bootstrap"])


@router.get("/health")
async def health(settings: Settings = Depends(get_app_settings)) -> dict[str, object]:
    return {
        "status": "ok",
        "region": settings.region_label,
        "upstream": "openrouter" if settings.is_openrouter_mode else "google-ai-studio",
        "ts": int(time.time()),
    }


@router.get("/bootstrap", response_model=BootstrapResponse)
async def bootstrap(
    ctx: TokenContext = Depends(require_user_token),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> BootstrapResponse:
    models = await db.get_config("models", DEFAULT_MODELS)
    endpoints = await db.get_config("endpoints", DEFAULT_ENDPOINTS)
    latest_release = await db.get_latest_release()

    return BootstrapResponse(
        region=settings.region_label,
        quota=QuotaSnapshot(
            user_name=ctx.name,
            today_tokens=ctx.today_tokens,
            daily_token_limit=ctx.daily_token_limit,
            today_images=ctx.today_images,
            daily_image_limit=ctx.daily_image_limit,
            month_tokens=ctx.month_tokens,
            monthly_token_limit=ctx.monthly_token_limit,
        ),
        models=models,
        endpoints=endpoints,
        latest_release=latest_release,
    )


@router.get("/updates/{filename}")
async def download_apk(
    filename: str,
    settings: Settings = Depends(get_app_settings),
) -> FileResponse:
    if "/" in filename or "\\" in filename or ".." in filename or not filename.endswith(".apk"):
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="非法文件名。")
    target = (Path(settings.updates_dir) / filename).resolve()
    base = Path(settings.updates_dir).resolve()
    if base not in target.parents or not target.is_file():
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="安装包不存在。")
    return FileResponse(
        path=str(target),
        media_type="application/vnd.android.package-archive",
        filename=filename,
    )
