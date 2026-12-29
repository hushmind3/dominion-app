import test from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {readFileSync} from 'node:fs';
import worker from './index.js';
import {hash} from './token_crypto.js';
import {deviceSseFromCompletion} from './device_relay.js';

// Real SQLite for the relay tables (D1-compatible ON CONFLICT/RETURNING).
const fixture=async()=>{
 const sqlite=new DatabaseSync(':memory:');
 sqlite.exec([
  'CREATE TABLE accounts(id TEXT PRIMARY KEY, email TEXT, credits INTEGER DEFAULT 0,created_at INTEGER)',
  'CREATE TABLE sessions(id TEXT PRIMARY KEY,account_id TEXT,token_hash TEXT UNIQUE,expires_at INTEGER)',
  'CREATE TABLE app_sessions(id TEXT PRIMARY KEY,account_id TEXT,status TEXT,expires_at INTEGER,capability TEXT,token_hash TEXT UNIQUE,app_name TEXT NOT NULL DEFAULT \'DOMINION Mobile\')',
  'CREATE TABLE subscriptions(account_id TEXT PRIMARY KEY,status TEXT,current_period_end INTEGER)',
  'CREATE TABLE free_quota(account_day TEXT PRIMARY KEY,used INTEGER NOT NULL)'
 ].join(';')+';');
 sqlite.exec(readFileSync(new URL('./migrations/0015_device_relay.sql',import.meta.url),'utf8'));
 const DB={prepare(sql){
   const statement=sqlite.prepare(sql);
   let args=[];
   const bound={bind(...v){args=v;return bound},
     async first(){return statement.get(...args)??null},
     async all(){return {results:statement.all(...args)}},
     // D1 reports writes as {meta:{changes}}; model that shape here.
     async run(){const result=statement.run(...args);
       return {meta:{changes:Number(result.changes),last_row_id:Number(result.lastInsertRowid)},changes:Number(result.changes)}}};
   return bound;
 }};
 const now=Math.floor(Date.now()/1000);
 const token=letter=>'dvc_'+letter.repeat(40);
 for(const [letter,account] of [['a','google:alice'],['b','google:bob']]){
   sqlite.prepare('INSERT INTO accounts(id,credits) VALUES(?,0)').run(account);
   sqlite.prepare('INSERT INTO sessions(id,account_id,token_hash,expires_at) VALUES(?,?,?,?)')
     .run('sess-'+letter,account,await hash(token(letter)),now+86400);
 }
 const env={DB,ALLOWED_ORIGIN:'https://dominion.invalid',EXTERNAL_FREE_ENABLED:'1',
   KILO_FREE_ENABLED:'1',FREE_DAILY_LIMIT:'20'};
 const ctx={waitUntil(){}};
 const send=(letter,path,method='GET',body)=>
   worker.fetch(new Request('https://dominion.invalid'+path,{
     method,headers:{authorization:'Bearer '+token(letter),
       ...(body?{'content-type':'application/json'}:{})},
     ...(body?{body:JSON.stringify(body)}:{})
   }),env,ctx);
 const register=(letter,body)=>send(letter,'/v1/devices/register','POST',body);
 const call=(letter,body)=>send(letter,'/v1/chat/completions','POST',body);
 const poll=(letter,query)=>send(letter,'/v1/devices/relay?'+query);
 const answer=(letter,id,body)=>send(letter,'/v1/devices/relay/'+id,'POST',body);
 const device={device_id:'pc-station-01',name:'Station',platform:'desktop',
   models:[{id:'qwen4-35b-a3b',name:'Strata · Qwen4 35B',context:262144}]};
 return {sqlite,send,register,call,poll,answer,device,env,now};
};
// One PC side of the relay: claim the queued request, then post the answer.
const serveOnce=async(f,letter,expectedStream)=>{
 const claimed=await (await f.poll(letter,'device_id=pc-station-01&wait=5')).json();
 assert.ok(claimed.request, 'PC should receive the queued request');
 const body=claimed.request.body;
 assert.equal(body.stream,false,'the PC is never asked to stream');
 assert.equal(body.model,'qwen4-35b-a3b','the local model id is forwarded');
 if(expectedStream!==undefined)assert.equal(body.stream,expectedStream);
 return claimed.request.id;
};

