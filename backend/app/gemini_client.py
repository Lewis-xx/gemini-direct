from __future__ import annotations

import base64
import io
import json
import os
import re
import tempfile
import uuid
import wave
from collections.abc import AsyncIterator
from datetime import datetime, timedelta, timezone
from typing import Any

import httpx
from google import genai
from google.genai import types

from .config import Settings
from .db import Database
from .schemas import ChatStreamRequest

OPENROUTER_API_BASE = "https://openrouter.ai/api/v1"


def pcm_to_wav_bytes(
    pcm_data: bytes,
    sample_rate: int = 24000,
    channels: int = 1,
    sample_width: int = 2,
) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(channels)
        wf.setsampwidth(sample_width)
        wf.setframerate(sample_rate)
        wf.writeframes(pcm_data)
    return buf.getvalue()


def _audio_format_from_mime(mime: str) -> str:
    m = (mime or "").lower()
    if "wav" in m:
        return "wav"
    if "mp3" in m or "mpeg" in m:
        return "mp3"
    if "ogg" in m:
        return "ogg"
    if "flac" in m:
        return "flac"
    if "aac" in m:
        return "aac"
    return "m4a"


def _to_openrouter_model(model_id: str) -> str:
    clean = model_id.strip()
    return clean if "/" in clean else f"google/{clean}"


def _parse_upstream_err(body_text: str, status: int) -> str:
    try:
        parsed = json.loads(body_text)
        err = parsed.get("error")
        if isinstance(err, dict) and err.get("message"):
            return str(err["message"])
        if isinstance(err, str):
            return err
    except Exception:  # noqa: BLE001
        pass
    return (body_text or f"HTTP {status}")[:320]


