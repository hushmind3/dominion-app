import {useState} from 'react'
import {Plus,Server,ChevronDown,ChevronUp} from 'lucide-react'
import {Notice,useRemote} from '../../components/UI'
import {useLocale} from '../../i18n'
import {McpPluginSettings} from './McpPluginSettings'
import type {Connection} from './catalog/usePluginDirectory'

export function AccountMcpConnections({onMarket}:{onMarket:()=>void}){
  const en=useLocale()==='en'
  const servers=useRemote<Connection[]>('/api/mcp',[])
  const [selected,setSelected]=useState<string|null>(null)
  const active=servers.value.find(server=>server.id===selected)
  const refresh=()=>{void servers.reload()}
  return <section className="grid gap-3" aria-label={en?'More services':'추가 서비스'}>
    <div>
      <h3 className="m-0 text-ui-subtitle font-bold">{en?'More services':'추가 서비스'}</h3>
      <p className="mt-1 text-ui-xs text-muted">
        {en?'Add an MCP server, or browse available plugins. Setup and authorization may be required.'
          :'MCP 서버를 직접 추가하거나 플러그인을 찾아보세요. 별도 설정과 인증이 필요할 수 있습니다.'}
      </p>
    </div>
    <Notice message={servers.error}/>
    <div className="grid grid-cols-1 gap-2 md:grid-cols-2">
      {servers.value.filter(server=>server.id).map(server=>
        <button type="button" key={server.id} aria-expanded={selected===server.id}
          onClick={()=>setSelected(selected===server.id?null:server.id!)}
          className="flex w-full items-center gap-3 rounded-xl border border-divider bg-white p-4 text-left hover:bg-surface-soft">
          <Server size={19} aria-hidden="true"/>
          <span className="min-w-0 flex-1"><strong className="block">{server.name}</strong>
            <span className="text-ui-xs text-muted">
              {server.enabled?(en?'Enabled · not yet verified':'활성화 · 연결 미확인')
                :(en?'Disabled':'비활성화')}
            </span>
          </span>
          {selected===server.id?<ChevronUp size={16}/>:<ChevronDown size={16}/>}
        </button>)}
      <button type="button" aria-expanded={selected==='new'}
        onClick={()=>setSelected(selected==='new'?null:'new')}
        className="flex w-full items-center gap-3 rounded-xl border border-divider bg-white p-4 text-left hover:bg-surface-soft">
        <Plus size={19} aria-hidden="true"/>
        <span className="min-w-0 flex-1"><strong className="block">{en?'Add an MCP server':'MCP 서버 직접 추가'}</strong>
          <span className="text-ui-xs text-muted">{en?'HTTP URL or local command':'HTTP 주소 또는 로컬 실행 명령'}</span>
        </span>
        {selected==='new'?<ChevronUp size={16}/>:<ChevronDown size={16}/>}
      </button>
    </div>
    {selected==='new'&&<div className="rounded-xl border border-divider bg-white p-4">
      <McpPluginSettings connection={{name:'',transport:'http',enabled:false}} onChanged={refresh}/>
    </div>}
    {active&&<div className="rounded-xl border border-divider bg-white p-4">
      <McpPluginSettings key={active.id} connection={active} onChanged={refresh} onRemoved={()=>setSelected(null)}/>
    </div>}
    <button type="button" onClick={onMarket} className="text-left text-ui-xs text-brand underline">
      {en?'Explore the MCP market (separate setup required)':'MCP 마켓에서 더 찾아보기 (별도 설치·인증 필요)'}
    </button>
  </section>
}