test('registration is owner-scoped and the model list says which PC holds it',async t=>{
 const f=await fixture();
 try{
  const registered=await f.register('a',f.device);
  assert.equal(registered.status,200);
  const body=await registered.json();
  assert.deepEqual(body.model_ids,['device/pc-station-01/qwen4-35b-a3b']);
  assert.equal(body.device.models[0].context,262144);
  const models=await (await f.send('a','/v1/models')).json();
  const relayed=models.data.find(model=>model.id==='device/pc-station-01/qwen4-35b-a3b');
  assert.ok(relayed,'device model is advertised');
  // The retired "Strata ·" prefix must not survive in a user-visible label.
  assert.equal(relayed.name,'Station · Qwen4 35B');
  assert.equal(relayed.provider,'device');
  assert.equal(relayed.relay,true);
  assert.equal(models.data.some(model=>String(model.id).startsWith('ext/strata/')),false);
  const other=await (await f.send('b','/v1/devices')).json();
  assert.equal(other.devices.length,0,'another account never sees the device');
  assert.equal((await f.poll('b','device_id=pc-station-01&wait=0')).status,404);
  const devices=await (await f.send('a','/v1/devices')).json();
  assert.equal(devices.devices.length,1);
  assert.equal(devices.devices[0].online,true);
 }finally{f.sqlite.close()}
});

test('a device completion is relayed whole as JSON and consumes no free quota',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  const pending=f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',
    messages:[{role:'user',content:'hello'}]});
  const id=await serveOnce(f,'a');
  const stored=f.sqlite.prepare('SELECT body FROM cloud_relay_requests WHERE id=?').get(id);
  assert.equal(JSON.parse(stored.body).messages[0].content,'hello');
  assert.equal((await f.answer('a',id,{device_id:'pc-station-01',response:{
    id:'local-1',object:'chat.completion',model:'qwen4-35b-a3b',
    choices:[{index:0,message:{role:'assistant',content:'hi'},finish_reason:'stop'}],
    usage:{prompt_tokens:3,completion_tokens:1,total_tokens:4}
  }})).status,200);
  const res=await pending;
  assert.equal(res.status,200);
  assert.equal(res.headers.get('x-dominion-relay'),'device');
  assert.equal(res.headers.get('x-dominion-device'),'pc-station-01');
  const completion=await res.json();
  assert.equal(completion.choices[0].message.content,'hi');
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM free_quota').get().n,0,
    'a PC relayed completion must not reserve a hosted free request');
  const read=await (await f.send('a','/v1/devices/relay/'+id)).json();
  assert.equal(read.status,'done');
  assert.equal(read.response.choices[0].message.content,'hi');
 }finally{f.sqlite.close()}
});

test('a streaming caller gets real SSE built from the PC JSON answer',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  const pending=f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',stream:true,
    messages:[{role:'user',content:'hello'}]});
  const id=await serveOnce(f,'a');
  await f.answer('a',id,{device_id:'pc-station-01',response:{
    id:'local-2',object:'chat.completion',model:'qwen4-35b-a3b',
    choices:[{index:0,message:{role:'assistant',reasoning_content:'think',content:'hi',
      tool_calls:[{id:'call_1',type:'function',function:{name:'clock',arguments:'{"a":1}'}}]},
      finish_reason:'tool_calls'}],
    usage:{prompt_tokens:3,completion_tokens:2,total_tokens:5}
  }});
  const res=await pending;
  assert.equal(res.status,200);
  assert.match(res.headers.get('content-type'),/^text\/event-stream/);
  assert.equal(res.headers.get('x-dominion-relay-stream'),'sse');
  const sse=await res.text();
  const events=sse.split('\n\n').filter(Boolean).map(line=>line.replace(/^data: /,''));
  assert.equal(events.at(-1),'[DONE]');
  const chunks=events.slice(0,-1).map(JSON.parse);
  assert.equal(chunks[0].object,'chat.completion.chunk');
  assert.equal(chunks[0].choices[0].delta.role,'assistant');
  assert.ok(chunks.some(c=>c.choices[0].delta.reasoning_content==='think'));
  assert.ok(chunks.some(c=>c.choices[0].delta.content==='hi'));
  const tool=chunks.find(c=>c.choices[0].delta.tool_calls);
  assert.equal(tool.choices[0].delta.tool_calls[0].function.name,'clock');
  assert.equal(tool.choices[0].delta.tool_calls[0].function.arguments,'{"a":1}');
  const final=chunks.at(-1);
  assert.equal(final.choices[0].finish_reason,'tool_calls');
  assert.deepEqual(final.usage,{prompt_tokens:3,completion_tokens:2,total_tokens:5});
 }finally{f.sqlite.close()}
});

