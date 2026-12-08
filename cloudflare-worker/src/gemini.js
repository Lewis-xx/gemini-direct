const GEMINI_API_BASE = "https://generativelanguage.googleapis.com";
const OPENROUTER_API_BASE = "https://openrouter.ai/api/v1";

export function isOpenRouterMode(env) {
  if ((env.OPENROUTER_API_KEY || "").trim()) return true;
  if ((env.GEMINI_API_KEY || "").trim().startsWith("sk-or-")) return true;
  return false;
}

function getOpenRouterKey(env) {
  const key = (env.OPENROUTER_API_KEY || env.GEMINI_API_KEY || "").trim();
  if (!key) {
    throw new Error("未配置 OpenRouter API Key（请在 Cloudflare Worker 机密变量中填入 OPENROUTER_API_KEY 或 GEMINI_API_KEY）。");
  }
  return key;
}

function toOpenRouterModelId(modelId) {
  const clean = String(modelId || "").trim();
  if (clean.includes("/")) return clean;
  return `google/${clean}`;
}

export function bytesToBase64(uint8) {
  let binary = "";
  const chunkSize = 0x8000;
  for (let i = 0; i < uint8.length; i += chunkSize) {
    const slice = uint8.subarray(i, i + chunkSize);
    binary += String.fromCharCode.apply(null, slice);
  }
  return btoa(binary);
}

