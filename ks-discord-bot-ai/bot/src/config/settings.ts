import "dotenv/config";
import path from "node:path";

export interface Settings {
  discordToken: string;
  discordChannelId: string;
  aiChatMode: "private_threads" | "channel";
  apiKey: string;
  model: string;
  baseUrl: string;
  apiStream: boolean;
  apiVisionEnabled: boolean;
  apiTemperature: number;
  modelContextTokens: number;
  maxContextMessages: number;
  maxHistoryTokens: number;
  maxSingleMessageTokens: number;
  maxOutputTokens: number;
  requestOverheadTokens: number;
  contextSafetyMarginTokens: number;
  tokenEstimatorMultiplier: number;
  tokenizerModule: string | undefined;
  visionImageTokenReservation: number;
  maxPendingMessages: number;
  maxThreadsPerUser: number;
  maxActiveSkills: number;
  aiConcurrency: number;
  messageIngestWindowMs: number;
  requestTimeoutMs: number;
  maxApiRetries: number;
  systemPromptPath: string;
  skillsDir: string;
  skillsManifest: string;
}

function required(name: string, ...legacyNames: string[]): string {
  for (const candidate of [name, ...legacyNames]) {
    const value = process.env[candidate]?.trim();
    if (value) return value;
  }
  throw new Error(`Missing required environment variable: ${name}`);
}

function environmentValue(name: string, ...legacyNames: string[]): string | undefined {
  for (const candidate of [name, ...legacyNames]) {
    const value = process.env[candidate]?.trim();
    if (value) return value;
  }
  return undefined;
}

function integer(name: string, fallback: number, min: number, max = Number.MAX_SAFE_INTEGER): number {
  const raw = process.env[name];
  if (raw === undefined || raw.trim() === "") return fallback;
  if (!/^-?\d+$/.test(raw.trim())) throw new Error(`${name} must be an integer.`);
  const value = Number(raw);
  if (!Number.isSafeInteger(value) || value < min || value > max) {
    throw new Error(`${name} must be between ${min} and ${max}.`);
  }
  return value;
}

function decimal(name: string, fallback: number, min: number, max: number): number {
  const raw = process.env[name];
  if (raw === undefined || raw.trim() === "") return fallback;
  const value = Number(raw);
  if (!Number.isFinite(value) || value < min || value > max) {
    throw new Error(`${name} must be a number between ${min} and ${max}.`);
  }
  return value;
}

function boolean(name: string, fallback: boolean): boolean {
  const raw = process.env[name]?.trim().toLowerCase();
  if (raw === undefined || raw === "") return fallback;
  if (["true", "1", "yes"].includes(raw)) return true;
  if (["false", "0", "no"].includes(raw)) return false;
  throw new Error(`${name} must be true or false.`);
}

export function loadSettings(cwd = process.cwd()): Settings {
  const baseUrl = (environmentValue("BASE_URL", "API_BASE_URL", "NVIDIA_BASE_URL") ?? "https://integrate.api.nvidia.com/v1").replace(/\/+$/, "");
  let parsedUrl: URL;
  try {
    parsedUrl = new URL(baseUrl);
  } catch {
    throw new Error("BASE_URL must be a valid absolute URL.");
  }
  if (parsedUrl.protocol !== "https:" && parsedUrl.hostname !== "localhost" && parsedUrl.hostname !== "127.0.0.1") {
    throw new Error("BASE_URL must use HTTPS (HTTP is allowed only for localhost).");
  }

  const modelContextTokens = integer("MODEL_CONTEXT_TOKENS", -1, 1);
  if (modelContextTokens < 1) throw new Error("MODEL_CONTEXT_TOKENS is required and must match the selected MODEL.");
  const maxOutputTokens = integer("MAX_OUTPUT_TOKENS", 1024, 1);
  const contextSafetyMarginTokens = integer("CONTEXT_SAFETY_MARGIN_TOKENS", 512, 0);
  const requestOverheadTokens = integer("REQUEST_OVERHEAD_TOKENS", 256, 0);
  if (modelContextTokens <= maxOutputTokens + contextSafetyMarginTokens + requestOverheadTokens) {
    throw new Error("MODEL_CONTEXT_TOKENS must exceed output reservation, request overhead, and safety margin.");
  }

  const resolvePath = (value: string): string => path.resolve(cwd, value);
  const aiChatModeRaw = (process.env.AI_CHAT_MODE ?? "private_threads").trim().toLowerCase();
  if (aiChatModeRaw !== "private_threads" && aiChatModeRaw !== "channel") {
    throw new Error("AI_CHAT_MODE must be either private_threads or channel.");
  }

  return {
    discordToken: required("DISCORD_BOT_TOKEN"),
    discordChannelId: required("DISCORD_CHANNEL_ID"),
    aiChatMode: aiChatModeRaw,
    apiKey: required("API_KEY", "NVIDIA_API_KEY"),
    model: required("MODEL", "NVIDIA_MODEL"),
    baseUrl,
    apiStream: boolean(environmentValue("API_STREAM") ? "API_STREAM" : "NVIDIA_STREAM", false),
    apiVisionEnabled: boolean(environmentValue("API_VISION_ENABLED") ? "API_VISION_ENABLED" : "NVIDIA_VISION_ENABLED", false),
    apiTemperature: decimal(environmentValue("API_TEMPERATURE") ? "API_TEMPERATURE" : "NVIDIA_TEMPERATURE", 0.3, 0, 2),
    modelContextTokens,
    maxContextMessages: integer("MAX_CONTEXT_MESSAGES", 50, 1, 10000),
    maxHistoryTokens: integer("MAX_HISTORY_TOKENS", 6000, 1),
    maxSingleMessageTokens: integer("MAX_SINGLE_MESSAGE_TOKENS", 1200, 16),
    maxOutputTokens,
    requestOverheadTokens,
    contextSafetyMarginTokens,
    tokenEstimatorMultiplier: decimal("TOKEN_ESTIMATOR_MULTIPLIER", 1.35, 1, 4),
    tokenizerModule: process.env.TOKENIZER_MODULE?.trim() || undefined,
    visionImageTokenReservation: integer("VISION_IMAGE_TOKEN_RESERVATION", 512, 64, 100000),
    maxPendingMessages: integer("MAX_PENDING_MESSAGES", 100, 1, 10000),
    maxThreadsPerUser: integer("MAX_THREADS_PER_USER", 5, 1, 50),
    maxActiveSkills: integer("MAX_ACTIVE_SKILLS", 3, 0, 20),
    aiConcurrency: integer("AI_CONCURRENCY", 1, 1, 1),
    messageIngestWindowMs: integer("MESSAGE_INGEST_WINDOW_MS", 150, 0, 5000),
    requestTimeoutMs: integer("REQUEST_TIMEOUT_MS", 60000, 1000, 300000),
    maxApiRetries: integer("MAX_API_RETRIES", 2, 0, 5),
    systemPromptPath: resolvePath(process.env.SYSTEM_PROMPT_PATH ?? "config/system-prompt.md"),
    skillsDir: resolvePath(process.env.SKILLS_DIR ?? "skills"),
    skillsManifest: resolvePath(process.env.SKILLS_MANIFEST ?? "skills/manifest.json"),
  };
}
