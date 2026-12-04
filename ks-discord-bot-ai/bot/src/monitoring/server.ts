import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { readFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { WebSocket, WebSocketServer } from "ws";
import type { Client } from "discord.js";
import type { Settings } from "../config/settings.js";
import { metrics } from "./metrics.js";
import { logger } from "../utils/logger.js";

const FALLBACK_HTML = `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><title>Bot Monitor</title></head>
<body style="background:#070707;color:#f5f5f5;font-family:system-ui,sans-serif;padding:32px">
<h1 style="font-size:20px">Bot Monitor</h1>
<p style="color:#9a9a9a">The dashboard file <code>public/index.html</code> was not found. The monitoring API is available at <a style="color:#f5f5f5" href="/api/status">/api/status</a>.</p>
</body></html>`;

export interface MonitoringServerOptions {
  client: Client;
  settings: Settings;
  port: number;
  cwd?: string;
}

export interface MonitoringServerHandle {
  server: Server;
  port: number;
  close(): Promise<void>;
}

const WEBSOCKET_PATH = "/ws";
const BROADCAST_INTERVAL_MS = 2000;
const HEARTBEAT_INTERVAL_MS = 30000;
const SESSION_COOKIE = "ks_dashboard_session";
const SESSION_TTL_MS = 24 * 60 * 60 * 1000;
const AUTH_BODY_LIMIT_BYTES = 4096;
const AUTH_FAILURE_WINDOW_MS = 5 * 60 * 1000;
const AUTH_MAX_FAILURES = 10;

interface AuthFailure {
  count: number;
  resetAt: number;
}

interface AuthState {
  required: boolean;
  passcode: string;
  sessions: Map<string, number>;
  failures: Map<string, AuthFailure>;
}

const CORS_HEADERS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, HEAD, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, Authorization",
  "Access-Control-Max-Age": "600",
};

export async function startMonitoringServer(options: MonitoringServerOptions): Promise<MonitoringServerHandle> {
  const { client, settings, port } = options;
  const dashboardCandidates = options.cwd
    ? [path.resolve(options.cwd, "public/index.html")]
    : [
        path.resolve(process.cwd(), "public/index.html"),
        fileURLToPath(new URL("../../../public/index.html", import.meta.url)),
        fileURLToPath(new URL("../../public/index.html", import.meta.url)),
      ];
  let dashboardHtml = FALLBACK_HTML;
  let dashboardPath = dashboardCandidates[0] ?? "";
  for (const candidate of new Set(dashboardCandidates)) {
    try {
      dashboardHtml = await readFile(candidate, "utf8");
      dashboardPath = candidate;
      break;
    } catch {
      continue;
    }
  }
  if (dashboardHtml === FALLBACK_HTML) {
    logger.warn("Dashboard HTML was not found; serving the fallback page", { paths: dashboardCandidates });
  }

  const publicWssOrigin = normalizePublicWssOrigin(process.env.PUBLIC_WSS_ORIGIN);
  if (publicWssOrigin) {
    dashboardHtml = injectPublicWssOrigin(dashboardHtml, publicWssOrigin);
  }
  const contentSecurityPolicy = buildContentSecurityPolicy(publicWssOrigin);

  const passcode = (process.env.PASSCODE ?? "").trim();
  const auth: AuthState = {
    required: passcode.length > 0,
    passcode,
    sessions: new Map(),
    failures: new Map(),
  };

  const server = createServer((request, response) => {
    response.setHeader("Content-Security-Policy", contentSecurityPolicy);
    void handleRequest(request, response, client, settings, dashboardHtml, auth).catch((error: unknown) => {
      logger.error("Monitoring request failed", error);
      if (!response.headersSent) {
        response.writeHead(500, { "Content-Type": "application/json; charset=utf-8" });
        response.end(JSON.stringify({ error: "internal_error" }));
      } else {
        response.end();
      }
    });
  });

  await new Promise<void>((resolve, reject) => {
    const onError = (error: Error): void => reject(error);
    server.once("error", onError);
    server.listen(port, "0.0.0.0", () => {
      server.off("error", onError);
      resolve();
    });
  });

  const address = server.address();
  const listeningPort = typeof address === "object" && address !== null ? address.port : port;
  const wss = new WebSocketServer({ noServer: true });
  const clients = new Set<WebSocket>();

  server.on("upgrade", (request, socket, head) => {
    let requestUrl: URL;
    try {
      requestUrl = new URL(request.url ?? "/", "http://localhost");
    } catch {
      socket.destroy();
      return;
    }
    if (requestUrl.pathname !== WEBSOCKET_PATH) {
      socket.destroy();
      return;
    }
    if (!isAuthorized(request, requestUrl, auth)) {
      socket.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\nContent-Length: 0\r\n\r\n");
      socket.destroy();
      return;
    }
    wss.handleUpgrade(request, socket, head, (websocket) => {
      wss.emit("connection", websocket, request);
    });
  });

  wss.on("connection", (websocket) => {
    clients.add(websocket);
    websocket.send(JSON.stringify(buildStatus(client, settings)));
    websocket.on("message", (raw) => {
      let message: unknown;
      try {
        message = JSON.parse(raw.toString());
      } catch {
        return;
      }
      if (isPingMessage(message) && websocket.readyState === WebSocket.OPEN) {
        websocket.send(JSON.stringify({ type: "pong", timestamp: Date.now() }));
      }
    });
    websocket.on("close", () => clients.delete(websocket));
    websocket.on("error", () => clients.delete(websocket));
  });

  const broadcastTimer = setInterval(() => {
    if (clients.size === 0) return;
    const payload = JSON.stringify(buildStatus(client, settings));
    for (const websocket of clients) {
      if (websocket.readyState === WebSocket.OPEN) {
        websocket.send(payload);
      } else {
        clients.delete(websocket);
      }
    }
  }, BROADCAST_INTERVAL_MS);

  const heartbeatTimer = setInterval(() => {
    for (const websocket of clients) {
      if (websocket.readyState === WebSocket.OPEN) websocket.ping();
      else clients.delete(websocket);
    }
  }, HEARTBEAT_INTERVAL_MS);

  let closing = false;
  const close = async (): Promise<void> => {
    if (closing) return;
    closing = true;
    clearInterval(broadcastTimer);
    clearInterval(heartbeatTimer);
    for (const websocket of clients) websocket.terminate();
    clients.clear();
    await new Promise<void>((resolve) => wss.close(() => resolve()));
    await new Promise<void>((resolve, reject) => {
      server.close((error) => error ? reject(error) : resolve());
    });
  };

  logger.info(`Monitoring dashboard listening on port ${listeningPort}`, { dashboardPath, websocketPath: WEBSOCKET_PATH });
  return { server, port: listeningPort, close };
}

