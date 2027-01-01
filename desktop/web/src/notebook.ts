type Note={action:string;path?:string;text?:string;version?:number;expected?:number}
type Row={text:string;rev:number;unchanged?:boolean}
export type Scope={roomId?:string;agentId?:string;sessionId?:string}
type Transport=(url:string,data:unknown)=>Promise<Row|null>
const names:Record<string,string>={
 '페르소나':'SOUL','말투':'SOUL','선호':'USER','지침':'AGENTS','기억':'MEMORY',
 '목표':'GOALS','학습':'LEARNING','개요':'PROJECT','설계':'ARCHITECTURE',
 '결정':'DECISIONS','할일':'TASKS','아이디어':'IDEAS'
}
export const help=[
 '/md linkall 휴대폰코드 · 현재 공간의 기존·신규 문서 전체 읽기/쓰기 허용',
 '/md set notes/주제.md 내용 · /md set skills/이름/SKILL.md 절차',
 '/md link 휴대폰코드 · /md unlink 휴대폰코드 (현재 공간의 MEMORY·USER·SOUL·shared 스킬 읽기/쓰기 허용 또는 차단)',
 '기억해 오늘 정한 원칙   ·   앞으로는 원리부터 설명해 줘',
 '말투: 자연스러운 존댓말   ·   목표: 이번 달 목표',
 '이 대화로 분석 스킬 만들어줘   ·   스킬 저장 분석 절차 설명   ·   이 답변을 분석 스킬로 저장해줘',
 '/md read skills/skill-creator/SKILL.md   ·   /md cache',
 '프로젝트 선택 도미니온   ·   도미니온 설계: 변경 내용   ·   프로젝트 해제',
 '/md search 검색어   ·   /md read USER.md   ·   /md read USER.md 2',
 '/md set USER.md 새 내용   ·   /md append USER.md 추가 내용',
 '/md restore USER.md 2   ·   /md export USER.md   ·   /md clear USER.md'
].join('\n')

export function parseNote(text:string,lastAnswer=''):Note|null{
 if(text==='/md'||text==='문서 도움말')return {action:'help'}
 const device=text.match(/^\/md (link|linkall|unlink) ([a-fA-F0-9]{16})$/)
 if(device)return {action:device[1],text:device[2]}
 if(text==='프로젝트 해제')return {action:'project',text:''}
 let m=text.match(/^프로젝트 선택\s+(\S+)$/)
 if(m)return {action:'project',text:m[1]}
 m=text.match(/^\/md search(?:\s+([\s\S]*))?$/)
 if(m)return {action:'search',text:m[1]||''}
 m=text.match(/^\/md (read|restore|export|clear)\s+(\S+)(?:\s+(\d+))?$/)
 if(m)return {action:m[1],path:m[2],version:m[3]?Number(m[3]):undefined}
 m=text.match(/^\/md (set|append)\s+(\S+)\s+([\s\S]+)$/)
 if(m)return {action:m[1],path:m[2],text:m[3]}
 if(text.startsWith('/md '))return {action:'help'}
 m=text.match(/^(페르소나|말투|선호|지침|기억|목표|학습)\s*[:：]\s*([\s\S]+)$/)
 if(m)return {action:'append',path:names[m[1]]+'.md',text:m[2]}
 m=text.match(/^(\S+)\s+(개요|설계|결정|할일|아이디어)\s*[:：]\s*([\s\S]+)$/)
 if(m)return {action:'append',path:'projects/'+m[1]+'/'+names[m[2]]+'.md',text:m[3]}
 m=text.match(/^스킬 (저장|추가)\s+(\S+)\s+([\s\S]+)$/)
 if(m)return {action:m[1]==='저장'?'set':'append',path:'skills/'+m[2]+'/SKILL.md',text:m[3]}
 m=text.match(/^(?:이|방금)\s*답변을?\s+(\S+)\s*스킬로\s*저장(?:해\s*줘|해)?[.!]?$/)
 if(m)return {action:'set',path:'skills/'+m[1]+'/SKILL.md',text:lastAnswer}
 m=text.match(/^기억해(?:\s*줘)?[\s:：]+([\s\S]+)$/)??text.match(/^(.+)\s+기억해\s*줘[.!]?$/)
 if(m)return {action:'append',path:'MEMORY.md',text:m[1]}
 if(/^앞으로는?\s+.+(?:해\s*줘|해\s*주세요|해라|말아\s*줘)[.!]?$/.test(text))
  return {action:'append',path:'USER.md',text}
 return null
}

