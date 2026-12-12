// ============================================================
// Cloudflare Pages Function — API proxy
// ============================================================

const HOP_BY_HOP = new Set([
  "connection",
  "keep-alive",
  "proxy-authenticate",
  "proxy-authorization",
  "te",
  "trailer",
  "transfer-encoding",
  "upgrade",
  "host",
  "content-length",
  "content-encoding",
  "cf-connecting-ip",
  "cf-ray",
  "x-forwarded-for",
  "x-real-ip",
]);

function forwardable(request, url) {
  const out = new Headers();
  const conn = request.headers.get("connection");
  const dynamicHop = new Set(
    conn ? conn.split(",").map((s) => s.trim().toLowerCase()).filter(Boolean) : []
  );

  request.headers.forEach((value, key) => {
    const lower = key.toLowerCase();
    if (!HOP_BY_HOP.has(lower) && !dynamicHop.has(lower)) {
      out.append(key, value);
    }
  });

  const clientIp = request.headers.get("cf-connecting-ip");
  if (clientIp) {
    out.set("X-Forwarded-For", clientIp);
    out.set("X-Real-IP", clientIp);
  }
  out.set("X-Forwarded-Proto", url.protocol.replace(":", ""));
  out.set("X-Forwarded-Host", url.host);
  return out;
}

function hasPathTraversal(pathname) {
  try {
    const decoded = decodeURIComponent(pathname);
    return decoded.split("/").some((seg) => seg === "..");
  } catch {
    return true;
  }
}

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

  const backend = rawBackend.replace(/\/+$/, "");
  const url = new URL(request.url);

  if (hasPathTraversal(url.pathname)) {
    return new Response(
      JSON.stringify({ error: "Bad Request", message: "Invalid path." }),
      { status: 400, headers: { "Content-Type": "application/json" } }
    );
  }

  const path = url.pathname.replace(/^\/api\/?/, "");
  const search = url.search;
  const target = `${backend}/api/${path}${search}`;

  const method = request.method;
  const hasBody = method !== "GET" && method !== "HEAD";

  let body;
  if (hasBody) {
    const buf = await request.arrayBuffer();
    body = buf.byteLength ? buf : undefined;
  }

  let upstream;
  try {
    upstream = await fetch(target, {
      method,
      headers: forwardable(request, url),
      body,
      redirect: "manual",
    });
  } catch {
    return new Response(
      JSON.stringify({
        error: "Bad Gateway",
        message: "Could not reach backend.",
      }),
      { status: 502, headers: { "Content-Type": "application/json" } }
    );
  }

  const resHeaders = new Headers();
  upstream.headers.forEach((value, key) => {
    const lower = key.toLowerCase();
    if (!HOP_BY_HOP.has(lower) && lower !== "set-cookie") {
      resHeaders.append(key, value);
    }
  });

  const isHttps = url.protocol === "https:";
  const ensureSecure = (cookie) =>
    isHttps && !/;\s*secure\b/i.test(cookie) ? `${cookie}; Secure` : cookie;

  if (typeof upstream.headers.getSetCookie === "function") {
    for (const c of upstream.headers.getSetCookie()) {
      resHeaders.append("Set-Cookie", ensureSecure(c));
    }
  } else {
    const singleCookie = upstream.headers.get("set-cookie");
    if (singleCookie) {
      resHeaders.append("Set-Cookie", ensureSecure(singleCookie));
    }
  }

  return new Response(upstream.body, {
    status: upstream.status,
    statusText: upstream.statusText,
    headers: resHeaders,
  });
}
