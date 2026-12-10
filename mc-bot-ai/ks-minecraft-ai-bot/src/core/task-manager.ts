import type { MemoryPort, NewTask, TaskPatch, TaskRecord, TaskManagerPort, TaskCompletionEvidence } from '../types.js';

/** Durable task orchestration backed by the canonical SQLite memory store. */
export class TaskManager implements TaskManagerPort {
  constructor(private readonly memory: MemoryPort) {}

  create(input: NewTask): TaskRecord {
    for (const dependency of input.dependencies || []) {
      const prerequisite = this.memory.getTask(dependency);
      if (!prerequisite) throw new Error(`Task dependency does not exist: ${dependency}`);
      if (prerequisite.status === 'failed') throw new Error(`Task dependency has failed: ${dependency}`);
      if (input.world && prerequisite.world && input.world !== prerequisite.world) {
        throw new Error(`Task dependency belongs to a different world: ${dependency}`);
      }
    }
    return this.memory.createTask(input);
  }

  list(world?: string | null): TaskRecord[] { return this.memory.listTasks(world ?? null, 60); }

  current(world?: string | null): TaskRecord | null { return this.memory.readyTask(world ?? null); }

  checkpoint(id: string, checkpoint: string, progress?: number): TaskRecord | null {
    return this.memory.updateTask(id, { checkpoint: checkpoint.slice(0, 2000), ...(progress === undefined ? {} : { progress }) });
  }

  update(id: string, patch: TaskPatch): TaskRecord | null { return this.memory.updateTask(id, patch); }

  resumeInterrupted(world?: string | null): number {
    let resumed = 0;
    for (const task of this.memory.listTasks(world ?? null, 5000)) {
      if (task.status === 'active' || task.status === 'paused') {
        this.memory.updateTask(task.id, { status: 'queued' });
        resumed += 1;
      }
    }
    return resumed;
  }

  complete(id: string, evidence: TaskCompletionEvidence): TaskRecord | null {
    const taskActions = new Set(['move_to', 'dig_nearby', 'collect_block', 'place_block', 'craft', 'eat', 'equip', 'activate_block', 'drop_item']);
    const task = this.memory.getTask(id);
    if (!task || task.status !== 'active') throw new Error('Only the active task can be completed');
    if (task.dependencies.some((dependency) => this.memory.getTask(dependency)?.status !== 'completed')) {
      throw new Error('Task prerequisites are not complete');
    }
    if (evidence.verified !== true || evidence.taskId !== id || evidence.action.taskId !== id
      || !taskActions.has(evidence.action.type) || typeof evidence.verification !== 'string' || evidence.verification.trim().length < 8) {
      throw new Error('Task completion requires a verified task-linked world action and evidence');
    }
    return this.memory.updateTask(id, { status: 'completed', progress: 100, checkpoint: `Verified completion: ${evidence.action.type} — ${evidence.verification.slice(0, 500)}` });
  }
}