export async function runNote(note:Note,scope:Scope,post:Transport):Promise<string>{
 if(note.action==='help')return help
 const call=(data:Note)=>post('/api/notebook',{...scope,...data})
 if(note.action==='export'){
  const row=await call({...note,action:'read'})
  if(!row)throw Error('저장된 문서가 없습니다.')
  const link=document.createElement('a')
  link.href=URL.createObjectURL(new Blob([row.text],{type:'text/markdown;charset=utf-8'}))
  link.download=note.path!.split('/').at(-1)!
  link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),1000)
  return note.path+' 내보내기'
 }
 if(note.action==='set'&&!note.text)throw Error('저장할 답변이 없습니다.')
 const row=await call(note)
 if(!row)return '저장된 문서가 없습니다.'
 if(note.action==='linkall'||note.action==='link'||note.action==='unlink')return row.text
 if(note.action==='project')return row.text?'현재 프로젝트 · '+row.text:'프로젝트 해제'
 if(note.action==='search')return row.text||'검색 결과가 없습니다.'
 if(row.unchanged)return note.path+' · 변경 없음'
 return note.path+' v'+row.rev+(note.action==='read'?'\n'+row.text:' · 저장됨')
}

// Generated drafts always require an explicit owner action before persistence.
export function draftRequest(text:string){
 const m=text.match(/^(?:이|지금까지의?)\s*대화(?:를|로|에서)?\s+(\S+?)\s*스킬(?:로|을)?\s*만들어\s*줘[.!]?$/)
 return m?{path:'skills/'+m[1]+'/SKILL.md',prompt:text+'\n현재 대화의 합의만 바탕으로 재사용할 SKILL.md 본문을 작성해 주세요. 제목, 적용 조건, 절차, 예외, 완료 기준을 포함하고 개인 정보와 비밀값은 제외하세요. 도구 실행이나 파일 저장 없이 초안 본문만 답하세요.'}:null
}

export function cacheSummary(rows:ReadonlyArray<{metadata?:{usage?:{
 promptTokens?:number;cachedPromptTokens?:number|null;estimated?:boolean
}}}>){
 let input=0,cached=0,calls=0
 for(const row of rows){
  const u=row.metadata?.usage
  if(!u||u.estimated||typeof u.promptTokens!=='number'||typeof u.cachedPromptTokens!=='number'
    ||!(u.promptTokens>0&&u.cachedPromptTokens>=0&&u.cachedPromptTokens<=u.promptTokens))continue
  input+=u.promptTokens;cached+=u.cachedPromptTokens;calls++
 }
 return input?'캐시 보고 '+calls+'건 · 입력 '+input+' · 재사용 '+cached+' ('+(100*cached/input).toFixed(1)+'%) · 신규 '+(input-cached):'공급자가 보고한 캐시 수치가 없습니다.'
}

// Only persisted visible answers in the current session are eligible.
export function skillSources(rows:ReadonlyArray<{id:string;session_id:string;role:string;content:string;metadata?:{authorKind?:string}}>,session?:string){
 if(!session)return []
 return rows.filter(row=>row.session_id===session&&row.role==='assistant'&&row.metadata?.authorKind!=='agent_context'&&row.content.trim()).slice(-20).reverse()
}
