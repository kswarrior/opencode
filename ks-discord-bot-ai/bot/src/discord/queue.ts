import { logger } from "../utils/logger.js";

export type QueueOfferResult = "accepted" | "duplicate" | "full";

export interface QueueItem<T> {
  id: string;
  timestamp: number;
  value: T;
  alreadyRecorded: boolean;
}

/** Single-worker queue with a short ingestion batch for near-simultaneous Discord events. */
export class SerializedQueue<T> {
  private readonly staging: QueueItem<T>[] = [];
  private readonly pending: QueueItem<T>[] = [];
  private readonly knownIds = new Set<string>();
  private readonly knownIdOrder: string[] = [];
  private ingestionTimer: NodeJS.Timeout | undefined;
  private running = false;
  private stopped = false;
  private idleResolvers: Array<() => void> = [];

  constructor(
    private readonly capacity: number,
    private readonly ingestionWindowMs: number,
    private readonly processItem: (item: T) => Promise<void>,
    private readonly onAccepted: (item: T) => void,
    private readonly idOf: (item: T) => string,
    private readonly timestampOf: (item: T) => number,
  ) {
    if (!Number.isInteger(capacity) || capacity < 1) throw new Error("Queue capacity must be positive.");
  }

  enqueue(value: T, alreadyRecorded = false): QueueOfferResult {
    if (this.stopped) return "full";
    const id = this.idOf(value);
    if (this.knownIds.has(id)) return "duplicate";
    if (this.staging.length + this.pending.length >= this.capacity) return "full";
    this.rememberId(id);
    this.staging.push({ id, timestamp: this.timestampOf(value), value, alreadyRecorded });
    this.scheduleFlush();
    return "accepted";
  }

  markPreviouslySeen(ids: Iterable<string>): void {
    for (const id of ids) {
      if (!this.knownIds.has(id)) this.rememberId(id);
    }
  }

  async waitForIdle(): Promise<void> {
    if (!this.running && this.staging.length === 0 && this.pending.length === 0) return;
    await new Promise<void>((resolve) => this.idleResolvers.push(resolve));
  }

  stop(): void {
    this.stopped = true;
    if (this.ingestionTimer) clearTimeout(this.ingestionTimer);
    this.ingestionTimer = undefined;
    this.flush();
  }

  get pendingCount(): number {
    return this.staging.length + this.pending.length;
  }

  private scheduleFlush(): void {
    if (this.ingestionTimer) return;
    if (this.ingestionWindowMs === 0) {
      this.flush();
      return;
    }
    this.ingestionTimer = setTimeout(() => {
      this.ingestionTimer = undefined;
      this.flush();
    }, this.ingestionWindowMs);
  }

  private flush(): void {
    if (this.staging.length === 0) {
      this.resolveIdleIfNeeded();
      return;
    }
    const batch = this.staging.splice(0).sort((a, b) => {
      if (a.timestamp !== b.timestamp) return a.timestamp - b.timestamp;
      return compareIds(a.id, b.id);
    });
    // Append and start the worker one item at a time. The first request snapshots
    // memory before later members in this same batch are appended.
    for (const item of batch) {
      if (!item.alreadyRecorded) this.onAccepted(item.value);
      this.pending.push(item);
      this.ensureDrain();
    }
  }

  private ensureDrain(): void {
    if (this.running || this.pending.length === 0) return;
    this.running = true;
    void this.drain();
  }

  private async drain(): Promise<void> {
    try {
      while (this.pending.length > 0) {
        const item = this.pending.shift();
        if (!item) continue;
        try {
          await this.processItem(item.value);
        } catch (error) {
          logger.error("Queue item failed; continuing with the next item", error);
        }
      }
    } finally {
      this.running = false;
      if (this.pending.length > 0) this.ensureDrain();
      else this.resolveIdleIfNeeded();
    }
  }

  private rememberId(id: string): void {
    this.knownIds.add(id);
    this.knownIdOrder.push(id);
    // Keep duplicate protection bounded for long-running processes.
    if (this.knownIdOrder.length > 20000) {
      const expired = this.knownIdOrder.shift();
      if (expired) this.knownIds.delete(expired);
    }
  }

  private resolveIdleIfNeeded(): void {
    if (this.running || this.staging.length > 0 || this.pending.length > 0) return;
    for (const resolve of this.idleResolvers.splice(0)) resolve();
  }
}

function compareIds(a: string, b: string): number {
  try {
    const left = BigInt(a);
    const right = BigInt(b);
    return left < right ? -1 : left > right ? 1 : 0;
  } catch {
    return a.localeCompare(b);
  }
}
