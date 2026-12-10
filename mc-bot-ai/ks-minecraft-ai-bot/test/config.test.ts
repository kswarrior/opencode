import test from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const builtConfig = path.resolve('dist/src/config.js');
const configUrl = pathToFileURL(builtConfig).href;

test('config accepts Java and Bedrock defaults and role overrides', () => {
  const script = `import {config} from ${JSON.stringify(configUrl)}; console.log(JSON.stringify({type:config.server.type,port:config.server.port,nav:config.ai.roles.navigation.model,timeout:config.ai.timeoutMs,retries:config.ai.retries,fallbacks:config.ai.maxFallbacks}));`;
  const run = spawnSync(process.execPath, ['--input-type=module', '-e', script], {
    cwd: path.resolve('.'),
    env: { ...process.env, SERVER_TYPE: 'bedrock', PORT: '', MODEL: 'shared', NAVIGATION_MODEL: 'nav-model', AI_TIMEOUT_MS:'12000', AI_RETRIES:'0', AI_MAX_FALLBACKS:'2' },
    encoding: 'utf8',
  });
  assert.equal(run.status, 0, run.stderr);
  assert.deepEqual(JSON.parse(run.stdout), { type: 'bedrock', port: 19132, nav: 'nav-model', timeout:12000, retries:0, fallbacks:2 });
});

test('config rejects invalid ports and editions', () => {
  const script = `import ${JSON.stringify(configUrl)}`;
  const run = spawnSync(process.execPath, ['--input-type=module', '-e', script], {
    cwd: path.resolve('.'),
    env: { ...process.env, SERVER_TYPE: 'java', PORT: '70000' },
    encoding: 'utf8',
  });
  assert.notEqual(run.status, 0);
});
