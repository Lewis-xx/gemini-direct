from __future__ import annotations

from contextlib import asynccontextmanager
from typing import AsyncIterator

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from .auth import SlidingWindowRateLimiter
from .config import Settings, get_settings
from .db import Database
from .gemini_client import GeminiGateway
from .routers import admin, audio, bootstrap, chat, files


def create_app(
    settings: Settings | None = None,
    gateway: GeminiGateway | None = None,
) -> FastAPI:
    app_settings = settings or get_settings()
    app_settings.ensure_dirs()
    db = Database(app_settings.db_path)
    app_gateway = gateway or GeminiGateway(app_settings, db=db)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        await db.init(app_settings)
        yield

    app = FastAPI(
        title="Gemini Direct Relay Gateway",
        version="0.1.0",
        lifespan=lifespan,
    )

    app.state.settings = app_settings
    app.state.db = db
    app.state.gateway = app_gateway
    app.state.rate_limiter = SlidingWindowRateLimiter(window_sec=60.0)

    origins = [o.strip() for o in app_settings.cors_origins.split(",") if o.strip()]
    app.add_middleware(
        CORSMiddleware,
        allow_origins=origins or ["*"],
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    app.include_router(bootstrap.router)
    app.include_router(chat.router)
    app.include_router(files.router)
    app.include_router(audio.router)
    app.include_router(admin.router)

    @app.get("/")
    async def root() -> dict[str, str]:
        return {
            "service": "gemini-direct-gateway",
            "status": "running",
            "admin": "/admin",
            "health": "/v1/health",
        }

    return app


app = create_app()
