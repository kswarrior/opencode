import { config } from './config.js';
import { log } from './utils/logger.js';
import { errorMessage } from './utils/errors.js';
import { AIRouter } from './ai/router.js';
import { MemoryStore } from './memory/store.js';
import { AdvancedMemoryManager } from './memory/manager.js';
import { SkillManager } from './skills/manager.js';
import { JavaAdapter } from './adapters/java.js';
import { BedrockAdapter } from './adapters/bedrock.js';
import { Agent } from './core/agent.js';
import { TaskManager } from './core/task-manager.js';
import { WorldIntelligence } from './world/intelligence.js';
import { ControlSystem } from './control/system.js';
import { RecoverySystem } from './recovery/system.js';
import { PluginManager } from './plugins/manager.js';
import { DashboardServer } from './dashboard/server.js';
import type { MinecraftAdapter } from './types.js';

const ai = new AIRouter(config.ai);
const memory = new MemoryStore(config.databasePath);
const memoryManager = new AdvancedMemoryManager(memory);
const skills = new SkillManager(config.skillsDir);
const adapter: MinecraftAdapter = config.server.type === 'java'
  ? new JavaAdapter(config.server, log)
  : new BedrockAdapter(config.server, log);
const tasks = new TaskManager(memory);
const worldIntel = new WorldIntelligence(memory);
const controls = new ControlSystem(memory, config.control.owners, config.control.actionLimitPerMinute, config.control.protectedAreas);
const recovery = new RecoverySystem(config.recovery.stuckThresholdTicks, config.recovery.maxActionFailures);
const plugins = new PluginManager(config.pluginsDir, log);
const agent = new Agent({ adapter, ai, memory, skills, config, logger: log, tasks, worldIntel, controls, recovery, plugins });
const dashboard = new DashboardServer(config.dashboard, {
  status: () => ({
    bot: agent.snapshot(),
    observation: adapter.observe(),
    tasks: tasks.list(agent.snapshot().world as string || null),
    world: worldIntel.summary(agent.snapshot().world as string || ''),
    memory: {
      summary: memory.getWorldSummary(agent.snapshot().world as string || ''),
      shortTerm: memoryManager.recall('short_term', agent.snapshot().world as string || '', 12),
      longTerm: memoryManager.recall('long_term', 'global', 12),
      players: memory.recentPlayers(20),
      skills: skills.list(),
      skillEffectiveness: memory.skillEvaluationSummary(),
      recentEvents: memory.recentEvents(30, agent.snapshot().world as string || null),
    },
    aiUsage: { models: ai.status(), persisted: memory.aiUsageSummary() },
    pluginsAndControls: { plugins: plugins.snapshot(), controls: controls.snapshot(), recovery: recovery.snapshot() },
    logs: memory.recentEvents(30, agent.snapshot().world as string || null),
  }),
  control: async (command) => {
    if (command === 'pause') {
      controls.pause('dashboard');
      const result = await adapter.act({ type: 'stop' });
      if (!result.ok || result.verified !== true) throw new Error(`Pause stop not verified: ${result.error || result.verification || 'unknown result'}`);
    } else if (command === 'resume') controls.resume();
    else await controls.emergencyStop(async () => {
      const result = await adapter.act({ type: 'stop' });
      if (!result.ok || result.verified !== true) throw new Error(`Emergency stop not verified: ${result.error || result.verification || 'unknown result'}`);
    });
  },
}, log);

let shuttingDown = false;
let shutdownPromise: Promise<void> | null = null;
const delay = (milliseconds: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, milliseconds));

async function connectionSupervisor(): Promise<void> {
  let backoff = 2000;
  while (!shuttingDown) {
    try {
      log.info(`Connecting to ${config.server.type} server ${config.server.host}:${config.server.port}`);
      await adapter.connect();
      const connectedAt = Date.now();
      log.info('Connected. Model roles:', ai.status());
      await agent.start();
      const reason = await adapter.waitUntilDisconnected();
      if (!shuttingDown) await agent.onDisconnect(reason);
      if (Date.now() - connectedAt >= 30000) backoff = 2000;
    } catch (error) {
      if (!shuttingDown) log.error('Connection attempt failed', errorMessage(error));
    } finally {
      if (!shuttingDown) {
        try { await adapter.close(); }
        catch (error) { log.warn('Adapter cleanup failed', errorMessage(error)); }
      }
    }
    if (!shuttingDown) {
      log.info(`Reconnecting in ${backoff} ms`);
      await delay(backoff);
      backoff = Math.min(backoff * 2, 30000);
    }
  }
}

async function shutdown(signal: string): Promise<void> {
  if (shutdownPromise) return shutdownPromise;
  shuttingDown = true;
  shutdownPromise = (async () => {
    log.info(`Shutting down (${signal})`);
    try { await dashboard.close(); } catch (error) { log.warn('Dashboard close failed', errorMessage(error)); }
    try { await agent.shutdown(); } catch (error) { log.error('Agent shutdown failed', errorMessage(error)); }
    try { memory.close(); } catch (error) { log.error('Memory close failed', errorMessage(error)); }
  })();
  return shutdownPromise;
}

process.once('SIGINT', () => { void shutdown('SIGINT').finally(() => process.exit(0)); });
process.once('SIGTERM', () => { void shutdown('SIGTERM').finally(() => process.exit(0)); });
process.on('unhandledRejection', (error: unknown) => log.error('Unhandled rejection', errorMessage(error)));

log.info(`Booting KS Minecraft AI Bot v1.6.3; edition=${config.server.type}; target=${config.server.host}:${config.server.port}; username=${config.server.username}`);
await plugins.load();
try { await dashboard.start(); }
catch (error) { log.error('Dashboard failed to start; bot will continue without dashboard', errorMessage(error)); }
log.info('Starting KS Minecraft AI Bot v1.6.2 (Advanced Systems)');
await connectionSupervisor();