export function base64ToBytes(b64) {
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

export function pcmToWav(pcmBytes, sampleRate = 24000, channels = 1, bitsPerSample = 16) {
  const byteRate = (sampleRate * channels * bitsPerSample) / 8;
  const blockAlign = (channels * bitsPerSample) / 8;
  const wav = new ArrayBuffer(44 + pcmBytes.byteLength);
  const view = new DataView(wav);
  const w = (o, s) => {
    for (let i = 0; i < s.length; i++) view.setUint8(o + i, s.charCodeAt(i));
  };
  w(0, "RIFF");
  view.setUint32(4, 36 + pcmBytes.byteLength, true);
  w(8, "WAVE");
  w(12, "fmt ");
  view.setUint32(16, 16, true);
  view.setUint16(20, 1, true);
  view.setUint16(22, channels, true);
  view.setUint32(24, sampleRate, true);
  view.setUint32(28, byteRate, true);
  view.setUint16(32, blockAlign, true);
  view.setUint16(34, bitsPerSample, true);
  w(36, "data");
  view.setUint32(40, pcmBytes.byteLength, true);
  new Uint8Array(wav, 44).set(pcmBytes);
  return new Uint8Array(wav);
}

function requireGeminiKey(env) {
  const key = (env.GEMINI_API_KEY || "").trim();
  if (!key) {
    throw new Error("GEMINI_API_KEY 未配置，请在 Cloudflare Worker 环境变量中设置。");
  }
  return key;
}

function parseUpstreamError(bodyText, status) {
  try {
    const parsed = JSON.parse(bodyText);
    if (parsed?.error?.message) return parsed.error.message;
    if (typeof parsed?.error === "string") return parsed.error;
  } catch {
    // ignore
  }
  return (bodyText || `HTTP ${status}`).slice(0, 320);
}

function formatSse(event, data) {
  return `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`;
}

function audioFormatFromMime(mime) {
  const m = String(mime || "").toLowerCase();
  if (m.includes("wav")) return "wav";
  if (m.includes("mp3") || m.includes("mpeg")) return "mp3";
  if (m.includes("ogg")) return "ogg";
  if (m.includes("flac")) return "flac";
  if (m.includes("aac")) return "aac";
  return "m4a";
}

function decodeBase64Utf8(b64) {
  try {
    return new TextDecoder("utf-8", { fatal: false }).decode(base64ToBytes(b64));
  } catch {
    return "";
  }
}

async function resolveAttachmentData(att, db) {
  if (att.data_base64) {
    return {
      mimeType: att.mime_type || "application/octet-stream",
      base64: att.data_base64,
      displayName: att.display_name || "attachment",
    };
  }
  if (att.file_uri && att.file_uri.startsWith("orfile://") && db) {
    const fileId = att.file_uri.slice("orfile://".length);
    const row = await db
      .prepare(`SELECT mime_type, display_name, data_base64 FROM temp_files WHERE id = ?`)
      .bind(fileId)
      .first();
    if (row) {
      return {
        mimeType: row.mime_type || att.mime_type || "application/octet-stream",
        base64: row.data_base64,
        displayName: row.display_name || att.display_name || "attachment",
      };
    }
  }
  return null;
}

async function buildOpenRouterPayload(req, modelMeta, db) {
  const messages = [];
  if (req.system_instruction) {
    messages.push({ role: "system", content: req.system_instruction });
  }

  for (const msg of req.messages || []) {
    const role = msg.role === "model" ? "assistant" : "user";
    const atts = msg.attachments || [];
    if (atts.length === 0) {
      if (msg.text) messages.push({ role, content: msg.text });
      continue;
    }

    const parts = [];
    for (const att of atts) {
      const resolved = await resolveAttachmentData(att, db);
      if (!resolved) continue;
      const mime = String(resolved.mimeType).toLowerCase();
      if (mime.startsWith("image/")) {
        parts.push({
          type: "image_url",
          image_url: { url: `data:${mime};base64,${resolved.base64}` },
        });
      } else if (mime.startsWith("audio/")) {
        parts.push({
          type: "input_audio",
          input_audio: {
            data: resolved.base64,
            format: audioFormatFromMime(mime),
          },
        });
      } else if (mime === "application/pdf") {
        parts.push({
          type: "file",
          file: {
            filename: resolved.displayName || "document.pdf",
            file_data: `data:application/pdf;base64,${resolved.base64}`,
          },
        });
      } else if (mime.startsWith("text/") || mime === "application/json") {
        const textBody = decodeBase64Utf8(resolved.base64);
        parts.push({
          type: "text",
          text: `【附件：${resolved.displayName}】\n${textBody}\n【附件结束】`,
        });
      } else {
        parts.push({
          type: "file",
          file: {
            filename: resolved.displayName || "file.bin",
            file_data: `data:${mime};base64,${resolved.base64}`,
          },
        });
      }
    }
    if (msg.text) {
      parts.push({ type: "text", text: msg.text });
    }
    if (parts.length > 0) {
      messages.push({ role, content: parts });
    }
  }

  const supportsSearch = modelMeta ? Boolean(modelMeta.supports_search ?? true) : true;
  const supportsImageGen = modelMeta ? Boolean(modelMeta.supports_image_gen ?? false) : false;
  const wantImage = Boolean(req.enable_image_gen) || supportsImageGen;

  const body = {
    model: toOpenRouterModelId(req.model),
    messages,
    stream: true,
    stream_options: { include_usage: true },
  };
  if (typeof req.temperature === "number") body.temperature = req.temperature;
  if (typeof req.max_output_tokens === "number") body.max_tokens = req.max_output_tokens;
  if (wantImage) body.modalities = ["image", "text"];
  if (req.enable_search && supportsSearch && !wantImage) {
    body.plugins = [{ id: "web", max_results: 5 }];
  }
  return body;
}

async function createOpenRouterChatSseResponse({
  env,
  reqBody,
  modelMeta,
  ctx,
  corsHeaders,
  onComplete,
}) {
  const apiKey = getOpenRouterKey(env);
  const startMs = Date.now();
  const payload = await buildOpenRouterPayload(reqBody, modelMeta, env.DB);

  const upstream = await fetch(`${OPENROUTER_API_BASE}/chat/completions`, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${apiKey}`,
      "Content-Type": "application/json",
      "HTTP-Referer": "https://api.262821.xyz",
      "X-Title": "Gemini Direct",
    },
    body: JSON.stringify(payload),
  });

  if (!upstream.ok || !upstream.body) {
    const errText = await upstream.text().catch(() => "");
    const message = parseUpstreamError(errText, upstream.status);
    ctx.waitUntil(
      onComplete({
        inputTokens: 0,
        outputTokens: 0,
        imageCount: 0,
        latencyMs: Date.now() - startMs,
        status: "error",
        errorMessage: message,
      })
    );
    return new Response(JSON.stringify({ detail: `OpenRouter 上游调用失败：${message}` }), {
      status: upstream.status >= 400 && upstream.status < 600 ? upstream.status : 502,
      headers: { "Content-Type": "application/json; charset=utf-8", ...corsHeaders },
    });
  }

  const encoder = new TextEncoder();
  const decoder = new TextDecoder();
  const { readable, writable } = new TransformStream();
  const writer = writable.getWriter();
  const pingIntervalMs = Math.max(5, Number(env.SSE_PING_INTERVAL_SEC || 15)) * 1000;

  const pump = (async () => {
    let inputTokens = 0;
    let outputTokens = 0;
    let imageCount = 0;
    let finishReason = "STOP";
    const sources = [];
    const seenUrls = new Set();
    let statusLabel = "ok";
    let errorMsg = null;

    const pingTimer = setInterval(() => {
      writer.write(encoder.encode(": ping\n\n")).catch(() => {});
    }, pingIntervalMs);

    try {
      const reader = upstream.body.getReader();
      let buffer = "";

      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });

        let nlIdx;
        while ((nlIdx = buffer.indexOf("\n")) !== -1) {
          const line = buffer.slice(0, nlIdx).trim();
          buffer = buffer.slice(nlIdx + 1);
          if (!line.startsWith("data:")) continue;
          const jsonStr = line.slice(5).trim();
          if (!jsonStr || jsonStr === "[DONE]") continue;

          let chunk;
          try {
            chunk = JSON.parse(jsonStr);
          } catch {
            continue;
          }

          if (chunk.error) {
            throw new Error(chunk.error.message || JSON.stringify(chunk.error));
          }

          if (chunk.usage) {
            inputTokens = Number(chunk.usage.prompt_tokens || inputTokens);
            outputTokens = Number(chunk.usage.completion_tokens || outputTokens);
          }

          for (const choice of chunk.choices || []) {
            if (choice.finish_reason) {
              finishReason = String(choice.finish_reason).toUpperCase();
            }
            const delta = choice.delta || {};

            // Thinking / reasoning text
            if (typeof delta.reasoning === "string" && delta.reasoning.length > 0) {
              await writer.write(
                encoder.encode(formatSse("thinking", { delta: delta.reasoning }))
              );
            } else if (Array.isArray(delta.reasoning_details)) {
              for (const rd of delta.reasoning_details) {
                if (typeof rd?.text === "string" && rd.text.length > 0) {
                  await writer.write(
                    encoder.encode(formatSse("thinking", { delta: rd.text }))
                  );
                }
              }
            }

            // Text delta
            if (typeof delta.content === "string" && delta.content.length > 0) {
              await writer.write(encoder.encode(formatSse("delta", { delta: delta.content })));
            }

            // Native generated images from Nano Banana / Gemini Image models
            if (Array.isArray(delta.images)) {
              for (const img of delta.images) {
                const dataUrl = img?.image_url?.url || img?.url || "";
                const m = dataUrl.match(/^data:([^;]+);base64,(.+)$/);
                if (m) {
                  imageCount += 1;
                  await writer.write(
                    encoder.encode(formatSse("image", { mime_type: m[1], base64: m[2] }))
                  );
                }
              }
            }

            // Web search citations
            const annotations = delta.annotations || choice.message?.annotations || [];
            if (Array.isArray(annotations)) {
              for (const ann of annotations) {
                const cit = ann?.url_citation;
                if (cit?.url && !seenUrls.has(cit.url)) {
                  seenUrls.add(cit.url);
                  sources.push({ title: cit.title || cit.url, url: cit.url });
                }
              }
            }
          }
        }
      }

      if (sources.length > 0) {
        await writer.write(encoder.encode(formatSse("grounding", { queries: [], sources })));
      }
      await writer.write(
        encoder.encode(
          formatSse("usage", {
            input_tokens: inputTokens,
            output_tokens: outputTokens,
            images_generated: imageCount,
          })
        )
      );
      await writer.write(encoder.encode(formatSse("done", { finish_reason: finishReason })));
    } catch (err) {
      statusLabel = "error";
      errorMsg = err?.message || String(err);
      await writer
        .write(encoder.encode(formatSse("error", { message: `流式转发异常：${errorMsg}` })))
        .catch(() => {});
    } finally {
      clearInterval(pingTimer);
      await writer.close().catch(() => {});
      await onComplete({
        inputTokens,
        outputTokens,
        imageCount,
        latencyMs: Date.now() - startMs,
        status: statusLabel,
        errorMessage: errorMsg,
      });
    }
  })();

  ctx.waitUntil(pump);
  return new Response(readable, {
    status: 200,
    headers: {
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-cache",
      Connection: "keep-alive",
      "X-Accel-Buffering": "no",
      ...corsHeaders,
    },
  });
}

// ---------- Direct Google AI Studio Implementation ----------

function buildGenerateBody(req, modelMeta) {
  const contents = [];
  for (const msg of req.messages || []) {
    const parts = [];
    for (const att of msg.attachments || []) {
      if (att.file_uri && !att.file_uri.startsWith("orfile://")) {
        parts.push({ fileData: { mimeType: att.mime_type, fileUri: att.file_uri } });
      } else if (att.data_base64) {
        parts.push({ inlineData: { mimeType: att.mime_type, data: att.data_base64 } });
      }
    }
    if (msg.text) parts.push({ text: msg.text });
    if (parts.length > 0) contents.push({ role: msg.role === "model" ? "model" : "user", parts });
  }

  const supportsSearch = modelMeta ? Boolean(modelMeta.supports_search ?? true) : true;
  const supportsThinking = modelMeta ? Boolean(modelMeta.supports_thinking ?? false) : false;
  const supportsImageGen = modelMeta ? Boolean(modelMeta.supports_image_gen ?? false) : false;
  const wantImage = Boolean(req.enable_image_gen) || supportsImageGen;

  const generationConfig = {};
  if (typeof req.temperature === "number") generationConfig.temperature = req.temperature;
  if (typeof req.max_output_tokens === "number") generationConfig.maxOutputTokens = req.max_output_tokens;
  if (wantImage) generationConfig.responseModalities = ["TEXT", "IMAGE"];
  if (req.include_thoughts !== false && supportsThinking && !wantImage) {
    generationConfig.thinkingConfig = { includeThoughts: true };
  }

  const body = { contents };
  if (req.system_instruction) body.systemInstruction = { parts: [{ text: req.system_instruction }] };
  if (Object.keys(generationConfig).length > 0) body.generationConfig = generationConfig;
  if (req.enable_search && supportsSearch && !wantImage) body.tools = [{ google_search: {} }];
  return body;
}

function extractGrounding(candidate) {
  const meta = candidate?.groundingMetadata;
  if (!meta) return null;
  const queries = Array.isArray(meta.webSearchQueries) ? meta.webSearchQueries : [];
  const sources = [];
  const seen = new Set();
  for (const chunk of meta.groundingChunks || []) {
    const web = chunk?.web;
    if (web?.uri && !seen.has(web.uri)) {
      seen.add(web.uri);
      sources.push({ title: web.title || web.uri, url: web.uri });
    }
  }
  return queries.length > 0 || sources.length > 0 ? { queries, sources } : null;
}

export async function createChatSseResponse(opts) {
  if (isOpenRouterMode(opts.env)) {
    return await createOpenRouterChatSseResponse(opts);
  }
  const { env, reqBody, modelMeta, ctx, corsHeaders, onComplete } = opts;
  const apiKey = requireGeminiKey(env);
  const startMs = Date.now();
  const payload = buildGenerateBody(reqBody, modelMeta);
  const modelClean = String(reqBody.model).replace(/^google\//, "");
  const url = `${GEMINI_API_BASE}/v1beta/models/${encodeURIComponent(modelClean)}:streamGenerateContent?alt=sse`;

  const upstream = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
    body: JSON.stringify(payload),
  });

  if (!upstream.ok || !upstream.body) {
    const errText = await upstream.text().catch(() => "");
    const message = parseUpstreamError(errText, upstream.status);
    ctx.waitUntil(
      onComplete({
        inputTokens: 0,
        outputTokens: 0,
        imageCount: 0,
        latencyMs: Date.now() - startMs,
        status: "error",
        errorMessage: message,
      })
    );
    return new Response(JSON.stringify({ detail: `上游模型调用失败：${message}` }), {
      status: upstream.status >= 400 && upstream.status < 600 ? upstream.status : 502,
      headers: { "Content-Type": "application/json; charset=utf-8", ...corsHeaders },
    });
  }

  const encoder = new TextEncoder();
  const decoder = new TextDecoder();
  const { readable, writable } = new TransformStream();
  const writer = writable.getWriter();
  const pingIntervalMs = Math.max(5, Number(env.SSE_PING_INTERVAL_SEC || 15)) * 1000;

  const pump = (async () => {
    let inputTokens = 0;
    let outputTokens = 0;
    let imageCount = 0;
    let finishReason = "STOP";
    let lastGrounding = null;
    let statusLabel = "ok";
    let errorMsg = null;

    const pingTimer = setInterval(() => {
      writer.write(encoder.encode(": ping\n\n")).catch(() => {});
    }, pingIntervalMs);

    try {
      const reader = upstream.body.getReader();
      let buffer = "";
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        let nlIdx;
        while ((nlIdx = buffer.indexOf("\n")) !== -1) {
          const line = buffer.slice(0, nlIdx).trim();
          buffer = buffer.slice(nlIdx + 1);
          if (!line.startsWith("data:")) continue;
          const jsonStr = line.slice(5).trim();
          if (!jsonStr || jsonStr === "[DONE]") continue;
          let chunk;
          try {
            chunk = JSON.parse(jsonStr);
          } catch {
            continue;
          }
          if (chunk.usageMetadata) {
            const u = chunk.usageMetadata;
            if (u.promptTokenCount != null) inputTokens = Number(u.promptTokenCount);
            if (u.candidatesTokenCount != null) {
              outputTokens = Number(u.candidatesTokenCount) + Number(u.thoughtsTokenCount || 0);
            }
          }
          for (const cand of chunk.candidates || []) {
            if (cand.finishReason) finishReason = String(cand.finishReason);
            const g = extractGrounding(cand);
            if (g) lastGrounding = g;
            for (const part of cand?.content?.parts || []) {
              if (part.inlineData?.data) {
                imageCount += 1;
                await writer.write(
                  encoder.encode(
                    formatSse("image", {
                      mime_type: part.inlineData.mimeType || "image/png",
                      base64: part.inlineData.data,
                    })
                  )
                );
              } else if (typeof part.text === "string" && part.text.length > 0) {
                await writer.write(
                  encoder.encode(formatSse(part.thought ? "thinking" : "delta", { delta: part.text }))
                );
              }
            }
          }
        }
      }
      if (lastGrounding) await writer.write(encoder.encode(formatSse("grounding", lastGrounding)));
      await writer.write(
        encoder.encode(
          formatSse("usage", {
            input_tokens: inputTokens,
            output_tokens: outputTokens,
            images_generated: imageCount,
          })
        )
      );
      await writer.write(encoder.encode(formatSse("done", { finish_reason: finishReason })));
    } catch (err) {
      statusLabel = "error";
      errorMsg = err?.message || String(err);
      await writer
        .write(encoder.encode(formatSse("error", { message: `流式转发异常：${errorMsg}` })))
        .catch(() => {});
    } finally {
      clearInterval(pingTimer);
      await writer.close().catch(() => {});
      await onComplete({
        inputTokens,
        outputTokens,
        imageCount,
        latencyMs: Date.now() - startMs,
        status: statusLabel,
        errorMessage: errorMsg,
      });
    }
  })();

  ctx.waitUntil(pump);
  return new Response(readable, {
    status: 200,
    headers: {
      "Content-Type": "text/event-stream; charset=utf-8",
      "Cache-Control": "no-cache",
      Connection: "keep-alive",
      "X-Accel-Buffering": "no",
      ...corsHeaders,
    },
  });
}

export async function uploadFileToGemini({ env, bytes, mimeType, displayName }) {
  if (isOpenRouterMode(env)) {
    // Store transiently in D1 temp_files (24h TTL) and return orfile:// URI for chat/stream
    const id = crypto.randomUUID();
    const b64 = bytesToBase64(bytes);
    const now = new Date().toISOString();
    const cutoff = new Date(Date.now() - 24 * 3600 * 1000).toISOString();
    await env.DB.batch([
      env.DB.prepare(`DELETE FROM temp_files WHERE created_at < ?`).bind(cutoff),
      env.DB.prepare(
        `INSERT INTO temp_files (id, mime_type, display_name, data_base64, created_at) VALUES (?, ?, ?, ?, ?)`
      ).bind(id, mimeType, displayName, b64, now),
    ]);
    return {
      file_uri: `orfile://${id}`,
      name: `temp_files/${id}`,
      mime_type: mimeType,
      display_name: displayName,
      expires_at: new Date(Date.now() + 24 * 3600 * 1000).toISOString(),
    };
  }

  const apiKey = requireGeminiKey(env);
  const initResp = await fetch(`${GEMINI_API_BASE}/upload/v1beta/files`, {
    method: "POST",
    headers: {
      "x-goog-api-key": apiKey,
      "X-Goog-Upload-Protocol": "resumable",
      "X-Goog-Upload-Command": "start",
      "X-Goog-Upload-Header-Content-Length": String(bytes.byteLength),
      "X-Goog-Upload-Header-Content-Type": mimeType,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ file: { display_name: displayName } }),
  });
  if (!initResp.ok) throw new Error(parseUpstreamError(await initResp.text(), initResp.status));
  const uploadUrl = initResp.headers.get("x-goog-upload-url");
  if (!uploadUrl) throw new Error("Google Files API 未返回上传地址。");

  const finalResp = await fetch(uploadUrl, {
    method: "POST",
    headers: {
      "Content-Length": String(bytes.byteLength),
      "X-Goog-Upload-Offset": "0",
      "X-Goog-Upload-Command": "upload, finalize",
    },
    body: bytes,
  });
  if (!finalResp.ok) throw new Error(parseUpstreamError(await finalResp.text(), finalResp.status));
  const data = await finalResp.json();
  const f = data.file || data;
  return {
    file_uri: String(f.uri || ""),
    name: String(f.name || ""),
    mime_type: String(f.mimeType || mimeType),
    display_name: displayName,
    expires_at: f.expirationTime || new Date(Date.now() + 47 * 3600 * 1000).toISOString(),
  };
}

