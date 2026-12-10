import type { GameObservation, MemoryPort, Position, WorldPoint, WorldIntelligencePort } from '../types.js';

const RESOURCE_PATTERN = /(ore|log|wood|stone|coal|iron|gold|diamond|emerald|lapis|redstone|ancient_debris|obsidian|clay|sand|gravel|copper)/i;
const DANGER_PATTERN = /(creeper|zombie|skeleton|spider|witch|warden|pillager|phantom|drowned|blaze|enderman)/i;
const isPosition = (value: unknown): value is Position => {
  if (!value || typeof value !== 'object') return false;
  const point = value as Record<string, unknown>;
  return [point.x, point.y, point.z].every((n) => typeof n === 'number' && Number.isFinite(n));
};

/** Chunk-level explored-area index plus persistent POIs/resources/players/dangers. */
export class WorldIntelligence implements WorldIntelligencePort {
  private readonly lastCellByWorld = new Map<string,string>();
  private readonly observedPointAt = new Map<string,number>();
  constructor(private readonly memory: MemoryPort) {}

  private recordObservedPoint(world: string, point: WorldPoint): void {
    const { x, y, z } = point.position;
    const key = [world, point.category, point.name, Math.floor(x / 2), Math.floor(y / 2), Math.floor(z / 2)].join('|');
    const now = Date.now();
    const previous = this.observedPointAt.get(key) || 0;
    if (now - previous < 60_000) return;
    this.observedPointAt.set(key, now);
    // Keep the cache bounded during very long exploration sessions.
    if (this.observedPointAt.size > 20_000) {
      const oldest = this.observedPointAt.keys().next().value;
      if (oldest) this.observedPointAt.delete(oldest);
    }
    this.memory.recordWorldPoint(world, point);
  }

  observe(world: string, observation: GameObservation): void {
    if (!observation.position || !isPosition(observation.position)) return;
    const dimension = String(observation.dimension ?? 'unknown');
    const cellX = Math.floor(observation.position.x / 16);
    const cellZ = Math.floor(observation.position.z / 16);
    const cellKey = `${dimension}:${cellX}:${cellZ}`;
    // Count an entry/revisit, not every decision-loop poll while standing still.
    if (this.lastCellByWorld.get(world) !== cellKey) {
      this.memory.recordWorldCell(world, dimension, cellX, cellZ, {
        playerPosition: observation.position,
        health: observation.health ?? null,
        food: observation.food ?? null,
        visibleBlocks: observation.nearbyBlocks?.length ?? 0,
        visibleEntities: observation.nearbyEntities?.length ?? 0,
        observedAt: new Date().toISOString(),
      });
      this.lastCellByWorld.set(world, cellKey);
    }

    for (const block of observation.nearbyBlocks || []) {
      const name = String(block.name || '');
      const position = block.position;
      if (name && RESOURCE_PATTERN.test(name) && isPosition(position)) {
        this.recordObservedPoint(world, { category: 'resource', name, position, confidence: 0.55, details: { observed: 'nearby block scan' } });
      }
    }
    for (const entity of observation.nearbyEntities || []) {
      const record = entity as Record<string, unknown>;
      const name = String(record.username || record.type || record.name || 'unknown');
      const position = record.position;
      if (!isPosition(position)) continue;
      if (record.username) this.recordObservedPoint(world, { category: 'player', name, position, confidence: 0.8 });
      else if (DANGER_PATTERN.test(name)) this.recordObservedPoint(world, { category: 'danger', name, position, confidence: 0.65 });
    }
  }

  addPoint(world: string, point: WorldPoint): void { this.memory.recordWorldPoint(world, point); }

  summary(world: string): Record<string, unknown> {
    const cells = this.memory.listWorldCells(world, 1200);
    const points = this.memory.listWorldPoints(world, 400);
    const byCategory = points.reduce<Record<string, number>>((counts, point) => {
      counts[point.category] = (counts[point.category] || 0) + 1;
      return counts;
    }, {});
    return {
      world,
      exploredCells: cells.length,
      recentCells: cells.slice(0, 40),
      pointsOfInterest: points.slice(0, 100),
      pointsByCategory: byCategory,
    };
  }
}
