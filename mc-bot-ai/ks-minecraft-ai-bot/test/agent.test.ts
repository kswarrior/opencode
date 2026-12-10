import test from 'node:test';
import assert from 'node:assert/strict';
import { Agent } from '../src/core/agent.js';
import type {
  AIRouterPort, AIClient, ActionResult, BotAction, BotConfig, GameObservation, Logger,
  MemoryPort, MinecraftAdapter, RoleName, SkillPort, ControlSystemPort, RecoverySystemPort, TaskManagerPort,
} from '../src/types.js';

function makeHarness({ safeMode = false, actions = [], edition = 'java', specialists = {}, capabilities, plannerConfigured = true, autonomyEnabled = true, recentChat = [], controls, recovery, tasks, completeTask = false, verifiedActions = false, initialDeathPending = false, taskPlan, resultForAction }: { safeMode?: boolean; actions?: BotAction[]; edition?: 'java' | 'bedrock'; specialists?: Partial<Record<RoleName, AIClient>>; capabilities?: string[]; plannerConfigured?: boolean; autonomyEnabled?: boolean; recentChat?: GameObservation['recentChat']; controls?: ControlSystemPort; recovery?: RecoverySystemPort; tasks?: TaskManagerPort; completeTask?: boolean; verifiedActions?: boolean; initialDeathPending?: boolean; taskPlan?: { title: string; description?: string; priority?: number; dependencies?: unknown }; resultForAction?: (action: BotAction) => ActionResult } = {}) {
  const executed: BotAction[] = [];
  const events: unknown[][] = [];
  const lessons: unknown[][] = [];
  const planner = {
    configured: plannerConfigured,
    model: 'test-model',
    sameEndpoint: () => true,
    json: async <T>() => ({ goal: 'Keep exploring safely', actions, thought: 'test', ...(taskPlan ? { task: taskPlan } : {}), ...(completeTask ? { completed_task: true } : {}) } as T),
  } satisfies AIClient;
  const observation: GameObservation = {
    connected: true,
    edition,
    dimension: 'overworld',
    position: { x: 0, y: 64, z: 0 },
    nearbyPlayers: [],
    recentChat,
  };
  const adapter: MinecraftAdapter = {
    connected: true,
    worldName: `${edition}:test:25565`,
    connect: async () => undefined,
    waitUntilDisconnected: async () => 'disconnected',
    capabilities: () => capabilities || (edition === 'java' ? ['chat', 'move_to', 'stop'] : ['chat', 'stop']),
    observe: () => observation,
    act: async (action) => { executed.push(action); return action.type === 'stop'
      ? { ok: true, verified: true, verification: 'stop action confirmed' }
      : resultForAction?.(action) ?? { ok: true, verified: verifiedActions, ...(verifiedActions ? { verification: 'post-action world state confirms the requested change' } : {}) }; },
    close: async () => undefined,
  };
  const memory = {
    event: (kind: string, data: unknown, world?: string | null) => { events.push([kind, data, world]); },
    lesson: (lesson: string, outcome?: string, world?: string | null) => { lessons.push([lesson, outcome, world]); },
    upsertPlayer: () => undefined,
    recentPlayers: () => [],
    finishObjectivesExcept: () => 1,
    activeObjectives: () => [],
    snapshot: () => false,
    recentEvents: () => [],
    recentLessons: () => [],
    getWorldSummary: () => '',
    setWorldSummary: () => undefined,
    prune: () => undefined,
    createTask: (input: {title:string;description?:string;priority?:number;dependencies?:string[];world?:string|null}) => ({ id:'task-test', title:input.title, description:input.description||'', status:'queued' as const, priority:input.priority||50, progress:0, dependencies:input.dependencies||[], checkpoint:'', world:input.world||null, createdAt:new Date().toISOString(), updatedAt:new Date().toISOString() }),
    listTasks: () => [], updateTask: () => null, readyTask: () => null,
    recordWorldCell: () => undefined, listWorldCells: () => [], recordWorldPoint: () => undefined, listWorldPoints: () => [],
    remember: () => undefined, recall: () => [], cleanupMemory: () => 0,
    recordAIUsage: () => undefined, aiUsageSummary: () => [], recordSkillEvaluation: () => undefined,
    skillEvaluationSummary: () => [], setRuntimeState: () => undefined, getRuntimeState: (key: string) => key === 'recovery.death_pending' && initialDeathPending ? 'true' : null, latestSnapshot: () => null,
    close: () => undefined,
  } as unknown as MemoryPort;
  const ai = {
    get: (role: RoleName) => specialists[role] || planner,
    isSpecialized: (role: RoleName) => Boolean(specialists[role]),
    status: () => ({}),
  } as AIRouterPort;
  const skills: SkillPort = { relevant: () => [], list: () => [], save: () => ({ file: 'x.md', name: 'x', updated: true }) };
  const config = {
    server: { type: edition, host: 'localhost', port: 25565, username: 'bot', javaAuth: 'offline', bedrockOffline: true },
    autonomy: { enabled: autonomyEnabled, intervalMs: 4000, maxActions: 4, safeMode },
    ai: { shared: { baseUrl: '', apiKey: '', model: '' }, roles: {} },
    databasePath: './data/test.sqlite', skillsDir: './skills', logLevel: 'error',
  } as BotConfig;
  const logger: Logger = { info: () => undefined, warn: () => undefined, error: () => undefined, debug: () => undefined };
  return { agent: new Agent({ adapter, ai, memory, skills, config, logger, controls, recovery, tasks }), executed, events, lessons, observation };
}