function isPingMessage(value: unknown): boolean {
  return typeof value === "object" && value !== null && !Array.isArray(value) &&
    (value as { type?: unknown }).type === "ping";
}

async function handleRequest(
  request: IncomingMessage,
  response: ServerResponse,
  client: Client,
  settings: Settings,
  dashboardHtml: string,
  auth: AuthState,
): Promise<void> {
  const method = request.method ?? "GET";
  const requestUrl = new URL(request.url ?? "/", "http://localhost");
  const pathname = requestUrl.pathname;

  if (method === "OPTIONS") {
    response.writeHead(204, CORS_HEADERS);
    response.end();
    return;
  }

  if (pathname === "/api/auth") {
    if (method === "GET" || method === "HEAD") {
      send(
        response,
        200,
        "application/json; charset=utf-8",
        JSON.stringify({ required: auth.required }),
        method === "HEAD",
      );
      return;
    }
    if (method === "POST") {
      await handleAuthRequest(request, response, auth);
      return;
    }
    send(response, 405, "application/json; charset=utf-8", JSON.stringify({ error: "method_not_allowed" }), false);
    return;
  }

  if (method !== "GET" && method !== "HEAD") {
    send(response, 405, "application/json; charset=utf-8", JSON.stringify({ error: "method_not_allowed" }), method === "HEAD");
    return;
  }

  if (pathname === "/api/status") {
    if (!isAuthorized(request, requestUrl, auth)) {
      send(response, 401, "application/json; charset=utf-8", JSON.stringify({ error: "unauthorized" }), method === "HEAD");
      return;
    }
    send(
      response,
      200,
      "application/json; charset=utf-8",
      JSON.stringify(buildStatus(client, settings)),
      method === "HEAD",
    );
    return;
  }

  if (pathname === "/health" || pathname === "/healthz") {
    send(
      response,
      200,
      "application/json; charset=utf-8",
      JSON.stringify({ status: "ok", ready: client.isReady(), timestamp: Date.now() }),
      method === "HEAD",
    );
    return;
  }

  if (pathname === "/" || pathname === "/index.html" || pathname === "/dashboard") {
    send(response, 200, "text/html; charset=utf-8", dashboardHtml, method === "HEAD");
    return;
  }

  if (pathname === "/favicon.ico") {
    response.writeHead(204);
    response.end();
    return;
  }

  send(response, 404, "application/json; charset=utf-8", JSON.stringify({ error: "not_found" }), method === "HEAD");
}

function send(response: ServerResponse, status: number, contentType: string, body: string, headOnly: boolean): void {
  response.writeHead(status, {
    "Content-Type": contentType,
    "Content-Length": Buffer.byteLength(body),
    "Cache-Control": "no-store",
    ...CORS_HEADERS,
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "no-referrer",
  });
  if (headOnly) response.end();
  else response.end(body);
}

