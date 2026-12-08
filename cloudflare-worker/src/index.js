import { ADMIN_HTML } from "./admin_html.js";
import {
  authenticateUser,
  checkQuotaAndRateLimit,
  generateAccessToken,
  makeAdminCookieValue,
  sha256BytesHex,
  sha256Hex,
  timingSafeEqual,
  verifyAdmin,
} from "./auth.js";
import {
  DEFAULT_MODELS,
  ensureDbReady,
  getAllConfig,
  getConfig,
  getLatestRelease,
  getOverviewStats,
  listReleases,
  listTokensWithUsage,
  logUsage,
  setConfig,
  utcNowIso,
} from "./db.js";
import {
  createChatSseResponse,
  isOpenRouterMode,
  synthesizeTtsWithGemini,
  transcribeAudioWithGemini,
  uploadFileToGemini,
} from "./gemini.js";

function buildCorsHeaders(request, env) {
  const origin = request.headers.get("Origin") || "*";
  const allowOrigin = env.CORS_ORIGINS && env.CORS_ORIGINS !== "*" ? env.CORS_ORIGINS : origin;
  return {
    "Access-Control-Allow-Origin": allowOrigin,
    "Access-Control-Allow-Methods": "GET, POST, PUT, PATCH, DELETE, OPTIONS",
    "Access-Control-Allow-Headers": "Authorization, Content-Type, X-Admin-Secret, X-Client-Version",
    "Access-Control-Allow-Credentials": "true",
  };
}

function jsonResp(data, status = 200, corsHeaders = {}, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...corsHeaders,
      ...extraHeaders,
    },
  });
}

function errResp(detail, status = 400, corsHeaders = {}) {
  return jsonResp({ detail }, status, corsHeaders);
}

