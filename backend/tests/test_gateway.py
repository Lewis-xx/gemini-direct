from __future__ import annotations

import json
from collections.abc import AsyncIterator
from pathlib import Path
from typing import Any

import httpx
import pytest

from app.config import Settings
from app.gemini_client import pcm_to_wav_bytes
from app.main import create_app
from app.schemas import ChatStreamRequest


class FakeGeminiGateway:
    async def stream_chat(
        self,
        req: ChatStreamRequest,
        model_meta: dict[str, Any] | None = None,
    ) -> AsyncIterator[dict[str, Any]]:
        yield {"event": "thinking", "data": {"delta": "分析问题中..."}}
        yield {"event": "delta", "data": {"delta": "你好，"}}
        yield {"event": "delta", "data": {"delta": "这是来自 Gemini Direct 的回复！"}}
        if req.enable_search:
            yield {
                "event": "grounding",
                "data": {
                    "queries": ["Gemini Direct test"],
                    "sources": [{"title": "Google AI", "url": "https://ai.google.dev"}],
                },
            }
        img_count = 0
        if req.enable_image_gen or (model_meta and model_meta.get("supports_image_gen")):
            img_count = 1
            yield {
                "event": "image",
                "data": {"mime_type": "image/png", "base64": "iVBORw0KGgo="},
            }
        yield {
            "event": "usage",
            "data": {
                "input_tokens": 120,
                "output_tokens": 80,
                "images_generated": img_count,
            },
        }
        yield {"event": "done", "data": {"finish_reason": "STOP"}}

    async def upload_file(
        self,
        *,
        file_bytes: bytes,
        mime_type: str,
        display_name: str,
    ) -> dict[str, Any]:
        return {
            "file_uri": "https://generativelanguage.googleapis.com/v1beta/files/mock123",
            "name": "files/mock123",
            "mime_type": mime_type,
            "display_name": display_name,
            "expires_at": "2026-12-04T00:00:00+00:00",
        }

    async def transcribe_audio(
        self,
        *,
        audio_bytes: bytes,
        mime_type: str,
        model: str,
    ) -> tuple[str, int, int]:
        return "今天天气不错，帮我查一下航班。", 50, 20

    async def synthesize_tts(
        self,
        *,
        text: str,
        voice_name: str,
        model: str,
    ) -> tuple[bytes, str, int, int]:
        wav = pcm_to_wav_bytes(b"\x00\x01" * 400)
        return wav, "audio/wav", 30, 100


@pytest.fixture
async def client(tmp_path: Path) -> AsyncIterator[httpx.AsyncClient]:
    settings = Settings(
        gemini_api_key="test-key",
        admin_secret="super-secret-admin",
        db_path=str(tmp_path / "test.db"),
        updates_dir=str(tmp_path / "updates"),
        region_label="us-oregon-test",
        static_tokens="永久主手机:gd_static_test_token_12345",
        max_upload_mb=1,
        global_daily_token_cap=50_000,
    )
    app = create_app(settings=settings, gateway=FakeGeminiGateway())  # type: ignore[arg-type]
    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as ac:
            yield ac


def _parse_sse(text: str) -> list[tuple[str, dict[str, Any]]]:
    events: list[tuple[str, dict[str, Any]]] = []
    cur_event = ""
    for line in text.splitlines():
        if line.startswith("event:"):
            cur_event = line.split(":", 1)[1].strip()
        elif line.startswith("data:") and cur_event:
            payload = json.loads(line.split(":", 1)[1].strip())
            events.append((cur_event, payload))
            cur_event = ""
    return events


async def test_health_and_admin_token_lifecycle(client: httpx.AsyncClient) -> None:
    r = await client.get("/v1/health")
    assert r.status_code == 200
    assert r.json()["region"] == "us-oregon-test"

    # Static token from STATIC_TOKENS env var must work immediately on startup
    r_static = await client.get(
        "/v1/bootstrap",
        headers={"Authorization": "Bearer gd_static_test_token_12345"},
    )
    assert r_static.status_code == 200
    assert r_static.json()["quota"]["user_name"] == "永久主手机"

    # Unauthenticated bootstrap must fail
    r_unauth = await client.get("/v1/bootstrap")
    assert r_unauth.status_code == 401

    # Admin login + create friend token
    r_login = await client.post("/admin/api/login", json={"secret": "super-secret-admin"})
    assert r_login.status_code == 200

    r_create = await client.post(
        "/admin/api/tokens",
        json={
            "name": "测试亲友",
            "daily_token_limit": 10_000,
            "daily_image_limit": 2,
            "monthly_token_limit": 100_000,
            "rpm_limit": 10,
        },
    )
    assert r_create.status_code == 201
    created = r_create.json()
    raw_token = created["raw_token"]
    assert raw_token.startswith("gd_")

    # Bootstrap with created token
    r_boot = await client.get(
        "/v1/bootstrap",
        headers={"Authorization": f"Bearer {raw_token}"},
    )
    assert r_boot.status_code == 200
    boot = r_boot.json()
    assert boot["quota"]["user_name"] == "测试亲友"
    assert len(boot["models"]) >= 3

    # Disable token and verify access denied
    r_patch = await client.patch(
        f"/admin/api/tokens/{created['id']}",
        json={"is_active": False},
    )
    assert r_patch.status_code == 200
    r_boot2 = await client.get(
        "/v1/bootstrap",
        headers={"Authorization": f"Bearer {raw_token}"},
    )
    assert r_boot2.status_code == 401


