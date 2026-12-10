import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import type { Skill } from '../types.js';

interface SkillMetadata {
  name?: string;
  description?: string;
  objective?: string;
  triggers?: string;
  actions?: string;
  [key: string]: string | undefined;
}

function parseFrontMatter(source: string): { meta: SkillMetadata; body: string } {
  const match = source.match(/^---\s*\r?\n([\s\S]*?)\r?\n---\s*\r?\n?([\s\S]*)$/);
  if (!match) return { meta: {}, body: source };
  const meta: SkillMetadata = {};
  for (const line of match[1]!.split(/\r?\n/)) {
    const index = line.indexOf(':');
    if (index > 0) {
      const key = line.slice(0, index).trim();
      const value = line.slice(index + 1).trim().replace(/^['"]|['"]$/g, '');
      meta[key] = value;
    }
  }
  return { meta, body: match[2]! };
}

const safeName = (value: string): string => value.toLowerCase()
  .replace(/[^a-z0-9-]+/g, '-').replace(/^-|-$/g, '').slice(0, 50);

const allowedSkillActions = new Set([
  'observe', 'chat', 'look', 'move_to', 'follow_player', 'stop', 'dig_nearby',
  'collect_block', 'place_block', 'equip', 'craft', 'eat', 'activate_block', 'drop_item',
]);

export class SkillManager {
  readonly dir: string;
  readonly historyDir: string;

  constructor(dir: string, historyDir = './data/skill-history') {
    this.dir = path.resolve(dir);
    this.historyDir = path.resolve(historyDir);
    fs.mkdirSync(this.dir, { recursive: true });
    fs.mkdirSync(this.historyDir, { recursive: true });
  }

  list(): Skill[] {
    return fs.readdirSync(this.dir, { withFileTypes: true })
      .filter((entry) => entry.isFile() && entry.name.endsWith('.md'))
      .map((entry) => {
        const file = entry.name;
        const { meta, body } = parseFrontMatter(fs.readFileSync(path.join(this.dir, file), 'utf8'));
        const actions = String(meta.actions || '').split(',').map((action) => action.trim()).filter(Boolean);
        return {
          file,
          name: meta.name || file,
          description: meta.description || '',
          objective: meta.objective || '',
          triggers: meta.triggers || '',
          actions,
          instructions: body.slice(0, 5000),
        };
      });
  }

  relevant(context: unknown): Skill[] {
    const haystack = JSON.stringify(context).toLowerCase();
    return this.list().filter((skill) => {
      const triggers = skill.triggers.split(',').map((trigger) => trigger.trim().toLowerCase()).filter(Boolean);
      return triggers.length === 0 || triggers.some((trigger) => haystack.includes(trigger));
    });
  }

  validate(markdown: string): SkillMetadata {
    if (typeof markdown !== 'string' || markdown.length < 30 || markdown.length > 20000) {
      throw new Error('Skill must be 30–20000 characters');
    }
    if (!markdown.startsWith('---')) throw new Error('Skill must include front matter');
    const { meta, body } = parseFrontMatter(markdown);
    for (const key of ['name', 'description', 'objective', 'triggers', 'actions'] as const) {
      if (!meta[key]) throw new Error(`Skill front matter requires ${key}`);
    }
    const actions = String(meta.actions).split(',').map((action) => action.trim()).filter(Boolean);
    if (!actions.length || actions.some((action) => !allowedSkillActions.has(action))) {
      throw new Error('Skill actions must be a comma-separated list of supported action names');
    }
    if (!body.trim()) throw new Error('Skill instructions cannot be empty');
    return meta;
  }

  validateCandidate(markdown: string): { valid: true; fingerprint: string; actions: string[] } {
    const meta = this.validate(markdown);
    const actions = String(meta.actions || '').split(',').map((action) => action.trim()).filter(Boolean);
    return { valid: true, fingerprint: crypto.createHash('sha256').update(markdown).digest('hex'), actions };
  }

  save(name: string, markdown: string): { file: string; name: string; updated: true } {
    const meta = this.validate(markdown);
    this.validateCandidate(markdown);
    const file = `${safeName(name || meta.name || '')}.md`;
    if (file === '.md') throw new Error('Invalid skill name');
    const target = path.join(this.dir, file);
    if (!path.resolve(target).startsWith(`${this.dir}${path.sep}`)) throw new Error('Invalid skill path');
    if (fs.existsSync(target)) {
      const stat = fs.lstatSync(target);
      if (stat.isSymbolicLink() || !stat.isFile()) throw new Error('Refusing to replace non-regular skill file');
      const old = fs.readFileSync(target, 'utf8');
      const version = `${Date.now()}-${crypto.createHash('sha256').update(old).digest('hex').slice(0, 12)}-${file}`;
      fs.writeFileSync(path.join(this.historyDir, version), old, { flag: 'wx' });
    }
    const temp = `${target}.${crypto.randomUUID()}.tmp`;
    try {
      fs.writeFileSync(temp, markdown, { flag: 'wx' });
      fs.renameSync(temp, target);
    } finally {
      try { fs.rmSync(temp, { force: true }); } catch { /* Best-effort temporary-file cleanup. */ }
    }
    return { file, name: meta.name || file, updated: true };
  }

  fingerprint(file: string): string | null {
    if (!/^[a-z0-9-]+\.md$/i.test(file)) return null;
    const target = path.join(this.dir, file);
    try {
      const stat = fs.lstatSync(target);
      if (stat.isSymbolicLink() || !stat.isFile()) return null;
      return crypto.createHash('sha256').update(fs.readFileSync(target)).digest('hex');
    } catch { return null; }
  }

  rollback(file: string): { file: string; restored: string } {
    if (!/^[a-z0-9-]+\.md$/i.test(file)) throw new Error('Invalid skill filename');
    const target = path.join(this.dir, file);
    if (!path.resolve(target).startsWith(`${this.dir}${path.sep}`)) throw new Error('Invalid skill path');
    if (fs.existsSync(target)) {
      const stat = fs.lstatSync(target);
      if (stat.isSymbolicLink() || !stat.isFile()) throw new Error('Refusing to overwrite non-regular skill file');
    }
    const versions = fs.readdirSync(this.historyDir).filter((name) => name.endsWith(`-${file}`)).sort().reverse();
    if (!versions.length) throw new Error('No previous version available');
    const current = fs.existsSync(target) ? fs.readFileSync(target, 'utf8') : null;
    if (current !== null) {
      const backup = `${Date.now()}-${crypto.createHash('sha256').update(current).digest('hex').slice(0, 12)}-${file}`;
      fs.writeFileSync(path.join(this.historyDir, backup), current, { flag: 'wx' });
    }
    fs.copyFileSync(path.join(this.historyDir, versions[0]!), target);
    return { file, restored: versions[0]! };
  }
}
