import fs from 'node:fs';
import path from 'node:path';
import type { AiEndpointConfig, AiRoleConfig, BotConfig, ProtectedArea, RoleName, ServerType } from './types.js';

// Lightweight .env reader; existing process environment values always take precedence.
const envFile = path.resolve(process.cwd(), '.env');
if (fs.existsSync(envFile)) {
  for (const line of fs.readFileSync(envFile, 'utf8').split(/\r?\n/)) {
    const match = line.match(/^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/);
    if (!match) continue;
    const key = match[1]!;
    if (Object.hasOwn(process.env, key)) continue;
    let value = match[2]!;
    if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
      value = value.slice(1, -1);
    } else {
      value = value.replace(/\s+#.*$/, '');
    }
    process.env[key] = value;
  }
}

const ROLE_NAMES: readonly RoleName[] = [
  'chat', 'planning', 'navigation', 'combat', 'building', 'mining_crafting',
  'survival', 'vision', 'memory', 'learning',
];

const read = (key: string, fallback = ''): string => {
  const raw = process.env[key];
  return raw == null || raw.trim() === '' ? fallback : raw.trim();
};

// bedrock-protocol uses the DEBUG package; set it before the adapter loads the library.
if (read('BEDROCK_DEBUG', 'false').toLowerCase() === 'true') {
  process.env.DEBUG = [process.env.DEBUG, 'minecraft-protocol'].filter(Boolean).join(',');
}

const integer = (key: string, fallback: number, min: number, max: number): number => {
  const value = Number(read(key, String(fallback)));
  if (!Number.isInteger(value) || value < min || value > max) {
    throw new Error(`${key} must be an integer from ${min} to ${max}`);
  }
  return value;
};

const bool = (key: string, fallback: boolean): boolean => {
  const raw = read(key, String(fallback)).toLowerCase();
  if (raw !== 'true' && raw !== 'false') throw new Error(`${key} must be true or false`);
  return raw === 'true';
};

const shared: AiEndpointConfig = {
  baseUrl: read('BASE_URL'),
  apiKey: read('API_KEY'),
  model: read('MODEL'),
};

const roles = Object.fromEntries(ROLE_NAMES.map((role) => {
  const envPrefix = role.toUpperCase();
  return [role, {
    baseUrl: read(`${envPrefix}_BASE_URL`, shared.baseUrl),
    apiKey: read(`${envPrefix}_API_KEY`, shared.apiKey),
    model: read(`${envPrefix}_MODEL`, shared.model),
  } satisfies AiEndpointConfig];
})) as AiRoleConfig;

const rawServerType = read('SERVER_TYPE', 'java').toLowerCase();
if (rawServerType !== 'java' && rawServerType !== 'bedrock') {
  throw new Error('SERVER_TYPE must be java or bedrock');
}
const serverType: ServerType = rawServerType;
const javaAuth = read('JAVA_AUTH', 'offline').toLowerCase();
if (javaAuth !== 'offline' && javaAuth !== 'microsoft') {
  throw new Error('JAVA_AUTH must be offline or microsoft');
}
const bedrockTransportRaw = read('BEDROCK_TRANSPORT').toLowerCase();
if (bedrockTransportRaw && bedrockTransportRaw !== 'raknet' && bedrockTransportRaw !== 'nethernet') {
  throw new Error('BEDROCK_TRANSPORT must be raknet or nethernet');
}
const bedrockTransport = bedrockTransportRaw === 'nethernet' ? 'nethernet' as const : bedrockTransportRaw === 'raknet' ? 'raknet' as const : undefined;
const bedrockSignallingRaw = read('BEDROCK_SIGNALLING').toLowerCase();
if (bedrockSignallingRaw && !['lan', 'http', 'services'].includes(bedrockSignallingRaw)) {
  throw new Error('BEDROCK_SIGNALLING must be lan, http or services');
}
const bedrockNethernetSignalling = bedrockSignallingRaw === 'lan' || bedrockSignallingRaw === 'http' || bedrockSignallingRaw === 'services' ? bedrockSignallingRaw : undefined;

