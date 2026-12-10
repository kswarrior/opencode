import { capabilityDescription } from './capabilities.js';
import { createRequire } from 'node:module';
import type { ActionResult, BotAction, BotConfig, ChatLine, GameObservation, Position } from '../types.js';
import type { Logger } from '../types.js';
import { errorMessage } from '../utils/errors.js';

interface BedrockClient {
  on(event: string, listener: (...args: any[]) => void): this;
  once(event: string, listener: (...args: any[]) => void): this;
  queue(packetName: string, payload: Record<string, unknown>): void;
  close(): void;
}
interface BedrockEntity {
  id: string;
  type: string;
  name?: string;
  position: Position;
}
type Packet = Record<string, unknown>;
const require = createRequire(import.meta.url);
const bedrock = require('bedrock-protocol') as { createClient(options: Record<string, unknown>): BedrockClient };

const asPacket = (value: unknown): Packet => value && typeof value === 'object' ? value as Packet : {};
const diagnosticValue = (value: unknown): string => {
  if (value instanceof Error) return `${value.name}: ${value.message}`;
  if (typeof value === 'string') return value.slice(0, 500);
  if (value == null) return 'no details';
  try { return JSON.stringify(value).slice(0, 500); } catch { return String(value).slice(0, 500); }
};
const isPosition = (value: unknown): value is Position => {
  if (!value || typeof value !== 'object') return false;
  const position = value as Record<string, unknown>;
  return typeof position.x === 'number' && Number.isFinite(position.x)
    && typeof position.y === 'number' && Number.isFinite(position.y)
    && typeof position.z === 'number' && Number.isFinite(position.z);
};

export class BedrockAdapter {
  private readonly config: BotConfig['server'];
  private readonly log: Logger;
  private client: BedrockClient | null = null;
  connected = false;
  private spawned = false;
  private lastChat: ChatLine[] = [];
  private entities = new Map<string, BedrockEntity>();
  private position: Position | null = null;
  private dimension: number | string | null = null;
  private health: number | null = null;
  private dead = false;
  private food: number | null = null;
  private selfRuntimeId: string | null = null;
  private lastError: string | null = null;
  private disconnectPromise: Promise<string> = Promise.resolve('not connected');
  private resolveDisconnect: ((reason: string) => void) | null = null;
  readonly worldName: string;

  constructor(config: BotConfig['server'], logger: Logger) {
    this.config = config;
    this.log = logger;
    this.worldName = `bedrock:${config.host}:${config.port}`;
  }

