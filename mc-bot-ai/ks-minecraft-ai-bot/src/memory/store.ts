import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { randomUUID } from 'node:crypto';
import type { AIUsageRecord, MemoryScope, NewTask, ScopedMemory, TaskPatch, TaskRecord, TaskStatus, WorldCell, WorldPoint } from '../types.js';

interface ObjectiveRow { id: number; text: string; created_at: string; }
interface PlayerRow { name: string; first_seen: string; last_seen: string; notes: string; }
interface EventRow { ts: string; kind: string; data: string; }
interface LessonRow { lesson: string; outcome: string; ts: string; }
interface SummaryRow { summary: string; }
interface TaskRow { id: string; title: string; description: string; status: TaskStatus; priority: number; progress: number; dependencies: string; checkpoint: string; world: string | null; created_at: string; updated_at: string; }
interface WorldCellRow { world: string; dimension: string; cell_x: number; cell_z: number; visits: number; last_seen: string; observations: string; }
interface WorldPointRow { id: number; category: WorldPoint['category']; name: string; x: number; y: number; z: number; details: string; confidence: number; last_seen: string; }
interface ScopedMemoryRow { id: number; scope: MemoryScope; scope_key: string; content: string; importance: number; created_at: string; expires_at: string | null; }
interface UsageRow { role: string; model: string; requests: number; failures: number; prompt_tokens: number; completion_tokens: number; retries: number; }
interface SqliteRunResult { changes: number; lastInsertRowid: number | bigint; }
interface SqliteStatement {
  run(...parameters: unknown[]): SqliteRunResult;
  all<T = Record<string, unknown>>(...parameters: unknown[]): T[];
  get<T = Record<string, unknown>>(...parameters: unknown[]): T | undefined;
}
interface SqliteDatabase {
  pragma(source: string): unknown;
  exec(source: string): this;
  prepare(source: string): SqliteStatement;
  close(): void;
}
const require = createRequire(import.meta.url);
const Database = require('better-sqlite3') as { new (filename: string): SqliteDatabase };

export class MemoryStore {
  private readonly db: SqliteDatabase;
  private readonly insertEvent;
  private readonly insertLesson;
  private readonly lastSnapshotAt = new Map<string, number>();

