import test from 'node:test';
import assert from 'node:assert/strict';
import { CAPABILITY_REGISTRY } from '../src/adapters/capabilities.js';
import type { Logger } from '../src/types.js';

const logger: Logger = { debug:()=>undefined, info:()=>undefined, warn:()=>undefined, error:()=>undefined };
const enabled = process.env.MINECRAFT_INTEGRATION === '1';
const javaHost = process.env.JAVA_INTEGRATION_HOST || '';
const bedrockHost = process.env.BEDROCK_INTEGRATION_HOST || '';

test('Java capability registry remains edition-specific', () => {
  assert.ok(CAPABILITY_REGISTRY.java.includes('move_to'));
  assert.ok(CAPABILITY_REGISTRY.java.includes('dig_nearby'));
  assert.ok(!CAPABILITY_REGISTRY.java.includes('plugin_action'));
});
test('Bedrock capability registry does not advertise unimplemented gameplay', () => {
  assert.deepEqual(CAPABILITY_REGISTRY.bedrock, ['chat','stop']);
  assert.ok(!CAPABILITY_REGISTRY.bedrock.includes('move_to'));
  assert.ok(!CAPABILITY_REGISTRY.bedrock.includes('dig_nearby'));
});

test('Java real-server connect / observe / stop integration', { skip: !enabled || !javaHost }, async () => {
  const { JavaAdapter } = await import('../src/adapters/java.js');
  const adapter = new JavaAdapter({ type:'java', host:javaHost, port:Number(process.env.JAVA_INTEGRATION_PORT || 25565),
    username:process.env.JAVA_INTEGRATION_USERNAME || 'KS-AI-Test', javaAuth:(process.env.JAVA_AUTH === 'microsoft' ? 'microsoft' : 'offline'),
    bedrockOffline:true }, logger);
  try {
    await adapter.connect();
    assert.equal(adapter.observe().edition, 'java');
    assert.ok(adapter.capabilities().includes('move_to'));
    const stop = await adapter.act({ type:'stop' });
    assert.equal(stop.ok, true);
    assert.equal(stop.verified, true);
  } finally { await adapter.close(); }
});

test('Bedrock real-server connect / observe / stop integration', { skip: !enabled || !bedrockHost }, async () => {
  const { BedrockAdapter } = await import('../src/adapters/bedrock.js');
  const adapter = new BedrockAdapter({ type:'bedrock', host:bedrockHost, port:Number(process.env.BEDROCK_INTEGRATION_PORT || 19132),
    username:process.env.BEDROCK_INTEGRATION_USERNAME || 'KS-AI-Test', javaAuth:'offline', bedrockOffline:process.env.BEDROCK_OFFLINE !== 'false' }, logger);
  try {
    await adapter.connect();
    assert.equal(adapter.observe().edition, 'bedrock');
    assert.deepEqual(adapter.capabilities(), ['chat','stop']);
    const result = await adapter.act({ type:'move_to', position:{x:0,y:64,z:0} });
    assert.equal(result.ok, false);
    const stop = await adapter.act({ type:'stop' });
    assert.equal(stop.ok, true);
  } finally { await adapter.close(); }
});