class GeminiGateway:
    def __init__(self, settings: Settings, db: Database | None = None) -> None:
        self.settings = settings
        self.db = db
        self._client: genai.Client | None = None

    def _get_client(self) -> genai.Client:
        if self._client is not None:
            return self._client

        if self.settings.use_vertex_ai:
            if not self.settings.vertex_project:
                raise RuntimeError("VERTEX_PROJECT 未配置，无法初始化 Vertex AI 客户端。")
            self._client = genai.Client(
                vertexai=True,
                project=self.settings.vertex_project,
                location=self.settings.vertex_location,
            )
        else:
            if not self.settings.gemini_api_key:
                raise RuntimeError("GEMINI_API_KEY 未配置，请在环境变量中填写 Google AI Studio API Key。")
            self._client = genai.Client(api_key=self.settings.gemini_api_key)
        return self._client

    # ---------- OpenRouter Mode ----------

    async def _build_openrouter_payload(
        self,
        req: ChatStreamRequest,
        model_meta: dict[str, Any] | None,
    ) -> dict[str, Any]:
        messages: list[dict[str, Any]] = []
        if req.system_instruction:
            messages.append({"role": "system", "content": req.system_instruction})

        for msg in req.messages:
            role = "assistant" if msg.role == "model" else "user"
            if not msg.attachments:
                if msg.text:
                    messages.append({"role": role, "content": msg.text})
                continue

            parts: list[dict[str, Any]] = []
            for att in msg.attachments:
                mime = (att.mime_type or "application/octet-stream").lower()
                b64 = att.data_base64
                disp = att.display_name or "attachment"
                if not b64 and att.file_uri and att.file_uri.startswith("orfile://") and self.db:
                    row = await self.db.get_temp_file(att.file_uri[len("orfile://") :])
                    if row:
                        b64 = row["data_base64"]
                        mime = (row["mime_type"] or mime).lower()
                        disp = row["display_name"] or disp
                if not b64:
                    continue

                if mime.startswith("image/"):
                    parts.append({"type": "image_url", "image_url": {"url": f"data:{mime};base64,{b64}"}})
                elif mime.startswith("audio/"):
                    parts.append(
                        {
                            "type": "input_audio",
                            "input_audio": {"data": b64, "format": _audio_format_from_mime(mime)},
                        }
                    )
                elif mime == "application/pdf":
                    parts.append(
                        {
                            "type": "file",
                            "file": {"filename": disp, "file_data": f"data:application/pdf;base64,{b64}"},
                        }
                    )
                elif mime.startswith("text/") or mime == "application/json":
                    decoded = base64.b64decode(b64).decode("utf-8", errors="replace")
                    parts.append({"type": "text", "text": f"【附件：{disp}】\n{decoded}\n【附件结束】"})
                else:
                    parts.append(
                        {
                            "type": "file",
                            "file": {"filename": disp, "file_data": f"data:{mime};base64,{b64}"},
                        }
                    )

            if msg.text:
                parts.append({"type": "text", "text": msg.text})
            if parts:
                messages.append({"role": role, "content": parts})

        supports_search = bool(model_meta.get("supports_search", True)) if model_meta else True
        supports_image_gen = bool(model_meta.get("supports_image_gen", False)) if model_meta else False
        want_image = req.enable_image_gen or supports_image_gen

        payload: dict[str, Any] = {
            "model": _to_openrouter_model(req.model),
            "messages": messages,
            "stream": True,
            "stream_options": {"include_usage": True},
        }
        if req.temperature is not None:
            payload["temperature"] = req.temperature
        # Cap default max_tokens to 8192 so small OpenRouter balances ($5) don't fail upfront cost reservation
        payload["max_tokens"] = req.max_output_tokens if req.max_output_tokens is not None else 8192
        if want_image:
            payload["modalities"] = ["image", "text"]
        if req.enable_search and supports_search and not want_image:
            payload["plugins"] = [{"id": "web", "max_results": 5}]
        return payload

    async def _stream_chat_openrouter(
        self,
        req: ChatStreamRequest,
        model_meta: dict[str, Any] | None,
    ) -> AsyncIterator[dict[str, Any]]:
        api_key = self.settings.effective_openrouter_key
        if not api_key:
            raise RuntimeError("未配置 OPENROUTER_API_KEY。")

        payload = await self._build_openrouter_payload(req, model_meta)
        headers = {
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
            "HTTP-Referer": "https://api.262821.xyz",
            "X-Title": "Gemini Direct",
        }

        input_tokens = 0
        output_tokens = 0
        images_generated = 0
        finish_reason = "STOP"
        sources: list[dict[str, str]] = []
        seen_urls: set[str] = set()

        async with httpx.AsyncClient(timeout=httpx.Timeout(connect=15.0, read=None, write=60.0, pool=30.0)) as client:
            async with client.stream(
                "POST",
                f"{OPENROUTER_API_BASE}/chat/completions",
                headers=headers,
                json=payload,
            ) as resp:
                if resp.status_code >= 400:
                    body = (await resp.aread()).decode("utf-8", errors="replace")
                    raise RuntimeError(_parse_upstream_err(body, resp.status_code))

                async for line in resp.aiter_lines():
                    if not line or not line.startswith("data:"):
                        continue
                    raw = line[5:].strip()
                    if not raw or raw == "[DONE]":
                        continue
                    try:
                        chunk = json.loads(raw)
                    except json.JSONDecodeError:
                        continue

                    if chunk.get("error"):
                        err = chunk["error"]
                        raise RuntimeError(err.get("message") if isinstance(err, dict) else str(err))

                    usage = chunk.get("usage")
                    if isinstance(usage, dict):
                        input_tokens = int(usage.get("prompt_tokens", input_tokens) or input_tokens)
                        output_tokens = int(usage.get("completion_tokens", output_tokens) or output_tokens)

                    for choice in chunk.get("choices") or []:
                        if choice.get("finish_reason"):
                            finish_reason = str(choice["finish_reason"]).upper()
                        delta = choice.get("delta") or {}

                        reasoning = delta.get("reasoning")
                        if isinstance(reasoning, str) and reasoning:
                            yield {"event": "thinking", "data": {"delta": reasoning}}
                        elif isinstance(delta.get("reasoning_details"), list):
                            for rd in delta["reasoning_details"]:
                                if isinstance(rd, dict) and isinstance(rd.get("text"), str) and rd["text"]:
                                    yield {"event": "thinking", "data": {"delta": rd["text"]}}

                        content = delta.get("content")
                        if isinstance(content, str) and content:
                            yield {"event": "delta", "data": {"delta": content}}

                        for img in delta.get("images") or []:
                            url_str = ""
                            if isinstance(img, dict):
                                url_str = (img.get("image_url") or {}).get("url") or img.get("url") or ""
                            m = re.match(r"^data:([^;]+);base64,(.+)$", url_str, re.DOTALL)
                            if m:
                                images_generated += 1
                                yield {
                                    "event": "image",
                                    "data": {"mime_type": m.group(1), "base64": m.group(2)},
                                }

                        annotations = delta.get("annotations") or (choice.get("message") or {}).get("annotations") or []
                        for ann in annotations:
                            cit = ann.get("url_citation") if isinstance(ann, dict) else None
                            if isinstance(cit, dict) and cit.get("url") and cit["url"] not in seen_urls:
                                seen_urls.add(cit["url"])
                                sources.append({"title": cit.get("title") or cit["url"], "url": cit["url"]})

        if sources:
            yield {"event": "grounding", "data": {"queries": [], "sources": sources}}
        yield {
            "event": "usage",
            "data": {
                "input_tokens": input_tokens,
                "output_tokens": output_tokens,
                "images_generated": images_generated,
            },
        }
        yield {"event": "done", "data": {"finish_reason": finish_reason}}

    # ---------- Google AI Studio / Vertex AI Mode ----------

    def _build_contents(self, req: ChatStreamRequest) -> list[types.Content]:
        contents: list[types.Content] = []
        for msg in req.messages:
            parts: list[types.Part] = []
            for att in msg.attachments:
                if att.file_uri and not att.file_uri.startswith("orfile://"):
                    parts.append(types.Part.from_uri(file_uri=att.file_uri, mime_type=att.mime_type))
                elif att.data_base64:
                    raw = base64.b64decode(att.data_base64)
                    parts.append(types.Part.from_bytes(data=raw, mime_type=att.mime_type))
            if msg.text:
                parts.append(types.Part.from_text(text=msg.text))
            if parts:
                contents.append(types.Content(role=msg.role, parts=parts))
        return contents

    def _build_generate_config(
        self,
        req: ChatStreamRequest,
        model_meta: dict[str, Any] | None,
    ) -> types.GenerateContentConfig:
        kwargs: dict[str, Any] = {}
        if req.system_instruction:
            kwargs["system_instruction"] = req.system_instruction
        if req.temperature is not None:
            kwargs["temperature"] = req.temperature
        if req.max_output_tokens is not None:
            kwargs["max_output_tokens"] = req.max_output_tokens

        supports_search = bool(model_meta.get("supports_search", True)) if model_meta else True
        supports_thinking = bool(model_meta.get("supports_thinking", False)) if model_meta else False
        supports_image_gen = bool(model_meta.get("supports_image_gen", False)) if model_meta else False

        want_image = req.enable_image_gen or supports_image_gen
        if want_image:
            kwargs["response_modalities"] = ["TEXT", "IMAGE"]
        if req.enable_search and supports_search and not want_image:
            kwargs["tools"] = [types.Tool(google_search=types.GoogleSearch())]
        if req.include_thoughts and supports_thinking and not want_image:
            kwargs["thinking_config"] = types.ThinkingConfig(include_thoughts=True)
        return types.GenerateContentConfig(**kwargs)

    @staticmethod
    def _extract_grounding(candidate: Any) -> dict[str, Any] | None:
        meta = getattr(candidate, "grounding_metadata", None)
        if not meta:
            return None
        queries = list(getattr(meta, "web_search_queries", None) or [])
        sources: list[dict[str, str]] = []
        seen_urls: set[str] = set()
        for chunk in getattr(meta, "grounding_chunks", None) or []:
            web = getattr(chunk, "web", None)
            if not web:
                continue
            url = getattr(web, "uri", None) or ""
            title = getattr(web, "title", None) or url
            if url and url not in seen_urls:
                seen_urls.add(url)
                sources.append({"title": title, "url": url})
        if not queries and not sources:
            return None
        return {"queries": queries, "sources": sources}

    async def stream_chat(
        self,
        req: ChatStreamRequest,
        model_meta: dict[str, Any] | None = None,
    ) -> AsyncIterator[dict[str, Any]]:
        if self.settings.is_openrouter_mode:
            async for item in self._stream_chat_openrouter(req, model_meta):
                yield item
            return

        client = self._get_client()
        contents = self._build_contents(req)
        config = self._build_generate_config(req, model_meta)

        input_tokens = 0
        output_tokens = 0
        images_generated = 0
        finish_reason = "STOP"
        emitted_grounding: dict[str, Any] | None = None

        model_clean = req.model.removeprefix("google/")
        stream = await client.aio.models.generate_content_stream(
            model=model_clean,
            contents=contents,
            config=config,
        )

        async for chunk in stream:
            usage = getattr(chunk, "usage_metadata", None)
            if usage:
                prompt_cnt = getattr(usage, "prompt_token_count", None)
                cand_cnt = getattr(usage, "candidates_token_count", None)
                thought_cnt = getattr(usage, "thoughts_token_count", None)
                if prompt_cnt is not None:
                    input_tokens = int(prompt_cnt)
                if cand_cnt is not None:
                    output_tokens = int(cand_cnt) + int(thought_cnt or 0)

            for cand in getattr(chunk, "candidates", None) or []:
                reason = getattr(cand, "finish_reason", None)
                if reason:
                    finish_reason = str(reason)
                grounding = self._extract_grounding(cand)
                if grounding:
                    emitted_grounding = grounding
                content = getattr(cand, "content", None)
                for part in getattr(content, "parts", None) or []:
                    inline_data = getattr(part, "inline_data", None)
                    if inline_data and getattr(inline_data, "data", None):
                        raw_bytes = inline_data.data
                        b64 = base64.b64encode(raw_bytes).decode("ascii") if isinstance(raw_bytes, bytes) else str(raw_bytes)
                        mime = getattr(inline_data, "mime_type", None) or "image/png"
                        images_generated += 1
                        yield {"event": "image", "data": {"mime_type": mime, "base64": b64}}
                        continue
                    text = getattr(part, "text", None)
                    if text:
                        is_thought = bool(getattr(part, "thought", False))
                        yield {"event": "thinking" if is_thought else "delta", "data": {"delta": text}}

        if emitted_grounding:
            yield {"event": "grounding", "data": emitted_grounding}
        yield {
            "event": "usage",
            "data": {
                "input_tokens": input_tokens,
                "output_tokens": output_tokens,
                "images_generated": images_generated,
            },
        }
        yield {"event": "done", "data": {"finish_reason": finish_reason}}

    async def upload_file(
        self,
        *,
        file_bytes: bytes,
        mime_type: str,
        display_name: str,
    ) -> dict[str, Any]:
        if self.settings.is_openrouter_mode:
            if not self.db:
                raise RuntimeError("数据库未初始化，无法暂存多模态文件。")
            file_id = str(uuid.uuid4())
            b64 = base64.b64encode(file_bytes).decode("ascii")
            await self.db.save_temp_file(
                file_id=file_id,
                mime_type=mime_type,
                display_name=display_name,
                data_base64=b64,
            )
            return {
                "file_uri": f"orfile://{file_id}",
                "name": f"temp_files/{file_id}",
                "mime_type": mime_type,
                "display_name": display_name,
                "expires_at": (datetime.now(timezone.utc) + timedelta(hours=24)).isoformat(),
            }

        client = self._get_client()
        suffix = os.path.splitext(display_name)[1] or ".bin"
        tmp_path: str | None = None
        try:
            with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
                tmp.write(file_bytes)
                tmp_path = tmp.name
            uploaded = await client.aio.files.upload(
                file=tmp_path,
                config=types.UploadFileConfig(mime_type=mime_type, display_name=display_name),
            )
            expires_at = getattr(uploaded, "expiration_time", None)
            exp_str = (
                expires_at.isoformat()
                if isinstance(expires_at, datetime)
                else str(expires_at) if expires_at else (datetime.now(timezone.utc) + timedelta(hours=47)).isoformat()
            )
            return {
                "file_uri": str(uploaded.uri),
                "name": str(uploaded.name),
                "mime_type": str(uploaded.mime_type or mime_type),
                "display_name": display_name,
                "expires_at": exp_str,
            }
        finally:
            if tmp_path and os.path.exists(tmp_path):
                try:
                    os.remove(tmp_path)
                except OSError:
                    pass

    async def transcribe_audio(
        self,
        *,
        audio_bytes: bytes,
        mime_type: str,
        model: str,
    ) -> tuple[str, int, int]:
        prompt = (
            "请准确转写这段语音为纯文本，保留自然标点，中英混说按原语言输出，"
            "不要添加任何解释、引号或前缀。如果录音为空白或听不清，只返回空字符串。"
        )
        if self.settings.is_openrouter_mode:
            b64 = base64.b64encode(audio_bytes).decode("ascii")
            headers = {
                "Authorization": f"Bearer {self.settings.effective_openrouter_key}",
                "Content-Type": "application/json",
                "HTTP-Referer": "https://api.262821.xyz",
                "X-Title": "Gemini Direct",
            }
            payload = {
                "model": _to_openrouter_model(model or "google/gemini-3.8-flash"),
                "messages": [
                    {
                        "role": "user",
                        "content": [
                            {"type": "input_audio", "input_audio": {"data": b64, "format": _audio_format_from_mime(mime_type)}},
                            {"type": "text", "text": prompt},
                        ],
                    }
                ],
            }
            async with httpx.AsyncClient(timeout=60.0) as client:
                resp = await client.post(f"{OPENROUTER_API_BASE}/chat/completions", headers=headers, json=payload)
                if resp.status_code >= 400:
                    raise RuntimeError(_parse_upstream_err(resp.text, resp.status_code))
                data = resp.json()
            text = str(((data.get("choices") or [{}])[0].get("message") or {}).get("content") or "").strip()
            usage = data.get("usage") or {}
            return text, int(usage.get("prompt_tokens", 0) or 0), int(usage.get("completion_tokens", 0) or 0)

        client = self._get_client()
        response = await client.aio.models.generate_content(
            model=model.removeprefix("google/"),
            contents=[
                types.Part.from_bytes(data=audio_bytes, mime_type=mime_type),
                types.Part.from_text(text=prompt),
            ],
        )
        text = (getattr(response, "text", None) or "").strip()
        usage = getattr(response, "usage_metadata", None)
        in_tok = int(getattr(usage, "prompt_token_count", 0) or 0) if usage else 0
        out_tok = int(getattr(usage, "candidates_token_count", 0) or 0) if usage else 0
        return text, in_tok, out_tok

    async def synthesize_tts(
        self,
        *,
        text: str,
        voice_name: str,
        model: str,
    ) -> tuple[bytes, str, int, int]:
        if self.settings.is_openrouter_mode:
            raise RuntimeError("OpenRouter 模式下请在设置中使用手机自带系统 TTS 朗读。")

        client = self._get_client()
        response = await client.aio.models.generate_content(
            model=model,
            contents=f"请用自然、清晰的语音朗读以下内容，不要增删文字：\n{text}",
            config=types.GenerateContentConfig(
                response_modalities=["AUDIO"],
                speech_config=types.SpeechConfig(
                    voice_config=types.VoiceConfig(
                        prebuilt_voice_config=types.PrebuiltVoiceConfig(voice_name=voice_name)
                    )
                ),
            ),
        )
        usage = getattr(response, "usage_metadata", None)
        in_tok = int(getattr(usage, "prompt_token_count", 0) or 0) if usage else 0
        out_tok = int(getattr(usage, "candidates_token_count", 0) or 0) if usage else 0

        for cand in getattr(response, "candidates", None) or []:
            content = getattr(cand, "content", None)
            for part in getattr(content, "parts", None) or []:
                inline = getattr(part, "inline_data", None)
                if inline and getattr(inline, "data", None):
                    raw = inline.data if isinstance(inline.data, bytes) else base64.b64decode(inline.data)
                    mime = getattr(inline, "mime_type", None) or "audio/pcm"
                    if "pcm" in mime.lower() or "L16" in mime:
                        return pcm_to_wav_bytes(raw), "audio/wav", in_tok, out_tok
                    return raw, mime, in_tok, out_tok
        raise RuntimeError("上游模型未返回音频数据。")
