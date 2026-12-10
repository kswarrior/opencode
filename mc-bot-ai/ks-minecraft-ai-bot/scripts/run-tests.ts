import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const currentDirectory = path.dirname(fileURLToPath(import.meta.url));
const testDirectory = path.resolve(currentDirectory, '../test');
const testFiles = fs.readdirSync(testDirectory)
  .filter((file) => file.endsWith('.test.js') && !file.includes('integration'))
  .sort()
  .map((file) => path.join(testDirectory, file));

if (testFiles.length === 0) {
  throw new Error(`No compiled test files found in ${testDirectory}`);
}

const result = spawnSync(process.execPath, ['--test', ...testFiles], { stdio: 'inherit' });
if (result.error) throw result.error;
process.exitCode = result.status ?? 1;