test('agent permits chat but blocks world changes in safe mode', async () => {
  const harness = makeHarness({ safeMode: true, actions: [
    { type: 'chat', message: 'Hello' },
    { type: 'move_to', position: { x: 3, y: 64, z: 3 } },
  ] });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 1);
  assert.equal(harness.executed[0]?.type, 'chat');
  assert.ok(harness.events.some((event) => event[0] === 'action_blocked'));
  await harness.agent.shutdown();
});

test('agent does not send actions unsupported by the adapter', async () => {
  const harness = makeHarness({ actions: [{ type: 'dig_nearby' }] });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0);
  assert.ok(harness.events.some((event) => event[0] === 'action_rejected'
    && (event[1] as { error?: string }).error === 'capability_not_supported'));
  await harness.agent.shutdown();
});

test('Bedrock capability contract rejects movement instead of claiming success', async () => {
  const harness = makeHarness({ edition: 'bedrock', actions: [{ type: 'move_to', position: { x: 5, y: 64, z: 5 } }] });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0);
  assert.ok(harness.events.some((event) => event[0] === 'action_rejected'
    && (event[1] as { error?: string }).error === 'capability_not_supported'));
  await harness.agent.shutdown();
});


test('agent runs independent specialist reviews concurrently', async () => {
  let started = 0;
  let concurrent = false;
  let releaseBarrier: (() => void) | undefined;
  const barrier = new Promise<void>((resolve) => { releaseBarrier = resolve; });
  const specialist: AIClient = {
    configured: true,
    model: 'specialist-model',
    sameEndpoint: () => false,
    json: async <T>(_system: string, user: string): Promise<T> => {
      const request = JSON.parse(user) as { proposedActions: BotAction[] };
      started += 1;
      if (started === 2) {
        concurrent = true;
        releaseBarrier?.();
      }
      // A sequential implementation times out here before starting the next reviewer.
      await Promise.race([barrier, new Promise<void>((resolve) => setTimeout(resolve, 250))]);
      return { actions: request.proposedActions } as T;
    },
  };
  const harness = makeHarness({
    actions: [
      { type: 'move_to', position: { x: 4, y: 64, z: 4 } },
      { type: 'dig_nearby' },
    ],
    specialists: { navigation: specialist, mining_crafting: specialist },
    capabilities: ['chat', 'move_to', 'dig_nearby', 'stop'],
  });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(started, 2);
  assert.equal(concurrent, true);
  assert.equal(harness.executed.length, 2);
  await harness.agent.shutdown();
});


test('owner controls and polling work without an AI endpoint or autonomous planner', async () => {
  const harness = makeHarness({
    plannerConfigured: false,
    autonomyEnabled: false,
    recentChat: [{ username: 'Owner', message: '!bot pause', ts: 'owner-pause-1' }],
    controls: {
      paused: false, emergencyStopped: false,
      processChat(chat, stop) { if (chat.some((line) => line.message === '!bot pause')) { this.paused = true; void stop(); } },
      canExecute: () => ({ allowed: true }), pause() { this.paused = true; }, resume() { this.paused = false; this.emergencyStopped = false; },
      async emergencyStop(stop) { this.paused = true; this.emergencyStopped = true; await stop(); }, snapshot: () => ({}),
    },
  });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.some((action) => action.type === 'stop'), true);
  assert.equal(harness.executed.some((action) => action.type !== 'stop'), false);
  await harness.agent.shutdown();
});

