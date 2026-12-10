import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
let hasBetterSqlite3 = false;
try { require.resolve('better-sqlite3'); hasBetterSqlite3 = true; } catch { /* optional until npm install */ }

test('SQLite memory store persists tasks, world data, scoped lessons, player notes and usage', { skip: !hasBetterSqlite3 }, async () => {
  const { MemoryStore } = await import('../src/memory/store.js');
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-memory-'));
  const store = new MemoryStore(path.join(directory, 'memory.sqlite'));
  try {
    const world = 'java:test:overworld';
    const prerequisite = store.createTask({ title: 'Locate a safe building area', world, priority: 80 });
    const dependent = store.createTask({ title: 'Build a shelter', world, dependencies: [prerequisite.id], priority: 70 });
    assert.equal(store.readyTask(world)?.id, prerequisite.id);
    assert.equal(store.listTasks(world).find((task) => task.id === dependent.id)?.status, 'blocked');
    store.updateTask(prerequisite.id, { status: 'completed', progress: 100 });
    assert.equal(store.readyTask(world)?.id, dependent.id);

    store.remember('short_term', world, 'Saw a river near spawn', 50, 60_000);
    store.remember('player', 'alex', 'Prefers building in plains', 65, 30 * 86400_000);
    store.remember('player', 'sam', 'Avoids deep caves', 60, 30 * 86400_000);
    store.remember('long_term', 'global', 'Use torches when exploring caves', 75);
    assert.match(store.recall('player', 'alex')[0]?.expiresAt || '', /^\d{4}-/);
    store.lesson('Avoid this dangerous route at night', 'learned', world);
    assert.ok(store.recall('world', world).some((entry) => entry.content.includes('dangerous route')));
    assert.ok(store.recall('player', 'alex').some((entry) => entry.content.includes('Prefers building')),
      'writing a world lesson must not erase player-specific memory');
    assert.ok(store.recall('player', 'sam').some((entry) => entry.content.includes('Avoids deep caves')),
      'writing another scope must not erase a different player');
    assert.ok(store.recall('long_term', 'global').some((entry) => entry.content.includes('Use torches')),
      'world lessons must preserve global long-term memory');
    store.remember('world', 'another-world', 'There is a village near the plains', 70);
    assert.ok(store.recall('world', world).length > 0, 'remembering another world must preserve this world');

    store.upsertPlayer('Alex', { lastMessage: 'hello' });
    store.upsertPlayer('Alex', { lastObservedWorld: world });
    const player = store.recentPlayers(5).find((entry) => (entry as {name:string}).name === 'Alex') as {notes:Record<string,unknown>};
    assert.deepEqual(player.notes, { lastMessage: 'hello', lastObservedWorld: world });

    store.recordWorldCell(world, 'overworld', 2, -3, { visits: 1 });
    store.recordWorldPoint(world, { category: 'resource', name: 'diamond_ore', position: {x:32,y:12,z:-48}, confidence:0.8 });
    assert.equal(store.listWorldCells(world).length, 1);
    assert.equal(store.listWorldPoints(world)[0]?.name, 'diamond_ore');
    store.snapshot(world, { health: 20 }, { force: true });
    assert.equal(store.latestSnapshot(world)?.health, 20);
    assert.equal(store.snapshot(world, { health: 19 }), false, 'same-world snapshots should obey the write interval');
    assert.equal(store.snapshot('bedrock:other:overworld', { health: 20 }), true,
      'one world snapshot must not throttle a different world');

    store.recordAIUsage({ role:'planning',model:'test-model',promptTokens:10,completionTokens:20,retries:1,failed:false });
    assert.equal(store.aiUsageSummary()[0]?.completionTokens, 20);
    store.recordSkillEvaluation('survival.md','success',1,'verified');
    assert.equal(store.skillEvaluationSummary()[0]?.successes, 1);
    store.setRuntimeState('control.paused','true');
    assert.equal(store.getRuntimeState('control.paused'), 'true');
  } finally {
    store.close();
    fs.rmSync(directory, { recursive: true, force: true });
  }
});

test('SQLite store migrates legacy objectives table without updated_at', { skip: !hasBetterSqlite3 }, async () => {
  const Database = require('better-sqlite3') as new (filename: string) => { exec(sql: string): void; close(): void };
  const { MemoryStore } = await import('../src/memory/store.js');
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-memory-migration-'));
  const filename = path.join(directory, 'legacy.sqlite');
  const legacy = new Database(filename);
  legacy.exec(`CREATE TABLE objectives(id INTEGER PRIMARY KEY, created_at TEXT NOT NULL, text TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'active');
    INSERT INTO objectives(created_at,text,status) VALUES('2020-01-01T00:00:00.000Z','Old objective','active');`);
  legacy.close();
  const store = new MemoryStore(filename);
  try {
    assert.equal(store.activeObjectives().length, 1);
    store.finishObjectivesExcept('New objective');
    assert.equal(store.activeObjectives().length, 1);
  } finally {
    store.close();
    fs.rmSync(directory, { recursive: true, force: true });
  }
});


test('task queue heals duplicate active tasks and fails tasks with failed prerequisites', { skip: !hasBetterSqlite3 }, async () => {
  const { MemoryStore } = await import('../src/memory/store.js');
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-memory-task-queue-'));
  const store = new MemoryStore(path.join(directory, 'memory.sqlite'));
  try {
    const first = store.createTask({ title: 'First active', world: 'world-a', priority: 40 });
    const second = store.createTask({ title: 'Second active', world: 'world-a', priority: 90 });
    store.updateTask(first.id, { status: 'active' });
    store.updateTask(second.id, { status: 'active' });
    assert.equal(store.readyTask('world-a')?.id, second.id, 'highest-priority stale active task is retained');
    assert.equal(store.getTask(first.id)?.status, 'queued', 'only one task remains active');

    const dependent = store.createTask({ title: 'Task depending on a failed task', world: 'world-a', dependencies: [first.id] });
    store.updateTask(first.id, { status: 'failed' });
    store.readyTask('world-a');
    assert.equal(store.getTask(dependent.id)?.status, 'failed');
    assert.match(store.getTask(dependent.id)?.checkpoint || '', /prerequisite .* is failed/);

    const invalidPriority = store.createTask({ title: 'Sanitized priority', priority: Number.NaN });
    assert.equal(invalidPriority.priority, 50);
  } finally {
    store.close();
    fs.rmSync(directory, { recursive: true, force: true });
  }
});
