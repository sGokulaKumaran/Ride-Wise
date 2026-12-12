// ============================================================
// Cloudflare Pages Function — live WebSocket proxy (/ws/rides, /ws/fleet)
// ============================================================

const ALLOWED_WS_PATHS = new Set(["/ws/rides", "/ws/fleet"]);

export async function onRequest(context) {
  const { request, env } = context;
  const rawBackend = env?.BACKEND_URL?.trim();

  if (!rawBackend) {
    return new Response(
      JSON.stringify({
        error: "Configuration Error",
        message: "BACKEND_URL environment variable is not configured.",
      }),
      { status: 500, headers: { "Content-Type": "application/json" } }
    );
  }

  if (
    request.method !== "GET" ||
    request.headers.get("Upgrade")?.toLowerCase() !== "websocket"
  ) {
    return new Response(
      JSON.stringify({ error: "Upgrade Required", message: "WebSocket upgrade required." }),
      { status: 426, headers: { "Content-Type": "application/json", Upgrade: "websocket" } }
    );
  }

  const url = new URL(request.url);
  if (!ALLOWED_WS_PATHS.has(url.pathname)) {
    return new Response(
      JSON.stringify({ error: "Not Found", message: "Unknown WebSocket endpoint." }),
      { status: 404, headers: { "Content-Type": "application/json" } }
    );
  }

  const backend = rawBackend.replace(/\/+$/, "");
  const target = `${backend}${url.pathname}${url.search}`;

  const headers = new Headers(request.headers);
  headers.delete("x-forwarded-for");
  headers.delete("x-real-ip");
  const clientIp = request.headers.get("cf-connecting-ip");
  if (clientIp) {
    headers.set("X-Forwarded-For", clientIp);
    headers.set("X-Real-IP", clientIp);
  }
  headers.set("X-Forwarded-Proto", url.protocol.replace(":", ""));
  headers.set("X-Forwarded-Host", url.host);

  try {
    return await fetch(new Request(target, { method: "GET", headers }));
  } catch {
    return new Response(
      JSON.stringify({
        error: "Bad Gateway",
        message: "Could not reach the location socket backend.",
      }),
      { status: 502, headers: { "Content-Type": "application/json" } }
    );
  }
}
