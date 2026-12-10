export type ServerType = 'java' | 'bedrock';
export type RoleName =
  | 'chat'
  | 'planning'
  | 'navigation'
  | 'combat'
  | 'building'
  | 'mining_crafting'
  | 'survival'
  | 'vision'
  | 'memory'
  | 'learning';

export interface AiEndpointConfig {
  baseUrl: string;
  apiKey: string;
  model: string;
}

export type AiRoleConfig = Record<RoleName, AiEndpointConfig>;

export interface ProtectedArea {
  name: string;
  world?: string;
  min: Position;
  max: Position;
}

export interface BotConfig {
  server: {
    type: ServerType;
    host: string;
    port: number;
    username: string;
    version?: string;
    javaAuth: 'offline' | 'microsoft';
    bedrockOffline: boolean;
    bedrockProfilesFolder?: string;
    bedrockTransport?: 'raknet' | 'nethernet';
    bedrockNethernetSignalling?: 'lan' | 'http' | 'services';
    bedrockSignallingUrl?: string;
  };
  autonomy: {
    enabled: boolean;
    intervalMs: number;
    maxActions: number;
    safeMode: boolean;
  };
  ai: {
    shared: AiEndpointConfig;
    roles: AiRoleConfig;
    timeoutMs: number;
    retries: number;
    maxFallbacks: number;
  };
  databasePath: string;
  skillsDir: string;
  logLevel: string;
  control: { owners: string[]; actionLimitPerMinute: number; protectedAreas: ProtectedArea[] };
  dashboard: { enabled: boolean; host: string; port: number; token: string };
  pluginsDir: string;
  recovery: { stuckThresholdTicks: number; maxActionFailures: number };
}

export interface Position {
  x: number;
  y: number;
  z: number;
}

export interface ChatLine {
  username?: string;
  message?: string;
  ts?: string;
}

export type ActionType =
  | 'chat' | 'look' | 'move_to' | 'follow_player' | 'stop' | 'dig_nearby'
  | 'collect_block' | 'place_block' | 'equip' | 'craft' | 'eat'
  | 'activate_block' | 'drop_item' | 'plugin_action';

export interface BotAction {
  type: ActionType;
  message?: string;
  position?: Partial<Position>;
  yaw?: number;
  pitch?: number;
  username?: string;
  distance?: number;
  range?: number;
  item?: string;
  block?: string;
  maxDistance?: number;
  destination?: string;
  count?: number;
  plugin?: string;
  name?: string;
  /** Current durable task ID when this action is intended to advance that task. */
  taskId?: string;
  input?: Record<string, unknown>;
  [key: string]: unknown;
}

export interface ActionResult {
  /** Whether the adapter accepted/executed the request, not necessarily its world outcome. */
  ok: boolean;
  /** True only when a post-action observation confirms the intended result. */
  verified?: boolean;
  verification?: string;
  error?: string;
  [key: string]: unknown;
}

export interface GameObservation {
  connected: boolean;
  edition?: ServerType;
  username?: string;
  version?: string;
  dimension?: string | number | null;
  position?: Position | null;
  health?: number | null;
  dead?: boolean;
  food?: number | null;
  oxygen?: number | null;
  nearbyPlayers?: string[];
  nearbyEntities?: object[];
  nearbyBlocks?: Array<Record<string, unknown>>;
  targetBlock?: { name: string; position: Position } | null;
  recentChat?: ChatLine[];
  capabilities?: string[];
  [key: string]: unknown;
}

export interface MinecraftAdapter {
  connected: boolean;
  worldName: string | null;
  connect(): Promise<void>;
  waitUntilDisconnected(): Promise<string>;
  capabilities(): string[];
  observe(): GameObservation;
  act(action: BotAction): Promise<ActionResult>;
  close(): Promise<void>;
}

export interface PlannedLesson {
  text?: unknown;
  outcome?: unknown;
}

export interface PlannedResponse {
  thought?: unknown;
  goal?: unknown;
  actions?: unknown;
  lesson?: PlannedLesson;
  [key: string]: unknown;
}

export interface AIUsage { role: string; model: string; promptTokens: number; completionTokens: number; requests: number; failures: number; retries: number; lastError?: string; }

export interface AIClient {
  readonly configured: boolean;
  readonly model: string;
  json<T = Record<string, unknown>>(
    system: string,
    user: string,
    options?: { temperature?: number; maxTokens?: number; json?: boolean; signal?: AbortSignal },
  ): Promise<T>;
  sameEndpoint(other: AIClient | undefined): boolean;
  usage?(): AIUsage;
}

export interface AIRouterPort {
  get(role: RoleName): AIClient;
  isSpecialized(role: RoleName): boolean;
  status(): Record<string, { configured: boolean; model: string | null; usesSharedPlanningEndpoint: boolean; requests?: number; failures?: number; promptTokens?: number; completionTokens?: number }>;
  requestJSON?<T = Record<string, unknown>>(role: RoleName, system: string, user: string, options?: { temperature?: number; maxTokens?: number; json?: boolean; timeoutMs?: number; retries?: number; signal?: AbortSignal }): Promise<T>;
}