function normalizePublicWssOrigin(raw: string | undefined): string {
  const value = (raw ?? "").trim();
  if (!value) return "";
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    logger.warn("PUBLIC_WSS_ORIGIN is not a valid URL; ignoring", { value });
    return "";
  }
  const protocol = url.protocol === "wss:" || url.protocol === "https:"
    ? "wss:"
    : url.protocol === "ws:" || url.protocol === "http:"
      ? "ws:"
      : "";
  if (!protocol) {
    logger.warn("PUBLIC_WSS_ORIGIN must use ws, wss, http, or https; ignoring", { value });
    return "";
  }
  if (url.pathname !== "/" || url.search || url.hash) {
    logger.warn("PUBLIC_WSS_ORIGIN should not include a path, query, or hash; using the origin only", { value });
  }
  return `${protocol}//${url.host}`;
}

function injectPublicWssOrigin(html: string, origin: string): string {
  return html.replace(
    'window.__PUBLIC_WSS_ORIGIN__ = "";',
    `window.__PUBLIC_WSS_ORIGIN__ = ${JSON.stringify(origin)};`,
  );
}

function buildContentSecurityPolicy(publicWssOrigin: string): string {
  const connectSources = ["'self'", "ws:", "wss:"];
  if (publicWssOrigin) {
    const httpOrigin = publicWssOrigin.replace(/^wss:/u, "https:").replace(/^ws:/u, "http:");
    connectSources.push(publicWssOrigin, httpOrigin);
  }
  return `default-src 'self'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src ${connectSources.join(" ")}; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`;
}

async function handleAuthRequest(
  request: IncomingMessage,
  response: ServerResponse,
  auth: AuthState,
): Promise<void> {
  if (!auth.required) {
    send(response, 400, "application/json; charset=utf-8", JSON.stringify({ error: "passcode_not_configured" }), false);
    return;
  }

  const key = clientKey(request);
  if (isRateLimited(auth, key)) {
    send(response, 429, "application/json; charset=utf-8", JSON.stringify({ error: "too_many_attempts" }), false);
    return;
  }

  let payload: unknown;
  try {
    payload = await readJsonBody(request);
  } catch (error) {
    const message = error instanceof Error ? error.message : "";
    if (message === "body_too_large") {
      send(response, 413, "application/json; charset=utf-8", JSON.stringify({ error: "body_too_large" }), false);
    } else {
      send(response, 400, "application/json; charset=utf-8", JSON.stringify({ error: "invalid_json" }), false);
    }
    return;
  }

  const supplied = typeof payload === "object" && payload !== null && !Array.isArray(payload) &&
    typeof (payload as { passcode?: unknown }).passcode === "string"
    ? (payload as { passcode: string }).passcode
    : "";
  if (!matchesPasscode(supplied, auth.passcode)) {
    recordAuthFailure(auth, key);
    send(response, 401, "application/json; charset=utf-8", JSON.stringify({ error: "invalid_passcode" }), false);
    return;
  }

  auth.failures.delete(key);
  const now = Date.now();
  for (const [token, expiresAt] of auth.sessions) {
    if (expiresAt <= now) auth.sessions.delete(token);
  }
  const token = randomBytes(32).toString("hex");
  const expiresAt = now + SESSION_TTL_MS;
  auth.sessions.set(token, expiresAt);

  const forwardedProto = request.headers["x-forwarded-proto"];
  const secure = (Array.isArray(forwardedProto) ? forwardedProto[0] : forwardedProto)?.split(",")[0]?.trim() === "https";
  const cookie = `${SESSION_COOKIE}=${token}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${Math.floor(SESSION_TTL_MS / 1000)}${secure ? "; Secure" : ""}`;
  response.setHeader("Set-Cookie", cookie);
  send(
    response,
    200,
    "application/json; charset=utf-8",
    JSON.stringify({ token, expiresAt, required: true }),
    false,
  );
}

function isAuthorized(request: IncomingMessage, requestUrl: URL, auth: AuthState): boolean {
  if (!auth.required) return true;
  const token = bearerToken(request) ?? requestUrl.searchParams.get("token") ?? cookieToken(request);
  if (!token) return false;
  const expiresAt = auth.sessions.get(token);
  if (!expiresAt) return false;
  if (expiresAt <= Date.now()) {
    auth.sessions.delete(token);
    return false;
  }
  return true;
}

function bearerToken(request: IncomingMessage): string | undefined {
  const header = request.headers.authorization;
  if (!header) return undefined;
  const [scheme, ...rest] = header.split(" ");
  if (scheme?.toLowerCase() !== "bearer") return undefined;
  const token = rest.join(" ").trim();
  return token || undefined;
}