async def test_chat_stream_grounding_and_quotas(client: httpx.AsyncClient) -> None:
    headers_admin = {"X-Admin-Secret": "super-secret-admin"}
    tok = (
        await client.post(
            "/admin/api/tokens",
            headers=headers_admin,
            json={
                "name": "限额测试",
                "daily_token_limit": 1000,
                "daily_image_limit": 1,
                "monthly_token_limit": 10000,
                "rpm_limit": 20,
            },
        )
    ).json()["raw_token"]
    user_headers = {"Authorization": f"Bearer {tok}"}

    # 1. Stream chat with search grounding
    r_chat = await client.post(
        "/v1/chat/stream",
        headers=user_headers,
        json={
            "model": "google/gemini-4-neon",
            "messages": [{"role": "user", "text": "你好"}],
            "enable_search": True,
        },
    )
    assert r_chat.status_code == 200
    events = _parse_sse(r_chat.text)
    names = [e[0] for e in events]
    assert "thinking" in names
    assert "delta" in names
    assert "grounding" in names
    assert "usage" in names
    assert "done" in names

    # 2. Disallowed model fails with 400
    r_bad_model = await client.post(
        "/v1/chat/stream",
        headers=user_headers,
        json={
            "model": "not-in-whitelist",
            "messages": [{"role": "user", "text": "hi"}],
        },
    )
    assert r_bad_model.status_code == 400

    # 3. Image generation consumes daily_image_limit (limit=1)
    r_img1 = await client.post(
        "/v1/chat/stream",
        headers=user_headers,
        json={
            "model": "google/gemini-nano-banana-2.1",
            "messages": [{"role": "user", "text": "画一只猫"}],
            "enable_image_gen": True,
        },
    )
    assert r_img1.status_code == 200
    assert any(e[0] == "image" for e in _parse_sse(r_img1.text))

    # Second image gen hits daily image limit -> 429
    r_img2 = await client.post(
        "/v1/chat/stream",
        headers=user_headers,
        json={
            "model": "google/gemini-nano-banana-2.1",
            "messages": [{"role": "user", "text": "再画一只狗"}],
            "enable_image_gen": True,
        },
    )
    assert r_img2.status_code == 429


async def test_files_audio_and_apk_release_flow(client: httpx.AsyncClient) -> None:
    headers_admin = {"X-Admin-Secret": "super-secret-admin"}
    tok = (
        await client.post(
            "/admin/api/tokens",
            headers=headers_admin,
            json={"name": "多媒体测试"},
        )
    ).json()["raw_token"]
    user_headers = {"Authorization": f"Bearer {tok}"}

    # Upload PDF
    r_up = await client.post(
        "/v1/files",
        headers=user_headers,
        files={"file": ("doc.pdf", b"%PDF-1.4 mock content", "application/pdf")},
    )
    assert r_up.status_code == 200
    assert r_up.json()["file_uri"].startswith("https://")

    # Oversized upload (> 1MB limit in test fixture) -> 413
    r_big = await client.post(
        "/v1/files",
        headers=user_headers,
        files={"file": ("big.bin", b"0" * (1024 * 1024 + 10), "application/octet-stream")},
    )
    assert r_big.status_code == 413

    # Transcribe audio
    r_stt = await client.post(
        "/v1/audio/transcribe",
        headers=user_headers,
        files={"file": ("voice.m4a", b"fake-audio-bytes", "audio/mp4")},
    )
    assert r_stt.status_code == 200
    assert "航班" in r_stt.json()["text"]

    # Backend TTS
    r_tts = await client.post(
        "/v1/audio/tts",
        headers=user_headers,
        json={"text": "你好世界"},
    )
    assert r_tts.status_code == 200
    assert r_tts.headers["content-type"].startswith("audio/wav")
    assert r_tts.content[:4] == b"RIFF"

    # Admin APK upload & release publish & download
    r_apk_up = await client.post(
        "/admin/api/releases/upload",
        headers=headers_admin,
        files={"file": ("gemini-direct-1.0.1.apk", b"PK\x03\x04mockapk", "application/vnd.android.package-archive")},
    )
    assert r_apk_up.status_code == 200
    apk_info = r_apk_up.json()

    r_rel = await client.post(
        "/admin/api/releases",
        headers=headers_admin,
        json={
            "version_code": 2,
            "version_name": "1.0.1",
            "changelog": "新增语音转写",
            "apk_url": apk_info["apk_url"],
            "sha256": apk_info["sha256"],
        },
    )
    assert r_rel.status_code == 201

    # Verify bootstrap sees latest release and APK downloads cleanly
    boot = (await client.get("/v1/bootstrap", headers=user_headers)).json()
    assert boot["latest_release"]["version_code"] == 2

    r_dl = await client.get(apk_info["apk_url"])
    assert r_dl.status_code == 200
    assert r_dl.content.startswith(b"PK\x03\x04")

    # Path traversal blocked
    r_bad = await client.get("/v1/updates/..secret.apk")
    assert r_bad.status_code == 400