export type TaskStatus = 'queued' | 'active' | 'paused' | 'blocked' | 'completed' | 'failed';
export interface TaskRecord { id: string; title: string; description: string; status: TaskStatus; priority: number; progress: number; dependencies: string[]; checkpoint: string; world: string | null; createdAt: string; updatedAt: string; }
export interface NewTask { title: string; description?: string; priority?: number; dependencies?: string[]; world?: string | null; }
export interface TaskPatch { status?: TaskStatus; priority?: number; progress?: number; checkpoint?: string; description?: string; }
export interface TaskCompletionEvidence { verified: true; taskId: string; action: BotAction; verification: string; }
export type MemoryScope = 'short_term' | 'long_term' | 'player' | 'world';
export interface ScopedMemory { id: number; scope: MemoryScope; scopeKey: string; content: string; importance: number; createdAt: string; expiresAt: string | null; }
export interface WorldPoint { category: 'resource' | 'structure' | 'player' | 'danger' | 'base' | 'other'; name: string; position: Position; details?: Record<string, unknown>; confidence?: number; }
export interface WorldCell { world: string; dimension: string; cellX: number; cellZ: number; visits: number; lastSeen: string; observations: Record<string, unknown>; }
export interface AIUsageRecord { role: string; model: string; promptTokens: number; completionTokens: number; retries: number; failed: boolean; }

export interface MemoryPort {
  event(kind: string, data: unknown, world?: string | null): void;
  lesson(lesson: string, outcome?: string, world?: string | null): void;
  upsertPlayer(name: string, notes?: Record<string, unknown>): void;
  recentPlayers(limit?: number): object[];
  finishObjectivesExcept(text: string): number | bigint;
  activeObjectives(): object[];
  snapshot(world: string, data: unknown, options?: { force?: boolean; intervalMs?: number }): boolean;
  recentEvents(limit?: number, world?: string | null): object[];
  recentLessons(limit?: number, world?: string | null): object[];
  getWorldSummary(world: string): string;
  setWorldSummary(world: string, summary: string): void;
  prune(options?: { maxEvents?: number; maxLessons?: number }): void;
  createTask(input: NewTask): TaskRecord;
  listTasks(world?: string | null, limit?: number): TaskRecord[];
  getTask(id: string): TaskRecord | null;
  updateTask(id: string, patch: TaskPatch): TaskRecord | null;
  readyTask(world?: string | null): TaskRecord | null;
  recordWorldCell(world: string, dimension: string, cellX: number, cellZ: number, observations: Record<string, unknown>): void;
  listWorldCells(world: string, limit?: number): WorldCell[];
  recordWorldPoint(world: string, point: WorldPoint): void;
  listWorldPoints(world: string, limit?: number): Array<WorldPoint & { id: number; lastSeen: string }>;
  remember(scope: MemoryScope, scopeKey: string, content: string, importance?: number, ttlMs?: number): void;
  recall(scope: MemoryScope, scopeKey: string, limit?: number): ScopedMemory[];
  cleanupMemory(maxAgeDays?: number): number;
  recordAIUsage(input: AIUsageRecord): void;
  aiUsageSummary(): Array<{ role: string; model: string; requests: number; failures: number; promptTokens: number; completionTokens: number; retries: number }>;
  recordSkillEvaluation(file: string, outcome: string, score: number, notes: string): void;
  skillEvaluationSummary(): Array<{ file: string; attempts: number; successes: number; averageScore: number }>;
  setRuntimeState(key: string, value: string): void;
  getRuntimeState(key: string): string | null;
  latestSnapshot(world?: string | null): Record<string, unknown> | null;
  close(): void;
}

export interface Skill {
  file: string;
  name: string;
  description: string;
  objective: string;
  triggers: string;
  actions: string[];
  instructions: string;
}

export interface SkillPort {
  relevant(context: unknown): Skill[];
  list(): Skill[];
  save(name: string, markdown: string): { file: string; name: string; updated: true };
  validateCandidate?(markdown: string): { valid: true; fingerprint: string; actions: string[] };
  rollback?(file: string): { file: string; restored: string };
  fingerprint?(file: string): string | null;
}

export interface TaskManagerPort {
  create(input: NewTask): TaskRecord;
  list(world?: string | null): TaskRecord[];
  current(world?: string | null): TaskRecord | null;
  checkpoint(id: string, checkpoint: string, progress?: number): TaskRecord | null;
  update(id: string, patch: TaskPatch): TaskRecord | null;
  resumeInterrupted(world?: string | null): number;
  complete(id: string, evidence: TaskCompletionEvidence): TaskRecord | null;
}

export interface WorldIntelligencePort {
  observe(world: string, observation: GameObservation): void;
  addPoint(world: string, point: WorldPoint): void;
  summary(world: string): Record<string, unknown>;
}

export interface ControlSystemPort {
  paused: boolean;
  emergencyStopped: boolean;
  processChat(chat: ChatLine[], stop: () => Promise<void>): void;
  canExecute(action: BotAction, observation: GameObservation, capabilities: string[]): { allowed: boolean; reason?: string };
  pause(reason?: string): void;
  resume(): void;
  emergencyStop(stop: () => Promise<void>): Promise<void>;
  snapshot(): Record<string, unknown>;
}

export interface RecoverySystemPort {
  observe(observation: GameObservation): Array<{ type: string; details: Record<string, unknown> }>;
  disconnect(reason: string): void;
  recordActionFailure(action: BotAction, error: string): boolean;
  recordActionSuccess?(): void;
  snapshot(): Record<string, unknown>;
}

export interface PluginManagerPort {
  load(): Promise<void>;
  capabilities(): string[];
  descriptions(): Array<{ name: string; description: string; plugin: string }>;
  execute(action: BotAction, context: { edition: ServerType; world: string; observation: GameObservation }): Promise<ActionResult>;
}

export interface Logger {
  debug(...values: unknown[]): void;
  info(...values: unknown[]): void;
  warn(...values: unknown[]): void;
  error(...values: unknown[]): void;
}