test('relay failures surface as JSON even when SSE was requested',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  const pending=f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',stream:true,
    messages:[{role:'user',content:'hello'}]});
  const id=await serveOnce(f,'a');
  await f.answer('a',id,{device_id:'pc-station-01',ok:false,error:'model crashed'});
  const res=await pending;
  assert.equal(res.status,502);
  assert.match(res.headers.get('content-type'),/json/);
  assert.equal((await res.json()).error,'model crashed');
 }finally{f.sqlite.close()}
});

test('offline or unshared PC states are rejected before anything is queued',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  assert.equal((await f.call('a',{model:'device/pc-station-01/other-model',messages:[{role:'user',content:'x'}]})).status,404);
  f.sqlite.prepare("UPDATE cloud_devices SET last_seen=? WHERE device_id='pc-station-01'").run(f.now-3600);
  assert.equal((await f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',messages:[{role:'user',content:'x'}]})).status,503);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM cloud_relay_requests').get().n,0);
  assert.equal((await f.send('b','/v1/devices/register','POST',f.device)).status,200);
  assert.equal((await f.answer('b','rl_aaaaaaaaaaaaaaaa',{device_id:'pc-station-01',response:{}})).status,404);
 }finally{f.sqlite.close()}
});

test('a device can be removed and its pending queue dropped',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  f.sqlite.prepare("INSERT INTO cloud_relay_requests(id,user_id,device_id,model,body,status,created_at) VALUES('rl_pending01','google:alice','pc-station-01','qwen4-35b-a3b','{}','pending',?)").run(f.now);
  assert.equal((await f.send('a','/v1/devices/pc-station-01','DELETE')).status,200);
  assert.equal(f.sqlite.prepare('SELECT COUNT(*) AS n FROM cloud_relay_requests').get().n,0,
    'a removed PC never runs a queued completion');
  assert.equal((await f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',messages:[{role:'user',content:'x'}]})).status,404);
  const devices=await (await f.send('a','/v1/devices')).json();
  assert.equal(devices.devices[0].online,false);
  assert.deepEqual(devices.devices[0].models,[]);
 }finally{f.sqlite.close()}
});

test('cloud sync refuses a write based on a version it did not read',async t=>{
 const f=await fixture();
 try{
  const empty=await (await f.send('a','/v1/sync')).json();
  assert.deepEqual(empty,{version:0,payload:null,updated_at:null,device_id:null});
  const first=await f.send('a','/v1/sync','PUT',{base_version:0,device_id:'pc-station-01',
    payload:{characters:['shartia']}});
  assert.equal(first.status,200);
  assert.equal((await first.json()).version,1);
  const stale=await f.send('a','/v1/sync','PUT',{base_version:0,device_id:'pc-station-02',payload:{characters:[]}});
  assert.equal(stale.status,409);
  assert.equal((await stale.json()).version,1);
  const unchanged=await (await f.send('a','/v1/sync?since=1')).json();
  assert.equal(unchanged.unchanged,true);
  const second=await f.send('a','/v1/sync','PUT',{base_version:1,device_id:'pc-station-02',payload:{characters:['other']}});
  assert.equal((await second.json()).version,2);
  const read=await (await f.send('a','/v1/sync')).json();
  assert.deepEqual(read.payload,{characters:['other']});
  assert.equal(read.device_id,'pc-station-02');
  assert.equal((await f.send('b','/v1/sync')).status,200);
  assert.equal((await (await f.send('b','/v1/sync')).json()).version,0);
 }finally{f.sqlite.close()}
});

