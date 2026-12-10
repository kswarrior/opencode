import { capabilityDescription } from './capabilities.js';
import { createRequire } from 'node:module';
import type { ActionResult, BotAction, BotConfig, GameObservation, Position } from '../types.js';
import type { Logger } from '../types.js';
import { errorMessage } from '../utils/errors.js';

interface Vec3Like extends Position {
  distanceTo(other: Vec3Like): number;
  offset(x: number, y: number, z: number): Vec3Like;
}
interface JavaEntity {
  id: number;
  name?: string;
  type?: string;
  username?: string;
  health?: number;
  position: Vec3Like;
  yaw?: number;
  pitch?: number;
}
interface JavaBlock {
  name: string;
  position: Vec3Like;
  diggable?: boolean;
}
interface JavaItem {
  name: string;
  count: number;
  slot: number;
  type: number;
}
interface JavaPlayer { entity?: JavaEntity; }
interface JavaMinecraftData {
  blocksByName: Record<string, { id: number }>;
  itemsByName: Record<string, { id: number }>;
  foodsByName?: Record<string, unknown>;
}
interface JavaBot {
  on(event: string, listener: (...args: any[]) => void): this;
  once(event: string, listener: (...args: any[]) => void): this;
  loadPlugin(plugin: unknown): void;
  username: string;
  version: string;
  entity: JavaEntity | null;
  entities: Record<string, JavaEntity>;
  players: Record<string, JavaPlayer>;
  game?: { dimension?: string; gameMode?: string };
  health: number;
  food: number;
  oxygenLevel: number;
  inventory: { items(): JavaItem[] };
  pathfinder: { setMovements(movements: PathfinderMovements): void; setGoal(goal: unknown, dynamic?: boolean): void };
  tool: { equipForBlock(block: JavaBlock, options: { requireHarvest: boolean }): Promise<void> };
  collectBlock: { collect(block: JavaBlock): Promise<void> };
  blockAt(position: Vec3Like): JavaBlock | null;
  blockAtCursor(distance: number): JavaBlock | null;
  findBlock(options: { matching: number; maxDistance: number }): JavaBlock | null;
  look(yaw: number, pitch: number, force?: boolean): Promise<void>;
  clearControlStates(): void;
  chat(message: string): void;
  dig(block: JavaBlock): Promise<void>;
  equip(item: JavaItem, destination: string): Promise<void>;
  placeBlock(block: JavaBlock, face: Position): Promise<void>;
  recipesFor(itemId: number, metadata: null, count: number, table: JavaBlock | null): unknown[];
  craft(recipe: unknown, count: number, table: JavaBlock | null): Promise<void>;
  consume(): Promise<void>;
  activateBlock(block: JavaBlock): Promise<void>;
  toss(itemType: number, metadata: null, count: number): Promise<void>;
  quit(reason: string): void;
}
interface PathfinderMovements { allowParkour: boolean; allowSprinting: boolean; }
interface PathfinderPackage {
  pathfinder: unknown;
  Movements: new (bot: JavaBot, minecraftData: JavaMinecraftData) => PathfinderMovements;
  goals: {
    GoalNear: new (x: number, y: number, z: number, range: number) => unknown;
    GoalFollow: new (entity: JavaEntity, distance: number) => unknown;
  };
}

const require = createRequire(import.meta.url);
const mineflayer = require('mineflayer') as { createBot(options: Record<string, unknown>): JavaBot };
const pathfinderModules = require('mineflayer-pathfinder') as PathfinderPackage;
const pathfinder = pathfinderModules.pathfinder;
const Movements = pathfinderModules.Movements;
const goals = pathfinderModules.goals;
const collectBlockModule: unknown = require('mineflayer-collectblock');
const toolModule: unknown = require('mineflayer-tool');
const createMinecraftData = require('minecraft-data') as (version: string) => JavaMinecraftData | null;

const finite = (value: unknown): value is number => typeof value === 'number' && Number.isFinite(value);

function extractPlugin(moduleValue: unknown): unknown {
  if (typeof moduleValue === 'function') return moduleValue;
  if (moduleValue && typeof moduleValue === 'object') {
    const record = moduleValue as Record<string, unknown>;
    return record.plugin ?? record.default ?? moduleValue;
  }
  return moduleValue;
}

