export type MetricLogLevel = "debug" | "info" | "warn" | "error";

export interface MetricLogEntry {
  timestamp: number;
  level: MetricLogLevel;
  message: string;
}

export interface AiUsageInput {
  promptTokens?: number;
  completionTokens?: number;
  totalTokens?: number;
}

export interface AiRequestTracker {
  succeed(usage?: AiUsageInput): void;
  fail(): void;
}

export interface QueueOfferCounters {
  accepted: number;
  duplicates: number;
  rejected: number;
}

export interface QueueProcessCounters {
  processed: number;
  failed: number;
}

export interface AiCounters {
  requests: number;
  succeeded: number;
  failed: number;
  inFlight: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  totalLatencyMs: number;
  lastLatencyMs: number;
  averageLatencyMs: number;
  latencyHistory: number[];
}

export interface MetricsSnapshot {
  generatedAt: number;
  startedAt: number;
  uptimeSeconds: number;
  fatalError: string | null;
  logs: MetricLogEntry[];
  queue: {
    capacity: number;
    depth: number;
    active: boolean;
    offers: QueueOfferCounters;
    processing: QueueProcessCounters;
  };
  ai: AiCounters;
  bot: {
    messagesDelivered: number;
    activeConversations: number;
  };
}

const MAX_LOG_ENTRIES = 200;
const MAX_LATENCY_POINTS = 40;

class BotMetrics {
  readonly startedAt = Date.now();

  private logs: MetricLogEntry[] = [];
  private queueCapacity = 0;
  private queueDepth = 0;
  private queueActive = false;
  private readonly queueOffers: QueueOfferCounters = { accepted: 0, duplicates: 0, rejected: 0 };
  private readonly queueProcessing: QueueProcessCounters = { processed: 0, failed: 0 };
  private readonly ai: Omit<AiCounters, "averageLatencyMs"> = {
    requests: 0,
    succeeded: 0,
    failed: 0,
    inFlight: 0,
    promptTokens: 0,
    completionTokens: 0,
    totalTokens: 0,
    totalLatencyMs: 0,
    lastLatencyMs: 0,
    latencyHistory: [],
  };
  private messagesDelivered = 0;
  private fatalError: string | null = null;
  private conversationCounter: (() => number) | undefined;

  recordLog(level: MetricLogLevel, message: string): void {
    this.logs.push({
      timestamp: Date.now(),
      level,
      message: message.length > 400 ? `${message.slice(0, 397)}...` : message,
    });
    if (this.logs.length > MAX_LOG_ENTRIES) {
      this.logs.splice(0, this.logs.length - MAX_LOG_ENTRIES);
    }
  }

  setQueueCapacity(capacity: number): void {
    this.queueCapacity = capacity;
  }

  recordQueueOffer(result: "accepted" | "duplicate" | "full"): void {
    if (result === "accepted") this.queueOffers.accepted += 1;
    else if (result === "duplicate") this.queueOffers.duplicates += 1;
    else this.queueOffers.rejected += 1;
  }

  setQueueState(depth: number, active: boolean): void {
    this.queueDepth = depth;
    this.queueActive = active;
  }

  recordQueueProcessed(success: boolean): void {
    if (success) this.queueProcessing.processed += 1;
    else this.queueProcessing.failed += 1;
  }

  recordMessagesDelivered(count: number): void {
    if (count <= 0) return;
    this.messagesDelivered += count;
  }

  markFatal(message: string): void {
    this.fatalError = message;
  }

  registerConversationCounter(counter: () => number): void {
    this.conversationCounter = counter;
  }

  beginAiRequest(): AiRequestTracker {
    this.ai.requests += 1;
    this.ai.inFlight += 1;
    const startedAt = Date.now();
    let settled = false;

    const settle = (success: boolean, usage?: AiUsageInput): void => {
      if (settled) return;
      settled = true;
      this.ai.inFlight = Math.max(0, this.ai.inFlight - 1);
      const latency = Math.max(0, Date.now() - startedAt);
      this.ai.lastLatencyMs = latency;
      this.ai.totalLatencyMs += latency;
      this.ai.latencyHistory.push(latency);
      if (this.ai.latencyHistory.length > MAX_LATENCY_POINTS) {
        this.ai.latencyHistory.splice(0, this.ai.latencyHistory.length - MAX_LATENCY_POINTS);
      }
      if (!success) {
        this.ai.failed += 1;
        return;
      }
      this.ai.succeeded += 1;
      if (!usage) return;
      const prompt = usage.promptTokens ?? 0;
      const completion = usage.completionTokens ?? 0;
      const total = usage.totalTokens ?? prompt + completion;
      this.ai.promptTokens += prompt;
      this.ai.completionTokens += completion;
      this.ai.totalTokens += total;
    };

    return {
      succeed: (usage?: AiUsageInput): void => settle(true, usage),
      fail: (): void => settle(false),
    };
  }

  snapshot(): MetricsSnapshot {
    const finished = this.ai.succeeded + this.ai.failed;
    return {
      generatedAt: Date.now(),
      startedAt: this.startedAt,
      uptimeSeconds: Math.floor((Date.now() - this.startedAt) / 1000),
      fatalError: this.fatalError,
      logs: this.logs.map((entry) => ({ ...entry })),
      queue: {
        capacity: this.queueCapacity,
        depth: this.queueDepth,
        active: this.queueActive,
        offers: { ...this.queueOffers },
        processing: { ...this.queueProcessing },
      },
      ai: {
        ...this.ai,
        latencyHistory: [...this.ai.latencyHistory],
        averageLatencyMs: finished > 0 ? Math.round(this.ai.totalLatencyMs / finished) : 0,
      },
      bot: {
        messagesDelivered: this.messagesDelivered,
        activeConversations: this.readConversationCount(),
      },
    };
  }

  private readConversationCount(): number {
    if (!this.conversationCounter) return 0;
    try {
      return this.conversationCounter();
    } catch {
      return 0;
    }
  }
}

export const metrics = new BotMetrics();
