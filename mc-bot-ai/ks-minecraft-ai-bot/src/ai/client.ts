import type { AiEndpointConfig, AIClient, AIUsage } from '../types.js';

export interface ChatMessage { role: 'system' | 'user' | 'assistant'; content: string; }
export interface CompletionOptions { temperature?: number; maxTokens?: number; json?: boolean; timeoutMs?: number; retries?: number; signal?: AbortSignal; }
interface OpenAIResponse {
  choices?: Array<{ message?: { content?: string | Array<{ type?: string; text?: string }> | null } }>;
  usage?: { prompt_tokens?: number; completion_tokens?: number; total_tokens?: number };
}
const wait = (ms: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, ms));

export class OpenAICompatibleClient implements AIClient {
  readonly baseUrl: string;
  readonly apiKey: string;
  readonly model: string;
  readonly role: string;
  private metrics = { promptTokens: 0, completionTokens: 0, requests: 0, failures: 0, retries: 0, lastError: undefined as string | undefined };

  constructor(config: AiEndpointConfig, role: string) {
    this.baseUrl = (config.baseUrl || '').replace(/\/+$/, '');
    this.apiKey = config.apiKey || '';
    this.model = config.model || '';
    this.role = role;
  }
  get configured(): boolean { return Boolean(this.baseUrl && this.model); }
  sameEndpoint(other: AIClient | undefined): boolean {
    if (!other || !(other instanceof OpenAICompatibleClient)) return false;
    return this.baseUrl === other.baseUrl && this.apiKey === other.apiKey && this.model === other.model;
  }
  usage(): AIUsage { return { role: this.role, model: this.model, ...this.metrics }; }

  async complete(messages: ChatMessage[], options: CompletionOptions = {}): Promise<string> {
    if (!this.configured) throw new Error(`AI role "${this.role}" is not configured (BASE_URL/MODEL missing)`);
    const temperature = options.temperature ?? 0.2;
    const maxTokens = options.maxTokens ?? 900;
    const timeoutMs = Math.max(1000, Math.min(120000, options.timeoutMs ?? 35000));
    const maxRetries = Math.max(0, Math.min(4, options.retries ?? 2));
    const url = `${this.baseUrl}/chat/completions`;
    const headers: Record<string,string> = { 'content-type':'application/json', ...(this.apiKey ? { authorization:`Bearer ${this.apiKey}` } : {}) };
    let includeFormat = options.json !== false;
    let attempt = 0;
    let lastError = 'unknown AI error';

    while (attempt <= maxRetries) {
      this.metrics.requests += 1;
      try {
        const response = await fetch(url, {
          method: 'POST', headers,
          body: JSON.stringify({ model:this.model, messages, temperature, max_tokens:maxTokens,
            ...(includeFormat ? {response_format:{type:'json_object'}} : {}) }),
          signal: options.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(timeoutMs)]) : AbortSignal.timeout(timeoutMs),
        });
        const raw = await response.text();
        if (!response.ok) {
          if (includeFormat && [400,404,422].includes(response.status)
            && /response_format|json_object|unknown parameter|unsupported/i.test(raw)) {
            includeFormat = false;
            continue;
          }
          lastError = `AI ${this.role} HTTP ${response.status}: ${raw.slice(0,500)}`;
          const retryable = response.status === 408 || response.status === 409 || response.status === 429 || response.status >= 500;
          if (!retryable || attempt >= maxRetries) throw new Error(lastError);
          const retryAfter = Number(response.headers.get('retry-after'));
          const backoff = Number.isFinite(retryAfter) && retryAfter > 0 ? Math.min(3000,retryAfter*1000) : Math.min(2500,350 * (2 ** attempt));
          attempt += 1; this.metrics.retries += 1; await wait(backoff); continue;
        }
        let data: OpenAIResponse;
        try { data = JSON.parse(raw) as OpenAIResponse; }
        catch { throw new Error(`AI ${this.role} returned invalid JSON response envelope`); }
        this.metrics.promptTokens += Math.max(0, Number(data.usage?.prompt_tokens) || 0);
        this.metrics.completionTokens += Math.max(0, Number(data.usage?.completion_tokens) || 0);
        this.metrics.lastError = undefined;
        const content = data.choices?.[0]?.message?.content;
        if (typeof content === 'string') return content;
        if (Array.isArray(content)) return content.filter((part) => part.type === 'text').map((part) => part.text || '').join('\n');
        throw new Error(`AI ${this.role} response did not contain message content`);
      } catch (error) {
        lastError = error instanceof Error ? error.message : String(error);
        const retryable = !options.signal?.aborted && error instanceof Error && (error.name === 'AbortError' || error.name === 'TimeoutError'
          || /fetch failed|network|socket|ECONNRESET|ETIMEDOUT|EAI_AGAIN/i.test(error.message));
        if (!retryable || attempt >= maxRetries) break;
        attempt += 1; this.metrics.retries += 1; await wait(Math.min(2500,350 * (2 ** (attempt - 1))));
      }
    }
    this.metrics.failures += 1;
    this.metrics.lastError = lastError;
    throw new Error(lastError);
  }

  async json<T = Record<string, unknown>>(system: string, user: string, options: CompletionOptions = {}): Promise<T> {
    const content = await this.complete([
      { role:'system', content:`${system}\nReturn a single JSON object. Do not wrap it in Markdown.` },
      { role:'user', content:user },
    ], options);
    const cleaned = content.trim().replace(/^```(?:json)?\s*/i,'').replace(/\s*```$/,'').trim();
    try { return JSON.parse(cleaned) as T; }
    catch { throw new Error(`AI ${this.role} returned malformed JSON: ${cleaned.slice(0,220)}`); }
  }
}
