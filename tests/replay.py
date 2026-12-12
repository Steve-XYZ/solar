"""Visual replay of the bundled view only. No Android bridge or access to SQLite."""
from pathlib import Path
from math import sin
from playwright.sync_api import sync_playwright

root=Path(__file__).resolve().parents[1]
assets=root/'src/SolarBmsMonitor.App/Resources/Raw'
out=root/'docs/qa/solar3'
out.mkdir(exist_ok=True)
html=(assets/'index.html').read_text().replace('/*css*/',(assets/'solar.css').read_text()).replace('/*js*/',(assets/'solar.js').read_text())
with sync_playwright() as pw:
 b=pw.chromium.launch(executable_path='/usr/bin/chromium',args=['--no-sandbox'])
 p=b.new_page(viewport={'width':390,'height':844})
 errors=[]
 p.on('pageerror',lambda e:errors.append(str(e)))
 p.clock.set_fixed_time('2026-12-12T17:00:00Z')
 p.set_content(html)
 p.evaluate('live({Reserve:10,RawDays:2})')
 p.screenshot(path=out/'offline.png')
 now=p.evaluate('Date.now()')
 data=[]
 for i in range(480):
  t=now-(480-i)*180000
  if 105<i<140:continue
  w=round(660*sin(i/51)+85*sin(i/4)+30*sin(i*2.1))
  data.append(dict(A=t,B=t+179000,T=t,P=w,L=w-56,H=w+60,Soc=68-19*sin(i/64),C=180000,N=180,I=max(0,w/20),O=max(0,-w/20),**{'X'+str(j):3.31+.01*sin(i*.05+j*.1) for j in range(8)}))
 v=dict(IsConnected=True,Reserve=10,RawDays=2,name='PC-2430',StatusMessage='Canal PaceEX verificado',rssi=-63,WriteMs=4,metrics=dict(mtu=247,p50=121,p95=181,p99=201,hz=.98,success=421,failed=1,crc=0,parse=0,timeouts=1,retries=1,seconds=332),forecast=dict(Usable=5.22,Hours=8.4,Low=7.5,High=9.3,Confidence='Media'),s=dict(DeviceId='PREVIEW',StateOfChargePercent=78,StateOfHealthPercent=99,ChargeState=2,PowerWatts=-621,CurrentAmps=-23.37,PackVoltageVolts=26.57,CellDeltaMillivolts=9,CellVoltages=[3.32,3.319,3.323,3.316,3.325,3.319,3.321,3.322],Sensors=[26.2,None,27,26.8,31.5,25.1],TemperaturesCelsius=[26.2,27,26.8,31.5,25.1],CycleCount=127,Packs=1,DesignedCapacityAh=300,RemainingCapacityAh=234))
 p.evaluate('v=>{for(let i=0;i<90;i++){v.s.CellsAt=v.s.Timestamp=new Date(Date.now()-(89-i)*1000).toISOString();v.s.PowerWatts=-621+90*Math.sin((i-89)*.25)+Math.sin((i-89)*.8)*52;live(v)}}',v)
 p.evaluate('historyData',{ 'series':data,'range':24,'elapsed':22,'size':10485760,'total':821254,'input':835210,'hours':[[now-i*3600000,130+100*sin(i/4),150+120*sin(i/3),3500000] for i in range(2100)]})
 p.emulate_media(reduced_motion='reduce')
 for dark in [False,True]:
  p.evaluate('d=>{document.body.classList.toggle("night",d)}',dark)
  for i,name in enumerate(['resumen','energia','celdas','sistema']):
   p.locator('nav button').nth(i).click()
   p.wait_for_timeout(200)
   p.screenshot(path=out/(name+('-dark' if dark else '')+'.png'))
   assert p.evaluate('document.body.scrollWidth<=innerWidth')
   p.evaluate('window.scrollTo(0,document.body.scrollHeight)')
   if i==1:
    p.locator('#load').fill('1000')
    assert '5,2' in p.locator('#result').text_content()
    p.evaluate('zoom(2);move(-1)')
    assert p.evaluate('hi-lo===43200000')
    p.locator('#chart').click()
    assert 'W' in p.locator('#tooltip').text_content()
 p.evaluate("tab(0)")
 for w,mode,label in [(300,1,"Cargando"),(0,3,"En reposo"),(-500,2,"Descarga")]:
  v['s'].update(ChargeState=mode,PowerWatts=w,CurrentAmps=w/26.57,Timestamp='2026-12-12T17:00:00Z',CellsAt='2026-12-12T17:00:00Z')
  p.evaluate("live",v)
  assert label in p.locator("#flow").text_content()
 v["s"].update(CellVoltages=[3.26]+[3.32]*7,CellDeltaMillivolts=60,TemperaturesCelsius=[48.2],Sensors=[48.2,None,None,None,None,None])
 p.evaluate("live",v)
 assert "45 °C" in p.locator("#risk").text_content() and "30 mV" in p.locator("#risk").text_content()
 v["s"].update(CellVoltages=[],CellDeltaMillivolts=None,TemperaturesCelsius=[],Sensors=[],CellsAt=None)
 p.evaluate("live",v)
 assert "Sin lectura" in p.locator("#cellAge").text_content()
 v["IsConnected"]=False
 p.evaluate("live",v)
 assert p.locator("#duration").text_content()=="—"
 p.set_viewport_size({"width":320,"height":640})
 p.evaluate("document.documentElement.style.fontSize='20px'")
 for i in range(4):
  p.evaluate("tab",i)
  assert p.evaluate("document.body.scrollWidth<=innerWidth"),i
 assert not errors,errors
 b.close()
