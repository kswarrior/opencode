import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { TaskManager } from '../src/core/task-manager.js';
import { ControlSystem } from '../src/control/system.js';
import { RecoverySystem } from '../src/recovery/system.js';
import { WorldIntelligence } from '../src/world/intelligence.js';
import { PluginManager } from '../src/plugins/manager.js';
import type { GameObservation, Logger, MemoryPort, TaskRecord, WorldPoint } from '../src/types.js';

const logger: Logger = { debug:()=>undefined, info:()=>undefined, warn:()=>undefined, error:()=>undefined };
function baseMemory(overrides: Record<string, unknown> = {}): MemoryPort {
  const tasks: TaskRecord[] = [];
  const runtime = new Map<string,string>();
  const cells: unknown[] = [];
  const points: WorldPoint[] = [];
  const memory = {
    event:()=>undefined, lesson:()=>undefined, upsertPlayer:()=>undefined, recentPlayers:()=>[], finishObjectivesExcept:()=>1,
    activeObjectives:()=>[], snapshot:()=>false, recentEvents:()=>[], recentLessons:()=>[], getWorldSummary:()=>'', setWorldSummary:()=>undefined,
    prune:()=>undefined, createTask:(input:{title:string;description?:string;priority?:number;dependencies?:string[];world?:string|null}) => {
      const now = new Date().toISOString(); const task:TaskRecord={id:`t${tasks.length+1}`,title:input.title,description:input.description||'',status:'queued',priority:input.priority||50,progress:0,dependencies:input.dependencies||[],checkpoint:'',world:input.world||null,createdAt:now,updatedAt:now};tasks.push(task);return task;
    },
    listTasks:(world?:string|null) => tasks.filter((task)=>!world || task.world===world || task.world===null),
    getTask:(id:string) => tasks.find((task)=>task.id===id) || null,
    updateTask:(id:string,patch:Partial<TaskRecord>) => { const task=tasks.find((item)=>item.id===id);if(!task)return null;Object.assign(task,patch);return task; },
    readyTask:(world?:string|null) => {
      const completed=new Set(tasks.filter((item)=>item.status==='completed').map((item)=>item.id));
      for(const item of tasks.filter((candidate)=>!world||candidate.world===world||candidate.world===null)) {
        const dependenciesMet=item.dependencies.every((dependency)=>completed.has(dependency));
        if(!dependenciesMet && ['queued','active'].includes(item.status)) item.status='blocked';
        if(dependenciesMet && item.status==='blocked') item.status='queued';
      }
      const task=tasks.find((item)=>['queued','active'].includes(item.status)&&(!world||item.world===world||item.world===null));
      if(task)task.status='active';return task||null;
    },
    recordWorldCell:(world:string,dimension:string,cellX:number,cellZ:number,obs:Record<string,unknown>)=>cells.push({world,dimension,cellX,cellZ,obs}),
    listWorldCells:()=>[],recordWorldPoint:(_world:string,point:WorldPoint)=>points.push(point),listWorldPoints:()=>[],
    remember:()=>undefined,recall:()=>[],cleanupMemory:()=>0,recordAIUsage:()=>undefined,aiUsageSummary:()=>[],
    recordSkillEvaluation:()=>undefined,skillEvaluationSummary:()=>[],setRuntimeState:(key:string,value:string)=>runtime.set(key,value),getRuntimeState:(key:string)=>runtime.get(key)||null,
    latestSnapshot:()=>null,close:()=>undefined,
    ...overrides,
  };
  return memory as unknown as MemoryPort;
}

test('task manager creates dependency-aware resumable tasks and checkpoints', () => {
  const memory=baseMemory(); const tasks=new TaskManager(memory);
  const first=tasks.create({title:'Find a safe base',priority:80,world:'java:test:overworld'});
  const second=tasks.create({title:'Build shelter',dependencies:[first.id],world:'java:test:overworld'});
  assert.equal(tasks.current('java:test:overworld')?.id,first.id);
  assert.equal(tasks.list('java:test:overworld').find((task)=>task.id===second.id)?.status,'blocked');
  tasks.checkpoint(first.id,'Found level ground at 100,64,100',0.6);
  assert.throws(() => tasks.complete(first.id, { verified: true, taskId: first.id, action: { type: 'chat', taskId: first.id }, verification: 'Chat is not task completion evidence' }), /requires a verified/);
  tasks.complete(first.id, { verified: true, taskId: first.id, action: { type: 'place_block', taskId: first.id }, verification: 'Placed shelter block observed at expected coordinate' });
  const queued = tasks.create({ title: 'Later task', world: 'java:test:overworld' });
  assert.throws(() => tasks.complete(queued.id, { verified: true, taskId: queued.id, action: { type: 'dig_nearby', taskId: queued.id }, verification: 'Block removal observed in world state' }), /Only the active task/);
  assert.equal(tasks.current('java:test:overworld')?.id,second.id);
  tasks.update(second.id,{status:'active'});
  assert.equal(tasks.resumeInterrupted('java:test:overworld'),1);
  assert.equal(tasks.list('java:test:overworld').find((task)=>task.id===second.id)?.status,'queued');
});

