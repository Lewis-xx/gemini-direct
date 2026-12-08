/**
 * Cloudflare Workers 免费备用反代脚本（作为主海外 VPS 的兜底线路）
 *
 * 部署步骤：
 * 1. 在 Cloudflare Dashboard 创建一个 Worker，粘贴此脚本
 * 2. 在 Worker 环境变量中设置 UPSTREAM_ORIGIN = "https://api.example.com"
 * 3. 为该 Worker 绑定一个自定义域名（如 bak.example.com），不要使用默认 workers.dev 域名
 * 4. 在 Gemini Direct 管理后台 -> "主/备线路列表" 中将该备用域名加入 endpoints
 */

export default {
  async fetch(request, env) {
    const upstream = env.UPSTREAM_ORIGIN;
    if (!upstream) {
      return new Response(JSON.stringify({ detail: "UPSTREAM_ORIGIN not configured" }), {
        status: 500,
        headers: { "content-type": "application/json" },
      });
    }

    const incomingUrl = new URL(request.url);
    const targetUrl = new URL(incomingUrl.pathname + incomingUrl.search, upstream);

    const headers = new Headers(request.headers);
    headers.set("host", targetUrl.host);

    const proxiedRequest = new Request(targetUrl.toString(), {
      method: request.method,
      headers,
      body: request.method === "GET" || request.method === "HEAD" ? undefined : request.body,
      redirect: "manual",
    });

    const resp = await fetch(proxiedRequest);
    const respHeaders = new Headers(resp.headers);
    respHeaders.set("x-proxy-via", "cf-fallback");

    return new Response(resp.body, {
      status: resp.status,
      statusText: resp.statusText,
      headers: respHeaders,
    });
  },
};
