import {useState,useEffect} from 'react'
import {createPortal} from 'react-dom'
import {post,get,type ChatMessage,type Provider} from '../api'
import {help,skillSources,type Scope} from '../notebook'
import {DialogBackdrop,DialogPanel} from './Dialog'

const core=['MEMORY.md','USER.md','SOUL.md','AGENTS.md','GOALS.md','LEARNING.md']
const projectFiles=['PROJECT.md','ARCHITECTURE.md','DECISIONS.md','TASKS.md','IDEAS.md']
type Dashboard={scope:string;learn:boolean;links:{code:string;all:boolean}[];docs:{path:string;rev:number}[];project?:string}
type Props={scope:Scope;messages:ChatMessage[];initialQuery:string;providers:Provider[];model:string;usage:string}
const field='w-full rounded-xl border border-divider bg-surface p-2 text-sm'
const button='rounded-xl border border-divider px-3 py-2 text-xs hover:bg-brand-wash disabled:opacity-50'
const primary='rounded-xl bg-brand px-4 py-2 font-semibold text-white disabled:opacity-50'
const encoder=new TextEncoder()
async function keyFor(password:string,salt:Uint8Array<ArrayBuffer>){
 if(password.length<10)throw Error('백업 암호는 10자 이상 입력하세요.')
 const key=await crypto.subtle.importKey('raw',encoder.encode(password),'PBKDF2',false,['deriveKey'])
 return crypto.subtle.deriveKey({name:'PBKDF2',salt,iterations:600000,hash:'SHA-256'},key,{name:'AES-GCM',length:256},false,['encrypt','decrypt'])
}
export function NotebookPanel(props:Props){
 const [show,setShow]=useState(false)
 return <><button type="button" className="shrink-0 rounded-lg px-2 py-1 text-xs font-bold hover:bg-brand-wash" title="기억 · 스킬 · 동기화" onClick={()=>setShow(true)}>MD</button>
 {show&&createPortal(<Editor key={JSON.stringify(props.scope)} {...props} close={()=>setShow(false)}/>,document.body)}</>
}
function Editor({scope,messages,initialQuery,providers,model,usage,close}:Props&{close:()=>void}){
 const [query,setQuery]=useState(initialQuery),[source,setSource]=useState('')
 const [preview,setPreview]=useState<{path:string;text:string;chars:number}[]|null>(null)
 const answers=skillSources(messages,scope.sessionId)
 const [phone,setPhone]=useState<string|null>(null)
 const [board,setBoard]=useState<Dashboard>(),[tab,setTab]=useState(0),[busy,setBusy]=useState(false),[status,setStatus]=useState('')
 const [path,setPath]=useState('MEMORY.md'),[draft,setDraft]=useState(''),[orig,setOrig]=useState(''),[rev,setRev]=useState(0)
 const [name,setName]=useState(''),[project,setProject]=useState(''),[code,setCode]=useState(''),[password,setPassword]=useState('')
 const call=<T,>(action:string,extra:object={})=>post<T>('/api/notebook',{...scope,action,...extra})
 const refresh=async()=>{setPreview(null);const b=await call<Dashboard>('dashboard');setBoard(b);setProject(b.project||'')}
 const run=async(fn:()=>Promise<void>)=>{
  if(busy)return
  setBusy(true);setStatus('')
  try{await fn()}catch(e){setStatus(e instanceof Error?e.message:'작업 실패')}finally{setBusy(false)}
 }
 const safe=()=>draft===orig||confirm('저장하지 않은 초안을 닫을까요?')
 const read=async(p:string)=>{
  const row=await call<{text:string;rev:number}|null>('read',{path:p})
  setPath(p);setDraft(row?.text||'');setOrig(row?.text||'');setRev(row?.rev||0)
 }
 useEffect(()=>{void get<{provider:string}>('/api/phone-inference').then(x=>setPhone(x.provider??'')).catch(()=>setPhone(null))},[])
 useEffect(()=>{void run(async()=>{await refresh();await read('MEMORY.md')})},[])
 const choose=(p:string)=>{if(safe())void run(()=>read(p))}
 const save=()=>run(async()=>{
  await call(draft.trim()?'set':'clear',{path,text:draft,expected:rev})
  await read(path);await refresh();setStatus('저장했습니다.')
 })
 const link=(action:string,text:string)=>run(async()=>{
  const result=await call<{text:string}>(action,{text})
  setCode('');await refresh();setStatus(result.text)
 })
 const backup=()=>run(async()=>{
  const salt=crypto.getRandomValues(new Uint8Array(16)),iv=crypto.getRandomValues(new Uint8Array(12))
  const key=await keyFor(password,salt)
  const body=await crypto.subtle.encrypt({name:'AES-GCM',iv},key,encoder.encode(JSON.stringify(await call('snapshot'))))
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob(['DOM1',salt,iv,body]));a.download='Dominion-'+Date.now()+'.dnotes';a.click()
  setTimeout(()=>URL.revokeObjectURL(a.href),30000);setPassword('');setStatus('암호화한 백업을 다운로드했습니다.')
 })
 const restore=(file:File)=>run(async()=>{
  if(file.size>1048576)throw Error('백업 크기를 확인하세요.')
  const bytes=new Uint8Array(await file.arrayBuffer())
  if(new TextDecoder().decode(bytes.slice(0,4))!=='DOM1')throw Error('도미니온 문서 백업을 선택하세요.')
  const key=await keyFor(password,bytes.slice(4,20))
  const plain=await crypto.subtle.decrypt({name:'AES-GCM',iv:bytes.slice(20,32)},key,bytes.slice(32)).catch(()=>{throw Error('암호 또는 백업 파일을 확인하세요.')})
  const {format,docs}=JSON.parse(new TextDecoder().decode(plain))
  if(!safe()||!confirm('이 공간에 없는 문서만 추가할까요? 연결된 기기에도 공유될 수 있습니다.'))return
  const result=await call<{added:number;skipped:number}>('import',{format,docs})
  await refresh();await read(path);setPassword('');setStatus('추가 '+result.added+'건 · 건너뜀 '+result.skipped+'건')
 })
 const dismiss=()=>{if(!busy&&safe())close()}
 const paths=Array.from(new Set([...core,...(board?.docs||[]).map(d=>d.path),path]))
 return <DialogBackdrop onDismiss={dismiss}><DialogPanel size="wide" aria-label="기억과 스킬" className="p-5 text-sm text-ink">
 <div className="flex justify-between"><div><h2 className="text-lg font-bold">기억과 스킬</h2><p className="text-xs text-muted">{scope.roomId?'그룹':scope.agentId?'개별 비서':'개인'} · PC 저장 · 문서 {board?.docs.length||0}개</p></div><button className={button} onClick={dismiss}>닫기</button></div>
 <div className="my-4 flex flex-wrap gap-2">{['문서','공유·이전','실행·학습'].map((t,i)=><button key={t} className={tab===i?primary:button} onClick={()=>{setStatus('');setTab(i)}}>{t}</button>)}</div>
 {status&&<p role="status" className="mb-3 rounded-lg bg-surface-soft p-2">{status}</p>}
 {busy&&<p>처리 중…</p>}
 <fieldset disabled={busy||!board} className="min-w-0 space-y-3">
 {tab===0&&<>
 <select className={field} aria-label="문서 선택" value={path} onChange={e=>choose(e.target.value)}>{paths.map(p=><option key={p}>{p}</option>)}</select>
 <textarea className={field} rows={8} aria-label="문서 내용" value={draft} onChange={e=>setDraft(e.target.value)} placeholder="이 공간에서 사용할 기억이나 지침을 적으세요."/>
 <div className="flex items-center gap-2"><button className={primary} disabled={draft===orig} onClick={save}>저장</button>
 <button className={button} onClick={()=>choose(path)}>다시 읽기</button>
 {rev>1&&<button className={button} onClick={()=>void run(async()=>{const old=await call<{text:string}>('read',{path,version:rev-1});setDraft(old.text);setStatus('이전 버전을 불러왔습니다. 저장하면 적용됩니다.')})}>이전 버전 보기</button>}
 <small>v{rev} · {Array.from(draft).length}/12000</small></div>
 <div className="flex gap-2"><input className={field} aria-label="새 이름" placeholder="새 스킬 또는 노트 이름" value={name} onChange={e=>setName(e.target.value)}/>
 {['스킬','노트'].map((t,i)=><button className={button+' shrink-0'} key={t} disabled={!name.trim()} onClick={()=>choose(i?'notes/'+name.trim()+'.md':'skills/'+name.trim()+'/SKILL.md')}>{t} 열기</button>)}</div>
 {answers.length>0&&<details><summary>이 대화의 답변으로 스킬 작성</summary>
 <p>최근 답변 중 하나를 골라 초안을 엽니다. 민감한 내용을 지우고 저장하면 현재 공간에 적용됩니다.</p>
 <select className={field} aria-label="스킬에 사용할 답변" value={source} onChange={e=>setSource(e.target.value)}>
 <option value="">답변 선택</option>{answers.map((a,i)=><option key={a.id} value={a.id}>{i+1} · {a.content.slice(0,72)}</option>)}</select>
 <button className={button} disabled={!source||!name.trim()} onClick={()=>{
  const answer=answers.find(a=>a.id===source)
  if(!answer||!safe())return
  void run(async()=>{
   const p='skills/'+name.trim()+'/SKILL.md'
   const row=await call<{text:string;rev:number}|null>('read',{path:p})
   const before=row?.text||''
   const next=[before,answer.content.trim()].filter(Boolean).join('\n\n')
   if(Array.from(next).length>12000)throw Error('12,000자를 넘습니다. 필요한 부분만 문서에 붙여 넣으세요.')
   setPath(p);setOrig(before);setRev(row?.rev||0);setDraft(next)
   setStatus(before?'기존 스킬에 답변을 덧붙였습니다. 검토 후 저장하세요.':'스킬 초안을 검토한 뒤 저장하세요.')
  })
 }}>위 이름으로 초안 열기</button></details>}
 <div className="flex gap-2"><input className={field} aria-label="프로젝트 이름" placeholder="프로젝트 이름" value={project} onChange={e=>setProject(e.target.value)}/>
 <button className={button+' shrink-0'} disabled={!scope.sessionId} onClick={()=>void run(async()=>{await call('project',{text:project.trim()});await refresh();setStatus('현재 대화의 프로젝트를 변경했습니다.')})}>{project.trim()?'프로젝트 적용':'해제'}</button></div>
 {board?.project&&<div className="flex flex-wrap gap-1">{projectFiles.map(f=><button key={f} className={button} onClick={()=>choose('projects/'+board.project+'/'+f)}>{f}</button>)}</div>}
 <details><summary>대화 명령어 보기</summary><pre className="whitespace-pre-wrap">{help}</pre></details></>}
 {tab===1&&<>
 <h3 className="font-bold">{board?.links.length?'PC와 기기 간 동기화':'이 PC에만 저장'}</h3>
 {board?.links.map(l=><div className="flex items-center justify-between" key={l.code}><span>•••• {l.code.slice(-4)} · {l.all?'현재·신규 문서 전체':'기본 4개'}</span><button className={button} onClick={()=>link('unlink',l.code)}>연결 해제</button></div>)}
 <p>페어링한 Android의 문서 연결 코드를 입력하세요. 연결 해제 후에도 양쪽 사본은 남습니다.</p>
 <input className={field} aria-label="문서 연결 코드" value={code} onChange={e=>setCode(e.target.value.trim())} placeholder="16자리 문서 연결 코드"/>
 <div className="flex gap-2">{['기본 4개 공유','기존·신규 문서 전체 공유'].map((label,i)=><button key={label} className={button} disabled={!/^[a-f0-9]{16}$/i.test(code)} onClick={()=>{if(!i||confirm('이 공간의 모든 문서에 읽기와 쓰기를 허용할까요?'))void link(i?'linkall':'link',code)}}>{label}</button>)}</div>
 <hr/><h3 className="font-bold">암호화 백업 · 다른 PC로 이전</h3>
 <p>저장한 문서의 최신 내용만 포함합니다. 대화·키·공유 권한은 제외됩니다. 개인 클라우드 폴더에 저장해도 자동 병합되지 않습니다. 암호는 복구할 수 없습니다.</p>
 <input className={field} type="password" autoComplete="new-password" placeholder="백업 암호 10자 이상" aria-label="백업 암호" value={password} onChange={e=>setPassword(e.target.value)}/>
 <button className={button} onClick={backup} disabled={!board?.docs.length}>암호화 백업</button>
 <label className="block">백업에서 추가 <input type="file" accept=".dnotes" onChange={e=>{const f=e.target.files?.[0];e.target.value='';if(f)void restore(f)}}/></label></>}
 {tab===2&&<>
 <h3 className="font-bold">추론 경로</h3><p className="break-words">{model}</p>
 <p>모델을 변경해도 이 공간의 문서와 공유 설정은 유지됩니다.</p><p>{usage}</p>
 <hr/><h3 className="font-bold">질문에 쓰일 기억과 스킬</h3>
 <p>저장된 문서에서 대화와 같은 기준으로 골라 봅니다. 모델 호출과 요금이 없습니다.</p>
 <textarea rows={2} className={field} aria-label="참조할 질문" value={query} onChange={e=>{setQuery(e.target.value);setPreview(null)}}/>
 <button className={button} onClick={()=>void run(async()=>{setPreview((await call<{selected:{path:string;text:string;chars:number}[]}>('preview',{text:query})).selected)})}>참조 문서 미리보기</button>
 {preview&&<p>문서 {preview.length}개 · 본문 {preview.reduce((n,x)=>n+x.chars,0)}자 / 4,200자</p>}
 {preview?.map(x=><details key={x.path}><summary>{x.path} · {x.chars}자</summary><pre className="whitespace-pre-wrap break-words">{x.text}</pre></details>)}
 <hr/><h3 className="font-bold">연결된 모든 휴대폰의 PC 추론 경로</h3>
 <p>기본값은 이 PC의 로컬 서버입니다. 외부 제공자를 지정하면 휴대폰 요청이 해당 계정으로 전달되며 요금이 발생할 수 있습니다. Android의 별도 클라우드 전환 설정은 유지됩니다.</p>
 <select className={field} disabled={phone===null} value={phone??''} aria-label="휴대폰 추론 경로" onChange={e=>{
  const provider=e.target.value
  if(provider&&!confirm('연결된 모든 휴대폰에 이 제공자 사용을 허용할까요?'))return
  void run(async()=>{await post('/api/phone-inference',{provider});setPhone(provider);setStatus('휴대폰 추론 경로를 저장했습니다.')})
 }}>
 <option value="">PC 로컬 서버만 자동 선택</option>
 {phone&&!providers.some(p=>p.id===phone)&&<option value={phone}>연결 불가 · 다시 선택하세요</option>}
 {providers.filter(p=>p.enabled&&!['cli','codex','anthropic'].includes(p.kind)).map(p=><option key={p.id} value={p.id}>{p.name} · {p.model}</option>)}
 </select>
 <hr/><h3 className="font-bold">검증된 업무에서 학습</h3>
 <p>기억 기능이 켜진 업무에서 첫 성공을 확인하면 완료한 도구의 순서를 LEARNING.md와 스킬로 저장합니다. 도구 입력과 결과 원문은 제외합니다.</p>
 <button className={button} onClick={()=>void run(async()=>{await call('learning',{enabled:!board?.learn});await refresh()})}>{board?.learn?'업무 학습 끄기':'업무 학습 켜기'}</button></>}
 </fieldset></DialogPanel></DialogBackdrop>
}