test('death recovery prevents actions until respawn and requeues the interrupted task', async () => {
  const task = { id: 'task-death', title: 'Explore cave', description: '', status: 'active' as const, priority: 70, progress: 20,
    dependencies: [], checkpoint: 'At cave entrance', world: 'java:test:25565:overworld', createdAt: new Date().toISOString(), updatedAt: new Date().toISOString() };
  const updates: Array<{ status?: string; checkpoint?: string }> = [];
  const tasks: TaskManagerPort = {
    create: () => task, list: () => [task], current: () => task, checkpoint: (_id, checkpoint) => ({ ...task, checkpoint }),
    update: (_id, patch) => { updates.push(patch); return { ...task, ...patch }; }, resumeInterrupted: () => 0,
    complete: () => { throw new Error('not expected'); },
  };
  const { RecoverySystem } = await import('../src/recovery/system.js');
  const recovery = new RecoverySystem(6, 3);
  const harness = makeHarness({ actions: [{ type: 'move_to', position: { x: 9, y: 64, z: 9 } }], capabilities: ['move_to', 'stop'], recovery, tasks });
  await harness.agent.start();
  harness.observation.dead = true;
  harness.observation.health = 0;
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'dead state must block planning actions');
  assert.ok(updates.some((patch) => patch.status === 'paused'));
  harness.observation.dead = false;
  harness.observation.health = 20;
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'first post-respawn tick should only requeue and reassess');
  assert.ok(updates.some((patch) => patch.status === 'queued'));
  await harness.agent.tick();
  assert.equal(harness.executed.some((action) => action.type === 'move_to'), true, 'planning can resume on the following tick');
  await harness.agent.shutdown();
});


test('agent completes only an active task with same-task independently verified action evidence', async () => {
  const now = new Date().toISOString();
  const task = { id: 'task-verified', title: 'Keep exploring safely', description: '', status: 'active' as const,
    priority: 60, progress: 25, dependencies: [], checkpoint: '', world: 'java:test:25565:overworld', createdAt: now, updatedAt: now };
  const completions: unknown[] = [];
  const tasks: TaskManagerPort = {
    create: () => task, list: () => [task], current: () => task, checkpoint: () => task,
    update: () => task, resumeInterrupted: () => 0,
    complete: (id, evidence) => { completions.push({ id, evidence }); return { ...task, status: 'completed', progress: 100 }; },
  };
  const verified = makeHarness({ actions: [{ type: 'dig_nearby' }], capabilities: ['dig_nearby', 'stop'], tasks, completeTask: true, verifiedActions: true });
  await verified.agent.start();
  await verified.agent.tick();
  assert.equal(completions.length, 1);
  assert.equal((completions[0] as {id:string}).id, task.id);
  assert.equal(((completions[0] as {evidence:{verified:boolean}}).evidence).verified, true);
  await verified.agent.shutdown();

  completions.length = 0;
  const unverified = makeHarness({ actions: [{ type: 'dig_nearby' }], capabilities: ['dig_nearby', 'stop'], tasks, completeTask: true, verifiedActions: false });
  await unverified.agent.start();
  await unverified.agent.tick();
  assert.equal(completions.length, 0, 'accepted-but-unverified adapter result must not complete a task');
  await unverified.agent.shutdown();
});

test('agent rejects actions linked to blocked or unknown tasks', async () => {
  const now = new Date().toISOString();
  const blocked = { id: 'task-blocked', title: 'Wait for prerequisite', description: '', status: 'blocked' as const,
    priority: 50, progress: 0, dependencies: ['missing-prerequisite'], checkpoint: '', world: null, createdAt: now, updatedAt: now };
  const tasks: TaskManagerPort = {
    create: () => blocked, list: () => [blocked], current: () => null, checkpoint: () => blocked,
    update: () => blocked, resumeInterrupted: () => 0, complete: () => null,
  };
  const harness = makeHarness({ actions: [{ type: 'dig_nearby', taskId: blocked.id }], capabilities: ['dig_nearby', 'stop'], tasks });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0);
  assert.ok(harness.events.some((event) => event[0] === 'action_rejected'
    && (event[1] as {error?:string}).error === 'linked_task_not_active'));
  await harness.agent.shutdown();
});


