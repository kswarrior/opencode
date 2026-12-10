import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { SkillManager } from '../src/skills/manager.js';

const sample = (description = 'test skill'): string => `---\nname: Test Skill\ndescription: ${description}\nobjective: Remember a useful reusable procedure\ntriggers: test, minecraft\nactions: observe\n---\n# Instructions\nUse verified information only and reassess after actions.`;

test('skills load, discover by trigger, version, and rollback', (t) => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-skills-'));
  t.after(() => fs.rmSync(temp, { recursive: true, force: true }));
  const manager = new SkillManager(path.join(temp, 'skills'), path.join(temp, 'history'));
  manager.save('test-skill', sample());
  assert.equal(manager.list().length, 1);
  assert.equal(manager.relevant({ task: 'minecraft' }).length, 1);
  manager.save('test-skill', sample('updated test skill'));
  assert.equal(manager.rollback('test-skill.md').file, 'test-skill.md');
  assert.match(fs.readFileSync(path.join(temp, 'skills', 'test-skill.md'), 'utf8'), /description: test skill/);
});

test('skill rejects missing metadata and unsafe filenames are normalized', (t) => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-skills-'));
  t.after(() => fs.rmSync(temp, { recursive: true, force: true }));
  const manager = new SkillManager(path.join(temp, 'skills'), path.join(temp, 'history'));
  assert.throws(() => manager.save('bad', '---\nname: bad\n---\n'.padEnd(50, 'x')), /description/);
  assert.equal(manager.save('../../clean name', sample()).file, 'clean-name.md');
});

test('skill action metadata rejects unknown actions', (t) => {
  const temp = fs.mkdtempSync(path.join(os.tmpdir(), 'ks-skills-'));
  t.after(() => fs.rmSync(temp, { recursive: true, force: true }));
  const manager = new SkillManager(path.join(temp, 'skills'), path.join(temp, 'history'));
  assert.throws(() => manager.save('unsafe', sample().replace('actions: observe', 'actions: execute_shell')), /supported action names/);
});
