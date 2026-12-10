import type { MemoryPort, MemoryScope, ScopedMemory } from '../types.js';

/** Scope-aware facade. SQLite remains the single source of truth. */
export class AdvancedMemoryManager {
  constructor(private readonly store: MemoryPort) {}

  shortTerm(world: string, content: string, ttlMs = 6 * 60 * 60 * 1000): void {
    this.store.remember('short_term', world, content, 45, ttlMs);
  }
  longTerm(content: string, importance = 75): void {
    this.store.remember('long_term', 'global', content, importance);
  }
  player(name: string, content: string, importance = 60): void {
    this.store.remember('player', name.toLowerCase(), content, importance);
  }
  world(world: string, content: string, importance = 70): void {
    this.store.remember('world', world, content, importance);
  }
  recall(scope: MemoryScope, key: string, limit = 20): ScopedMemory[] { return this.store.recall(scope, key, limit); }
  restoreSession(world: string): { snapshot: Record<string, unknown> | null; shortTerm: ScopedMemory[]; longTerm: ScopedMemory[]; world: ScopedMemory[] } {
    return {
      snapshot: this.store.latestSnapshot(world),
      shortTerm: this.recall('short_term', world, 20),
      longTerm: this.recall('long_term', 'global', 15),
      world: this.recall('world', world, 20),
    };
  }
  cleanup(): number { return this.store.cleanupMemory(120); }
}