export async function transcribeAudioWithGemini({ env, bytes, mimeType, model }) {
  const b64 = bytesToBase64(bytes);
  const prompt =
    "请准确转写这段语音为纯文本，保留自然标点，中英混说按原语言输出，" +
    "不要添加任何解释、引号或前缀。如果录音为空白或听不清，只返回空字符串。";

  if (isOpenRouterMode(env)) {
    const apiKey = getOpenRouterKey(env);
    const orModel = toOpenRouterModelId(model || "google/gemini-3.8-flash");
    const resp = await fetch(`${OPENROUTER_API_BASE}/chat/completions`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
        "HTTP-Referer": "https://api.262821.xyz",
        "X-Title": "Gemini Direct",
      },
      body: JSON.stringify({
        model: orModel,
        messages: [
          {
            role: "user",
            content: [
              { type: "input_audio", input_audio: { data: b64, format: audioFormatFromMime(mimeType) } },
              { type: "text", text: prompt },
            ],
          },
        ],
      }),
    });
    if (!resp.ok) throw new Error(parseUpstreamError(await resp.text(), resp.status));
    const data = await resp.json();
    const text = String(data?.choices?.[0]?.message?.content || "").trim();
    const u = data?.usage || {};
    return {
      text,
      inputTokens: Number(u.prompt_tokens || 0),
      outputTokens: Number(u.completion_tokens || 0),
    };
  }

  const apiKey = requireGeminiKey(env);
  const modelClean = String(model).replace(/^google\//, "");
  const resp = await fetch(
    `${GEMINI_API_BASE}/v1beta/models/${encodeURIComponent(modelClean)}:generateContent`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      body: JSON.stringify({
        contents: [
          {
            role: "user",
            parts: [{ inlineData: { mimeType, data: b64 } }, { text: prompt }],
          },
        ],
      }),
    }
  );
  if (!resp.ok) throw new Error(parseUpstreamError(await resp.text(), resp.status));
  const data = await resp.json();
  const parts = data?.candidates?.[0]?.content?.parts || [];
  const text = parts
    .filter((p) => typeof p.text === "string" && !p.thought)
    .map((p) => p.text)
    .join("")
    .trim();
  const u = data?.usageMetadata || {};
  return {
    text,
    inputTokens: Number(u.promptTokenCount || 0),
    outputTokens: Number(u.candidatesTokenCount || 0),
  };
}