export class JavaAdapter {
  private readonly config: BotConfig['server'];
  private readonly log: Logger;
  private bot: JavaBot | null = null;
  connected = false;
  worldName: string | null = null;
  private mcData: JavaMinecraftData | null = null;
  private movements: PathfinderMovements | null = null;
  private recentChat: Array<{ username: string; message: string; ts: string }> = [];
  private disconnectPromise: Promise<string> = Promise.resolve('not connected');
  private resolveDisconnect: ((reason: string) => void) | null = null;
  private pathStatus = 'idle';
  private lastError: string | null = null;
  private dead = false;

  constructor(config: BotConfig['server'], logger: Logger) {
    this.config = config;
    this.log = logger;
  }

  async connect(): Promise<void> {
    const options: Record<string, unknown> = {
      host: this.config.host,
      port: this.config.port,
      username: this.config.username,
      auth: this.config.javaAuth,
      ...(this.config.version ? { version: this.config.version } : {}),
    };
    this.connected = false;
    this.pathStatus = 'idle';
    this.lastError = null;
    this.dead = false;
    this.disconnectPromise = new Promise((resolve) => { this.resolveDisconnect = resolve; });
    this.bot = mineflayer.createBot(options) as JavaBot;
    this.bot.loadPlugin(pathfinder);
    this.bot.loadPlugin(extractPlugin(collectBlockModule));
    this.bot.loadPlugin(extractPlugin(toolModule));

    this.bot.on('death', () => { this.dead = true; this.log.warn('Java bot death event received'); });
    this.bot.on('spawn', () => { this.dead = false; });
    this.bot.on('login', () => {
      this.connected = true;
      this.worldName = `java:${this.config.host}:${this.config.port}`;
      this.log.info('Java login accepted');
    });
    this.bot.on('end', (reason: unknown) => {
      this.connected = false;
      this.pathStatus = 'disconnected';
      const description = String(reason || 'connection ended');
      this.log.warn('Java connection ended', description);
      this.resolveDisconnect?.(description);
    });
    this.bot.on('kicked', (reason: unknown) => {
      this.connected = false;
      this.pathStatus = 'disconnected';
      this.lastError = `kicked: ${String(reason)}`;
      this.log.warn('Java server kicked the bot', this.lastError);
      this.resolveDisconnect?.(this.lastError);
    });
    this.bot.on('error', (error: unknown) => {
      this.lastError = errorMessage(error);
      this.log.error('Java bot error', error);
    });
    this.bot.on('playerJoined', (player: { username?: string }) => this.log.info('Player joined', player.username));
    this.bot.on('chat', (username: string, message: string) => {
      if (username === this.bot?.username) return;
      this.recentChat.push({ username, message: String(message).slice(0, 500), ts: new Date().toISOString() });
      this.recentChat = this.recentChat.slice(-40);
      this.log.info(`<${username}> ${message}`);
    });
    this.bot.on('goal_reached', (goal: { constructor?: { name?: string } } | null) => {
      this.pathStatus = 'reached';
      this.log.info('Navigation goal reached', goal?.constructor?.name || 'goal');
    });
    this.bot.on('path_update', (result: { status?: string }) => {
      if (result?.status === 'noPath' || result?.status === 'timeout') this.pathStatus = 'stuck';
      else if (this.pathStatus === 'idle' || this.pathStatus === 'disconnected') this.pathStatus = 'moving';
    });
    this.bot.on('path_reset', () => { this.pathStatus = 'idle'; });

    const bot = this.bot;
    await new Promise<void>((resolve, reject) => {
      let settled = false;
      const finish = (error?: Error): void => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        if (error) reject(error); else resolve();
      };
      const timer = setTimeout(() => finish(new Error('Java spawn timeout after 60 seconds')), 60000);
      bot.once('spawn', () => finish());
      bot.once('kicked', (reason: unknown) => finish(new Error(`Java server kicked bot before spawn: ${String(reason)}`)));
      bot.once('end', (reason: unknown) => finish(new Error(`Java disconnected before spawn: ${String(reason)}`)));
      bot.once('error', (error: unknown) => finish(error instanceof Error ? error : new Error(errorMessage(error))));
    });