  constructor(filename: string) {
    const absolute = path.resolve(filename);
    fs.mkdirSync(path.dirname(absolute), { recursive: true });
    this.db = new Database(absolute);
    this.db.pragma('journal_mode = WAL');
    this.db.pragma('foreign_keys = ON');
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS events(id INTEGER PRIMARY KEY, ts TEXT NOT NULL, kind TEXT NOT NULL, world TEXT, data TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS lessons(id INTEGER PRIMARY KEY, ts TEXT NOT NULL, world TEXT, lesson TEXT NOT NULL, outcome TEXT);
      CREATE TABLE IF NOT EXISTS players(name TEXT PRIMARY KEY, first_seen TEXT NOT NULL, last_seen TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '{}');
      CREATE TABLE IF NOT EXISTS objectives(id INTEGER PRIMARY KEY, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, text TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'active');
      CREATE TABLE IF NOT EXISTS snapshots(id INTEGER PRIMARY KEY, ts TEXT NOT NULL, world TEXT, data TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS world_memory(world TEXT PRIMARY KEY, summary TEXT NOT NULL, updated_at TEXT NOT NULL);
      CREATE TABLE IF NOT EXISTS tasks(id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, priority INTEGER NOT NULL DEFAULT 50, progress REAL NOT NULL DEFAULT 0, dependencies TEXT NOT NULL DEFAULT '[]', checkpoint TEXT NOT NULL DEFAULT '', world TEXT, created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS idx_tasks_world_status_priority ON tasks(world,status,priority DESC,updated_at DESC);
      CREATE TABLE IF NOT EXISTS world_cells(world TEXT NOT NULL, dimension TEXT NOT NULL, cell_x INTEGER NOT NULL, cell_z INTEGER NOT NULL, visits INTEGER NOT NULL DEFAULT 1, last_seen TEXT NOT NULL, observations TEXT NOT NULL DEFAULT '{}', PRIMARY KEY(world,dimension,cell_x,cell_z));
      CREATE TABLE IF NOT EXISTS world_points(id INTEGER PRIMARY KEY, world TEXT NOT NULL, category TEXT NOT NULL, name TEXT NOT NULL, x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, details TEXT NOT NULL DEFAULT '{}', confidence REAL NOT NULL DEFAULT 1, last_seen TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS idx_world_points_world_category ON world_points(world,category,last_seen DESC);
      CREATE TABLE IF NOT EXISTS scoped_memories(id INTEGER PRIMARY KEY, scope TEXT NOT NULL, scope_key TEXT NOT NULL, content TEXT NOT NULL, importance INTEGER NOT NULL DEFAULT 50, created_at TEXT NOT NULL, expires_at TEXT);
      CREATE INDEX IF NOT EXISTS idx_scoped_memories_lookup ON scoped_memories(scope,scope_key,importance DESC,id DESC);
      CREATE TABLE IF NOT EXISTS ai_usage(id INTEGER PRIMARY KEY, ts TEXT NOT NULL, role TEXT NOT NULL, model TEXT NOT NULL, prompt_tokens INTEGER NOT NULL, completion_tokens INTEGER NOT NULL, retries INTEGER NOT NULL, failed INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS idx_ai_usage_ts ON ai_usage(ts DESC);
      CREATE TABLE IF NOT EXISTS skill_evaluations(id INTEGER PRIMARY KEY, ts TEXT NOT NULL, file TEXT NOT NULL, outcome TEXT NOT NULL, score REAL NOT NULL, notes TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS idx_skill_eval_file ON skill_evaluations(file,ts DESC);
      CREATE TABLE IF NOT EXISTS runtime_state(key TEXT PRIMARY KEY, value TEXT NOT NULL, updated_at TEXT NOT NULL);
      CREATE INDEX IF NOT EXISTS idx_events_kind_id ON events(kind,id DESC);
      CREATE INDEX IF NOT EXISTS idx_events_world_id ON events(world,id DESC);
      CREATE INDEX IF NOT EXISTS idx_lessons_world_id ON lessons(world,id DESC);
      CREATE INDEX IF NOT EXISTS idx_snapshots_world_id ON snapshots(world,id DESC);
    `);

    // Migrate older databases which had no objectives.updated_at column.
    const objectiveColumns = this.db.prepare('PRAGMA table_info(objectives)').all<{ name: string }>().map((column) => column.name);
    if (!objectiveColumns.includes('updated_at')) {
      this.db.exec("ALTER TABLE objectives ADD COLUMN updated_at TEXT NOT NULL DEFAULT ''");
      this.db.exec("UPDATE objectives SET updated_at=created_at WHERE updated_at='' ");
    }

    this.insertEvent = this.db.prepare('INSERT INTO events(ts,kind,world,data) VALUES(?,?,?,?)');
    this.insertLesson = this.db.prepare('INSERT INTO lessons(ts,world,lesson,outcome) VALUES(?,?,?,?)');
  }

  event(kind: string, data: unknown, world: string | null = null): void {
    this.insertEvent.run(new Date().toISOString(), String(kind), world, JSON.stringify(data ?? null));
  }

  lesson(lesson: string, outcome = 'unknown', world: string | null = null): void {
    const now = new Date().toISOString();
    const text = String(lesson).trim().slice(0, 2000);
    if (!text) return;
    this.insertLesson.run(now, world, text, String(outcome).slice(0, 40));
    // Every retained lesson is also available through the scoped-memory API after restarts.
    const scope: MemoryScope = world ? 'world' : 'long_term';
    const scopeKey = world || 'global';
    this.db.prepare('INSERT INTO scoped_memories(scope,scope_key,content,importance,created_at,expires_at) VALUES(?,?,?,?,?,NULL)')
      .run(scope, scopeKey, text, outcome === 'learned' ? 90 : outcome === 'success' ? 75 : 65, now);
    // Bound this scope/key only. The outer WHERE is essential: without it,
    // inserting one lesson would delete every other player's/world's memories.
    this.db.prepare(`DELETE FROM scoped_memories WHERE scope=? AND scope_key=? AND id NOT IN (
      SELECT id FROM scoped_memories WHERE scope=? AND scope_key=? ORDER BY importance DESC,id DESC LIMIT 150
    )`).run(scope, scopeKey, scope, scopeKey);
  }

  upsertPlayer(name: string, notes: Record<string, unknown> = {}): void {
    if (!name) return;
    const now = new Date().toISOString();
    const previous = this.db.prepare('SELECT notes FROM players WHERE name=?').get<{notes:string}>(String(name));
    const mergedNotes = { ...(previous ? this.safeJson(previous.notes) : {}), ...notes };
    this.db.prepare(`INSERT INTO players(name,first_seen,last_seen,notes) VALUES(?,?,?,?)
      ON CONFLICT(name) DO UPDATE SET last_seen=excluded.last_seen, notes=excluded.notes`)
      .run(String(name), now, now, JSON.stringify(mergedNotes));
  }

  recentPlayers(limit = 30): object[] {
    return this.db.prepare('SELECT name,first_seen,last_seen,notes FROM players ORDER BY last_seen DESC LIMIT ?')
      .all<PlayerRow>(limit)
      .map((player) => ({ ...player, notes: this.safeJson(player.notes) }));
  }

  createObjective(text: string): number | bigint {
    const now = new Date().toISOString();
    return this.db.prepare('INSERT INTO objectives(created_at,updated_at,text,status) VALUES(?,?,?,?)')
      .run(now, now, String(text).slice(0, 300), 'active').lastInsertRowid;
  }

  finishObjectivesExcept(text: string): number | bigint {
    this.db.prepare("UPDATE objectives SET status='superseded', updated_at=? WHERE status='active' AND text<>?")
      .run(new Date().toISOString(), String(text));
    const existing = this.db.prepare("SELECT id FROM objectives WHERE status='active' AND text=? ORDER BY id DESC LIMIT 1")
      .get<{ id: number | bigint }>(String(text));
    if (!existing) return this.createObjective(text);
    return existing.id;
  }

  activeObjectives(): object[] {
    return this.db.prepare("SELECT id,text,created_at FROM objectives WHERE status='active' ORDER BY id DESC LIMIT 10")
      .all<ObjectiveRow>();
  }

  completeObjective(id: number | bigint): void {
    this.db.prepare("UPDATE objectives SET status='completed', updated_at=? WHERE id=?")
      .run(new Date().toISOString(), id);
  }

  snapshot(world: string, data: unknown, { force = false, intervalMs = 30000 }: { force?: boolean; intervalMs?: number } = {}): boolean {
    const now = Date.now();
    const previousSnapshotAt = this.lastSnapshotAt.get(world) || 0;
    if (!force && now - previousSnapshotAt < intervalMs) return false;
    this.db.prepare('INSERT INTO snapshots(ts,world,data) VALUES(?,?,?)')
      .run(new Date().toISOString(), world, JSON.stringify(data));
    this.lastSnapshotAt.set(world, now);
    this.db.prepare('DELETE FROM snapshots WHERE id NOT IN (SELECT id FROM snapshots ORDER BY id DESC LIMIT 500)').run();
    return true;
  }

  recentEvents(limit = 20, world: string | null = null): object[] {
    const statement = world
      ? this.db.prepare('SELECT ts,kind,data FROM events WHERE world=? OR world IS NULL ORDER BY id DESC LIMIT ?')
      : this.db.prepare('SELECT ts,kind,data FROM events ORDER BY id DESC LIMIT ?');
    const rows = (world ? statement.all<EventRow>(world, limit) : statement.all<EventRow>(limit));
    return rows.reverse().map((row) => ({ ...row, data: this.safeJsonValue(row.data) }));
  }

  recentLessons(limit = 12, world: string | null = null): object[] {
    const statement = world
      ? this.db.prepare('SELECT lesson,outcome,ts FROM lessons WHERE world=? OR world IS NULL ORDER BY id DESC LIMIT ?')
      : this.db.prepare('SELECT lesson,outcome,ts FROM lessons ORDER BY id DESC LIMIT ?');
    return world ? statement.all<LessonRow>(world, limit) : statement.all<LessonRow>(limit);
  }

  getWorldSummary(world: string): string {
    return this.db.prepare('SELECT summary FROM world_memory WHERE world=?').get<SummaryRow>(world)?.summary || '';
  }

  setWorldSummary(world: string, summary: string): void {
    this.db.prepare(`INSERT INTO world_memory(world,summary,updated_at) VALUES(?,?,?)
      ON CONFLICT(world) DO UPDATE SET summary=excluded.summary,updated_at=excluded.updated_at`)
      .run(world, String(summary).slice(0, 6000), new Date().toISOString());
  }

  prune({ maxEvents = 20000, maxLessons = 5000 }: { maxEvents?: number; maxLessons?: number } = {}): void {
    this.db.prepare('DELETE FROM events WHERE id NOT IN (SELECT id FROM events ORDER BY id DESC LIMIT ?)').run(maxEvents);
    this.db.prepare('DELETE FROM lessons WHERE id NOT IN (SELECT id FROM lessons ORDER BY id DESC LIMIT ?)').run(maxLessons);
  }

  private taskFromRow(row: TaskRow): TaskRecord {
    let dependencies: string[] = [];
    try { const parsed: unknown = JSON.parse(row.dependencies); dependencies = Array.isArray(parsed) ? parsed.filter((value): value is string => typeof value === 'string') : []; } catch { dependencies = []; }
    return { id: row.id, title: row.title, description: row.description, status: row.status, priority: row.priority,
      progress: row.progress, dependencies, checkpoint: row.checkpoint, world: row.world,
      createdAt: row.created_at, updatedAt: row.updated_at };
  }

  createTask(input: NewTask): TaskRecord {
    const title = String(input.title || '').trim().slice(0, 180);
    if (!title) throw new Error('Task title cannot be empty');
    const dependencies = [...new Set((input.dependencies || []).map((id) => String(id).trim()).filter(Boolean))];
    const now = new Date().toISOString();
    const id = randomUUID();
    const rawPriority = typeof input.priority === 'number' && Number.isFinite(input.priority) ? input.priority : 50;
    const priority = Math.max(0, Math.min(100, Math.round(rawPriority)));
    this.db.prepare(`INSERT INTO tasks(id,title,description,status,priority,progress,dependencies,checkpoint,world,created_at,updated_at)
      VALUES(?,?,?,'queued',?,0,?,'',?,?,?)`).run(id, title, String(input.description || '').slice(0, 3000),
        priority, JSON.stringify(dependencies), input.world ?? null, now, now);
    const task = this.db.prepare('SELECT * FROM tasks WHERE id=?').get<TaskRow>(id);
    if (!task) throw new Error('Failed to create task');
    return this.taskFromRow(task);
  }

  listTasks(world: string | null = null, limit = 40): TaskRecord[] {
    const safeLimit = Math.max(1, Math.min(5000, Math.floor(limit)));
    const rows = world
      ? this.db.prepare('SELECT * FROM tasks WHERE world=? OR world IS NULL ORDER BY CASE status WHEN \'active\' THEN 0 WHEN \'queued\' THEN 1 ELSE 2 END, priority DESC, updated_at DESC LIMIT ?').all<TaskRow>(world, safeLimit)
      : this.db.prepare('SELECT * FROM tasks ORDER BY CASE status WHEN \'active\' THEN 0 WHEN \'queued\' THEN 1 ELSE 2 END, priority DESC, updated_at DESC LIMIT ?').all<TaskRow>(safeLimit);
    return rows.map((row) => this.taskFromRow(row));
  }

  getTask(id: string): TaskRecord | null {
    const row = this.db.prepare('SELECT * FROM tasks WHERE id=?').get<TaskRow>(id);
    return row ? this.taskFromRow(row) : null;
  }

  updateTask(id: string, patch: TaskPatch): TaskRecord | null {
    const current = this.db.prepare('SELECT * FROM tasks WHERE id=?').get<TaskRow>(id);
    if (!current) return null;
    const allowedStatuses: readonly TaskStatus[] = ['queued','active','blocked','paused','failed','completed'];
    const status = patch.status ?? current.status;
    if (!allowedStatuses.includes(status)) throw new Error(`Invalid task status: ${String(status)}`);
    const rawProgress = typeof patch.progress === 'number' && Number.isFinite(patch.progress) ? patch.progress : current.progress;
    const progress = Math.max(0, Math.min(100, rawProgress));
    const rawPriority = typeof patch.priority === 'number' && Number.isFinite(patch.priority) ? patch.priority : current.priority;
    const priority = Math.max(0, Math.min(100, Math.round(rawPriority)));
    this.db.prepare(`UPDATE tasks SET status=?,priority=?,progress=?,checkpoint=?,description=?,updated_at=? WHERE id=?`)
      .run(status, priority, progress, patch.checkpoint ?? current.checkpoint,
        patch.description ?? current.description, new Date().toISOString(), id);
    const updated = this.db.prepare('SELECT * FROM tasks WHERE id=?').get<TaskRow>(id);
    return updated ? this.taskFromRow(updated) : null;
  }

  readyTask(world: string | null = null): TaskRecord | null {
    const candidates = this.listTasks(world, 5000).filter((task) => ['queued','active','blocked'].includes(task.status));
    const completed = new Set(this.db.prepare("SELECT id FROM tasks WHERE status='completed'").all<{id:string}>().map((row) => row.id));
    const ready: TaskRecord[] = [];
    for (const task of candidates) {
      const dependencies = task.dependencies.map((id) => ({ id, task: this.getTask(id) }));
      const failedDependency = dependencies.find((entry) => !entry.task || entry.task.status === 'failed');
      if (failedDependency) {
        this.updateTask(task.id, {
          status: 'failed',
          checkpoint: `Cannot continue: prerequisite ${failedDependency.id} is ${failedDependency.task ? 'failed' : 'missing'}.`,
        });
        continue;
      }
      const dependenciesMet = dependencies.every((entry) => completed.has(entry.id));
      if (dependenciesMet) {
        if (task.status === 'blocked') this.updateTask(task.id, { status: 'queued' });
        ready.push({ ...task, status: task.status === 'blocked' ? 'queued' : task.status });
      } else if (task.status !== 'blocked') {
        this.updateTask(task.id, { status: 'blocked', checkpoint: task.checkpoint || 'Waiting for prerequisite tasks to complete.' });
      }
    }

    // Exactly one task may be active in a world queue. Heal stale databases that
    // contain several active rows left by old releases or interrupted updates.
    const chosen = ready.find((task) => task.status === 'active') || ready[0];
    for (const task of ready) {
      if (task.status === 'active' && task.id !== chosen?.id) this.updateTask(task.id, { status: 'queued' });
    }
    if (!chosen) return null;
    return this.updateTask(chosen.id, { status: 'active' });
  }

  recordWorldCell(world: string, dimension: string, cellX: number, cellZ: number, observations: Record<string, unknown>): void {
    const now = new Date().toISOString();
    this.db.prepare(`INSERT INTO world_cells(world,dimension,cell_x,cell_z,visits,last_seen,observations) VALUES(?,?,?,?,1,?,?)
      ON CONFLICT(world,dimension,cell_x,cell_z) DO UPDATE SET visits=world_cells.visits+1,last_seen=excluded.last_seen,observations=excluded.observations`)
      .run(world, dimension, Math.floor(cellX), Math.floor(cellZ), now, JSON.stringify(observations).slice(0, 12000));
    this.db.prepare('DELETE FROM world_cells WHERE rowid NOT IN (SELECT rowid FROM world_cells ORDER BY last_seen DESC LIMIT 50000)').run();
  }

  listWorldCells(world: string, limit = 500): WorldCell[] {
    return this.db.prepare('SELECT * FROM world_cells WHERE world=? ORDER BY last_seen DESC LIMIT ?')
      .all<WorldCellRow>(world, Math.max(1, Math.min(5000, Math.floor(limit))))
      .map((row) => ({ world: row.world, dimension: row.dimension, cellX: row.cell_x, cellZ: row.cell_z,
        visits: row.visits, lastSeen: row.last_seen, observations: this.safeJson(row.observations) }));
  }

  recordWorldPoint(world: string, point: WorldPoint): void {
    const { x, y, z } = point.position;
    if (![x,y,z].every(Number.isFinite)) throw new Error('World point coordinates must be finite');
    const now = new Date().toISOString();
    const details = JSON.stringify(point.details || {}).slice(0, 4000);
    const nearby = this.db.prepare(`SELECT id FROM world_points WHERE world=? AND category=? AND name=? AND ABS(x-?)<2 AND ABS(y-?)<2 AND ABS(z-?)<2 ORDER BY last_seen DESC LIMIT 1`)
      .get<{id:number}>(world, point.category, point.name.slice(0,100), x, y, z);
    if (nearby) {
      this.db.prepare('UPDATE world_points SET details=?,confidence=?,last_seen=? WHERE id=?')
        .run(details, Math.max(0, Math.min(1, point.confidence ?? 1)), now, nearby.id);
    } else {
      this.db.prepare('INSERT INTO world_points(world,category,name,x,y,z,details,confidence,last_seen) VALUES(?,?,?,?,?,?,?,?,?)')
        .run(world, point.category, point.name.slice(0,100), x,y,z,details,Math.max(0,Math.min(1,point.confidence ?? 1)),now);
    }
    this.db.prepare('DELETE FROM world_points WHERE rowid NOT IN (SELECT rowid FROM world_points ORDER BY last_seen DESC LIMIT 50000)').run();
  }

  listWorldPoints(world: string, limit = 300): Array<WorldPoint & { id: number; lastSeen: string }> {
    return this.db.prepare('SELECT * FROM world_points WHERE world=? ORDER BY last_seen DESC LIMIT ?')
      .all<WorldPointRow>(world, Math.max(1, Math.min(3000, Math.floor(limit))))
      .map((row) => ({ id: row.id, category: row.category, name: row.name,
        position: { x: row.x, y: row.y, z: row.z }, details: this.safeJson(row.details), confidence: row.confidence, lastSeen: row.last_seen }));
  }

  remember(scope: MemoryScope, scopeKey: string, content: string, importance = 50, ttlMs?: number): void {
    const value = String(content).trim().slice(0, 6000);
    if (!value) return;
    const now = new Date();
    const expiresAt = ttlMs !== undefined || scope === 'short_term'
      ? new Date(now.getTime() + Math.max(60_000, ttlMs ?? 6 * 60 * 60 * 1000)).toISOString()
      : null;
    this.db.prepare('INSERT INTO scoped_memories(scope,scope_key,content,importance,created_at,expires_at) VALUES(?,?,?,?,?,?)')
      .run(scope, String(scopeKey).slice(0,200), value, Math.max(0,Math.min(100,Math.round(importance))), now.toISOString(), expiresAt);
    const boundedScopeKey = String(scopeKey).slice(0,200);
    // Retain the per-key cap without deleting any other memory scope/key.
    this.db.prepare(`DELETE FROM scoped_memories WHERE scope=? AND scope_key=? AND id NOT IN (
      SELECT id FROM scoped_memories WHERE scope=? AND scope_key=? ORDER BY importance DESC,id DESC LIMIT 150
    )`).run(scope, boundedScopeKey, scope, boundedScopeKey);
  }

  recall(scope: MemoryScope, scopeKey: string, limit = 20): ScopedMemory[] {
    const now = new Date().toISOString();
    return this.db.prepare(`SELECT * FROM scoped_memories WHERE scope=? AND scope_key=? AND (expires_at IS NULL OR expires_at>?) ORDER BY importance DESC,id DESC LIMIT ?`)
      .all<ScopedMemoryRow>(scope, String(scopeKey).slice(0,200), now, Math.max(1,Math.min(100,Math.floor(limit))))
      .map((row) => ({ id: row.id, scope: row.scope, scopeKey: row.scope_key, content: row.content,
        importance: row.importance, createdAt: row.created_at, expiresAt: row.expires_at }));
  }

  cleanupMemory(maxAgeDays = 120): number {
    const now = new Date().toISOString();
    const cutoff = new Date(Date.now() - Math.max(7, maxAgeDays) * 86400000).toISOString();
    let removed = this.db.prepare('DELETE FROM scoped_memories WHERE expires_at IS NOT NULL AND expires_at<=?').run(now).changes;
    removed += this.db.prepare("DELETE FROM scoped_memories WHERE scope='short_term' AND created_at<?").run(cutoff).changes;
    // Bound high-cardinality stores in long-running worlds. Important/recent
    // memories are retained first; durable lessons remain separately in lessons.
    removed += this.db.prepare(`DELETE FROM scoped_memories WHERE id NOT IN (
      SELECT id FROM scoped_memories ORDER BY importance DESC,id DESC LIMIT 50000
    )`).run().changes;
    removed += this.db.prepare(`DELETE FROM players WHERE name NOT IN (
      SELECT name FROM players ORDER BY last_seen DESC LIMIT 10000
    )`).run().changes;
    removed += this.db.prepare(`DELETE FROM objectives WHERE status<>'active' AND id NOT IN (
      SELECT id FROM objectives WHERE status<>'active' ORDER BY updated_at DESC LIMIT 10000
    )`).run().changes;
    removed += this.db.prepare(`DELETE FROM world_memory WHERE world NOT IN (
      SELECT world FROM world_memory ORDER BY updated_at DESC LIMIT 10000
    )`).run().changes;
    this.prune();
    return removed;
  }

  recordAIUsage(input: AIUsageRecord): void {
    this.db.prepare('INSERT INTO ai_usage(ts,role,model,prompt_tokens,completion_tokens,retries,failed) VALUES(?,?,?,?,?,?,?)')
      .run(new Date().toISOString(), input.role, input.model, Math.max(0,input.promptTokens), Math.max(0,input.completionTokens), Math.max(0,input.retries), input.failed ? 1 : 0);
    this.db.prepare('DELETE FROM ai_usage WHERE id NOT IN (SELECT id FROM ai_usage ORDER BY id DESC LIMIT 20000)').run();
  }

  aiUsageSummary(): Array<{ role: string; model: string; requests: number; failures: number; promptTokens: number; completionTokens: number; retries: number }> {
    return this.db.prepare(`SELECT role,model,COUNT(*) AS requests,SUM(failed) AS failures,SUM(prompt_tokens) AS prompt_tokens,SUM(completion_tokens) AS completion_tokens,SUM(retries) AS retries FROM ai_usage GROUP BY role,model ORDER BY requests DESC`)
      .all<UsageRow>().map((row) => ({ role: row.role, model: row.model, requests: row.requests, failures: row.failures,
        promptTokens: row.prompt_tokens, completionTokens: row.completion_tokens, retries: row.retries }));
  }

  recordSkillEvaluation(file: string, outcome: string, score: number, notes: string): void {
    this.db.prepare('INSERT INTO skill_evaluations(ts,file,outcome,score,notes) VALUES(?,?,?,?,?)')
      .run(new Date().toISOString(), file.slice(0,200), outcome.slice(0,40), Math.max(0,Math.min(1,score)), notes.slice(0,2000));
    this.db.prepare('DELETE FROM skill_evaluations WHERE id NOT IN (SELECT id FROM skill_evaluations ORDER BY id DESC LIMIT 20000)').run();
  }

  skillEvaluationSummary(): Array<{ file: string; attempts: number; successes: number; averageScore: number }> {
    return this.db.prepare(`SELECT file,COUNT(*) AS attempts,SUM(CASE WHEN outcome='success' THEN 1 ELSE 0 END) AS successes,AVG(score) AS average_score FROM skill_evaluations GROUP BY file ORDER BY attempts DESC`)
      .all<{file:string;attempts:number;successes:number;average_score:number}>()
      .map((row) => ({ file: row.file, attempts: row.attempts, successes: row.successes, averageScore: row.average_score || 0 }));
  }

  setRuntimeState(key: string, value: string): void {
    this.db.prepare(`INSERT INTO runtime_state(key,value,updated_at) VALUES(?,?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value,updated_at=excluded.updated_at`)
      .run(key.slice(0,100), value.slice(0,4000), new Date().toISOString());
  }

  getRuntimeState(key: string): string | null {
    return this.db.prepare('SELECT value FROM runtime_state WHERE key=?').get<{value:string}>(key)?.value ?? null;
  }

  latestSnapshot(world: string | null = null): Record<string, unknown> | null {
    const row = world
      ? this.db.prepare('SELECT data FROM snapshots WHERE world=? ORDER BY id DESC LIMIT 1').get<{data:string}>(world)
      : this.db.prepare('SELECT data FROM snapshots ORDER BY id DESC LIMIT 1').get<{data:string}>();
    return row ? this.safeJson(row.data) : null;
  }

  private safeJsonValue(value: string): unknown {
    try { return JSON.parse(value) as unknown; }
    catch { return null; }
  }

  private safeJson(value: string): Record<string, unknown> {
    const parsed = this.safeJsonValue(value);
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed as Record<string, unknown> : {};
  }

  close(): void {
    this.db.pragma('wal_checkpoint(TRUNCATE)');
    this.db.close();
  }
}
