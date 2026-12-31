from playwright.sync_api import sync_playwright
from pathlib import Path
import json,os
with sync_playwright() as pw:
 b=pw.chromium.launch(executable_path=os.getenv('CHROMIUM') or None,args=['--no-sandbox'])
 url=Path(__file__).with_name('Dominion.html').resolve().as_uri()
 for w,h in [(1280,820),(360,780)]:
  c=b.new_context(viewport={'width':w,'height':h})
  p=c.new_page();p.set_default_timeout(3500)
  errors=[];requests=[]
  p.on('pageerror',lambda e:errors.append(str(e)))
  def respond(route):
   requests.append(route.request.post_data_json)
   route.fulfill(json={'choices':[{'message':{'content':'mock'}}],'usage':{'total_tokens':123}})
  p.route('**/chat/completions',respond)
  p.goto(url)
  def click(i):p.locator('#'+i).click()
  def say(q):
   p.fill('#msg',q);click('send');p.wait_for_selector('#send:enabled')
  assert p.evaluate('document.documentElement.scrollWidth<=innerWidth')
  say('안녕')
  assert p.locator('.row span').count()==1
  click('hello');click('send')
  assert p.locator('.row span').count()==10 and not requests
  assert p.evaluate('document.documentElement.scrollWidth<=innerWidth')
  click('notes');p.fill('#content','그룹비공개');p.select_option('#doc',index=2);p.fill('#content','스킬');click('write')
  p.reload();p.select_option('#room','1');click('notes');assert not p.input_value('#content');click('close')
  click('connect');p.fill('#model','mock');p.fill('#secret','FAKE_KEY');click('apply')
  say('개인 질문')
  assert '그룹비공개' not in str(requests)
  p.select_option('#room','0');p.select_option('#count','9');say('안녕, 오늘 안건은?')
  assert len(requests)==10 and all(len(r['messages'])<=8 and '스킬' in str(r) and r['max_tokens']==384 for r in requests[1:])
  click('backup')
  with p.expect_download() as dl:click('export')
  raw=dl.value.path().read_bytes()
  assert b'FAKE_KEY' not in raw and len(json.loads(raw)['rooms'])==10
  p2=b.new_context().new_page();p2.goto(url);p2.on('dialog',lambda d:d.accept());p2.click('#backup')
  p2.set_input_files('#import',dict(name='save.json',mimeType='application/json',buffer=raw))
  p2.wait_for_selector('#panel',state='hidden');p2.click('#notes');assert p2.input_value('#content')=='그룹비공개'
  click('close');p.unroute('**/chat/completions');p.route('**/chat/completions',lambda r:r.fulfill(status=429))
  say('실패 테스트');assert p.input_value('#msg')=='실패 테스트' and '429' in p.inner_text('#status')
  assert not errors,errors
  print(w,'PASS greetings, isolated docs, capped group, backup to clean context, 429 recovery')
 b.close()
