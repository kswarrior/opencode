import { OpenAICompatibleClient } from './client.js';
import type { AiRoleConfig, AIRouterPort, AIUsageRecord, RoleName } from '../types.js';

export class AIRouter implements AIRouterPort {
  readonly roles: Record<RoleName, OpenAICompatibleClient>;
  private readonly pendingUsage: AIUsageRecord[] = [];
  private readonly timeoutMs: number;
  private readonly retries: number;
  private readonly maxFallbacks: number;

  constructor(config: { roles: AiRoleConfig; timeoutMs?: number; retries?: number; maxFallbacks?: number }) {
    this.roles = Object.fromEntries(Object.entries(config.roles).map(([role, settings]) => [role, new OpenAICompatibleClient(settings, role)])) as Record<RoleName, OpenAICompatibleClient>;
    this.timeoutMs = Math.max(1000, Math.min(120000, config.timeoutMs ?? 20000));
    this.retries = Math.max(0, Math.min(4, config.retries ?? 1));
    this.maxFallbacks = Math.max(0, Math.min(10, config.maxFallbacks ?? 1));
  }
  get(role: RoleName): OpenAICompatibleClient { return this.roles[role] ?? this.roles.planning; }
  isSpecialized(role: RoleName): boolean {
    const client = this.get(role);
    return client.configured && !client.sameEndpoint(this.get('planning'));
  }

  /** Role-first request with bounded fallback through distinct configured endpoints. */
  async requestJSON<T = Record<string, unknown>>(
    role: RoleName, system: string, user: string,
    options: { temperature?: number; maxTokens?: number; json?: boolean; timeoutMs?: number; retries?: number; signal?: AbortSignal } = {},
  ): Promise<T> {
    if (options.signal?.aborted) throw options.signal.reason instanceof Error ? options.signal.reason : new Error('AI request aborted');
    const order: RoleName[] = [role, 'planning', 'chat', 'navigation', 'combat', 'building', 'mining_crafting', 'survival', 'memory', 'learning', 'vision'];
    const attempted = new Set<string>();
    let endpointAttempts = 0;
    let lastError: unknown = new Error(`No configured model for role ${role}`);
    for (const candidateRole of order) {
      if (options.signal?.aborted) throw options.signal.reason instanceof Error ? options.signal.reason : new Error('AI request aborted');
      const client = this.get(candidateRole);
      const key = `${client.baseUrl}|${client.model}|${client.apiKey}`;
      if (!client.configured || attempted.has(key)) continue;
      if (endpointAttempts > this.maxFallbacks) break;
      attempted.add(key);
      endpointAttempts += 1;
      const before = client.usage();
      try {
        const result = await client.json<T>(system, user, { ...options, timeoutMs: options.timeoutMs ?? this.timeoutMs, retries: options.retries ?? this.retries });
        const usage = client.usage();
        this.pendingUsage.push({ role, model: usage.model, promptTokens: usage.promptTokens - before.promptTokens, completionTokens: usage.completionTokens - before.completionTokens, retries: usage.retries - before.retries, failed: false });
        return result;
      } catch (error) {
        lastError = error;
        const usage = client.usage();
        this.pendingUsage.push({ role, model: usage.model, promptTokens: usage.promptTokens - before.promptTokens, completionTokens: usage.completionTokens - before.completionTokens, retries: usage.retries - before.retries, failed: true });
      }
    }
    throw lastError instanceof Error ? lastError : new Error(String(lastError));
  }

  drainUsage(): AIUsageRecord[] { return this.pendingUsage.splice(0, this.pendingUsage.length); }

  status(): Record<string, { configured: boolean; model: string | null; usesSharedPlanningEndpoint: boolean; requests: number; failures: number; promptTokens: number; completionTokens: number }> {
    return Object.fromEntries(Object.entries(this.roles).map(([role, client]) => {
      const usage = client.usage();
      return [role, {
        configured: client.configured, model: client.model || null,
        usesSharedPlanningEndpoint: !this.isSpecialized(role as RoleName) && role !== 'planning',
        requests: usage.requests, failures: usage.failures, promptTokens: usage.promptTokens, completionTokens: usage.completionTokens,
      }];
    }));
  }
}
