from functools import lru_cache
from pathlib import Path
from typing import Any

from pydantic_settings import BaseSettings, SettingsConfigDict


DEFAULT_MODELS: list[dict[str, Any]] = [
    {
        "id": "google/gemini-4-neon",
        "display_name": "Gemini 4 Neon",
        "description": "默认推荐 · Gemini 4 强推理与编程/Agent 主力，接近旗舰水准",
        "supports_vision": True,
        "supports_audio": True,
        "supports_search": True,
        "supports_thinking": True,
        "supports_image_gen": False,
        "is_default": True,
    },
    {
        "id": "google/gemini-4-hydrogen",
        "display_name": "Gemini 4 Hydrogen",
        "description": "Gemini 4 极速高效均衡版，响应快、适合日常高频对话",
        "supports_vision": True,
        "supports_audio": True,
        "supports_search": True,
        "supports_thinking": True,
        "supports_image_gen": False,
        "is_default": False,
    },
    {
        "id": "google/gemini-4-carbon",
        "display_name": "Gemini 4 Carbon",
        "description": "Gemini 4 旗舰最强深度推理模型，适合复杂研究与难题",
        "supports_vision": True,
        "supports_audio": True,
        "supports_search": True,
        "supports_thinking": True,
        "supports_image_gen": False,
        "is_default": False,
    },
    {
        "id": "google/gemini-3.8-flash",
        "display_name": "Gemini 3.8 Flash",
        "description": "高性价比快速模型，支持多模态、音频与联网搜索",
        "supports_vision": True,
        "supports_audio": True,
        "supports_search": True,
        "supports_thinking": True,
        "supports_image_gen": False,
        "is_default": False,
    },
    {
        "id": "google/gemini-3.5-flash-lite",
        "display_name": "Gemini 3.5 Flash-Lite",
        "description": "超快极省额度 · 轻量翻译、润色与高频问答",
        "supports_vision": True,
        "supports_audio": True,
        "supports_search": True,
        "supports_thinking": False,
        "supports_image_gen": False,
        "is_default": False,
    },
    {
        "id": "google/gemini-nano-banana-2.1",
        "display_name": "Nano Banana 2.1 (生图)",
        "description": "Google 最新一代原生生图与多轮改图模型",
        "supports_vision": True,
        "supports_audio": False,
        "supports_search": False,
        "supports_thinking": False,
        "supports_image_gen": True,
        "is_default": False,
    },
    {
        "id": "google/gemma-4-31b-it:free",
        "display_name": "Gemma 4 31B (Google 免费)",
        "description": "Google 开源 Gemma 4 旗舰，免费可用、支持识图与中文",
        "supports_vision": True,
        "supports_audio": False,
        "supports_search": True,
        "supports_thinking": False,
        "supports_image_gen": False,
        "is_default": False,
    },
    {
        "id": "nvidia/nemotron-3.5-lightning:free",
        "display_name": "Nemotron 3.5 Lightning (免费极速)",
        "description": "免费高速模型，支持深度思考",
        "supports_vision": False,
        "supports_audio": False,
        "supports_search": True,
        "supports_thinking": True,
        "supports_image_gen": False,
        "is_default": False,
    },
]

DEFAULT_ENDPOINTS: list[dict[str, Any]] = []


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    # Upstream Keys: OpenRouter (preferred when OPENROUTER_API_KEY is set or GEMINI_API_KEY starts with sk-or-)
    openrouter_api_key: str = ""
    gemini_api_key: str = ""
    use_vertex_ai: bool = False
    vertex_project: str = ""
    vertex_location: str = "us-central1"

    # Optional comma-separated static tokens so free ephemeral containers never lose user tokens on restart
    # Format: "name1:gd_token1,name2:gd_token2" or just "gd_token1"
    static_tokens: str = ""

    # Admin & Security
    admin_secret: str = "change-me-admin-secret"
    cors_origins: str = "*"

    # Storage
    db_path: str = "./data/gemini_direct.db"
    updates_dir: str = "./data/updates"

    # Deployment & Quotas
    region_label: str = "us-oregon"
    public_base_url: str = ""
    default_rpm_limit: int = 30
    global_daily_token_cap: int = 10_000_000
    max_upload_mb: int = 25
    sse_ping_interval_sec: int = 15

    # Audio models
    default_transcribe_model: str = "google/gemini-3.8-flash"
    default_tts_model: str = "gemini-2.5-flash-preview-tts"
    default_tts_voice: str = "Kore"

    @property
    def is_openrouter_mode(self) -> bool:
        return bool(self.openrouter_api_key.strip()) or self.gemini_api_key.strip().startswith("sk-or-")

    @property
    def effective_openrouter_key(self) -> str:
        return (self.openrouter_api_key or self.gemini_api_key).strip()

    def ensure_dirs(self) -> None:
        Path(self.db_path).parent.mkdir(parents=True, exist_ok=True)
        Path(self.updates_dir).mkdir(parents=True, exist_ok=True)


@lru_cache
def get_settings() -> Settings:
    settings = Settings()
    settings.ensure_dirs()
    return settings