test('death recovery restored from SQLite waits for an explicit alive/spawn signal', async () => {
  const harness = makeHarness({ initialDeathPending: true, edition: 'bedrock', plannerConfigured: true, actions: [{ type: 'chat', message: 'I am back' }] });
  harness.observation.spawned = false;
  harness.observation.dead = false;
  harness.observation.health = null;
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'a not-yet-spawned player must remain in death recovery');
  harness.observation.spawned = true;
  harness.observation.health = 20;
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'the first confirmed respawn tick only restores and reassesses');
  await harness.agent.tick();
  assert.equal(harness.executed.some((action) => action.type === 'chat'), true, 'planning resumes after alive state is confirmed');
  await harness.agent.shutdown();
});


test('agent rejects an unknown task dependency instead of silently dropping it', async () => {
  const now = new Date().toISOString();
  const created: Array<{ title: string; dependencies?: string[] }> = [];
  const tasks: TaskManagerPort = {
    create: (input) => {
      created.push({ title: input.title, dependencies: input.dependencies });
      return { id: `created-${created.length}`, title: input.title, description: input.description || '', status: 'queued',
        priority: input.priority || 50, progress: 0, dependencies: input.dependencies || [], checkpoint: '', world: input.world || null,
        createdAt: now, updatedAt: now };
    },
    list: () => created.map((item, index) => ({ id: `created-${index + 1}`, title: item.title, description: '', status: 'queued',
      priority: 50, progress: 0, dependencies: item.dependencies || [], checkpoint: '', world: null, createdAt: now, updatedAt: now })),
    current: () => null, checkpoint: () => null, update: () => null, resumeInterrupted: () => 0, complete: () => null,
  };
  const harness = makeHarness({ actions: [{ type: 'dig_nearby' }], capabilities: ['dig_nearby','stop'], tasks,
    taskPlan: { title: 'Build a bridge', dependencies: ['unknown-prerequisite'] } });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(created.some((task) => task.title === 'Build a bridge'), false, 'invalid task must not be queued without its prerequisite');
  assert.equal(harness.executed.length, 0, 'world actions from the rejected plan must not run');
  assert.ok(harness.events.some((event) => event[0] === 'task_creation_rejected'));
  await harness.agent.shutdown();
});

test('pending death recovery survives a disconnect and reconnect', async () => {
  const harness = makeHarness({ initialDeathPending: true, edition: 'bedrock', actions: [{ type: 'chat', message: 'Recovered' }] });
  harness.observation.spawned = false;
  harness.observation.dead = false;
  harness.observation.health = null;
  await harness.agent.start();
  await harness.agent.onDisconnect('server restart');
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'disconnect must not clear a durable pending death state');
  harness.observation.spawned = true;
  harness.observation.health = 20;
  await harness.agent.tick();
  assert.equal(harness.executed.length, 0, 'first positive respawn observation must only restore the interrupted task');
  await harness.agent.tick();
  assert.equal(harness.executed.some((action) => action.type === 'chat'), true);
  await harness.agent.shutdown();
});


test('accepted but unverified actions do not reset the recovery failure counter', async () => {
  let consecutiveFailures = 0;
  const recovery: RecoverySystemPort = {
    observe: () => [],
    recordActionFailure: () => { consecutiveFailures += 1; return false; },
    recordActionSuccess: () => { consecutiveFailures = 0; },
    disconnect: () => undefined,
    snapshot: () => ({ consecutiveFailures }),
  };
  const harness = makeHarness({
    actions: [
      { type: 'dig_nearby' },
      { type: 'move_to', position: { x: 6, y: 64, z: 6 } },
    ],
    capabilities: ['dig_nearby', 'move_to', 'stop'],
    recovery,
    resultForAction: (action) => action.type === 'dig_nearby'
      ? { ok: false, error: 'block was not diggable' }
      : { ok: true, verified: false, started: true, verification: 'navigation started; destination not reached yet' },
  });
  await harness.agent.start();
  await harness.agent.tick();
  assert.equal(consecutiveFailures, 1, 'queued navigation is not proof of a successful recovery action');
  await harness.agent.shutdown();
});
