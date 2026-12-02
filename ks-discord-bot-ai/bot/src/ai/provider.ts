import type { Settings } from "../config/settings.js";
import type { ChatCompletionMessage } from "./contextBuilder.js";
import { logger } from "../utils/logger.js";

export interface GenerateOptions {
  messages: ChatCompletionMessage[];
  maxTokens: number;
  temperature: number;
  stream: boolean;
}

export interface GenerateResult {
  text: string;
  usage?: { promptTokens?: number; completionTokens?: number; totalTokens?: number };
}

/**
 * Client for providers exposing the OpenAI-compatible Chat Completions API.
 * BASE_URL is the API root; this client appends /chat/completions.
 */
export class OpenAICompatibleClient {
  constructor(private readonly settings: Settings) {}

  async generate(options: GenerateOptions): Promise<GenerateResult> {
    let lastError: unknown;
    for (let attempt = 0; attempt <= this.settings.maxApiRetries; attempt += 1) {
      try {
        return await this.request(options);
      } catch (error) {
        lastError = error;
        if (attempt >= this.settings.maxApiRetries || !isRetryable(error)) break;
        const retryAfterMs = error instanceof ProviderHttpError ? error.retryAfterMs : undefined;
        const exponential = Math.min(8000, 500 * (2 ** attempt));
        const delay = Math.min(30000, retryAfterMs ?? exponential + Math.floor(Math.random() * 250));
        logger.warn("Provider request failed; retrying", { attempt: attempt + 1, delayMs: delay, status: error instanceof ProviderHttpError ? error.status : undefined });
        await sleep(delay);
      }
    }
    throw lastError instanceof Error ? lastError : new Error("Provider request failed.");
  }

  private async request(options: GenerateOptions): Promise<GenerateResult> {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(new Error("Provider request timed out.")), this.settings.requestTimeoutMs);
    try {
      const response = await fetch(`${this.settings.baseUrl}/chat/completions`, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${this.settings.apiKey}`,
          "Content-Type": "application/json",
          Accept: options.stream ? "text/event-stream" : "application/json",
        },
        body: JSON.stringify({
          model: this.settings.model,
          messages: options.messages,
          max_tokens: options.maxTokens,
          temperature: options.temperature,
          stream: options.stream,
        }),
        signal: controller.signal,
      });
      if (!response.ok) {
        // Do not log or retain server response bodies: providers can echo sensitive
        // request fragments in diagnostic payloads. Status + Retry-After are enough.
        await response.text();
        throw new ProviderHttpError(response.status, parseRetryAfter(response.headers.get("retry-after")));
      }
      return options.stream ? await parseEventStream(response) : await parseJsonResponse(response);
    } catch (error) {
      if (controller.signal.aborted) throw new Error("Provider request timed out or was aborted.");
      throw error;
    } finally {
      clearTimeout(timeout);
    }
  }
}

export class ProviderHttpError extends Error {
  constructor(public readonly status: number, public readonly retryAfterMs?: number) {
    super(`Provider API returned HTTP ${status}.`);
    this.name = "ProviderHttpError";
  }
}

function isRetryable(error: unknown): boolean {
  if (error instanceof ProviderHttpError) return error.status === 408 || error.status === 409 || error.status === 425 || error.status === 429 || error.status >= 500;
  return error instanceof TypeError || (error instanceof Error && /timed out|network|fetch failed|aborted/i.test(error.message));
}

async function parseJsonResponse(response: Response): Promise<GenerateResult> {
  const payload: unknown = await response.json();
  if (!isRecord(payload) || !Array.isArray(payload.choices)) throw new Error("Provider returned an unexpected response shape.");
  const first = payload.choices[0];
  if (!isRecord(first) || !isRecord(first.message) || typeof first.message.content !== "string") {
    throw new Error("Provider response did not contain text content.");
  }
  const usage = parseUsage(payload.usage);
  return usage ? { text: first.message.content, usage } : { text: first.message.content };
}

async function parseEventStream(response: Response): Promise<GenerateResult> {
  if (!response.body) throw new Error("Provider streaming response has no readable body.");
  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let text = "";
  let usage: GenerateResult["usage"];
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      const lines = buffer.split(/\r?\n/u);
      buffer = lines.pop() ?? "";
      for (const line of lines) {
        if (!line.startsWith("data:")) continue;
        const data = line.slice(5).trim();
        if (!data || data === "[DONE]") continue;
        let parsed: unknown;
        try { parsed = JSON.parse(data); } catch { continue; }
        if (!isRecord(parsed)) continue;
        const choices = parsed.choices;
        if (Array.isArray(choices)) {
          const choice = choices[0];
          if (isRecord(choice) && isRecord(choice.delta) && typeof choice.delta.content === "string") {
            text += choice.delta.content;
          }
        }
        usage = parseUsage(parsed.usage) ?? usage;
        if (isRecord(parsed.error)) throw new Error("Provider streaming API returned an error event.");
      }
    }
  } finally {
    reader.releaseLock();
  }
  buffer += decoder.decode();
  if (buffer.startsWith("data:")) {
    const data = buffer.slice(5).trim();
    if (data && data !== "[DONE]") {
      try {
        const parsed: unknown = JSON.parse(data);
        if (isRecord(parsed) && Array.isArray(parsed.choices)) {
          const choice = parsed.choices[0];
          if (isRecord(choice) && isRecord(choice.delta) && typeof choice.delta.content === "string") text += choice.delta.content;
        }
        if (isRecord(parsed)) usage = parseUsage(parsed.usage) ?? usage;
      } catch {
        // Ignore a partial/invalid trailing SSE line.
      }
    }
  }
  if (!text.trim()) throw new Error("Provider streaming response contained no text.");
  return usage ? { text, usage } : { text };
}

function parseUsage(value: unknown): GenerateResult["usage"] {
  if (!isRecord(value)) return undefined;
  const result: NonNullable<GenerateResult["usage"]> = {};
  if (typeof value.prompt_tokens === "number") result.promptTokens = value.prompt_tokens;
  if (typeof value.completion_tokens === "number") result.completionTokens = value.completion_tokens;
  if (typeof value.total_tokens === "number") result.totalTokens = value.total_tokens;
  return result;
}

function parseRetryAfter(value: string | null): number | undefined {
  if (!value) return undefined;
  const seconds = Number(value);
  if (Number.isFinite(seconds)) return Math.max(0, seconds * 1000);
  const date = Date.parse(value);
  return Number.isFinite(date) ? Math.max(0, date - Date.now()) : undefined;
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}
