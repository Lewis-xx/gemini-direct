from __future__ import annotations

import hashlib
import hmac
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, HTTPException, Response, UploadFile, status
from fastapi.responses import HTMLResponse

from ..auth import (
    generate_access_token,
    get_app_settings,
    get_db,
    hash_token,
    make_admin_cookie_value,
    require_admin,
)
from ..config import Settings
from ..db import Database
from ..schemas import (
    AdminLoginRequest,
    ReleaseCreateRequest,
    SystemConfigUpdateRequest,
    TokenCreateRequest,
    TokenUpdateRequest,
)

router = APIRouter(tags=["admin"])
STATIC_DIR = Path(__file__).resolve().parent.parent / "static"


@router.get("/admin", response_class=HTMLResponse)
async def admin_page() -> HTMLResponse:
    html_file = STATIC_DIR / "admin.html"
    if not html_file.is_file():
        return HTMLResponse("<h1>Admin UI not built</h1>", status_code=404)
    return HTMLResponse(html_file.read_text(encoding="utf-8"))


@router.post("/admin/api/login")
async def admin_login(
    req: AdminLoginRequest,
    response: Response,
    settings: Settings = Depends(get_app_settings),
) -> dict[str, bool]:
    if not hmac.compare_digest(req.secret, settings.admin_secret):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="管理员密码错误。",
        )
    response.set_cookie(
        key="admin_session",
        value=make_admin_cookie_value(settings.admin_secret),
        httponly=True,
        samesite="lax",
        max_age=7 * 24 * 3600,
    )
    return {"ok": True}


@router.post("/admin/api/logout")
async def admin_logout(response: Response) -> dict[str, bool]:
    response.delete_cookie("admin_session")
    return {"ok": True}


@router.get("/admin/api/overview")
async def admin_overview(
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
    settings: Settings = Depends(get_app_settings),
) -> dict[str, Any]:
    stats = await db.get_overview_stats()
    tokens = await db.list_tokens_with_usage()
    config = await db.get_all_config()
    releases = await db.list_releases()
    return {
        "region": settings.region_label,
        "upstream_mode": "vertex_ai" if settings.use_vertex_ai else "ai_studio",
        "stats": stats,
        "tokens": tokens,
        "config": config,
        "releases": releases,
    }


@router.get("/admin/api/tokens")
async def admin_list_tokens(
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> list[dict[str, Any]]:
    return await db.list_tokens_with_usage()


@router.post("/admin/api/tokens", status_code=status.HTTP_201_CREATED)
async def admin_create_token(
    req: TokenCreateRequest,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, Any]:
    raw_token = generate_access_token()
    created = await db.create_token(
        name=req.name.strip(),
        token_hash=hash_token(raw_token),
        token_prefix=raw_token[:10],
        daily_token_limit=req.daily_token_limit,
        daily_image_limit=req.daily_image_limit,
        monthly_token_limit=req.monthly_token_limit,
        rpm_limit=req.rpm_limit,
    )
    created.pop("token_hash", None)
    created["is_active"] = bool(created["is_active"])
    created["raw_token"] = raw_token
    return created


@router.patch("/admin/api/tokens/{token_id}")
async def admin_update_token(
    token_id: int,
    req: TokenUpdateRequest,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, Any]:
    updated = await db.update_token(token_id, req.model_dump(exclude_none=True))
    if not updated:
        raise HTTPException(status_code=404, detail="口令不存在。")
    updated.pop("token_hash", None)
    updated["is_active"] = bool(updated["is_active"])
    return updated


@router.delete("/admin/api/tokens/{token_id}")
async def admin_delete_token(
    token_id: int,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, bool]:
    deleted = await db.delete_token(token_id)
    if not deleted:
        raise HTTPException(status_code=404, detail="口令不存在。")
    return {"ok": True}


@router.get("/admin/api/config")
async def admin_get_config(
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, Any]:
    return await db.get_all_config()


@router.put("/admin/api/config")
async def admin_update_config(
    req: SystemConfigUpdateRequest,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, Any]:
    if req.models is not None:
        await db.set_config("models", [m.model_dump() for m in req.models])
    if req.endpoints is not None:
        await db.set_config("endpoints", [e.model_dump() for e in req.endpoints])
    if req.global_daily_token_cap is not None:
        await db.set_config("global_daily_token_cap", req.global_daily_token_cap)
    if req.transcribe_model is not None:
        await db.set_config("transcribe_model", req.transcribe_model.strip())
    if req.tts_model is not None:
        await db.set_config("tts_model", req.tts_model.strip())
    if req.tts_voice is not None:
        await db.set_config("tts_voice", req.tts_voice.strip())
    return await db.get_all_config()


@router.get("/admin/api/releases")
async def admin_list_releases(
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> list[dict[str, Any]]:
    return await db.list_releases()


@router.post("/admin/api/releases", status_code=status.HTTP_201_CREATED)
async def admin_create_release(
    req: ReleaseCreateRequest,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, Any]:
    return await db.create_release(
        version_code=req.version_code,
        version_name=req.version_name.strip(),
        changelog=req.changelog.strip(),
        apk_url=req.apk_url.strip(),
        sha256=req.sha256.strip(),
        force_update=req.force_update,
    )


@router.post("/admin/api/releases/upload")
async def admin_upload_apk(
    file: UploadFile = File(...),
    _: dict[str, Any] = Depends(require_admin),
    settings: Settings = Depends(get_app_settings),
) -> dict[str, Any]:
    filename = Path(file.filename or "gemini-direct.apk").name
    if not filename.endswith(".apk") or ".." in filename:
        raise HTTPException(status_code=400, detail="请上传合法的 .apk 文件。")

    data = await file.read()
    if not data:
        raise HTTPException(status_code=400, detail="上传的 APK 为空。")

    target = Path(settings.updates_dir) / filename
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    digest = hashlib.sha256(data).hexdigest()

    return {
        "filename": filename,
        "apk_url": f"/v1/updates/{filename}",
        "sha256": digest,
        "size_bytes": len(data),
    }


@router.delete("/admin/api/releases/{release_id}")
async def admin_delete_release(
    release_id: int,
    _: dict[str, Any] = Depends(require_admin),
    db: Database = Depends(get_db),
) -> dict[str, bool]:
    deleted = await db.delete_release(release_id)
    if not deleted:
        raise HTTPException(status_code=404, detail="版本记录不存在。")
    return {"ok": True}