    this.mcData = createMinecraftData(this.bot.version);
    if (!this.mcData) throw new Error(`minecraft-data does not support server version ${this.bot.version}`);
    this.movements = new Movements(this.bot, this.mcData);
    this.movements.allowParkour = false;
    this.movements.allowSprinting = true;
    this.bot.pathfinder.setMovements(this.movements);
    this.connected = true;
    this.log.info(`Java spawned on ${this.bot.version}`);
  }

  async waitUntilDisconnected(): Promise<string> {
    if (!this.connected) return this.lastError || 'not connected';
    return this.disconnectPromise;
  }

  capabilities(): string[] {
    return capabilityDescription('java');
  }

  observe(): GameObservation {
    const bot = this.bot;
    if (!bot?.entity) return { connected: this.connected, edition: 'java', health: bot && Number.isFinite(bot.health) ? bot.health : null, food: bot && Number.isFinite(bot.food) ? bot.food : null, dead: this.dead, lastError: this.lastError ?? undefined };
    const nearby = Object.values(bot.entities)
      .filter((entity) => entity !== bot.entity && entity.position && entity.position.distanceTo(bot.entity!.position) < 24)
      .slice(0, 40)
      .map((entity) => ({
        id: entity.id,
        type: entity.name || entity.type || 'unknown',
        username: entity.username || null,
        position: { x: entity.position.x, y: entity.position.y, z: entity.position.z },
        health: entity.health ?? null,
      }));
    const blocks: Array<{ name: string; position: Position }> = [];
    for (let dx = -4; dx <= 4; dx += 2) {
      for (let dy = -2; dy <= 2; dy += 2) {
        for (let dz = -4; dz <= 4; dz += 2) {
          const block = bot.blockAt(bot.entity.position.offset(dx, dy, dz));
          if (block && block.name !== 'air') {
            blocks.push({ name: block.name, position: { x: block.position.x, y: block.position.y, z: block.position.z } });
          }
        }
      }
    }
    return {
      connected: this.connected,
      edition: 'java',
      username: bot.username,
      version: bot.version,
      dimension: bot.game?.dimension || null,
      position: { x: bot.entity.position.x, y: bot.entity.position.y, z: bot.entity.position.z },
      yaw: bot.entity.yaw,
      pitch: bot.entity.pitch,
      health: bot.health,
      dead: this.dead || bot.health <= 0,
      food: bot.food,
      oxygen: bot.oxygenLevel,
      gameMode: bot.game?.gameMode ?? null,
      inventory: bot.inventory.items().map((item) => ({ name: item.name, count: item.count, slot: item.slot })),
      nearbyPlayers: Object.keys(bot.players).filter((name) => name !== bot.username).slice(0, 20),
      nearbyEntities: nearby,
      nearbyBlocks: blocks,
      targetBlock: (() => {
        const target = bot.blockAtCursor(5);
        return target && target.name !== 'air'
          ? { name: target.name, position: { x: target.position.x, y: target.position.y, z: target.position.z } }
          : null;
      })(),
      recentChat: this.recentChat.slice(-12),
      navigation: { status: this.pathStatus },
    };
  }

  private findTargetBlock(action: BotAction): JavaBlock | null {
    const bot = this.bot;
    if (!bot?.entity || !this.mcData) return null;
    const position = action.position;
    // An explicit coordinate is a strict target. Never fall back to a different
    // nearby/crosshair block if the requested coordinate is invalid or empty.
    if (position !== undefined) {
      if (!finite(position.x) || !finite(position.y) || !finite(position.z)) return null;
      const dx = Math.floor(position.x) - Math.floor(bot.entity.position.x);
      const dy = Math.floor(position.y) - Math.floor(bot.entity.position.y);
      const dz = Math.floor(position.z) - Math.floor(bot.entity.position.z);
      const block = bot.blockAt(bot.entity.position.offset(dx, dy, dz));
      return block && block.name !== 'air' ? block : null;
    }
    if (typeof action.block === 'string' && this.mcData.blocksByName[action.block]) {
      return bot.findBlock({
        matching: this.mcData.blocksByName[action.block]!.id,
        maxDistance: Math.min(64, Math.max(1, Number(action.maxDistance) || 24)),
      });
    }
    return bot.blockAtCursor(5);
  }

  async act(action: BotAction): Promise<ActionResult> {
    const bot = this.bot;
    if (!this.connected || !bot?.entity || !this.mcData) return { ok: false, error: 'not_connected' };
    const position = action.position || {};
    try {
      switch (action.type) {
        case 'chat': {
          const message = String(action.message || '').trim().slice(0, 240);
          if (!message) return { ok: false, error: 'empty_message' };
          bot.chat(message);
          return { ok: true, verified: false, verification: 'chat queued; server delivery not independently confirmed', queued: true };
        }
        case 'look': {
          if (!finite(action.yaw) || !finite(action.pitch)) return { ok: false, error: 'yaw_and_pitch_must_be_numbers' };
          const desiredPitch = Math.max(-Math.PI / 2, Math.min(Math.PI / 2, action.pitch));
          await bot.look(action.yaw, desiredPitch, true);
          const actualYaw = bot.entity?.yaw;
          const actualPitch = bot.entity?.pitch;
          const yawError = typeof actualYaw === 'number' ? Math.abs(Math.atan2(Math.sin(actualYaw - action.yaw), Math.cos(actualYaw - action.yaw))) : Infinity;
          const pitchError = typeof actualPitch === 'number' ? Math.abs(actualPitch - desiredPitch) : Infinity;
          const verified = yawError < 0.08 && pitchError < 0.08;
          return { ok: true, verified, verification: verified ? 'observed entity yaw and pitch match requested look direction' : 'look returned but resulting entity angles could not be confirmed' };
        }
        case 'move_to': {
          if (!finite(position.x) || !finite(position.y) || !finite(position.z)) return { ok: false, error: 'invalid_position' };
          if (Math.abs(position.x) > 30000000 || Math.abs(position.z) > 30000000 || position.y < -2048 || position.y > 4096) {
            return { ok: false, error: 'position_out_of_bounds' };
          }
          bot.pathfinder.setGoal(new goals.GoalNear(position.x, position.y, position.z, Math.max(1, Math.min(4, Number(action.range) || 1))));
          this.pathStatus = 'moving';
          return { ok: true, verified: false, verification: 'navigation started; destination not reached yet', started: true };
        }
        case 'follow_player': {
          const player = bot.players[String(action.username)];
          if (!player?.entity) return { ok: false, error: 'player_not_visible' };
          bot.pathfinder.setGoal(new goals.GoalFollow(player.entity, Math.max(1, Math.min(8, Number(action.distance) || 2))), true);
          this.pathStatus = 'following';
          return { ok: true, verified: false, verification: 'following started; target distance not yet confirmed', started: true };
        }
        case 'stop':
          bot.pathfinder.setGoal(null);
          bot.clearControlStates();
          this.pathStatus = 'idle';
          return { ok: true, verified: true, verification: 'pathfinder goal cleared' };
        case 'dig_nearby': {
          const block = this.findTargetBlock(action);
          if (!block || block.name === 'air') return { ok: false, error: 'target_block_not_found' };
          if (block.diggable === false) return { ok: false, error: 'block_not_diggable' };
          await bot.tool.equipForBlock(block, { requireHarvest: true });
          await bot.dig(block);
          const afterDig = bot.blockAt(block.position);
          const verified = !afterDig || afterDig.name !== block.name;
          return { ok: true, verified, verification: verified ? 'target block changed after dig' : 'dig returned but target block remains', block: block.name, position: block.position };
        }
        case 'collect_block': {
          const blockName = String(action.block || '');
          const definition = this.mcData.blocksByName[blockName];
          if (!definition) return { ok: false, error: 'unknown_block_name' };
          const hasExplicitPosition = action.position !== undefined;
          const block = hasExplicitPosition
            ? this.findTargetBlock({ ...action, block: undefined })
            : bot.findBlock({ matching: definition.id, maxDistance: Math.min(64, Math.max(1, Number(action.maxDistance) || 24)) });
          if (!block || block.name !== blockName) return { ok: false, error: 'block_not_found_or_position_mismatch' };
          const beforeInventory = new Map<string, number>();
          for (const item of bot.inventory.items()) beforeInventory.set(item.name, (beforeInventory.get(item.name) || 0) + item.count);
          await bot.collectBlock.collect(block);
          const afterInventory = new Map<string, number>();
          for (const item of bot.inventory.items()) afterInventory.set(item.name, (afterInventory.get(item.name) || 0) + item.count);
          const inventoryGain = [...afterInventory.entries()].some(([name, count]) => count > (beforeInventory.get(name) || 0));
          const remains = bot.blockAt(block.position);
          const blockRemoved = !remains || remains.name !== blockName;
          const verified = inventoryGain && blockRemoved;
          return { ok: true, verified, verification: verified ? 'target block removed and inventory count increased' : 'collection returned but both block removal and inventory gain were not confirmed', block: blockName };
        }
        case 'place_block': {
          const itemName = String(action.item || '');
          const item = bot.inventory.items().find((entry) => entry.name === itemName);
          if (!item) return { ok: false, error: 'item_not_in_inventory' };
          const target = this.findTargetBlock(action);
          if (!target) return { ok: false, error: 'placement_surface_not_found' };
          const placementPosition = target.position.offset(0, 1, 0);
          const beforePlacement = bot.blockAt(placementPosition);
          if (beforePlacement && beforePlacement.name !== 'air') return { ok: false, error: 'placement_position_occupied' };
          await bot.equip(item, 'hand');
          await bot.placeBlock(target, { x: 0, y: 1, z: 0 });
          const placed = bot.blockAt(placementPosition);
          const verified = Boolean(placed && placed.name !== 'air');
          return { ok: true, verified, verification: verified ? `block ${placed!.name} observed at target position` : 'place call returned but placed block was not confirmed', item: itemName };
        }
        case 'equip': {
          const item = bot.inventory.items().find((entry) => entry.name === String(action.item));
          if (!item) return { ok: false, error: 'item_not_in_inventory' };
          const allowedSlots = ['head', 'torso', 'legs', 'feet'];
          const destination = typeof action.destination === 'string' && allowedSlots.includes(action.destination)
            ? action.destination : null;
          if (!destination) return { ok: false, error: 'equip_action_only_supports_armor_slots' };
          await bot.equip(item, destination);
          return { ok: true, verified: true, verification: 'equip operation completed', item: item.name, destination };
        }
        case 'craft': {
          const item = this.mcData.itemsByName[String(action.item)];
          if (!item) return { ok: false, error: 'unknown_item' };
          const craftCount = Math.max(1, Math.min(64, Math.floor(Number(action.count) || 1)));
          let table: JavaBlock | null = null;
          let recipe = bot.recipesFor(item.id, null, craftCount, null)[0];
          if (!recipe) {
            const craftingTableId = this.mcData.blocksByName.crafting_table?.id;
            if (craftingTableId != null) table = bot.findBlock({ matching: craftingTableId, maxDistance: 8 });
            if (table) recipe = bot.recipesFor(item.id, null, craftCount, table)[0];
          }
          if (!recipe) return { ok: false, error: 'no_recipe_or_missing_ingredients_or_crafting_table' };
          const beforeCount = bot.inventory.items().filter((entry) => entry.name === String(action.item)).reduce((sum, entry) => sum + entry.count, 0);
          await bot.craft(recipe, craftCount, table);
          const afterCount = bot.inventory.items().filter((entry) => entry.name === String(action.item)).reduce((sum, entry) => sum + entry.count, 0);
          const verified = afterCount > beforeCount;
          return { ok: true, verified, verification: verified ? `crafted ${craftCount} operation(s); item observed in inventory` : 'craft returned but inventory increase was not confirmed', item: String(action.item), count: craftCount };
        }
        case 'eat': {
          if (bot.food >= 20) return { ok: false, error: 'food_bar_already_full' };
          const food = bot.inventory.items().find((item) => this.mcData?.foodsByName?.[item.name]
            || /bread|beef|porkchop|chicken|mutton|rabbit|cod|salmon|potato|carrot|apple|melon|berries|cookie|pie|stew|kelp|chorus_fruit|golden_apple/.test(item.name));
          if (!food) return { ok: false, error: 'no_food_in_inventory' };
          const beforeFood = bot.food;
          await bot.equip(food, 'hand');
          await bot.consume();
          const verified = bot.food > beforeFood;
          return { ok: true, verified, verification: verified ? 'food level increased' : 'consume returned but food level did not increase', food: food.name };
        }
        case 'activate_block': {
          const block = this.findTargetBlock(action);
          if (!block) return { ok: false, error: 'target_block_not_found' };
          await bot.activateBlock(block);
          return { ok: true, verified: false, verification: 'activation command accepted; resulting container/state requires separate observation', block: block.name };
        }
        case 'drop_item': {
          const item = bot.inventory.items().find((entry) => entry.name === String(action.item));
          if (!item) return { ok: false, error: 'item_not_in_inventory' };
          const count = Math.max(1, Math.min(item.count, Number(action.count) || item.count));
          const before = bot.inventory.items().filter((entry) => entry.name === item.name).reduce((sum, entry) => sum + entry.count, 0);
          await bot.toss(item.type, null, count);
          const after = bot.inventory.items().filter((entry) => entry.name === item.name).reduce((sum, entry) => sum + entry.count, 0);
          const verified = after < before;
          return { ok: true, verified, verification: verified ? 'inventory count decreased' : 'drop returned but inventory change not confirmed', item: item.name, count };
        }
        default:
          return { ok: false, error: `unsupported_action:${action.type}` };
      }
    } catch (error) {
      return { ok: false, error: errorMessage(error) };
    }
  }

  async close(): Promise<void> {
    const bot = this.bot;
    this.connected = false;
    this.bot = null;
    try { bot?.quit('Agent shutting down'); } catch { /* Ignore shutdown transport errors. */ }
    this.resolveDisconnect?.('closed');
  }
}
