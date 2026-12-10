import test from 'node:test';
import assert from 'node:assert/strict';
import { AIRouter } from '../src/ai/router.js';
import type { AiRoleConfig, RoleName } from '../src/types.js';

const roles: RoleName[]=['chat','planning','navigation','combat','building','mining_crafting','survival','vision','memory','learning'];
function config(): AiRoleConfig {
  return Object.fromEntries(roles.map((role)=>[role,{baseUrl:`https://${role}.example/v1`,apiKey:'test',model:`${role}-model`}])) as AiRoleConfig;
}
test('AI router falls back to a secondary configured model when the preferred model fails', async () => {
  const original=globalThis.fetch;
  const calls:string[]=[];
  globalThis.fetch=async(input:RequestInfo|URL)=>{
    const url=String(input);calls.push(url);
    if(url.startsWith('https://planning.example')) return new Response('provider temporarily unavailable',{status:503});
    return new Response(JSON.stringify({choices:[{message:{content:'{"answer":42}'}}],usage:{prompt_tokens:12,completion_tokens:7}}),{status:200,headers:{'content-type':'application/json'}});
  };
  try {
    const router=new AIRouter({roles:config()});
    const result=await router.requestJSON<{answer:number}>('planning','system','user',{retries:0});
    assert.equal(result.answer,42);
    assert.equal(calls.length,2);
    assert.ok(calls[0]?.startsWith('https://planning.example'));
    assert.ok(calls[1]?.startsWith('https://chat.example'));
    const usage=router.drainUsage();
    assert.equal(usage.length,2);
    assert.equal(usage[0]?.failed,true);
    assert.equal(usage[1]?.completionTokens,7);
  } finally { globalThis.fetch=original; }
});
