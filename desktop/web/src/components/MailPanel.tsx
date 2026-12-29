import {useCallback,useEffect,useState} from 'react'
import {Check,Mail,PlugZap,RefreshCw,Trash2} from 'lucide-react'
import {del,get,post} from '../api'
import {Button,SelectInput,TextInput} from './Primitives'
import {FormField,Panel,Subheading} from './UI'
import {useLocale} from '../i18n'

type MailAccount={provider:string;providerLabel?:string;email:string;connected:boolean;updatedAt?:string}

const PROVIDERS=[
 {id:'gmail',label:'Gmail'},
 {id:'naver',label:'네이버 메일'},
 {id:'outlook',label:'Outlook'},
]

/** Email IMAP/SMTP connection settings. The app password is write-only:
 * the API never returns it; only write-only Test/Save/Disconnect are exposed. */
export function MailPanel(){
 const en=useLocale()==='en'
 const [account,setAccount]=useState<MailAccount|null>(null)
 const [loaded,setLoaded]=useState(false)
 const [editing,setEditing]=useState(false)
 const [provider,setProvider]=useState('gmail')
 const [email,setEmail]=useState('')
 const [password,setPassword]=useState('')
 const [busy,setBusy]=useState('')
 const [error,setError]=useState('')
 const [message,setMessage]=useState('')

 const load=useCallback(async()=>{
  try{
   const result=await get<{data:MailAccount|null}>('/api/mail/account')
   const next=result.data&&typeof result.data.email==='string'?result.data:null
   setAccount(next);setEditing(!next)
   if(next){setProvider(next.provider);setEmail(next.email)}
  }catch(e){setError((e as Error).message)}
  finally{setLoaded(true)}
 },[])
 useEffect(()=>{void load()},[load])

 async function testConnection(){
  if(busy)return
  setBusy('test');setError('');setMessage('')
  try{
   await post('/api/mail/test',{provider,email:email.trim(),...(password.trim()?{password}: {})})
   setMessage(en?'Connection test succeeded. IMAP and SMTP are both working.':'연결 테스트 성공: 받는 메일(IMAP)과 보내는 메일(SMTP) 모두 정상입니다.')
  }catch(e){setError((e as Error).message)}
  finally{setBusy('')}
 }
 async function save(){
  if(busy)return
  setBusy('save');setError('');setMessage('')
  try{
   const result=await post<{data:MailAccount}>('/api/mail/account',{provider,email:email.trim(),password})
   setAccount(result.data);setPassword('');setEditing(false)
   setMessage(en?'Email connected.':'이메일이 연결되었습니다.')
  }catch(e){setError((e as Error).message)}
  finally{setBusy('')}
 }
 async function disconnect(){
  if(busy)return
  if(!confirm(en?'Disconnect this email account?':'이 이메일 연결을 해제할까요?'))return
  setBusy('disconnect');setError('');setMessage('')
  try{
   await del('/api/mail/account')
   setAccount(null);setEditing(true);setPassword('')
   setMessage(en?'Email disconnected.':'이메일 연결을 해제했습니다.')
  }catch(e){setError((e as Error).message)}
  finally{setBusy('')}
 }
 async function testSaved(){
  if(busy||!account)return
  setBusy('test');setError('');setMessage('')
  try{
   await post('/api/mail/test',{provider:account.provider,email:account.email})
   setMessage(en?'Connection test succeeded. IMAP and SMTP are both working.':'연결 테스트 성공: 받는 메일(IMAP)과 보내는 메일(SMTP) 모두 정상입니다.')
  }catch(e){setError((e as Error).message)}
  finally{setBusy('')}
 }

 const savedMatches=Boolean(account&&account.provider===provider&&account.email===email.trim())
 const canTest=Boolean(provider&&email.trim())&&(Boolean(password.trim())||savedMatches)

 return <Panel className="min-w-0 p-5" data-mail-settings>
  <Subheading title={en?'Email (IMAP/SMTP)':'이메일 연결 (IMAP/SMTP)'} extra={<Mail size={19} className="text-muted"/>}/>
  <p className="text-ui-tiny leading-5 text-muted">
   {en?'Connect Gmail, Naver Mail or Outlook with an app password. The app password is encrypted in the local vault and is never shown again. The AI can search/read mail and prepare drafts; sending requires your approval.'
    :'Gmail·네이버 메일·Outlook을 앱 비밀번호로 연결합니다. 앱 비밀번호는 로컬 금고에 암호화되어 저장되며 다시 표시되지 않습니다. AI는 메일 검색·읽기와 초안 작성을 할 수 있고, 실제 발송은 승인을 받아야 합니다.'}
  </p>
  {error&&<div role="alert" className="mt-3 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-ui-tiny text-rose-700">{error}</div>}
  {message&&<div role="status" className="mt-3 flex items-center gap-2 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-ui-tiny text-emerald-800"><Check size={14}/>{message}</div>}

  {account&&!editing&&<div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-divider-soft bg-surface-soft px-3 py-2">
   <div className="min-w-0">
    <strong className="block truncate text-ui-sm text-ink">{account.providerLabel||account.provider} · {account.email}</strong>
    <small className="text-ui-micro text-emerald-700">{en?'Connected':'연결됨'}</small>
   </div>
   <div className="flex flex-wrap gap-1">
    <Button type="button" variant="secondary" size="sm" disabled={Boolean(busy)} onClick={()=>void testSaved()}><RefreshCw size={13}/> {busy==='test'?(en?'Testing…':'테스트 중…'):(en?'Test connection':'연결 테스트')}</Button>
    <Button type="button" variant="ghost" size="sm" disabled={Boolean(busy)} onClick={()=>{setEditing(true);setPassword('');setMessage('');setError('')}}>{en?'Change':'변경'}</Button>
    <Button type="button" variant="ghost" size="sm" disabled={Boolean(busy)} onClick={()=>void disconnect()}><Trash2 size={13}/> {en?'Disconnect':'연결 해제'}</Button>
   </div>
  </div>}

  {editing&&<form className="mt-3 space-y-3 rounded-xl border border-divider-soft p-3" onSubmit={event=>{event.preventDefault();void save()}}>
   <div className="grid gap-3 sm:grid-cols-2">
    <FormField label={en?'Provider':'메일 서비스'}>
     <SelectInput value={provider} onChange={event=>setProvider(event.target.value)} disabled={Boolean(busy)}>
      {PROVIDERS.map(item=><option key={item.id} value={item.id}>{item.label}</option>)}
     </SelectInput>
    </FormField>
    <FormField label={en?'Email address':'이메일 주소'}>
     <TextInput type="email" value={email} onChange={event=>setEmail(event.target.value)} placeholder="name@example.com" autoComplete="username" disabled={Boolean(busy)}/>
    </FormField>
   </div>
   <FormField label={en?'App password':'앱 비밀번호'} hint={en?'Use an app password, not your normal account password: Google Account → Security → 2-Step Verification → App passwords · Naver Mail → Settings → POP3/IMAP/SMTP → App password · Microsoft Account → Security → App passwords.'
    :'일반 비밀번호가 아닌 앱 비밀번호를 입력하세요. Gmail: Google 계정 → 보안 → 2단계 인증 → 앱 비밀번호 · 네이버 메일: 환경설정 → POP3/IMAP/SMTP 설정 및 사용 → 앱 비밀번호 · Outlook: Microsoft 계정 → 보안 → 앱 비밀번호'}>
    <TextInput type="password" value={password} onChange={event=>setPassword(event.target.value)} autoComplete="new-password" disabled={Boolean(busy)} placeholder={account?'••••••••••••••••':'앱 비밀번호'}/>
   </FormField>
   <div className="flex flex-wrap gap-2">
    <Button type="button" variant="secondary" disabled={Boolean(busy)||!canTest} onClick={()=>void testConnection()}><PlugZap size={14}/> {busy==='test'?(en?'Testing…':'테스트 중…'):(en?'Test connection':'연결 테스트')}</Button>
    <Button type="submit" variant="primary" disabled={Boolean(busy)||!provider||!email.trim()||(!password.trim()&&!account)}>{busy==='save'?(en?'Saving…':'저장 중…'):(en?'Save connection':'연결 저장')}</Button>
    {account&&<Button type="button" variant="ghost" disabled={Boolean(busy)} onClick={()=>{setEditing(false);setPassword('');setError('');setMessage('');setProvider(account.provider);setEmail(account.email)}}>{en?'Cancel':'취소'}</Button>}
   </div>
  </form>}
  {!loaded&&<p role="status" className="mt-2 text-ui-tiny text-muted">{en?'Checking email connection…':'이메일 연결 상태를 확인하는 중…'}</p>}
 </Panel>
}