test('the PC long-poll holds one request open and claiming is conditional',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  const started=Date.now();
  const idle=await (await f.poll('a','device_id=pc-station-01&wait=0')).json();
  assert.equal(idle.request,null);
  assert.ok(Date.now()-started<1000);
  // Queue both without awaiting: an answered request would otherwise hold the
  // test open for the full relay deadline.
  const queued=[
    f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',messages:[{role:'user',content:'one'}]}),
    f.call('a',{model:'device/pc-station-01/qwen4-35b-a3b',messages:[{role:'user',content:'two'}]})
  ];
  await new Promise(resolve=>setTimeout(resolve,100));
  const [left,right]=await Promise.all([
    (await f.poll('a','device_id=pc-station-01&wait=0')).json(),
    (await f.poll('a','device_id=pc-station-01&wait=0')).json()
  ]);
  const ids=new Set([left.request.id,right.request.id]);
  assert.equal(ids.size,2,'each request is handed to exactly one PC poll');
  assert.equal(f.sqlite.prepare("SELECT COUNT(*) AS n FROM cloud_relay_requests WHERE status='running'").get().n,2);
  // Both callers are expired by the deadline path only when nobody answers;
  // close the fixture instead of waiting 100s, so resolve them via the DB.
  f.sqlite.prepare("UPDATE cloud_relay_requests SET status='done', response='{\"choices\":[]}' ").run();
  await Promise.all(queued);
 }finally{f.sqlite.close()}
});

test('an app session of the same account may use the PC model but not register one',async t=>{
 const f=await fixture();
 try{
  await f.register('a',f.device);
  const appToken='dapp_'+'x'.repeat(43);
  f.sqlite.prepare("INSERT INTO app_sessions(id,account_id,status,expires_at,capability,token_hash) VALUES(?,?,'approved',?,'inference',?)")
    .run('app-a','google:alice',f.now+3600,await hash(appToken));
  const appSend=(path,method='GET',body)=>worker.fetch(new Request('https://dominion.invalid'+path,{
    method,headers:{authorization:'Bearer '+appToken,...(body?{'content-type':'application/json'}:{})},
    ...(body?{body:JSON.stringify(body)}:{})
  }),f.env,{waitUntil(){}});
  assert.equal((await appSend('/v1/devices')).status,403);
  assert.equal((await appSend('/v1/sync')).status,403);
  const models=await (await appSend('/v1/models')).json();
  assert.ok(models.data.some(model=>model.id==='device/pc-station-01/qwen4-35b-a3b'));
  const pending=appSend('/v1/chat/completions','POST',{model:'device/pc-station-01/qwen4-35b-a3b',
    messages:[{role:'user',content:'from phone'}]});
  const claimed=await (await f.poll('a','device_id=pc-station-01&wait=5')).json();
  await f.answer('a',claimed.request.id,{device_id:'pc-station-01',response:{
    id:'local-3',object:'chat.completion',model:'qwen4-35b-a3b',
    choices:[{index:0,message:{role:'assistant',content:'ok'},finish_reason:'stop'}]}});
  assert.equal((await pending).status,200);
 }finally{f.sqlite.close()}
});

test('SSE conversion keeps a plain completion readable',async()=>{
 const sse=await deviceSseFromCompletion({
   id:'x',created:1,model:'m',choices:[{index:0,message:{role:'assistant',content:'만나서 반가워요'},finish_reason:'stop'}]
 },'pc-station-01','m').text();
 assert.match(sse,/만나서 반가워요/);
 assert.match(sse,/data: \[DONE\]/);
});
