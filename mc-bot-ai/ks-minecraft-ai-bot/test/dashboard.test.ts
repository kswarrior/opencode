import test from 'node:test';
import assert from 'node:assert/strict';
import net from 'node:net';
import { DashboardServer } from '../src/dashboard/server.js';
import type { Logger } from '../src/types.js';

const logger: Logger = { debug:()=>undefined, info:()=>undefined, warn:()=>undefined, error:()=>undefined };

async function unusedPort(): Promise<number> {
  const server = net.createServer();
  await new Promise<void>((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => resolve());
  });
  const address = server.address();
  if (!address || typeof address === 'string') throw new Error('Could not allocate test port');
  const port = address.port;
  await new Promise<void>((resolve, reject) => server.close((error) => error ? reject(error) : resolve()));
  return port;
}

test('dashboard requires a long token on non-loopback interfaces', () => {
  const provider = { status:()=>({}), control:()=>undefined };
  assert.throws(() => new DashboardServer({ enabled:true, host:'0.0.0.0', port:8787, token:'' }, provider, logger), /DASHBOARD_TOKEN must be at least 32 characters/);
  assert.throws(() => new DashboardServer({ enabled:true, host:'0.0.0.0', port:8787, token:'short-token' }, provider, logger), /DASHBOARD_TOKEN must be at least 32 characters/);
  assert.doesNotThrow(() => new DashboardServer({ enabled:true, host:'0.0.0.0', port:8787, token:'0123456789abcdef0123456789abcdef' }, provider, logger));
});

test('dashboard authenticates API calls, validates controls, and bounds request bodies', async () => {
  const port = await unusedPort();
  const commands: string[] = [];
  const dashboard = new DashboardServer({ enabled:true, host:'127.0.0.1', port, token:'test-secret' }, {
    status:()=>({status:'ok'}), control:(command)=>{ commands.push(command); },
  }, logger);
  await dashboard.start();
  try {
    const base = `http://127.0.0.1:${port}`;
    const unauthorized = await fetch(`${base}/api/status`);
    assert.equal(unauthorized.status, 401);

    const status = await fetch(`${base}/api/status`, { headers:{ authorization:'Bearer test-secret' } });
    assert.equal(status.status, 200);
    assert.deepEqual(await status.json(), { status:'ok' });

    const invalidCommand = await fetch(`${base}/api/control`, {
      method:'POST', headers:{ authorization:'Bearer test-secret', 'content-type':'application/json' },
      body:JSON.stringify({ command:'delete-world' }),
    });
    assert.equal(invalidCommand.status, 400);
    assert.deepEqual(commands, []);

    const oversized = await fetch(`${base}/api/control`, {
      method:'POST', headers:{ authorization:'Bearer test-secret', 'content-type':'application/json' },
      body:JSON.stringify({ command:'pause', padding:'x'.repeat(9000) }),
    });
    assert.equal(oversized.status, 413);

    const paused = await fetch(`${base}/api/control`, {
      method:'POST', headers:{ authorization:'Bearer test-secret', 'content-type':'application/json' },
      body:JSON.stringify({ command:'pause' }),
    });
    assert.equal(paused.status, 200);
    assert.deepEqual(commands, ['pause']);
  } finally {
    await dashboard.close();
  }
});
