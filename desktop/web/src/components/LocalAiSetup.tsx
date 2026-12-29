import {useCallback,useEffect,useRef,useState} from 'react'
import {Check,CloudDownload,HardDrive,LoaderCircle} from 'lucide-react'
import {get,post} from '../api'
import {Button} from './Primitives'
import {useLocale} from '../i18n'
import {memoryFit,preferredServerModelFormat,selectRecommended} from '../utils/modelHardware'

type Runtime={
 status:string;id?:string;name?:string;model?:string|null;error?:string
 setup?:{status:string;engine?:string;backend?:string;downloaded?:number;total?:number;file?:string;error?:string}|null
 capabilities?:{
  gguf?:{available?:boolean;installable?:boolean}
  mlx?:{available?:boolean;installable?:boolean}
  memory?:{total?:number;free?:number;platform?:string;arch?:string}
  gpu?:{free?:number;kind?:string}|null
 }
}
type Installed={id:string;repo?:string;optionId?:string;format?:'gguf'|'mlx';label?:string;name?:string;bytes?:number}
type Job={id:string;repo:string;optionId:string;revision?:string;status:string;downloaded?:number;total?:number;current?:string;error?:string;installedId?:string;startedAt?:string}
type CatalogItem={id:string;name?:string;downloads?:number;gated?:boolean;tags?:string[]}
type ModelOption={id:string;format:'gguf'|'mlx';label?:string;quantization?:string;bytes:number;files?:string[]}
type Detail={id:string;revision?:string;gated?:boolean;options?:ModelOption[]}
type Choice={item:CatalogItem;detail:Detail;option:ModelOption}

const fmtBytes=(value=0)=>{
 if(value>=1073741824)return (value/1073741824).toFixed(1)+' GB'
 if(value>=1048576)return Math.round(value/1048576)+' MB'
 return Math.max(0,Math.round(value/1024))+' KB'
}
const delay=(ms:number)=>new Promise(resolve=>setTimeout(resolve,ms))

/**
 * One-click in-app local AI setup for consumer users. It reuses the engine's
 * existing managed runtime (llama.cpp / MLX) and Hugging Face model downloader:
 * installs the runtime if missing, picks the best model that fits this Mac's
 * free memory, downloads it, loads it and connects the created provider.
 */