export async function synthesizeTtsWithGemini({ env, text, voiceName, model }) {
  if (isOpenRouterMode(env)) {
    throw new Error("OpenRouter 模式下请使用手机系统 TTS 朗读（在设置 → 回复朗读引擎 中选「系统 TTS」）。");
  }
  const apiKey = requireGeminiKey(env);
  const resp = await fetch(
    `${GEMINI_API_BASE}/v1beta/models/${encodeURIComponent(model)}:generateContent`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": apiKey },
      body: JSON.stringify({
        contents: [
          { role: "user", parts: [{ text: `请用自然、清晰的语音朗读以下内容，不要增删文字：\n${text}` }] },
        ],
        generationConfig: {
          responseModalities: ["AUDIO"],
          speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName } } },
        },
      }),
    }
  );
  if (!resp.ok) throw new Error(parseUpstreamError(await resp.text(), resp.status));
  const data = await resp.json();
  const u = data?.usageMetadata || {};
  const inputTokens = Number(u.promptTokenCount || 0);
  const outputTokens = Number(u.candidatesTokenCount || 0);
  for (const cand of data?.candidates || []) {
    for (const part of cand?.content?.parts || []) {
      if (part.inlineData?.data) {
        const raw = base64ToBytes(part.inlineData.data);
        const mime = part.inlineData.mimeType || "audio/pcm";
        if (mime.toLowerCase().includes("pcm") || mime.includes("L16")) {
          return { audioBytes: pcmToWav(raw, 24000, 1, 16), mimeType: "audio/wav", inputTokens, outputTokens };
        }
        return { audioBytes: raw, mimeType: mime, inputTokens, outputTokens };
      }
    }
  }
  throw new Error("上游模型未返回音频数据。");
}
