import test from 'node:test';
import assert from 'node:assert/strict';
import { OpenAICompatibleClient } from '../src/ai/client.js';

test('AI client parses JSON objects returned by a model', async (t) => {
  const original = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ choices: [{ message: { content: '{"actions":[]}' } }] }), { status: 200 });
  t.after(() => { globalThis.fetch = original; });
  const client = new OpenAICompatibleClient({ baseUrl: 'https://example.test/v1', apiKey: 'x', model: 'm' }, 'test');
  assert.deepEqual(await client.json('system', 'user'), { actions: [] });
});

test('AI client retries without response_format when the endpoint rejects it', async (t) => {
  const original = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async (_url, options) => {
    calls += 1;
    const body = JSON.parse(String(options?.body)) as { response_format?: unknown };
    if (body.response_format) return new Response('response_format unsupported', { status: 400 });
    return new Response(JSON.stringify({ choices: [{ message: { content: '{"ok":true}' } }] }), { status: 200 });
  };
  t.after(() => { globalThis.fetch = original; });
  const client = new OpenAICompatibleClient({ baseUrl: 'https://example.test/v1', apiKey: '', model: 'm' }, 'test');
  assert.deepEqual(await client.json('system', 'user'), { ok: true });
  assert.equal(calls, 2);
});

test('AI client reports malformed model JSON as an explicit error', async (t) => {
  const original = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ choices: [{ message: { content: 'not-json' } }] }), { status: 200 });
  t.after(() => { globalThis.fetch = original; });
  const client = new OpenAICompatibleClient({ baseUrl: 'https://example.test/v1', apiKey: '', model: 'm' }, 'test');
  await assert.rejects(client.json('system', 'user'), /malformed JSON/);
});


test('AI client does not retry externally aborted requests', async (t) => {
  const original = globalThis.fetch;
  let calls = 0;
  globalThis.fetch = async (_url, options) => {
    calls += 1;
    if (options?.signal?.aborted) {
      const error = new Error('The operation was aborted');
      error.name = 'AbortError';
      throw error;
    }
    return new Response(JSON.stringify({ choices: [{ message: { content: '{"ok":true}' } }] }), { status: 200 });
  };
  t.after(() => { globalThis.fetch = original; });
  const client = new OpenAICompatibleClient({ baseUrl:'https://example.test/v1', apiKey:'', model:'m' }, 'test');
  const controller = new AbortController();
  controller.abort(new Error('Agent shutting down'));
  await assert.rejects(client.json('system', 'user', { signal:controller.signal, retries:4 }), /aborted|shutting down/i);
  assert.equal(calls, 1);
});