export function LocalAiSetup({onReady}:{onReady:(providerId:string,model:string)=>void}){
 const en=useLocale()==='en'
 const [runtime,setRuntime]=useState<Runtime|null>(null)
 const [installed,setInstalled]=useState<Installed[]>([])
 const [busy,setBusy]=useState(false)
 const [phase,setPhase]=useState<'idle'|'checking'|'engine'|'choosing'|'downloading'|'loading'|'done'|'error'>('idle')
 const [download,setDownload]=useState<{downloaded:number;total:number}|null>(null)
 const [choiceInfo,setChoiceInfo]=useState<{repo:string;label:string;bytes:number}|null>(null)
 const [error,setError]=useState('')
 const readySent=useRef(false)

 const refresh=useCallback(async()=>{
  const results=await Promise.allSettled([
   get<Runtime>('/api/model-library/runtime'),
   get<Installed[]>('/api/model-library/installed'),
   get<Job[]>('/api/model-library/jobs')
  ])
  const snap=results[0].status==='fulfilled'?results[0].value:null
  if(snap)setRuntime(snap)
  if(results[1].status==='fulfilled'&&Array.isArray(results[1].value))setInstalled(results[1].value)
  return snap
 },[])

 useEffect(()=>{void refresh()},[refresh])
 useEffect(()=>{
  if(runtime?.status==='ready'&&runtime.model&&!readySent.current){
   readySent.current=true
   onReady('dominion-native',runtime.model)
  }
 },[runtime,onReady])

 async function waitForRuntime(predicate:(snap:Runtime)=>boolean,timeoutMs:number){
  const end=Date.now()+timeoutMs
  while(Date.now()<end){
   const snap=await get<Runtime>('/api/model-library/runtime')
   setRuntime(snap)
   if(predicate(snap))return snap
   if(snap.setup?.status==='failed')throw new Error(snap.setup.error||'engine_setup_failed')
   await delay(1200)
  }
  throw new Error('timeout')
 }

 async function ensureRuntime(format:'gguf'|'mlx',initial:Runtime):Promise<Runtime>{
  const caps=initial.capabilities
  if(format==='mlx'){
   if(caps?.mlx?.available)return initial
   if(!caps?.mlx?.installable)throw new Error('engine_unavailable')
   await post('/api/model-library/runtime/install',{engine:'mlx-lm'})
   return waitForRuntime(snap=>snap.capabilities?.mlx?.available===true,30*60*1000)
  }
  if(caps?.gguf?.available)return initial
  if(!caps?.gguf?.installable)throw new Error('engine_unavailable')
  await post('/api/model-library/runtime/install',{engine:'llama-cpp'})
  return waitForRuntime(snap=>snap.capabilities?.gguf?.available===true,20*60*1000)
 }

 async function chooseModel(format:'gguf'|'mlx',snap:Runtime):Promise<Choice>{
  const free=snap.capabilities?.memory?.free||0
  const gpu=snap.capabilities?.gpu?.free||0
  const catalog=await get<CatalogItem[]>('/api/model-library/catalog?'+new URLSearchParams({
   q:'',limit:'30',format,sort:'downloads',chatOnly:'true'
  }))
  // Consumer default must pick a clean general assistant model, not
  // uncensored/roleplay/voice experiments or auxiliary draft/mmproj files.
  const unwantedModel=/uncensored|heretic|abliterat|nsfw|roleplay|erotic|persona-voice|speech-to-speech|phone-call|voice-agent|embedding|rerank|mtp|draft|speculative/i
  const auxiliaryFile=/mmproj|mtp|draft|lora|adapter|imatrix|projector|tokenizer|vocab/i
  const ggufQuant=/^(Q[2-8](_|$)|IQ[1-4]_|BF16$|F16$|F32$)/i
  let tightFallback:Choice|null=null
  for(const item of (Array.isArray(catalog)?catalog:[]).slice(0,18)){
   if(!item?.id||item.gated)continue
   const text=[item.id,item.name||'',...(item.tags||[])].join(' ')
   if(unwantedModel.test(text))continue
   try{
    const detail=await get<Detail>('/api/model-library/details?id='+encodeURIComponent(item.id))
    if(detail.gated)continue
    const options=(detail.options||[]).filter(option=>{
     if(!(option.bytes>0)||option.format!==format)return false
     const files=(option.files||[]).join(' ')
     const label=[option.id,option.label||'',option.quantization||'',files].join(' ')
     if(auxiliaryFile.test(label))return false
     if(format==='gguf')return ggufQuant.test(option.quantization||'')
     return true
    })
    const recommended=selectRecommended(options,free,gpu)
    if(recommended.option)return {item,detail,option:recommended.option}
    for(const option of options){
     if(memoryFit(option.bytes,free)==='tight'&&(!tightFallback||option.bytes<tightFallback.option.bytes)){
      tightFallback={item,detail,option}
     }
    }
   }catch{
    // A single unavailable/gated Hub repository must not stop the scan.
   }
  }
  if(tightFallback)return tightFallback
  throw new Error('no_fit_model')
 }

 async function startOrResumeDownload(choice:Choice):Promise<Installed>{
  const repo=choice.item.id
  const option=choice.option
  const revision=choice.detail.revision||'main'
  const same=(job:Job)=>job.repo===repo&&job.optionId===option.id&&(job.revision||'main')===revision
  const installedNow=await get<Installed[]>('/api/model-library/installed')
  setInstalled(Array.isArray(installedNow)?installedNow:[])
  const jobsNow=await get<Job[]>('/api/model-library/jobs')
  const previous=(Array.isArray(jobsNow)?jobsNow:[]).filter(same)
   .sort((a,b)=>String(b.startedAt||'').localeCompare(String(a.startedAt||'')))[0]
  const already=(Array.isArray(installedNow)?installedNow:[]).find(model=>
   model.id===previous?.installedId||(model.repo===repo&&model.optionId===option.id))
  if(already)return already
  let job:Job
  if(previous&&['resolving','downloading'].includes(previous.status)){
   job=previous
  }else if(previous&&['paused','failed','cancelled'].includes(previous.status)){
   job=await post<Job>('/api/model-library/jobs/'+encodeURIComponent(previous.id)+'/resume',{})
  }else{
   job=await post<Job>('/api/model-library/download',{
    repo,optionId:option.id,format:option.format,files:option.files||[],revision
   })
  }
  const end=Date.now()+60*60*1000
  while(Date.now()<end){
   const jobs=await get<Job[]>('/api/model-library/jobs')
   const current=(Array.isArray(jobs)?jobs:[]).find(item=>item.id===job.id)
    ||(Array.isArray(jobs)?jobs:[]).filter(same).sort((a,b)=>String(b.startedAt||'').localeCompare(String(a.startedAt||'')))[0]
   if(current){
    setDownload({downloaded:current.downloaded||0,total:current.total||0})
    if(current.status==='failed'||current.status==='cancelled')throw new Error(current.error||'download_failed')
    if(current.status==='completed'){
     const models=await get<Installed[]>('/api/model-library/installed')
     const list=Array.isArray(models)?models:[]
     setInstalled(list)
     const model=list.find(item=>item.id===current.installedId)||list.find(item=>item.repo===repo&&item.optionId===option.id)
     if(model)return model
     throw new Error('installed_model_missing')
    }
   }
   await delay(1000)
  }
  throw new Error('download_timeout')
 }

 async function activate(id:string){
  if(busy)return
  setBusy(true);setError('');setPhase('loading')
  try{
   await post('/api/model-library/runtime/load',{id})
   const ready=await waitForRuntime(snap=>snap.status==='ready'&&Boolean(snap.model),10*60*1000)
   if(!ready.model)throw new Error('model_missing')
   readySent.current=true
   onReady('dominion-native',ready.model)
   setPhase('done')
  }catch(e){
   setPhase('error')
   setError((e as Error).message||'load_failed')
  }finally{setBusy(false)}
 }

 async function installAll(){
  if(busy)return
  setBusy(true);setError('');setDownload(null);setChoiceInfo(null);readySent.current=false;setPhase('checking')
  try{
   const snap=await get<Runtime>('/api/model-library/runtime')
   setRuntime(snap)
   // Prefer the managed llama.cpp/GGUF path whenever it is already present or
   // auto-installable (no Python runtime needed). Fall back to MLX on Apple
   // Silicon only when GGUF cannot be installed here.
   const caps=snap.capabilities
   const format:'gguf'|'mlx'=(caps?.gguf?.available||caps?.gguf?.installable)?'gguf':(
    preferredServerModelFormat(caps?.memory?.platform,caps?.memory?.arch,caps?.mlx,caps?.gguf)||'gguf'
   )
   setPhase('engine')
   const readyRuntime=await ensureRuntime(format,snap)
   setPhase('choosing')
   const choice=await chooseModel(format,readyRuntime)
   setChoiceInfo({
    repo:choice.item.id,
    label:choice.option.label||choice.option.quantization||choice.option.id,
    bytes:choice.option.bytes
   })
   setPhase('downloading')
   const model=await startOrResumeDownload(choice)
   setPhase('loading')
   await post('/api/model-library/runtime/load',{id:model.id})
   const ready=await waitForRuntime(result=>result.status==='ready'&&Boolean(result.model),10*60*1000)
   setRuntime(ready)
   if(!ready.model)throw new Error('model_missing')
   readySent.current=true
   onReady('dominion-native',ready.model)
   setPhase('done')
  }catch(e){
   setPhase('error')
   setError((e as Error).message||'install_failed')
  }finally{setBusy(false)}
 }

 const percent=download&&download.total>0?Math.min(100,Math.round(download.downloaded/download.total*100)):0
 const statusText=(()=>{
  if(phase==='checking')return en?'Checking this PC…':'이 PC의 로컬 AI 환경을 확인하는 중…'
  if(phase==='engine')return en?'Preparing the local inference engine…':'로컬 추론 엔진을 준비하는 중…'
  if(phase==='choosing')return en?'Finding a model that fits this PC…':'이 PC 메모리에 맞는 모델을 찾는 중…'
  if(phase==='downloading')return en?'Downloading the model from Hugging Face…':'Hugging Face에서 모델을 내려받는 중…'
  if(phase==='loading')return en?'Loading the model… This can take a moment.':'모델을 불러오는 중… 잠시 걸릴 수 있습니다.'
  if(phase==='done')return en?'Local AI is ready.':'로컬 AI가 준비되었습니다.'
  return ''
 })()
 const errorText=(()=>{
  if(!error)return ''
  if(error==='no_fit_model')return en?'Could not find a model that fits this PC\'s memory. Close other apps or install a smaller engine/model in Advanced tools.':'이 PC의 메모리에 맞는 모델을 찾지 못했습니다. 다른 앱을 닫거나 고급 도구에서 더 작은 모델을 선택하세요.'
  if(error==='engine_unavailable')return en?'This PC cannot install the bundled inference engine automatically.':'이 PC에서는 로컬 추론 엔진을 자동으로 설치할 수 없습니다.'
  if(error.includes('Python')||error.includes('venv')||error.includes('pip'))return en?'Python 3 is needed to install the MLX runtime. Install Python 3, then try again.':'MLX 실행기 설치에는 Python 3가 필요합니다. Python 3를 설치한 뒤 다시 시도하세요.'
  if(error.toLowerCase().includes('homebrew')||error.toLowerCase().includes('brew'))return en?'Homebrew is needed to install llama.cpp automatically. Install Homebrew, then try again.':'llama.cpp 자동 설치에는 Homebrew가 필요합니다. Homebrew를 설치한 뒤 다시 시도하세요.'
  if(/memory|oom|out.of.memory/i.test(error))return en?'The selected model did not fit memory. Try again after closing other apps.':'모델이 메모리에 맞지 않았습니다. 다른 앱을 닫은 뒤 다시 시도하세요.'
  return en?'Local AI setup failed: ':'로컬 AI 준비에 실패했습니다: '+error
 })()

 return <div data-local-ai-setup className="w-full rounded-xl border border-divider bg-white p-4 text-left">
  <div className="flex items-start gap-3">
   <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-brand-subtle text-brand-hover"><HardDrive size={17}/></span>
   <div className="min-w-0 flex-1">
    <strong className="block text-ui-xs font-semibold text-ink">{en?'Run a local AI right inside this app':'이 앱 안에서 바로 로컬 AI 실행'}</strong>
    <p className="mt-1 text-ui-tiny leading-5 text-muted">
     {en?'No separate app needed. The engine checks this PC, installs the inference engine if missing, downloads a model that fits memory from Hugging Face, and starts the chat.'
      :'따로 프로그램을 설치할 필요 없습니다. 이 PC에 맞는 추론 엔진이 없으면 앱이 직접 설치하고, 메모리에 맞는 모델을 Hugging Face에서 내려받아 바로 대화를 시작합니다.'}
    </p>
   </div>
  </div>

  {installed.length>0&&!busy&&phase!=='done'&&<div className="mt-3 space-y-2">
   {installed.slice(0,4).map(model=>
    <div key={model.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-divider-soft bg-surface-soft px-3 py-2">
     <div className="min-w-0">
      <strong className="block truncate text-ui-tiny text-ink">{model.name||model.repo||model.id}</strong>
      <small className="text-ui-micro text-muted">{model.label||model.id}{model.bytes?` · ${fmtBytes(model.bytes)}`:''}</small>
     </div>
     <Button type="button" variant="secondary" size="sm" disabled={busy} onClick={()=>void activate(model.id)}>
      {en?'Run':'실행'}
     </Button>
    </div>)}
  </div>}

  {phase==='idle'&&installed.length===0&&<div className="mt-3">
   <Button type="button" variant="primary" className="w-full" disabled={busy} onClick={()=>void installAll()}>
    <CloudDownload size={15}/> {en?'Set up local AI automatically':'로컬 AI 자동 설치 후 시작'}
   </Button>
   <p className="mt-2 text-ui-micro leading-4 text-muted">
    {en?'The model is downloaded once and stays on this PC. No account or cloud is needed.'
     :'모델은 한 번만 내려받아 이 PC에 저장됩니다. 계정이나 클라우드는 필요 없습니다.'}
   </p>
  </div>}

  {(busy||phase==='done'||phase==='error')&&<div className="mt-3">
   {phase!=='done'&&phase!=='error'&&<div className="flex items-center gap-2 text-ui-tiny text-ink">
    <LoaderCircle size={14} className="shrink-0 animate-spin text-brand"/>
    <span className="min-w-0 flex-1">{statusText}</span>
   </div>}
   {phase==='done'&&<div role="status" className="flex items-center gap-2 text-ui-tiny font-semibold text-emerald-700"><Check size={15}/> {statusText}</div>}
   {choiceInfo&&<div className="mt-2 rounded-lg bg-surface-soft px-3 py-2 text-ui-micro text-muted">
    <strong className="block truncate text-ui-tiny text-ink-soft">{choiceInfo.repo}</strong>
    <span>{choiceInfo.label} · {fmtBytes(choiceInfo.bytes)}</span>
   </div>}
   {phase==='downloading'&&download&&<div className="mt-2">
    <div className="h-1.5 w-full overflow-hidden rounded-full bg-surface-warm"><div className="h-full rounded-full bg-brand transition-[width]" style={{width:percent+'%'}}/></div>
    <div className="mt-1 flex justify-between text-ui-micro text-muted"><span>{fmtBytes(download.downloaded)} / {fmtBytes(download.total)}</span><span>{percent}%</span></div>
   </div>}
   {phase==='error'&&<div role="alert" className="text-ui-tiny leading-5 text-rose-700">
    <p>{errorText}</p>
    <Button type="button" variant="secondary" size="sm" className="mt-2" disabled={busy} onClick={()=>void installAll()}>
     {en?'Try again':'다시 시도'}
    </Button>
   </div>}
  </div>}
 </div>
}
