import type { BotAction, ChatLine, ControlSystemPort, GameObservation, MemoryPort, Position, ProtectedArea } from '../types.js';

const OWNER_COMMAND = /^!bot\s+(pause|resume|stop|status)$/i;
const WORLD_TARGETED = new Set(['dig_nearby', 'collect_block', 'place_block', 'activate_block']);
const isInside = (point: Position, area: ProtectedArea): boolean =>
  point.x >= Math.min(area.min.x, area.max.x) && point.x <= Math.max(area.min.x, area.max.x)
  && point.y >= Math.min(area.min.y, area.max.y) && point.y <= Math.max(area.min.y, area.max.y)
  && point.z >= Math.min(area.min.z, area.max.z) && point.z <= Math.max(area.min.z, area.max.z);
const isPosition = (value: unknown): value is Position => {
  if (!value || typeof value !== 'object') return false;
  const point = value as Record<string, unknown>;
  return ['x', 'y', 'z'].every((axis) => typeof point[axis] === 'number' && Number.isFinite(point[axis]));
};

/** Returns true when a straight movement segment intersects an axis-aligned protected region. */
function segmentIntersectsArea(start: Position, end: Position, area: ProtectedArea): boolean {
  let low = 0;
  let high = 1;
  for (const axis of ['x', 'y', 'z'] as const) {
    const minimum = Math.min(area.min[axis], area.max[axis]);
    const maximum = Math.max(area.min[axis], area.max[axis]);
    const delta = end[axis] - start[axis];
    if (Math.abs(delta) < 1e-9) {
      if (start[axis] < minimum || start[axis] > maximum) return false;
      continue;
    }
    const first = (minimum - start[axis]) / delta;
    const second = (maximum - start[axis]) / delta;
    low = Math.max(low, Math.min(first, second));
    high = Math.min(high, Math.max(first, second));
    if (low > high) return false;
  }
  return high >= 0 && low <= 1;
}

export class ControlSystem implements ControlSystemPort {
  paused: boolean;
  emergencyStopped: boolean;
  private readonly owners: Set<string>;
  private readonly areas: ProtectedArea[];
  private readonly timestamps: number[] = [];
  private readonly seenChat = new Set<string>();

  constructor(private readonly memory: MemoryPort, owners: string[], private readonly limitPerMinute: number, areas: ProtectedArea[]) {
    this.owners = new Set(owners.map((name) => name.toLowerCase()));
    this.areas = areas;
    this.paused = memory.getRuntimeState('control.paused') === 'true';
    this.emergencyStopped = memory.getRuntimeState('control.emergency') === 'true';
  }

  processChat(chat: ChatLine[], stop: () => Promise<void>): void {
    for (const line of chat) {
      const chatKey = `${line.ts || ''}:${line.username || ''}:${line.message || ''}`;
      if (this.seenChat.has(chatKey)) continue;
      this.seenChat.add(chatKey);
      if (this.seenChat.size > 300) {
        const oldest = this.seenChat.values().next().value as string | undefined;
        if (oldest) this.seenChat.delete(oldest);
      }
      const username = String(line.username || '').toLowerCase();
      if (!this.owners.has(username)) continue;
      const match = String(line.message || '').trim().match(OWNER_COMMAND);
      if (!match) continue;
      const command = match[1]!.toLowerCase();
      if (command === 'pause') {
        this.pause(`owner:${username}`);
        void stop().catch((error: unknown) => {
          this.memory.event('pause_stop_error', { error: error instanceof Error ? error.message : String(error), owner: username });
        });
      }
      else if (command === 'resume') this.resume();
      else if (command === 'stop') {
        void this.emergencyStop(stop).catch((error: unknown) => {
          this.memory.event('emergency_stop_error', { error: error instanceof Error ? error.message : String(error) });
        });
      } else this.memory.event('control_status_requested', { owner: username, ...this.snapshot() });
    }
  }