export default {
  async fetch(request, env, ctx) {
    const corsHeaders = buildCorsHeaders(request, env);
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders });
    }

    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method;

    try {
      // Lightweight routes that don't require D1
      if (method === "GET" && path === "/") {
        return jsonResp(
          {
            service: "gemini-direct-gateway-cf",
            status: "running",
            admin: "/admin",
            health: "/v1/health",
          },
          200,
          corsHeaders
        );
      }

      if (method === "GET" && path === "/v1/health") {
        return jsonResp(
          {
            status: "ok",
            region: env.REGION_LABEL || "cloudflare-edge",
            ts: Math.floor(Date.now() / 1000),
          },
          200,
          corsHeaders
        );
      }

      if (method === "GET" && path === "/admin") {
        return new Response(ADMIN_HTML, {
          status: 200,
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      if (!env.DB) {
        return errResp(
          "D1 数据库未绑定：请在 Cloudflare Worker 设置中将 D1 数据库绑定为变量名 DB。",
          500,
          corsHeaders
        );
      }

      await ensureDbReady(env.DB, env);

      // ---------- User API (/v1/*) ----------
      if (method === "GET" && path === "/v1/bootstrap") {
        const auth = await authenticateUser(request, env);
        if (!auth.ok) return errResp(auth.message, auth.status, corsHeaders);

        const models = await getConfig(env.DB, "models", DEFAULT_MODELS);
        const endpoints = await getConfig(env.DB, "endpoints", []);
        const latestRelease = await getLatestRelease(env.DB);
        const c = auth.ctx;

        return jsonResp(
          {
            region: env.REGION_LABEL || "cloudflare-edge",
            quota: {
              user_name: c.name,
              today_tokens: c.todayTokens,
              daily_token_limit: c.dailyTokenLimit,
              today_images: c.todayImages,
              daily_image_limit: c.dailyImageLimit,
              month_tokens: c.monthTokens,
              monthly_token_limit: c.monthlyTokenLimit,
            },
            models,
            endpoints,
            latest_release: latestRelease,
          },
          200,
          corsHeaders
        );
      }

      if (method === "POST" && path === "/v1/chat/stream") {
        const auth = await authenticateUser(request, env);
        if (!auth.ok) return errResp(auth.message, auth.status, corsHeaders);

        const reqBody = await request.json().catch(() => null);
        if (!reqBody || !reqBody.model || !Array.isArray(reqBody.messages) || reqBody.messages.length === 0) {
          return errResp("请求格式错误：缺少 model 或 messages。", 400, corsHeaders);
        }

        const models = await getConfig(env.DB, "models", DEFAULT_MODELS);
        const modelMeta = (models || []).find((m) => m && m.id === reqBody.model);
        if (!modelMeta) {
          return errResp(
            `模型 ${reqBody.model} 未在服务端启用，请在 App 中刷新模型列表。`,
            400,
            corsHeaders
          );
        }

        const wantImage = Boolean(reqBody.enable_image_gen) || Boolean(modelMeta.supports_image_gen);
        const qCheck = await checkQuotaAndRateLimit(env, auth.ctx, {
          requireImageQuota: wantImage,
        });
        if (!qCheck.ok) return errResp(qCheck.message, qCheck.status, corsHeaders);

        return await createChatSseResponse({
          env,
          reqBody,
          modelMeta,
          ctx,
          corsHeaders,
          onComplete: async (stats) => {
            await logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model: reqBody.model,
              requestType: stats.imageCount > 0 ? "image" : "chat",
              inputTokens: stats.inputTokens,
              outputTokens: stats.outputTokens,
              imageCount: stats.imageCount,
              latencyMs: stats.latencyMs,
              status: stats.status,
              errorMessage: stats.errorMessage,
            });
          },
        });
      }

      if (method === "POST" && path === "/v1/files") {
        const auth = await authenticateUser(request, env);
        if (!auth.ok) return errResp(auth.message, auth.status, corsHeaders);
        const qCheck = await checkQuotaAndRateLimit(env, auth.ctx);
        if (!qCheck.ok) return errResp(qCheck.message, qCheck.status, corsHeaders);

        const form = await request.formData();
        const file = form.get("file");
        if (!file || typeof file === "string") {
          return errResp("缺少上传文件。", 400, corsHeaders);
        }

        const maxMb = Number(env.MAX_UPLOAD_MB || 20);
        if (file.size > maxMb * 1024 * 1024) {
          return errResp(`文件超过最大限制（${maxMb} MB）。`, 413, corsHeaders);
        }
        if (file.size === 0) {
          return errResp("上传文件内容为空。", 400, corsHeaders);
        }

        const startMs = Date.now();
        try {
          const bytes = new Uint8Array(await file.arrayBuffer());
          const result = await uploadFileToGemini({
            env,
            bytes,
            mimeType: file.type || "application/octet-stream",
            displayName: file.name || "attachment.bin",
          });
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model: "files-api",
              requestType: "file_upload",
              latencyMs: Date.now() - startMs,
              status: "ok",
            })
          );
          return jsonResp(result, 200, corsHeaders);
        } catch (err) {
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model: "files-api",
              requestType: "file_upload",
              latencyMs: Date.now() - startMs,
              status: "error",
              errorMessage: err?.message || String(err),
            })
          );
          return errResp(`文件上传至上游失败：${err?.message || err}`, 502, corsHeaders);
        }
      }

      if (method === "POST" && path === "/v1/audio/transcribe") {
        const auth = await authenticateUser(request, env);
        if (!auth.ok) return errResp(auth.message, auth.status, corsHeaders);
        const qCheck = await checkQuotaAndRateLimit(env, auth.ctx);
        if (!qCheck.ok) return errResp(qCheck.message, qCheck.status, corsHeaders);

        const form = await request.formData();
        const file = form.get("file");
        if (!file || typeof file === "string") {
          return errResp("缺少音频文件。", 400, corsHeaders);
        }
        if (file.size > 10 * 1024 * 1024) {
          return errResp("音频文件不能超过 10 MB。", 413, corsHeaders);
        }
        if (file.size === 0) {
          return errResp("音频内容为空。", 400, corsHeaders);
        }

        const model = String(
          await getConfig(env.DB, "transcribe_model", env.DEFAULT_TRANSCRIBE_MODEL || "gemini-2.5-flash")
        );
        const startMs = Date.now();
        try {
          const bytes = new Uint8Array(await file.arrayBuffer());
          const res = await transcribeAudioWithGemini({
            env,
            bytes,
            mimeType: file.type || "audio/mp4",
            model,
          });
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model,
              requestType: "transcribe",
              inputTokens: res.inputTokens,
              outputTokens: res.outputTokens,
              latencyMs: Date.now() - startMs,
              status: "ok",
            })
          );
          return jsonResp({ text: res.text, model }, 200, corsHeaders);
        } catch (err) {
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model,
              requestType: "transcribe",
              latencyMs: Date.now() - startMs,
              status: "error",
              errorMessage: err?.message || String(err),
            })
          );
          return errResp(`语音转写失败：${err?.message || err}`, 502, corsHeaders);
        }
      }

      if (method === "POST" && path === "/v1/audio/tts") {
        const auth = await authenticateUser(request, env);
        if (!auth.ok) return errResp(auth.message, auth.status, corsHeaders);
        const qCheck = await checkQuotaAndRateLimit(env, auth.ctx);
        if (!qCheck.ok) return errResp(qCheck.message, qCheck.status, corsHeaders);

        const body = await request.json().catch(() => null);
        if (!body || !body.text) {
          return errResp("缺少待朗读文本。", 400, corsHeaders);
        }

        const model = String(
          await getConfig(env.DB, "tts_model", env.DEFAULT_TTS_MODEL || "gemini-2.5-flash-preview-tts")
        );
        const voice = String(
          body.voice_name || (await getConfig(env.DB, "tts_voice", env.DEFAULT_TTS_VOICE || "Kore"))
        );
        const startMs = Date.now();
        try {
          const res = await synthesizeTtsWithGemini({
            env,
            text: String(body.text).slice(0, 4000),
            voiceName: voice,
            model,
          });
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model,
              requestType: "tts",
              inputTokens: res.inputTokens,
              outputTokens: res.outputTokens,
              latencyMs: Date.now() - startMs,
              status: "ok",
            })
          );
          return new Response(res.audioBytes, {
            status: 200,
            headers: { "Content-Type": res.mimeType, ...corsHeaders },
          });
        } catch (err) {
          ctx.waitUntil(
            logUsage(env.DB, {
              tokenId: auth.ctx.tokenId,
              model,
              requestType: "tts",
              latencyMs: Date.now() - startMs,
              status: "error",
              errorMessage: err?.message || String(err),
            })
          );
          return errResp(`后端语音合成失败：${err?.message || err}`, 502, corsHeaders);
        }
      }

      // Optional APK download via Cloudflare R2 bucket binding (UPDATES_BUCKET)
      if (method === "GET" && path.startsWith("/v1/updates/")) {
        const filename = decodeURIComponent(path.slice("/v1/updates/".length));
        if (!filename.endsWith(".apk") || filename.includes("/") || filename.includes("..")) {
          return errResp("非法文件名。", 400, corsHeaders);
        }
        if (!env.UPDATES_BUCKET) {
          return errResp("未绑定 R2 存储桶，请直接在发布版本时填写 GitHub Release 或外部 APK 链接。", 404, corsHeaders);
        }
        const obj = await env.UPDATES_BUCKET.get(filename);
        if (!obj) return errResp("安装包不存在。", 404, corsHeaders);
        return new Response(obj.body, {
          status: 200,
          headers: {
            "Content-Type": "application/vnd.android.package-archive",
            "Content-Disposition": `attachment; filename="${filename}"`,
            ...corsHeaders,
          },
        });
      }

      // ---------- Admin API (/admin/api/*) ----------
      if (method === "POST" && path === "/admin/api/login") {
        const body = await request.json().catch(() => null);
        const secret = env.ADMIN_SECRET || "";
        if (!secret) return errResp("服务端尚未配置 ADMIN_SECRET 环境变量。", 500, corsHeaders);
        if (!body?.secret || !timingSafeEqual(String(body.secret), secret)) {
          return errResp("管理员密码错误。", 401, corsHeaders);
        }
        const cookieVal = await makeAdminCookieValue(secret);
        return jsonResp(
          { ok: true },
          200,
          corsHeaders,
          {
            "Set-Cookie": `admin_session=${cookieVal}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${7 * 24 * 3600}`,
          }
        );
      }

      if (method === "POST" && path === "/admin/api/logout") {
        return jsonResp(
          { ok: true },
          200,
          corsHeaders,
          { "Set-Cookie": "admin_session=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0" }
        );
      }

      if (path.startsWith("/admin/api/")) {
        const adm = await verifyAdmin(request, env);
        if (!adm.ok) return errResp(adm.message, adm.status, corsHeaders);

        if (method === "GET" && path === "/admin/api/overview") {
          const [stats, tokens, config, releases] = await Promise.all([
            getOverviewStats(env.DB),
            listTokensWithUsage(env.DB),
            getAllConfig(env.DB),
            listReleases(env.DB),
          ]);
          return jsonResp(
            {
              region: env.REGION_LABEL || "cloudflare-edge",
              upstream_mode: isOpenRouterMode(env) ? "cf_workers_openrouter" : "cf_workers_ai_studio",
              stats,
              tokens,
              config,
              releases,
            },
            200,
            corsHeaders
          );
        }

        if (method === "GET" && path === "/admin/api/tokens") {
          return jsonResp(await listTokensWithUsage(env.DB), 200, corsHeaders);
        }

        if (method === "POST" && path === "/admin/api/tokens") {
          const body = await request.json().catch(() => null);
          const name = String(body?.name || "").trim();
          if (!name) return errResp("请填写备注名称。", 400, corsHeaders);

          const rawToken = generateAccessToken("gd");
          const tokenHash = await sha256Hex(rawToken);
          const tokenPrefix = rawToken.slice(0, 10);
          const now = utcNowIso();

          const res = await env.DB.prepare(
            `INSERT INTO access_tokens (
              name, token_hash, token_prefix, is_active,
              daily_token_limit, daily_image_limit, monthly_token_limit,
              rpm_limit, created_at
            ) VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?)`
          )
            .bind(
              name,
              tokenHash,
              tokenPrefix,
              Math.max(1000, Number(body?.daily_token_limit || 200000)),
              Math.max(0, Number(body?.daily_image_limit ?? 20)),
              Math.max(1000, Number(body?.monthly_token_limit || 3000000)),
              Math.max(1, Number(body?.rpm_limit || 30)),
              now
            )
            .run();

          const id = res.meta?.last_row_id;
          const row = await env.DB.prepare(
            `SELECT id, name, token_prefix, is_active, daily_token_limit, daily_image_limit, monthly_token_limit, rpm_limit, created_at, last_used_at
             FROM access_tokens WHERE id = ?`
          )
            .bind(id)
            .first();

          return jsonResp(
            { ...row, is_active: Boolean(row?.is_active), raw_token: rawToken },
            201,
            corsHeaders
          );
        }

        const tokenMatch = path.match(/^\/admin\/api\/tokens\/(\d+)$/);
        if (tokenMatch) {
          const tokenId = Number(tokenMatch[1]);
          if (method === "PATCH") {
            const body = await request.json().catch(() => ({}));
            const fields = [];
            const vals = [];
            for (const key of [
              "name",
              "is_active",
              "daily_token_limit",
              "daily_image_limit",
              "monthly_token_limit",
              "rpm_limit",
            ]) {
              if (body[key] !== undefined && body[key] !== null) {
                fields.push(`${key} = ?`);
                vals.push(key === "is_active" ? (body[key] ? 1 : 0) : body[key]);
              }
            }
            if (fields.length > 0) {
              vals.push(tokenId);
              await env.DB.prepare(
                `UPDATE access_tokens SET ${fields.join(", ")} WHERE id = ?`
              )
                .bind(...vals)
                .run();
            }
            const row = await env.DB.prepare(
              `SELECT id, name, token_prefix, is_active, daily_token_limit, daily_image_limit, monthly_token_limit, rpm_limit, created_at, last_used_at
               FROM access_tokens WHERE id = ?`
            )
              .bind(tokenId)
              .first();
            if (!row) return errResp("口令不存在。", 404, corsHeaders);
            return jsonResp({ ...row, is_active: Boolean(row.is_active) }, 200, corsHeaders);
          }
          if (method === "DELETE") {
            const res = await env.DB.prepare(`DELETE FROM access_tokens WHERE id = ?`)
              .bind(tokenId)
              .run();
            if (!res.meta?.changes) return errResp("口令不存在。", 404, corsHeaders);
            return jsonResp({ ok: true }, 200, corsHeaders);
          }
        }

        if (method === "GET" && path === "/admin/api/config") {
          return jsonResp(await getAllConfig(env.DB), 200, corsHeaders);
        }

        if (method === "PUT" && path === "/admin/api/config") {
          const body = await request.json().catch(() => ({}));
          if (Array.isArray(body.models)) await setConfig(env.DB, "models", body.models);
          if (Array.isArray(body.endpoints)) await setConfig(env.DB, "endpoints", body.endpoints);
          if (body.global_daily_token_cap != null) {
            await setConfig(env.DB, "global_daily_token_cap", Number(body.global_daily_token_cap));
          }
          if (body.transcribe_model) {
            await setConfig(env.DB, "transcribe_model", String(body.transcribe_model).trim());
          }
          if (body.tts_model) {
            await setConfig(env.DB, "tts_model", String(body.tts_model).trim());
          }
          if (body.tts_voice) {
            await setConfig(env.DB, "tts_voice", String(body.tts_voice).trim());
          }
          return jsonResp(await getAllConfig(env.DB), 200, corsHeaders);
        }

        if (method === "GET" && path === "/admin/api/releases") {
          return jsonResp(await listReleases(env.DB), 200, corsHeaders);
        }

        if (method === "POST" && path === "/admin/api/releases") {
          const body = await request.json().catch(() => null);
          if (!body?.version_code || !body?.version_name || !body?.apk_url) {
            return errResp("请填写 version_code、version_name 和 apk_url。", 400, corsHeaders);
          }
          await env.DB.prepare(
            `INSERT INTO app_releases (version_code, version_name, changelog, apk_url, sha256, force_update, created_at)
             VALUES (?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(version_code) DO UPDATE SET
               version_name = excluded.version_name,
               changelog = excluded.changelog,
               apk_url = excluded.apk_url,
               sha256 = excluded.sha256,
               force_update = excluded.force_update,
               created_at = excluded.created_at`
          )
            .bind(
              Number(body.version_code),
              String(body.version_name).trim(),
              String(body.changelog || "").trim(),
              String(body.apk_url).trim(),
              String(body.sha256 || "").trim(),
              body.force_update ? 1 : 0,
              utcNowIso()
            )
            .run();
          return jsonResp(await getLatestRelease(env.DB), 201, corsHeaders);
        }

        if (method === "POST" && path === "/admin/api/releases/upload") {
          if (!env.UPDATES_BUCKET) {
            return errResp(
              "当前免费 Worker 未绑定 R2 存储桶，请直接把 APK 上传到 GitHub Release / 网盘直链，然后将链接填入下方“APK 下载地址”。",
              400,
              corsHeaders
            );
          }
          const form = await request.formData();
          const file = form.get("file");
          if (!file || typeof file === "string") return errResp("缺少 APK 文件。", 400, corsHeaders);
          const filename = String(file.name || "gemini-direct.apk").split(/[\\/]/).pop();
          if (!filename.endsWith(".apk") || filename.includes("..")) {
            return errResp("请上传合法的 .apk 文件。", 400, corsHeaders);
          }
          const buf = await file.arrayBuffer();
          const sha256 = await sha256BytesHex(buf);
          await env.UPDATES_BUCKET.put(filename, buf, {
            httpMetadata: { contentType: "application/vnd.android.package-archive" },
          });
          return jsonResp(
            {
              filename,
              apk_url: `/v1/updates/${filename}`,
              sha256,
              size_bytes: buf.byteLength,
            },
            200,
            corsHeaders
          );
        }

        const relMatch = path.match(/^\/admin\/api\/releases\/(\d+)$/);
        if (relMatch && method === "DELETE") {
          const res = await env.DB.prepare(`DELETE FROM app_releases WHERE id = ?`)
            .bind(Number(relMatch[1]))
            .run();
          if (!res.meta?.changes) return errResp("版本记录不存在。", 404, corsHeaders);
          return jsonResp({ ok: true }, 200, corsHeaders);
        }
      }

      return errResp("接口不存在。", 404, corsHeaders);
    } catch (err) {
      return errResp(`服务内部错误：${err?.message || err}`, 500, corsHeaders);
    }
  },
};
