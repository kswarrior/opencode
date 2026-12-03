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

export async function startMonitoringServer(options: MonitoringServerOptions): Promise<MonitoringServerHandle> {
  const { client, settings, port } = options;
  const dashboardPath = options.cwd
    ? path.resolve(options.cwd, "public/index.html")
    : fileURLToPath(new URL("../../../public/index.html", import.meta.url));
  let dashboardHtml = FALLBACK_HTML;
  try {
    dashboardHtml = await readFile(dashboardPath, "utf8");
  } catch {
    logger.warn("Dashboard HTML was not found; serving the fallback page", { path: dashboardPath });
  }

  const server = createServer((request, response) => {
    void handleRequest(request, response, client, settings, dashboardHtml).catch((error: unknown) => {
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
    let pathname = "";
    try {
      pathname = new URL(request.url ?? "/", "http://localhost").pathname;
    } catch {
      socket.destroy();
      return;
    }
    if (pathname !== WEBSOCKET_PATH) {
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
): Promise<void> {
  const method = request.method ?? "GET";
  if (method !== "GET" && method !== "HEAD") {
    send(response, 405, "application/json; charset=utf-8", JSON.stringify({ error: "method_not_allowed" }), method === "HEAD");
    return;
  }

  const requestUrl = new URL(request.url ?? "/", "http://localhost");
  const pathname = requestUrl.pathname;

  if (pathname === "/api/status") {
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
    "Access-Control-Allow-Origin": "*",
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "no-referrer",
    "Content-Security-Policy": "default-src 'self'; img-src 'self' data:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self' https://discord-ai-bot-7lmw.onrender.com wss://discord-ai-bot-7lmw.onrender.com; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
  });
  if (headOnly) response.end();
  else response.end(body);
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
