import type { BotAction, GameObservation, RecoverySystemPort } from '../types.js';

/** Bounded recovery detector; it reports incidents and leaves hazardous decisions to the agent. */
export class RecoverySystem implements RecoverySystemPort {
  private lastPosition: {x:number;y:number;z:number} | null = null;
  private stagnantTicks = 0;
  private previousHealth: number | null = null;
  private wasDead = false;
  private consecutiveFailures = 0;
  private disconnects = 0;
  private lastIncidentAt = 0;
  private lastDisconnectReason: string | null = null;

  constructor(private readonly stuckThresholdTicks: number, private readonly maxActionFailures: number) {}

  observe(observation: GameObservation): Array<{ type: string; details: Record<string, unknown> }> {
    const incidents: Array<{type:string;details:Record<string,unknown>}> = [];
    const health = typeof observation.health === 'number' ? observation.health : null;
    const dead = observation.dead === true || (health !== null && health <= 0);
    if (dead && !this.wasDead) incidents.push({ type: 'death_detected', details: { previousHealth: this.previousHealth, health } });
    this.wasDead = dead;
    this.previousHealth = health;
    if (observation.position) {
      const position = observation.position;
      if (this.lastPosition && Math.floor(position.x) === Math.floor(this.lastPosition.x)
        && Math.floor(position.y) === Math.floor(this.lastPosition.y) && Math.floor(position.z) === Math.floor(this.lastPosition.z)) {
        const navigation = observation.navigation as {status?: string} | undefined;
        if (navigation?.status === 'moving' || navigation?.status === 'following') this.stagnantTicks += 1;
      } else this.stagnantTicks = 0;
      this.lastPosition = { ...position };
      const navigation = observation.navigation as {status?: string} | undefined;
      const pathFailed = navigation?.status === 'stuck' || navigation?.status === 'noPath' || navigation?.status === 'timeout';
      if ((pathFailed || this.stagnantTicks >= this.stuckThresholdTicks) && Date.now() - this.lastIncidentAt > 10000) {
        incidents.push({ type: 'stuck_detected', details: { position, stagnantTicks: this.stagnantTicks, pathStatus: navigation?.status || 'unknown' } });
        this.stagnantTicks = 0;
        this.lastIncidentAt = Date.now();
      }
    }
    if (!observation.connected) incidents.push({ type: 'connection_unavailable', details: {} });
    return incidents;
  }

  disconnect(reason: string): void {
    this.disconnects += 1;
    this.lastDisconnectReason = String(reason || 'connection lost').slice(0, 500);
    this.lastPosition = null;
    this.stagnantTicks = 0;
    this.consecutiveFailures = 0;
    this.wasDead = false;
  }

  recordActionFailure(_action: BotAction, _error: string): boolean {
    this.consecutiveFailures += 1;
    return this.consecutiveFailures >= this.maxActionFailures;
  }
  recordActionSuccess(): void { this.consecutiveFailures = 0; }
  snapshot(): Record<string, unknown> {
    return { stagnantTicks: this.stagnantTicks, consecutiveFailures: this.consecutiveFailures,
      disconnects: this.disconnects, lastDisconnectReason: this.lastDisconnectReason, lastPosition: this.lastPosition };
  }
}