const parseProtectedAreas = (): ProtectedArea[] => {
  const raw = read('PROTECTED_AREAS_JSON', '[]');
  let parsed: unknown;
  try { parsed = JSON.parse(raw); } catch { throw new Error('PROTECTED_AREAS_JSON must be valid JSON'); }
  if (!Array.isArray(parsed)) throw new Error('PROTECTED_AREAS_JSON must be an array');
  return parsed.map((item, index) => {
    if (!item || typeof item !== 'object') throw new Error(`Protected area ${index} must be an object`);
    const area = item as Record<string, unknown>;
    const point = (value: unknown): value is {x:number;y:number;z:number} => Boolean(value && typeof value === 'object'
      && ['x','y','z'].every((axis) => typeof (value as Record<string, unknown>)[axis] === 'number'
        && Number.isFinite((value as Record<string, number>)[axis])));
    if (!point(area.min) || !point(area.max)) throw new Error(`Protected area ${index} requires numeric min and max coordinates`);
    return { name: String(area.name || `protected-${index+1}`).slice(0,80), ...(typeof area.world === 'string' ? {world:area.world} : {}), min:area.min, max:area.max };
  });
};

export const config: BotConfig = {
  server: {
    type: serverType,
    host: read('HOST', '127.0.0.1'),
    port: integer('PORT', serverType === 'bedrock' ? 19132 : 25565, 1, 65535),
    username: read('USERNAME', 'KS-AI'),
    ...(read('VERSION') ? { version: read('VERSION') } : {}),
    javaAuth,
    bedrockOffline: bool('BEDROCK_OFFLINE', true),
    ...(read('BEDROCK_PROFILES_FOLDER') ? { bedrockProfilesFolder: read('BEDROCK_PROFILES_FOLDER') } : {}),
    ...(bedrockTransport ? { bedrockTransport } : {}),
    ...(bedrockNethernetSignalling ? { bedrockNethernetSignalling } : {}),
    ...(read('BEDROCK_SIGNALLING_URL') ? { bedrockSignallingUrl: read('BEDROCK_SIGNALLING_URL') } : {}),
  },
  autonomy: {
    enabled: bool('AUTONOMY_ENABLED', true),
    intervalMs: integer('THINK_INTERVAL_MS', 4000, 1000, 120000),
    maxActions: integer('MAX_ACTIONS_PER_TICK', 3, 1, 8),
    safeMode: bool('SAFE_MODE', false),
  },
  ai: {
    shared, roles,
    timeoutMs: integer('AI_TIMEOUT_MS', 20000, 1000, 120000),
    retries: integer('AI_RETRIES', 1, 0, 4),
    maxFallbacks: integer('AI_MAX_FALLBACKS', 1, 0, 10),
  },
  databasePath: read('DATABASE_PATH', './data/memory.sqlite'),
  skillsDir: read('SKILLS_DIR', './skills'),
  logLevel: read('LOG_LEVEL', 'info').toLowerCase(),
  control: {
    owners: read('OWNER_USERNAMES').split(',').map((name) => name.trim()).filter(Boolean),
    actionLimitPerMinute: integer('ACTION_LIMIT_PER_MINUTE', 30, 1, 600),
    protectedAreas: parseProtectedAreas(),
  },
  dashboard: {
    enabled: bool('DASHBOARD_ENABLED', false),
    host: read('DASHBOARD_HOST', '127.0.0.1'),
    port: integer('DASHBOARD_PORT', 8787, 1, 65535),
    token: read('DASHBOARD_TOKEN'),
  },
  pluginsDir: read('PLUGINS_DIR', './plugins'),
  recovery: {
    stuckThresholdTicks: integer('STUCK_THRESHOLD_TICKS', 6, 2, 100),
    maxActionFailures: integer('MAX_ACTION_FAILURES', 3, 1, 20),
  },
};

if (!config.server.host || !config.server.username) throw new Error('HOST and USERNAME cannot be empty');
