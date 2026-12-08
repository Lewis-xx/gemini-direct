import {
  getConfig,
  getGlobalTodayTokens,
  getTokenByHash,
  getTokenUsageSummary,
} from "./db.js";

const enc = new TextEncoder();

export async function sha256Hex(text) {
  const buf = await crypto.subtle.digest("SHA-256", enc.encode(text));
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export async function sha256BytesHex(arrayBuffer) {
  const buf = await crypto.subtle.digest("SHA-256", arrayBuffer);
  return Array.from(new Uint8Array(buf))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export function generateAccessToken(prefix = "gd") {
  const bytes = new Uint8Array(24);
  crypto.getRandomValues(bytes);
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  const b64url = btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  return `${prefix}_${b64url}`;
}

export async function makeAdminCookieValue(adminSecret) {
  const key = await crypto.subtle.importKey(
    "raw",
    enc.encode(adminSecret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign(
    "HMAC",
    key,
    enc.encode("gemini-direct-admin-session-v1")
  );
  return Array.from(new Uint8Array(sig))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

export function timingSafeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const maxLen = Math.max(a.length, b.length);
  let diff = a.length ^ b.length;
  for (let i = 0; i < maxLen; i++) {
    diff |= (a.charCodeAt(i) || 0) ^ (b.charCodeAt(i) || 0);
  }
  return diff === 0;
}

export function parseCookies(cookieHeader) {
  const out = {};
  if (!cookieHeader) return out;
  for (const part of cookieHeader.split(";")) {
    const idx = part.indexOf("=");
    if (idx > 0) {
      out[part.slice(0, idx).trim()] = decodeURIComponent(part.slice(idx + 1).trim());
    }
  }
  return out;
}

export async function verifyAdmin(request, env) {
  const secret = env.ADMIN_SECRET || "";
  if (!secret) {
    return { ok: false, status: 500, message: "服务端尚未配置 ADMIN_SECRET 环境变量。" };
  }
  const headerSecret = request.headers.get("X-Admin-Secret") || "";
  if (headerSecret && timingSafeEqual(headerSecret, secret)) {
    return { ok: true };
  }
  const cookies = parseCookies(request.headers.get("Cookie"));
  const expected = await makeAdminCookieValue(secret);
  if (cookies.admin_session && timingSafeEqual(cookies.admin_session, expected)) {
    return { ok: true };
  }
  return { ok: false, status: 401, message: "管理员认证失败，请重新登录。" };
}

export async function authenticateUser(request, env) {
  const auth = request.headers.get("Authorization") || "";
  if (!auth.toLowerCase().startsWith("bearer ")) {
    return {
      ok: false,
      status: 401,
      message: "缺少访问口令，请在 App 设置中填写专属访问口令。",
    };
  }
  const raw = auth.slice(7).trim();
  if (!raw) {
    return { ok: false, status: 401, message: "访问口令为空。" };
  }

  const record = await getTokenByHash(env.DB, await sha256Hex(raw));
  if (!record || !record.is_active) {
    return { ok: false, status: 401, message: "访问口令无效或已被管理员停用。" };
  }

  const usage = await getTokenUsageSummary(env.DB, Number(record.id));
  return {
    ok: true,
    ctx: {
      tokenId: Number(record.id),
      name: String(record.name),
      dailyTokenLimit: Number(record.daily_token_limit),
      dailyImageLimit: Number(record.daily_image_limit),
      monthlyTokenLimit: Number(record.monthly_token_limit),
      rpmLimit: Number(record.rpm_limit),
      todayTokens: usage.today_tokens,
      todayImages: usage.today_images,
      monthTokens: usage.month_tokens,
      recentMinuteRequests: usage.recent_minute_requests,
    },
  };
}

export async function checkQuotaAndRateLimit(env, userCtx, { requireImageQuota = false } = {}) {
  if (userCtx.recentMinuteRequests >= userCtx.rpmLimit) {
    return {
      ok: false,
      status: 429,
      message: `请求过于频繁（每分钟上限 ${userCtx.rpmLimit} 次），请稍后再试。`,
    };
  }
  if (userCtx.todayTokens >= userCtx.dailyTokenLimit) {
    return {
      ok: false,
      status: 429,
      message: "今日 Token 额度已用完，明日 UTC 0 点自动重置，或联系管理员调整。",
    };
  }
  if (userCtx.monthTokens >= userCtx.monthlyTokenLimit) {
    return {
      ok: false,
      status: 429,
      message: "本月 Token 额度已用完，请联系管理员调整。",
    };
  }
  if (requireImageQuota && userCtx.todayImages >= userCtx.dailyImageLimit) {
    return {
      ok: false,
      status: 429,
      message: "今日生图次数已达上限，请明日再试或联系管理员调整。",
    };
  }

  const globalCap = Number(
    await getConfig(env.DB, "global_daily_token_cap", Number(env.GLOBAL_DAILY_TOKEN_CAP || 10000000))
  );
  const globalToday = await getGlobalTodayTokens(env.DB);
  if (globalToday >= globalCap) {
    return {
      ok: false,
      status: 503,
      message: "服务端已触发今日全局账单保护熔断上限，请联系管理员。",
    };
  }
  return { ok: true };
}
