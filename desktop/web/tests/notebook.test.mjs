import test from 'node:test'
import assert from 'node:assert/strict'
import {parseNote,runNote,draftRequest} from '../src/notebook.ts'

test('normal questions never become writes',()=>{
 for(const q of ['앞으로 어떻게 할까요?','기억해?','저장하지 마','누가 스킬 만들어줘?','/stop','목표가 뭐야'])assert.equal(parseNote(q),null)
})
test('Korean owner directives and project records',()=>{
 assert.equal(parseNote('앞으로는 원리부터 설명해 줘').path,'USER.md')
 assert.equal(parseNote('기억해 줘 테스트').text,'테스트')
 assert.equal(parseNote('도미니온 결정: 로컬 우선').path,'projects/도미니온/DECISIONS.md')
 assert.equal(parseNote('프로젝트 선택 앱').text,'앱')
 assert.equal(parseNote('/md restore USER.md 2').version,2)
 assert.equal(parseNote('/md set USER.md 첫 줄\n둘째 줄').text,'첫 줄\n둘째 줄')
})
test('skill draft, review and scoped save',async()=>{
 const draft=draftRequest('이 대화로 분석 스킬 만들어줘')
 assert.equal(draft.path,'skills/분석/SKILL.md')
 assert.equal(draftRequest('스킬 저장하지 마'),null)
 const note=parseNote('방금 답변을 분석 스킬로 저장해줘','확인 순서')
 let calls=0
 const result=await runNote(note,{roomId:'a'},async(url,data)=>{
  calls++
  assert.equal(url,'/api/notebook')
  assert.deepEqual(data,{action:'set',path:draft.path,text:'확인 순서',roomId:'a'})
  return {rev:1}
 })
 assert.match(result,/v1/)
 assert.equal(calls,1)
})
test('local help and missing drafts cost no requests',async()=>{
 const fail=()=>assert.fail('unexpected request')
 assert.match(await runNote(parseNote('/md'),{},fail),/restore/)
 await assert.rejects(runNote(parseNote('이 답변을 분석 스킬로 저장해줘'),{},fail),/답변/)
})
test('cache report weights actual tokens and skips missing or estimated data',async()=>{
 const {cacheSummary}=await import('../src/notebook.ts')
 const row=(promptTokens,cachedPromptTokens,estimated=false)=>({metadata:{usage:{promptTokens,cachedPromptTokens,estimated}}})
 assert.match(cacheSummary([row(100,90),row(900,0),row(1000,null),row(300,300,true)]),/9\.0%/)
 assert.match(cacheSummary([row(1,2)]),/없습니다/)
})
test('phone grants stay local to the selected notebook and never enter chat',async()=>{
 const code='0123456789abcdef'
 for(const action of ['link','linkall','unlink']){
  const note=parseNote('/md '+action+' '+code)
  const out=await runNote(note,{roomId:'r'},async(url,data)=>{
   assert.equal(url,'/api/notebook')
   assert.deepEqual(data,{roomId:'r',action,text:code})
   return {text:'저장됨'}
  })
  assert.equal(out,'저장됨')
 }
 assert.equal(parseNote('/md link invalid').action,'help')
})

import {skillSources} from '../src/notebook.ts'
test('group skill sources exclude other chats, tool traces and hidden agent context',()=>{
 const row={id:'a',session_id:'1',role:'assistant',content:'첫 답변'}
 const rows=[row,{...row,role:'tool'},{...row,role:'user'},{...row,session_id:'2'},{...row,metadata:{authorKind:'agent_context'}},{...row,id:'b'}]
 assert.deepEqual(skillSources(rows,'1').map(r=>r.id),['b','a'])
 assert.deepEqual(skillSources(rows,undefined),[])
 assert.equal(skillSources(Array(42).fill(row),'1').length,20)
})
