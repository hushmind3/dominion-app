import {useCallback,useEffect,useState} from 'react'
import {Check,KeyRound,Plus,Trash2,Pencil} from 'lucide-react'
import {del,get,post} from '../api'
import {Button,TextInput} from './Primitives'
import {FormField,Panel,Subheading} from './UI'
import {useLocale} from '../i18n'

type SiteLogin={id:string;site:string;username:string;hasPassword:boolean;hasTotp:boolean;updatedAt?:string}

/** Settings UI for saved site logins. Secrets are write-only: the API only
 * returns masked flags (hasPassword / hasTotp), never the password or TOTP. */
export function SiteLoginsPanel(){
 const en=useLocale()==='en'
 const [items,setItems]=useState<SiteLogin[]>([])
 const [loaded,setLoaded]=useState(false)
 const [formOpen,setFormOpen]=useState(false)
 const [editing,setEditing]=useState<SiteLogin|null>(null)
 const [site,setSite]=useState('')
 const [username,setUsername]=useState('')
 const [password,setPassword]=useState('')
 const [totp,setTotp]=useState('')
 const [removeTotp,setRemoveTotp]=useState(false)
 const [busy,setBusy]=useState(false)
 const [error,setError]=useState('')
 const [message,setMessage]=useState('')

 const load=useCallback(async()=>{
  try{
   const result=await get<{data:SiteLogin[]}>('/api/site-logins')
   setItems(Array.isArray(result.data)?result.data:[])
  }catch(e){setError((e as Error).message)}
  finally{setLoaded(true)}
 },[])
 useEffect(()=>{void load()},[load])

 function resetForm(){
  setEditing(null);setSite('');setUsername('');setPassword('');setTotp('');setRemoveTotp(false);setError('')
 }
 function openAdd(){
  resetForm();setFormOpen(true);setMessage('')
 }
 function openEdit(item:SiteLogin){
  resetForm();setEditing(item);setSite(item.site);setUsername(item.username);setFormOpen(true);setMessage('')
 }
 async function save(){
  if(busy)return
  setBusy(true);setError('');setMessage('')
  try{
   await post('/api/site-logins',{
    ...(editing?{id:editing.id}:{}),
    site:site.trim(),username:username.trim(),password,
    ...(totp.trim()?{totp_secret:totp.trim()}:{}),
    ...(removeTotp?{removeTotp:true}:{})
   })
   setMessage(editing?(en?'Site login updated.':'사이트 로그인을 수정했습니다.'):(en?'Site login saved.':'사이트 로그인을 저장했습니다.'))
   resetForm();setFormOpen(false)
   await load()
  }catch(e){
   const raw=(e as Error).message
   setError(raw==='이미 등록된 사이트입니다.'
    ? (en?'That site is already saved. Edit the existing entry instead.':'이미 등록된 사이트입니다. 기존 항목을 수정하세요.')
    : raw)
  }finally{setBusy(false)}
 }
 async function remove(item:SiteLogin){
  if(busy)return
  if(!confirm(en?`Delete the saved login for ${item.site}?`:`${item.site}의 저장된 로그인을 삭제할까요?`))return
  setBusy(true);setError('');setMessage('')
  try{
   await del('/api/site-logins/'+encodeURIComponent(item.id))
   setMessage(en?'Site login deleted.':'사이트 로그인을 삭제했습니다.')
   await load()
  }catch(e){setError((e as Error).message)}
  finally{setBusy(false)}
 }

 return <Panel className="min-w-0 p-5" data-site-logins>
  <Subheading title={en?'Site logins':'사이트 로그인'} extra={<KeyRound size={19} className="text-muted"/>}/>
  <p className="text-ui-tiny leading-5 text-muted">
   {en?'Saved usernames, passwords and TOTP secrets are encrypted in the local vault and are never shown again. Through fill_secret the AI can fill only the saved username or password on the matching site without seeing the secret. TOTP auto-fill is temporarily disabled pending safety verification; saved TOTP secrets stay encrypted in the vault.'
    :'저장한 아이디·비밀번호·TOTP 비밀키는 로컬 금고에 암호화되어 다시 화면에 표시되지 않습니다. AI는 fill_secret 도구로 같은 사이트에서만 저장된 아이디 또는 비밀번호를 비밀값을 보지 않은 채 입력할 수 있습니다. TOTP 자동 입력은 보호 검증 전까지 일시 중지되어 있으며, 저장된 TOTP 비밀키는 금고에 암호화된 채 유지됩니다.'}
  </p>
  {error&&<div role="alert" className="mt-3 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-ui-tiny text-rose-700">{error}</div>}
  {message&&<div role="status" className="mt-3 flex items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-ui-tiny text-emerald-800"><Check size={14}/>{message}</div>}

  <div className="mt-3 space-y-2">
   {items.map(item=>
    <div key={item.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-divider-soft bg-surface-soft px-3 py-2">
     <div className="min-w-0">
      <strong className="block truncate text-ui-sm text-ink">{item.site}</strong>
      <small className="text-ui-micro text-muted">{item.username} · {item.hasTotp?(en?'Password + TOTP (auto-fill paused)':'비밀번호 + TOTP (자동 입력 중지)'):(en?'Password':'비밀번호')}</small>
     </div>
     <div className="flex gap-1">
      <Button type="button" variant="ghost" size="sm" disabled={busy} onClick={()=>openEdit(item)}><Pencil size={13}/> {en?'Edit':'수정'}</Button>
      <Button type="button" variant="ghost" size="sm" disabled={busy} onClick={()=>void remove(item)}><Trash2 size={13}/> {en?'Delete':'삭제'}</Button>
     </div>
    </div>)}
   {loaded&&!items.length&&!formOpen&&<p className="rounded-lg bg-surface-soft px-3 py-3 text-ui-tiny text-muted">{en?'No saved site logins yet.':'저장된 사이트 로그인이 아직 없습니다.'}</p>}
  </div>

  {!formOpen&&<Button type="button" variant="secondary" className="mt-3" disabled={busy} onClick={openAdd}><Plus size={14}/> {en?'Add site login':'사이트 로그인 추가'}</Button>}

  {formOpen&&<form className="mt-4 space-y-3 rounded-xl border border-divider-soft p-3" onSubmit={event=>{event.preventDefault();void save()}}>
   <div className="grid gap-3 sm:grid-cols-2">
    <FormField label={en?'Site (host)':'사이트 주소 (호스트)'}>
     <TextInput value={site} onChange={event=>setSite(event.target.value)} placeholder="example.com" autoComplete="off" disabled={busy}/>
    </FormField>
    <FormField label={en?'Username / email':'아이디 / 이메일'}>
     <TextInput value={username} onChange={event=>setUsername(event.target.value)} autoComplete="off" disabled={busy}/>
    </FormField>
    <FormField label={editing&&editing.hasPassword?(en?'New password (leave blank to keep)':'새 비밀번호 (비우면 유지)'):(en?'Password':'비밀번호')}>
     <TextInput type="password" value={password} onChange={event=>setPassword(event.target.value)} autoComplete="new-password" disabled={busy}/>
    </FormField>
    <FormField label={editing&&editing.hasTotp?(en?'New TOTP secret (optional · auto-fill paused)':'새 TOTP 비밀키 (선택 · 자동 입력 중지)'):(en?'TOTP secret (optional · auto-fill paused)':'TOTP 비밀키 (선택 · 자동 입력 중지)')}>
     <TextInput type="password" value={totp} onChange={event=>setTotp(event.target.value)} placeholder="Base32" autoComplete="off" disabled={busy}/>
    </FormField>
   </div>
   <p className="text-ui-micro leading-4 text-muted">{en?'TOTP secrets are stored encrypted, but automatic TOTP filling is disabled until protection checks are complete.': 'TOTP 비밀키는 암호화해 저장되지만, 보호 검증이 끝날 때까지 자동 입력은 중지되어 있습니다.'}</p>
   {editing?.hasTotp&&<label className="flex items-center gap-2 text-ui-tiny text-ink-muted">
    <input type="checkbox" checked={removeTotp} onChange={event=>setRemoveTotp(event.target.checked)} disabled={busy}/>
    {en?'Remove saved TOTP secret':'저장된 TOTP 비밀키 삭제'}
   </label>}
   <div className="flex flex-wrap gap-2">
    <Button type="submit" variant="primary" disabled={busy||!site.trim()||!username.trim()||(!editing&&!password)}>{busy?(en?'Saving…':'저장 중…'):(en?'Save':'저장')}</Button>
    <Button type="button" variant="ghost" disabled={busy} onClick={()=>{resetForm();setFormOpen(false)}}>{en?'Cancel':'취소'}</Button>
   </div>
  </form>}
 </Panel>
}
