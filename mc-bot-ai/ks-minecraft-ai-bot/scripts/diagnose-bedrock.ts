import { createRequire } from 'node:module';
import { config } from '../src/config.js';

interface PingResponse {
  transport?: string;
  edition?: string;
  version?: string;
  protocol?: number;
  motd?: string;
  playersOnline?: number;
  playersMax?: number;
  [key: string]: unknown;
}
interface BedrockProtocolModule {
  ping(options: { host: string; port: number; timeout: number }): Promise<PingResponse>;
}

const require = createRequire(import.meta.url);
const bedrock = require('bedrock-protocol') as BedrockProtocolModule;

if (config.server.type !== 'bedrock') {
  throw new Error('Set SERVER_TYPE=bedrock in .env before running this diagnostic.');
}

console.log(`[diagnostic] Bedrock ping: ${config.server.host}:${config.server.port}`);
console.log('[diagnostic] This checks server advertisement only; it does not log a player in.');
try {
  const result = await bedrock.ping({
    host: config.server.host,
    port: config.server.port,
    timeout: 10000,
  });
  console.log('[diagnostic] Server responded.');
  console.log(JSON.stringify({
    transport: result.transport ?? 'unknown',
    edition: result.edition ?? 'unknown',
    version: result.version ?? 'unknown',
    protocol: result.protocol ?? 'unknown',
    motd: result.motd ?? 'unknown',
    playersOnline: result.playersOnline ?? 'unknown',
    playersMax: result.playersMax ?? 'unknown',
  }, null, 2));
  console.log('[diagnostic] Advertisement ping succeeded. Next run npm start to test full login.');
} catch (error) {
  const message = error instanceof Error ? error.message : String(error);
  console.error('[diagnostic] No Bedrock advertisement response:', message);
  console.error('[diagnostic] Check Aternos status, its current Bedrock address/port, UDP/network filtering, and DNS.');
  process.exitCode = 1;
}