  async connect(): Promise<void> {
    this.connected = false;
    this.spawned = false;
    this.position = null;
    this.entities.clear();
    this.lastError = null;
    this.disconnectPromise = new Promise((resolve) => { this.resolveDisconnect = resolve; });
    let connectionStage = 'creating Bedrock client';
    this.log.info(
      `[Bedrock] Attempting connection to ${this.config.host}:${this.config.port} as ${this.config.username}`,
      `authentication=${this.config.bedrockOffline ? 'offline/no Microsoft login' : 'Microsoft/Xbox'}`,
      `version=${this.config.version || 'auto-detect'}`,
      `transport=${this.config.bedrockTransport || 'raknet'}${this.config.bedrockNethernetSignalling ? `/${this.config.bedrockNethernetSignalling}` : ''}`,
    );

    const options: Record<string, unknown> = {
      host: this.config.host,
      port: this.config.port,
      username: this.config.username,
      offline: this.config.bedrockOffline,
      // Route the library's join/kick diagnostics through the project's logger as well.
      conLog: (...values: unknown[]) => this.log.info('[bedrock-protocol]', ...values),
      connectTimeout: 15000,
      pingTimeout: 10000,
      ...(this.config.version ? { version: this.config.version } : {}),
      ...(this.config.bedrockProfilesFolder ? { profilesFolder: this.config.bedrockProfilesFolder } : {}),
      ...(this.config.bedrockTransport ? { transport: this.config.bedrockTransport } : {}),
      ...(this.config.bedrockNethernetSignalling || this.config.bedrockSignallingUrl ? {
        nethernet: {
          ...(this.config.bedrockNethernetSignalling ? { signalling: this.config.bedrockNethernetSignalling } : {}),
          ...(this.config.bedrockSignallingUrl ? { url: this.config.bedrockSignallingUrl } : {}),
        },
      } : {}),
    };
    this.log.info('[Bedrock] Creating protocol client; waiting for server advertisement and handshake.');
    this.client = bedrock.createClient(options) as BedrockClient;
    const client = this.client;
    client.on('status', (value: unknown) => {
      connectionStage = `login status: ${diagnosticValue(value)}`;
      this.log.info('[Bedrock] Connection status:', diagnosticValue(value));
    });
    client.on('connect_allowed', (value: unknown) => {
      connectionStage = `server advertisement received: ${diagnosticValue(value)}`;
      this.log.info('[Bedrock] Server responded to the Bedrock ping:', diagnosticValue(value));
    });
    client.on('session', (value: unknown) => {
      connectionStage = 'authenticated/session established; waiting for join';
      this.log.info('[Bedrock] Session established; waiting for the join event.');
    });
    client.on('login', () => {
      connectionStage = 'login completed; waiting for join';
      this.log.info('[Bedrock] Login event received.');
    });
    client.on('join', () => {
      this.connected = true;
      this.log.info('Bedrock session joined');
    });
    client.on('spawn', () => {
      this.spawned = true;
      this.dead = false;
      this.log.info('Bedrock player spawned');
    });
    client.on('kick', (value: unknown) => {
      const reason = diagnosticValue(value);
      this.connected = false;
      this.spawned = false;
      this.lastError = `server_kick: ${reason}`;
      connectionStage = this.lastError;
      this.log.error('[Bedrock] Server kicked/rejected the bot:', reason);
      this.resolveDisconnect?.(this.lastError);
    });
    client.on('disconnect', (value: unknown) => {
      const packet = asPacket(value);
      this.connected = false;
      this.spawned = false;
      this.lastError = String(packet.message || diagnosticValue(value) || 'disconnected');
      connectionStage = `disconnected: ${this.lastError}`;
      this.log.warn('[Bedrock] Disconnected:', this.lastError);
      this.resolveDisconnect?.(this.lastError);
    });
    client.on('close', (value: unknown) => {
      this.connected = false;
      this.spawned = false;
      this.lastError ??= 'socket closed';
      connectionStage = `socket closed: ${diagnosticValue(value)}`;
      this.log.warn('[Bedrock] Socket closed:', diagnosticValue(value));
      this.resolveDisconnect?.(this.lastError);
    });
    client.on('error', (error: unknown) => {
      this.lastError = errorMessage(error);
      connectionStage = `client error: ${this.lastError}`;
      this.log.error('[Bedrock] Client error:', this.lastError);
    });
    client.on('text', (value: unknown) => {
      const packet = asPacket(value);
      if (packet.source_name === this.config.username) return;
      this.lastChat.push({
        username: String(packet.source_name || 'server'),
        message: String(packet.message || '').slice(0, 500),
        ts: new Date().toISOString(),
      });
      this.lastChat = this.lastChat.slice(-40);
    });
    client.on('start_game', (value: unknown) => {
      const packet = asPacket(value);
      const dimension = packet.dimension;
      this.dimension = typeof dimension === 'string' || typeof dimension === 'number' ? dimension : null;
      this.selfRuntimeId = packet.runtime_entity_id != null ? String(packet.runtime_entity_id) : null;
      const candidatePosition = packet.player_position ?? packet.playerPosition;
      if (isPosition(candidatePosition)) this.position = candidatePosition;
    });
    client.on('move_player', (value: unknown) => {
      const packet = asPacket(value);
      if (!isPosition(packet.position)) return;
      const id = String(packet.runtime_id ?? '');
      if (!id) return;
      const entityPosition = { x: packet.position.x, y: packet.position.y, z: packet.position.z };
      this.entities.set(id, { id, position: entityPosition, type: 'player' });
      if (id === this.selfRuntimeId) this.position = entityPosition;
    });
    client.on('add_player', (value: unknown) => this.rememberEntity(asPacket(value), 'player'));
    client.on('add_actor', (value: unknown) => {
      const packet = asPacket(value);
      this.rememberEntity(packet, String(packet.type || 'actor'));
    });
    client.on('remove_actor', (value: unknown) => {
      const packet = asPacket(value);
      this.entities.delete(String(packet.entity_id));
    });
    client.on('set_health', (value: unknown) => {
      const packet = asPacket(value);
      if (typeof packet.health === 'number' && Number.isFinite(packet.health)) {
        this.health = packet.health;
        this.dead = packet.health <= 0;
      }
    });
    client.on('update_attributes', (value: unknown) => {
      const packet = asPacket(value);
      const attributes = Array.isArray(packet.attributes) ? packet.attributes : [];
      for (const value of attributes) {
        const attribute = asPacket(value);
        if (attribute.name === 'minecraft:health' && typeof attribute.current === 'number' && Number.isFinite(attribute.current)) {
          this.health = attribute.current;
          this.dead = attribute.current <= 0;
        }
        if (attribute.name === 'minecraft:player.hunger' && typeof attribute.current === 'number' && Number.isFinite(attribute.current)) {
          this.food = attribute.current;
        }
      }
    });

    await new Promise<void>((resolve, reject) => {
      let settled = false;
      const done = (error?: Error): void => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        if (error) reject(error); else resolve();
      };
      const timer = setTimeout(() => done(new Error(
        `Bedrock join timeout after 60 seconds; last connection stage: ${connectionStage}`,
      )), 60000);
      client.once('join', () => {
        connectionStage = 'joined; waiting for player spawn';
        this.log.info('[Bedrock] JOIN SUCCESS: server accepted the bot session. Waiting for spawn.');
        done();
      });
      client.once('kick', (value: unknown) => done(new Error(`Bedrock server kicked the bot before join: ${diagnosticValue(value)}`)));
      client.once('close', (value: unknown) => done(new Error(`Bedrock socket closed before join: ${diagnosticValue(value)}`)));
      client.once('disconnect', (value: unknown) => {
        const packet = asPacket(value);
        done(new Error(`Bedrock disconnected before join: ${String(packet.message || diagnosticValue(value) || 'unknown reason')}`));
      });
      client.once('error', (error: unknown) => done(error instanceof Error ? error : new Error(errorMessage(error))));
    });
  }

  private rememberEntity(packet: Packet, type: string): void {
    const position = packet.position;
    const id = packet.runtime_id ?? packet.entity_id;
    if (id == null || !isPosition(position)) return;
    const entityId = String(id);
    this.entities.set(entityId, {
      id: entityId,
      type,
      name: String(packet.username || packet.name || type),
      position: { x: position.x, y: position.y, z: position.z },
    });
    if (type === 'player' && packet.username === this.config.username) {
      this.position = { x: position.x, y: position.y, z: position.z };
    }
  }

  async waitUntilDisconnected(): Promise<string> {
    if (!this.connected) return this.lastError || 'not connected';
    return this.disconnectPromise;
  }

  capabilities(): string[] { return capabilityDescription('bedrock'); }

  observe(): GameObservation {
    return {
      connected: this.connected,
      spawned: this.spawned,
      edition: 'bedrock',
      username: this.config.username,
      dimension: this.dimension,
      position: this.position,
      health: this.health,
      dead: this.dead,
      food: this.food,
      nearbyEntities: [...this.entities.values()].slice(0, 40),
      recentChat: this.lastChat.slice(-12),
      capabilities: this.capabilities(),
      limitations: [
        'movement', 'navigation', 'combat', 'block access', 'mining', 'building',
        'inventory', 'crafting', 'container interactions',
      ],
    };
  }

  async act(action: BotAction): Promise<ActionResult> {
    if (!this.connected || !this.client) return { ok: false, error: 'not_connected' };
    if (action.type === 'stop') return { ok: true, verified: true, verification: 'no active Bedrock movement capability is registered' };
    if (action.type === 'chat') {
      const message = String(action.message || '').trim().slice(0, 240);
      if (!message) return { ok: false, error: 'empty_message' };
      try {
        this.client.queue('text', {
          type: 'chat', needs_translation: false, source_name: this.config.username,
          message, xuid: '', platform_chat_id: '',
        });
        return { ok: true, verified: false, verification: 'chat packet queued; server delivery not independently confirmed', queued: true };
      } catch (error) {
        return { ok: false, error: errorMessage(error) };
      }
    }
    return { ok: false, verified: false, error: `unsupported_on_bedrock:${action.type}` };
  }

  async close(): Promise<void> {
    const client = this.client;
    this.client = null;
    this.connected = false;
    this.spawned = false;
    try { client?.close(); } catch { /* Ignore shutdown transport errors. */ }
    this.resolveDisconnect?.('closed');
  }
}
