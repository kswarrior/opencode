import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const directory = path.dirname(fileURLToPath(import.meta.url));
const testFile = path.resolve(directory, '../test/integration.test.js');
const result = spawnSync(process.execPath, ['--test', testFile], {
  stdio: 'inherit',
  env: { ...process.env, MINECRAFT_INTEGRATION: '1' },
});
if (result.error) throw result.error;
process.exitCode = result.status ?? 1;
