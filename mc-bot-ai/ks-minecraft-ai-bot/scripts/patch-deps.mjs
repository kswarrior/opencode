import { existsSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const patches = [
  {
    dir: path.join(root, 'node_modules', 'nethernet'),
    file: path.join(root, 'patches', 'nethernet@1.1.2.patch'),
    marker: path.join(root, 'node_modules', 'nethernet', 'src', 'signalling', 'http.js'),
  },
  {
    dir: path.join(root, 'node_modules', 'bedrock-protocol'),
    file: path.join(root, 'patches', 'bedrock-protocol@3.61.0.patch'),
    marker: path.join(root, 'node_modules', 'bedrock-protocol', 'src', 'nethernet', 'http.js'),
  },
];

for (const patch of patches) {
  if (!existsSync(path.join(patch.dir, 'package.json'))) continue;
  if (existsSync(patch.marker)) continue;
  console.log(`[patch-deps] applying ${path.basename(patch.file)}`);
  execFileSync('patch', ['-p1', '-N', '-i', patch.file], { cwd: patch.dir, stdio: 'inherit' });
}
