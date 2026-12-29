import {useEffect,useState} from 'react'
import {get,post,type Provider} from '../api'
import {Button} from './Primitives'
import {LocalAiSetup} from './LocalAiSetup'
import {useLocale} from '../i18n'

type LocalRuntime={name:string;base_url:string;models:string[]}

/**
 * Consumer onboarding helper: finds locally running OpenAI-compatible
 * inference servers (Splash, Strata, Ollama, LM Studio) and lets the user
 * connect one with a single click. The engine itself is never bundled or
 * replaced here; DOMINION only points its provider gateway at it.
 */
export function LocalRuntimeConnect({onConnected}:{onConnected:(providerId:string,model:string)=>void}){
 const en=useLocale()==='en'
 const [runtimes,setRuntimes]=useState<LocalRuntime[]|null>(null)
 const [scanning,setScanning]=useState(false)
 const [busy,setBusy]=useState('')
 const [error,setError]=useState('')

 async function scan(){
  if(scanning)return
  setScanning(true);setError('')
  try{
   const result=await get<{runtimes?:LocalRuntime[]}>('/api/local-runtimes')
   const list=Array.isArray(result.runtimes)?result.runtimes.filter(item=>
    typeof item?.name==='string'&&typeof item?.base_url==='string'&&Array.isArray(item?.models)&&item.models.length>0):[]
   setRuntimes(list)
  }catch{
   setRuntimes([])
   setError(en?'Could not scan for local AI engines.':'로컬 AI 엔진을 확인하지 못했습니다.')
  }finally{setScanning(false)}
 }

 useEffect(()=>{void scan()},[])

 async function connect(runtime:LocalRuntime,model:string){
  if(busy)return
  setBusy(runtime.base_url+'\u0000'+model);setError('')
  try{
   const saved=await post<Provider>('/api/providers',{
    name:runtime.name,
    baseUrl:runtime.base_url,
    kind:'openai',
    apiKey:'',
    model,
    enabled:true,
    local:true,
    toolMode:'compat'
   })
   onConnected(saved.id,model)
  }catch(e){
   setError((e as Error).message||(en?'Could not connect the local AI engine.':'로컬 AI 엔진에 연결하지 못했습니다.'))
  }finally{setBusy('')}
 }

 if(runtimes===null){
  return <div data-local-runtimes className="mt-4 w-full rounded-xl border border-divider bg-surface-soft px-4 py-3 text-center text-ui-tiny text-muted">
   {en?'Looking for local AI engines on this PC…':'이 PC에서 켜져 있는 로컬 AI 엔진을 찾는 중…'}
  </div>
 }

 if(!runtimes.length){
  return <div data-local-runtimes className="mt-4 w-full space-y-3">
   <LocalAiSetup onReady={(providerId,model)=>onConnected(providerId,model)}/>
   <div className="rounded-xl border border-divider-soft bg-surface-soft px-4 py-3 text-center">
    <p className="text-ui-tiny leading-5 text-muted">
     {en?'Already running Splash, Strata, Ollama or LM Studio on this PC? Scan again to connect it directly.'
      :'이 PC에서 Splash·Strata·Ollama·LM Studio를 이미 실행 중이라면 다시 찾아서 바로 연결할 수 있습니다.'}
    </p>
    <Button type="button" variant="ghost" size="sm" className="mt-1" disabled={scanning} onClick={()=>void scan()}>
     {scanning?(en?'Scanning…':'찾는 중…'):(en?'Scan again':'다시 찾기')}
    </Button>
    {error&&<p role="alert" className="mt-1 text-ui-tiny text-rose-700">{error}</p>}
   </div>
  </div>
 }

 return <div data-local-runtimes className="mt-4 w-full rounded-xl border border-divider bg-surface-soft p-3 text-left">
  <div className="mb-2 flex items-center justify-between gap-2">
   <strong className="text-ui-xs text-ink">{en?'Local AI engine found':'로컬 AI 엔진을 찾았습니다'}</strong>
   <Button type="button" variant="ghost" size="sm" disabled={scanning} onClick={()=>void scan()}>
    {scanning?(en?'Scanning…':'찾는 중…'):(en?'Scan again':'다시 찾기')}
   </Button>
  </div>
  <div className="space-y-2">
   {runtimes.map(runtime=>
    <div key={runtime.base_url} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-divider-soft bg-white px-3 py-2">
     <div className="min-w-0">
      <strong className="block truncate text-ui-sm text-ink">{runtime.name}</strong>
      <small className="block truncate text-ui-micro text-muted">{runtime.models.length===1?runtime.models[0]:(en?runtime.models.length+' models':'모델 '+runtime.models.length+'개')}</small>
     </div>
     <div className="flex max-w-full flex-wrap justify-end gap-1">
      {runtime.models.slice(0,4).map(model=>
       <Button key={model} type="button" variant="secondary" size="sm"
        disabled={Boolean(busy)} onClick={()=>void connect(runtime,model)}>
        {busy===runtime.base_url+'\u0000'+model?'…':model}
       </Button>)}
     </div>
    </div>)}
  </div>
  {error&&<p role="alert" className="mt-2 text-ui-tiny text-rose-700">{error}</p>}
 </div>
}
