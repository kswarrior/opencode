export type ConversationRole = "user" | "assistant";

export interface ConversationEntry {
  id: string;
  role: ConversationRole;
  content: string;
  authorId: string;
  authorName: string;
  timestamp: number;
  replyToId?: string;
  replyToAuthor?: string;
  source: "member" | "bot";
  imageUrls?: string[];
}

export class MemoryManager {
  private entries: ConversationEntry[] = [];
  private readonly knownIds = new Set<string>();

  constructor(private readonly maxEntries: number) {
    if (!Number.isInteger(maxEntries) || maxEntries < 1) throw new Error("maxEntries must be a positive integer.");
  }

  append(entry: ConversationEntry): boolean {
    if (this.knownIds.has(entry.id)) return false;
    const copy: ConversationEntry = entry.imageUrls
      ? { ...entry, imageUrls: [...entry.imageUrls] }
      : { ...entry };
    // Insert by timestamp + Discord snowflake so out-of-order gateway delivery
    // cannot leave the shared channel history chronologically scrambled.
    let low = 0;
    let high = this.entries.length;
    while (low < high) {
      const middle = Math.floor((low + high) / 2);
      const existing = this.entries[middle];
      if (existing && compareEntries(existing, copy) <= 0) low = middle + 1;
      else high = middle;
    }
    this.entries.splice(low, 0, copy);
    this.knownIds.add(entry.id);
    // Exactly one oldest-entry removal for every append that takes the array over its cap.
    if (this.entries.length > this.maxEntries) {
      const removed = this.entries.shift();
      if (removed) this.knownIds.delete(removed.id);
    }
    return true;
  }

  loadRecovered(entries: ConversationEntry[]): void {
    const sorted = [...entries].sort(compareEntries);
    this.entries = [];
    this.knownIds.clear();
    for (const entry of sorted) this.append(entry);
  }

  has(id: string): boolean {
    return this.knownIds.has(id);
  }

  snapshot(): readonly ConversationEntry[] {
    return this.entries.map((entry) => entry.imageUrls
      ? { ...entry, imageUrls: [...entry.imageUrls] }
      : { ...entry });
  }

  get size(): number {
    return this.entries.length;
  }
}

export function compareEntries(a: Pick<ConversationEntry, "timestamp" | "id">, b: Pick<ConversationEntry, "timestamp" | "id">): number {
  if (a.timestamp !== b.timestamp) return a.timestamp - b.timestamp;
  // Discord snowflakes are decimal strings and therefore compare by BigInt.
  try {
    const left = BigInt(a.id);
    const right = BigInt(b.id);
    return left < right ? -1 : left > right ? 1 : 0;
  } catch {
    return a.id.localeCompare(b.id);
  }
}
