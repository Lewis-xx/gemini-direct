from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field


class AttachmentPart(BaseModel):
    mime_type: str = Field(..., min_length=3, max_length=120)
    data_base64: str | None = None
    file_uri: str | None = None
    display_name: str | None = None


class ChatMessage(BaseModel):
    role: Literal["user", "model"]
    text: str = ""
    attachments: list[AttachmentPart] = Field(default_factory=list)


class ChatStreamRequest(BaseModel):
    model: str = Field(..., min_length=2, max_length=120)
    messages: list[ChatMessage] = Field(..., min_length=1)
    system_instruction: str | None = None
    temperature: float | None = Field(default=None, ge=0.0, le=2.0)
    max_output_tokens: int | None = Field(default=None, ge=64, le=65536)
    enable_search: bool = False
    enable_image_gen: bool = False
    include_thoughts: bool = True


class TtsRequest(BaseModel):
    text: str = Field(..., min_length=1, max_length=4000)
    voice_name: str | None = None


class TokenCreateRequest(BaseModel):
    name: str = Field(..., min_length=1, max_length=80)
    daily_token_limit: int = Field(default=200_000, ge=1_000)
    daily_image_limit: int = Field(default=20, ge=0)
    monthly_token_limit: int = Field(default=3_000_000, ge=1_000)
    rpm_limit: int = Field(default=30, ge=1, le=300)


class TokenUpdateRequest(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=80)
    is_active: bool | None = None
    daily_token_limit: int | None = Field(default=None, ge=1_000)
    daily_image_limit: int | None = Field(default=None, ge=0)
    monthly_token_limit: int | None = Field(default=None, ge=1_000)
    rpm_limit: int | None = Field(default=None, ge=1, le=300)


class ModelConfigItem(BaseModel):
    id: str = Field(..., min_length=2, max_length=120)
    display_name: str = Field(..., min_length=1, max_length=120)
    description: str = ""
    supports_vision: bool = True
    supports_audio: bool = True
    supports_search: bool = True
    supports_thinking: bool = False
    supports_image_gen: bool = False
    is_default: bool = False


class EndpointConfigItem(BaseModel):
    name: str = Field(..., min_length=1, max_length=80)
    base_url: str = Field(..., min_length=8, max_length=255)
    priority: int = Field(default=1, ge=1, le=100)


class SystemConfigUpdateRequest(BaseModel):
    models: list[ModelConfigItem] | None = None
    endpoints: list[EndpointConfigItem] | None = None
    global_daily_token_cap: int | None = Field(default=None, ge=10_000)
    transcribe_model: str | None = None
    tts_model: str | None = None
    tts_voice: str | None = None


class ReleaseCreateRequest(BaseModel):
    version_code: int = Field(..., ge=1)
    version_name: str = Field(..., min_length=1, max_length=40)
    changelog: str = ""
    apk_url: str = Field(..., min_length=1, max_length=500)
    sha256: str = ""
    force_update: bool = False


class AdminLoginRequest(BaseModel):
    secret: str = Field(..., min_length=1)


class QuotaSnapshot(BaseModel):
    user_name: str
    today_tokens: int
    daily_token_limit: int
    today_images: int
    daily_image_limit: int
    month_tokens: int
    monthly_token_limit: int


class BootstrapResponse(BaseModel):
    region: str
    quota: QuotaSnapshot
    models: list[dict[str, Any]]
    endpoints: list[dict[str, Any]]
    latest_release: dict[str, Any] | None = None