function cookieToken(request: IncomingMessage): string | undefined {
  const header = request.headers.cookie;
  if (!header) return undefined;
  for (const part of header.split(";")) {
    const [name, ...rest] = part.trim().split("=");
    if (name === SESSION_COOKIE) return decodeURIComponent(rest.join("="));
  }
  return undefined;
}

function matchesPasscode(supplied: string, expected: string): boolean {
  const left = createHash("sha256").update(supplied).digest();
  const right = createHash("sha256").update(expected).digest();
  return timingSafeEqual(left, right);
}

function isRateLimited(auth: AuthState, key: string): boolean {
  const failure = auth.failures.get(key);
  if (!failure) return false;
  if (failure.resetAt <= Date.now()) {
    auth.failures.delete(key);
    return false;
  }
  return failure.count >= AUTH_MAX_FAILURES;
}

function recordAuthFailure(auth: AuthState, key: string): void {
  const now = Date.now();
  const existing = auth.failures.get(key);
  auth.failures.set(key, existing && existing.resetAt > now
    ? { count: existing.count + 1, resetAt: existing.resetAt }
    : { count: 1, resetAt: now + AUTH_FAILURE_WINDOW_MS });
}

function clientKey(request: IncomingMessage): string {
  const forwarded = request.headers["x-forwarded-for"];
  const first = (Array.isArray(forwarded) ? forwarded[0] : forwarded)?.split(",")[0]?.trim();
  return first || request.socket.remoteAddress || "unknown";
}

function readJsonBody(request: IncomingMessage): Promise<unknown> {
  return new Promise<unknown>((resolve, reject) => {
    let size = 0;
    const chunks: Buffer[] = [];
    request.on("data", (chunk: Buffer) => {
      size += chunk.length;
      if (size > AUTH_BODY_LIMIT_BYTES) {
        reject(new Error("body_too_large"));
        request.destroy();
        return;
      }
      chunks.push(chunk);
    });
    request.on("end", () => {
      try {
        const text = Buffer.concat(chunks).toString("utf8").trim();
        resolve(text ? JSON.parse(text) : {});
      } catch {
        reject(new Error("invalid_json"));
      }
    });
    request.on("error", reject);
  });
}

function buildStatus(client: Client, settings: Settings): Record<string, unknown> {
  const runtime = metrics.snapshot();
  const memory = process.memoryUsage();
  const user = client.user;
  return {
    ...runtime,
    discord: {
      ready: client.isReady(),
      tag: user?.tag ?? null,
      id: user?.id ?? null,
      ping: client.isReady() ? Math.max(0, Math.round(client.ws.ping)) : null,
      guilds: client.guilds.cache.size,
      channelId: settings.discordChannelId,
      mode: settings.aiChatMode,
    },
    process: {
      node: process.version,
      platform: process.platform,
      arch: process.arch,
      pid: process.pid,
      memory: {
        rss: memory.rss,
        heapTotal: memory.heapTotal,
        heapUsed: memory.heapUsed,
        external: memory.external,
        arrayBuffers: memory.arrayBuffers,
      },
    },
    system: {
      cpuCount: os.cpus().length,
      loadAverage: os.loadavg(),
      totalMemory: os.totalmem(),
      freeMemory: os.freemem(),
      hostname: os.hostname(),
      uptimeSeconds: Math.floor(os.uptime()),
    },
    config: {
      model: settings.model,
      baseUrl: safeUrl(settings.baseUrl),
      aiChatMode: settings.aiChatMode,
      apiStream: settings.apiStream,
      apiVisionEnabled: settings.apiVisionEnabled,
      apiTemperature: settings.apiTemperature,
      modelContextTokens: settings.modelContextTokens,
      maxContextMessages: settings.maxContextMessages,
      maxHistoryTokens: settings.maxHistoryTokens,
      maxSingleMessageTokens: settings.maxSingleMessageTokens,
      maxOutputTokens: settings.maxOutputTokens,
      requestOverheadTokens: settings.requestOverheadTokens,
      contextSafetyMarginTokens: settings.contextSafetyMarginTokens,
      visionImageTokenReservation: settings.visionImageTokenReservation,
      maxPendingMessages: settings.maxPendingMessages,
      maxActiveSkills: settings.maxActiveSkills,
      aiConcurrency: settings.aiConcurrency,
      messageIngestWindowMs: settings.messageIngestWindowMs,
      requestTimeoutMs: settings.requestTimeoutMs,
      maxApiRetries: settings.maxApiRetries,
      discordChannelId: settings.discordChannelId,
      logLevel: (process.env.LOG_LEVEL ?? "info").toLowerCase(),
    },
  };
}

function safeUrl(raw: string): string {
  try {
    const url = new URL(raw);
    return `${url.protocol}//${url.host}${url.pathname}`.replace(/\/+$/u, "");
  } catch {
    return "invalid-url";
  }
}