  pause(reason = 'manual'): void {
    this.paused = true;
    this.memory.setRuntimeState('control.paused', 'true');
    this.memory.event('control_paused', { reason });
  }
  resume(): void {
    this.emergencyStopped = false;
    this.memory.setRuntimeState('control.emergency', 'false');
    this.paused = false;
    this.memory.setRuntimeState('control.paused', 'false');
    this.memory.event('control_resumed', {});
  }
  async emergencyStop(stop: () => Promise<void>): Promise<void> {
    this.emergencyStopped = true;
    this.paused = true;
    this.memory.setRuntimeState('control.emergency', 'true');
    this.memory.setRuntimeState('control.paused', 'true');
    this.memory.event('emergency_stop', {});
    await stop();
  }

  canExecute(action: BotAction, observation: GameObservation, capabilities: string[]): { allowed: boolean; reason?: string } {
    if (action.type !== 'chat' && action.type !== 'stop' && this.emergencyStopped) return { allowed: false, reason: 'emergency_stop' };
    if (action.type !== 'chat' && action.type !== 'stop' && this.paused) return { allowed: false, reason: 'paused' };
    if (!capabilities.includes(action.type) && action.type !== 'stop') return { allowed: false, reason: 'capability_not_supported' };

    const relevantAreas = this.areas.filter((area) => !area.world || area.world === '*' || area.world === String(observation.world || ''));
    if (relevantAreas.length && action.type !== 'chat' && action.type !== 'stop') {
      if (action.type === 'plugin_action') return { allowed: false, reason: 'protected_area_plugin_unverifiable' };
      const start = isPosition(observation.position) ? observation.position : null;
      let target: Position | null = isPosition(action.position) ? action.position : null;

      if (action.type === 'follow_player') {
        const player = (observation.nearbyEntities || []).find((entity) => {
          const candidate = entity as Record<string, unknown>;
          return candidate.username === action.username;
        }) as Record<string, unknown> | undefined;
        target = isPosition(player?.position) ? player.position : null;
      }

      // Require explicit target coordinates; a stale crosshair observation can change
      // while the model is thinking or after a preceding look/movement action.
      if (WORLD_TARGETED.has(action.type) && !isPosition(action.position)) {
        return { allowed: false, reason: 'protected_area_target_unverifiable' };
      }
      if (WORLD_TARGETED.has(action.type) && !target) {
        return { allowed: false, reason: 'protected_area_target_unverifiable' };
      }
      if ((action.type === 'move_to' || action.type === 'follow_player') && !target) {
        return { allowed: false, reason: 'protected_area_route_unverifiable' };
      }
      if (target) {
        if (action.type === 'place_block') target = { ...target, y: target.y + 1 };
        for (const area of relevantAreas) {
          // Permit escape from a protected region; do not permit entering or crossing one.
          if (isInside(target, area)) return { allowed: false, reason: `protected_area:${area.name}` };
          if (start && !isInside(start, area) && segmentIntersectsArea(start, target, area)) {
            return { allowed: false, reason: `protected_area_route:${area.name}` };
          }
        }
      } else if (start) {
        const area = relevantAreas.find((entry) => isInside(start, entry));
        if (area) return { allowed: false, reason: `protected_area:${area.name}` };
      }
    }

    const now = Date.now();
    while (this.timestamps.length && now - this.timestamps[0]! > 60_000) this.timestamps.shift();
    if (action.type !== 'chat' && action.type !== 'stop') {
      if (this.timestamps.length >= this.limitPerMinute) return { allowed: false, reason: 'action_rate_limit' };
      this.timestamps.push(now);
    }
    return { allowed: true };
  }

  snapshot(): Record<string, unknown> {
    return { paused: this.paused, emergencyStopped: this.emergencyStopped, ownersConfigured: this.owners.size,
      protectedAreas: this.areas.map((area) => area.name), actionLimitPerMinute: this.limitPerMinute,
      actionsLastMinute: this.timestamps.length };
  }
}
