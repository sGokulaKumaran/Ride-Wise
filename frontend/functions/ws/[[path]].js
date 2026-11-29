// ============================================================
// ☁️ Cloudflare Pages Function — live-ride WebSocket proxy
//
// WHY THIS EXISTS
//   The browser opens the ride socket at /ws/rides on the PAGE'S OWN
//   origin, so the first-party session cookie (SESSION) is sent with the
//   handshake and the backend can authenticate the rider
//   (SessionHandshakeInterceptor). But the frontend is hosted on Cloudflare
//   Pages, and Pages serves static assets — without this function
//   /ws/rides returns the React index.html, the upgrade fails, and no
//   rider ever sees a live position. (Same reason functions/api/[[path]].js
//   exists for the REST calls.)
//
// HOW IT WORKS
//   The request is forwarded verbatim — headers (Cookie, Origin, Upgrade,
//   Sec-WebSocket-*) included — and the response is returned untouched.
//   When the incoming request carries `Upgrade: websocket`, the Workers
//   runtime performs the handshake with the backend and streams frames
//   in both directions, so this is a transparent WebSocket proxy.
//
// CONFIG
//   BACKEND_URL environment variable must match the Spring Boot service.
//   Everything else (session, ride membership, allowed origins) is checked
//   by the backend itself — this function only forwards.
// ============================================================

export async function onRequest(context) {
  const { request, env } = context;
  const rawBackend = env?.BACKEND_URL;

  if (!rawBackend) {
    return new Response(
      JSON.stringify({
        error: "Configuration Error",
        message: "BACKEND_URL environment variable is not configured.",
      }),
      { status: 500, headers: { "Content-Type": "application/json" } }
    );
  }

  const backend = rawBackend.replace(/\/+$/, "");
  const url = new URL(request.url);

  // /ws/rides?x=1 → ${backend}/ws/rides?x=1
  const target = `${backend}${url.pathname}${url.search}`;

  try {
    return await fetch(new Request(target, request));
  } catch (err) {
    return new Response(
      JSON.stringify({
        error: "Bad Gateway",
        message: `Could not reach the location socket backend: ${err?.message || err}`,
      }),
      { status: 502, headers: { "Content-Type": "application/json" } },
    );
  }
}