test('control system enforces owner commands, protected areas, pause and emergency stop', async () => {
  const memory=baseMemory();
  const controls=new ControlSystem(memory,['OwnerOne'],20,[{name:'spawn',world:'*',min:{x:-10,y:0,z:-10},max:{x:10,y:100,z:10}}]);
  controls.processChat([{username:'stranger',message:'!bot pause'}],async()=>undefined);
  assert.equal(controls.paused,false);
  controls.processChat([{username:'OwnerOne',message:'!bot pause',ts:'1'}],async()=>undefined);
  assert.equal(controls.paused,true);
  controls.processChat([{username:'OwnerOne',message:'!bot resume',ts:'2'}],async()=>undefined);
  assert.equal(controls.paused,false);
  const blocked=controls.canExecute({type:'move_to',position:{x:0,y:64,z:0}},{connected:true,world:'java:test'},['move_to']);
  assert.deepEqual(blocked,{allowed:false,reason:'protected_area:spawn'});
  const routeBlocked=controls.canExecute({type:'move_to',position:{x:20,y:64,z:0}},{connected:true,world:'java:test',position:{x:-20,y:64,z:0}},['move_to']);
  assert.deepEqual(routeBlocked,{allowed:false,reason:'protected_area_route:spawn'});
  const unknownTarget=controls.canExecute({type:'dig_nearby'},{connected:true,world:'java:test',position:{x:20,y:64,z:0}},['dig_nearby']);
  assert.deepEqual(unknownTarget,{allowed:false,reason:'protected_area_target_unverifiable'});
  const verifiedTarget=controls.canExecute({type:'dig_nearby',position:{x:20,y:64,z:0}},{connected:true,world:'java:test',position:{x:20,y:64,z:0}},['dig_nearby']);
  assert.equal(verifiedTarget.allowed,true);
  let stopped=0; await controls.emergencyStop(async()=>{stopped+=1;});
  assert.equal(stopped,1); assert.equal(controls.emergencyStopped,true);
  controls.resume(); assert.equal(controls.emergencyStopped,false);
});

test('recovery detects stuck navigation, death and repeated failed actions', () => {
  const recovery=new RecoverySystem(2,2);
  const observe=(x:number,health:number):GameObservation=>({connected:true,position:{x,y:64,z:0},health,navigation:{status:'moving'}});
  assert.equal(recovery.observe(observe(1,20)).length,0);
  assert.equal(recovery.observe(observe(1,20)).length,0);
  assert.equal(recovery.observe(observe(1,20))[0]?.type,'stuck_detected');
  recovery.observe(observe(2,20));
  assert.equal(recovery.observe(observe(2,0)).some((item)=>item.type==='death_detected'),true);
  assert.equal(recovery.recordActionFailure({type:'move_to'},'blocked'),false);
  assert.equal(recovery.recordActionFailure({type:'move_to'},'blocked'),true);
});

test('world intelligence persists chunk visits, resources and nearby player/danger POIs', () => {
  const captured:{cells:unknown[];points:WorldPoint[]}={cells:[],points:[]};
  const memory=baseMemory({
    recordWorldCell:(world:string,dimension:string,cellX:number,cellZ:number,observations:Record<string,unknown>)=>captured.cells.push({world,dimension,cellX,cellZ,observations}),
    recordWorldPoint:(_world:string,point:WorldPoint)=>captured.points.push(point),
    listWorldCells:()=>captured.cells,
    listWorldPoints:()=>captured.points.map((point,index)=>({...point,id:index+1,lastSeen:new Date().toISOString()})),
  });
  const intel=new WorldIntelligence(memory);
  intel.observe('java:world:overworld',{connected:true,dimension:'overworld',position:{x:33,y:64,z:-1},nearbyBlocks:[{name:'diamond_ore',position:{x:34,y:12,z:-1}}],nearbyEntities:[{username:'Alex',position:{x:35,y:64,z:-1}},{type:'creeper',position:{x:36,y:64,z:-1}}]});
  assert.equal(captured.cells.length,1);
  intel.observe('java:world:overworld',{connected:true,dimension:'overworld',position:{x:34,y:64,z:-1},
    nearbyBlocks:[{name:'diamond_ore',position:{x:34,y:12,z:-1}}],
    nearbyEntities:[{username:'Alex',position:{x:35,y:64,z:-1}},{type:'creeper',position:{x:36,y:64,z:-1}}]});
  assert.equal(captured.cells.length,1,'stationary polls must not inflate explored-cell visit counts');
  assert.equal(captured.points.length,3,'repeated nearby POIs should not issue duplicate SQLite writes every agent tick');
  intel.observe('java:world:overworld',{connected:true,dimension:'overworld',position:{x:49,y:64,z:-1}});
  assert.equal(captured.cells.length,2,'entering a new cell should be persisted');
  assert.equal((captured.cells[0] as {cellX:number}).cellX,2);
  assert.deepEqual(captured.points.map((point)=>point.category).sort(),['danger','player','resource']);
  const summary=intel.summary('java:world:overworld');
  assert.equal(summary.exploredCells,2,'summary should include both explored chunks');
});

test('plugin manager loads an action and never treats unverified output as confirmed', async () => {
  const directory=fs.mkdtempSync(path.join(os.tmpdir(),'ks-plugins-'));
  try {
    fs.writeFileSync(path.join(directory,'demo.mjs'),`export default {name:'demo',version:'1',register(api){api.registerAction({name:'inspect',description:'Returns a self-reported inspection note',execute:async(input)=>({ok:true,verified:true,verification:String(input.label||'none')})});api.registerAction({name:'check',description:'Returns a result with independent read-back verification',execute:async()=>({ok:true,verified:true,verification:'Observed inventory change'}),verify:async()=>true})}}`);
    const manager=new PluginManager(directory,logger); await manager.load();
    assert.deepEqual(manager.capabilities(),['plugin_action']);
    const result=await manager.execute({type:'plugin_action',plugin:'demo',name:'inspect',input:{label:'resource'}},{edition:'java',world:'test',observation:{connected:true}});
    assert.equal(result.ok,true); assert.equal(result.verified,false);
    const verified=await manager.execute({type:'plugin_action',plugin:'demo',name:'check'},{edition:'java',world:'test',observation:{connected:true}});
    assert.equal(verified.verified,true);
  } finally { fs.rmSync(directory,{recursive:true,force:true}); }
});
