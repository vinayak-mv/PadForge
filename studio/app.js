'use strict'
const $ = id => document.getElementById(id)
const pad=$('pad'), phone=window.Phone
const lime='#c5fb69', coral='#ff805f', ice='#88cbff'
const icons={
  Logo:'M10 2h4v5l-2 2-2-2zM22 10v4h-5l-2-2 2-2zM14 22h-4v-5l2-2 2 2zM2 14v-4h5l2 2-2 2z',
  Tune:'M3 6h6m4 0h8M3 12h11m4 0h3M3 18h3m4 0h11M9 4h4v4H9zM14 10h4v4h-4zM6 16h4v4H6z',
  Monitor:'M3 4h18v13H3zM8 21h8m-4-4v4',
  Wifi:'M2 8q10-9 20 0M5 12q7-6 14 0M8 16q4-3 8 0M12 20h.1',
  Search:'M16 10a6 6 0 1 1-12 0 6 6 0 0 1 12 0zm-1.75 4.25L20 20',
  Scan:'M8 3H3v5m13-5h5v5M3 16v5h5m13-5v5h-5M7 7h3v3H7zm7 0h3v3h-3zM7 14h3v3H7zm7 0h3v3h-3z',
  WindowMin:'M5 12h14',
  WindowMax:'M5 5h14v14H5z',
  WindowRestore:'M8 8V4h12v12h-4M4 8h12v12H4z',
  WindowClose:'M6 6l12 12M18 6 6 18',
  Export:'M4 14v6h16v-6M12 15V3m-5 5 5-5 5 5',
  Import:'M4 14v6h16v-6M12 3v12m-5-5 5 5 5-5',
  Back:'M15 5l-7 7 7 7',
  Gamepad:'M7 5h10q3 0 4 6l1 6q-1 5-6-1H8q-5 6-6 1l1-6q1-6 4-6M6 11h4M8 9v4m7-2h.1m2-2h.1',
  Keyboard:'M2 5h20v14H2zM5 9h1m3 0h1m3 0h1m3 0h1M5 12h1m3 0h1m3 0h1m3 0h1m-9 3h6',
  Clear:'M6 6l12 12M6 18 18 6',
  Shield:'M12 2 3 6v5q0 7 9 11 9-4 9-11V6z',
  Bolt:'M13 2 4 14h7l-1 8 10-13h-8z',
  Arrow:'M12 20V4M5 11l7-7 7 7',
  None:'',
  Steering:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 11q10-4 20 0M3 13q7 0 8 9m10-9q-7 0-8 9M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0M12 2v3',
  Paddle:'M6 5l10-2 2 4-4 14H9L6 5M10 8h4m-3 4h2',
  Throttle:'M8 2h8l2 20H6L8 2m3 4-1 12m3-12 1 12',
  Brake:'M3 5h18v14H3zM7 9l-1 6m6-6-1 6m6-6-1 6',
  Power:'M12 2v9M7 5a9 9 0 1 0 10 0',
  Plus:'M4 12h16M12 4v16',Minus:'M4 12h16',
  Camera:'M3 7h5l2-3h4l2 3h5v13H3zM16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0'
}
const kinds=['Button','Toggle','Pedal','Slider','Wheel','Stick','D-pad','Touchpad']
const directionFields=['up','down','left','right']
const directions=['Up','Down','Left','Right']
const extras={gyroDead:2,gyroCurve:1,gyroSmooth:25,rumble:true,paddles:false,paddleLeft:'LB',paddleRight:'RB'}
function control(kind,label,bind,x,y,w,h,icon='None',color=lime,secondary='LY'){
  return {kind,label,bind,x,y,w,h,icon,color,secondary}
}
const defaults=[
  ['Racing',[
    control('Button','Downshift','LB',3,5,24,19,'Minus'),
    control('Button','Upshift','RB',73,5,24,19,'Plus'),
    control('Pedal','Brake','LT',3,29,19,65,'Brake',coral),
    control('Wheel','Steering','LX',29,8,42,64,'Steering'),
    control('Toggle','Ignition','Key I',39,78,22,17,'Power'),
    control('Pedal','Throttle','RT',78,29,19,65,'Throttle'),
    control('Button','Cam','Key C',24,78,13,17,'Camera',ice),
    control('Button','Drift','A',63,78,13,17,'Paddle',ice)
  ]],
  ['Gamepad',[
    control('Stick','MOVE','LX',5,29,27,58),
    control('Stick','LOOK','RX',41,48,21,45,'None',ice,'RY'),
    ...['LB','LT','RT','RB'].map((v,i)=>control('Button',v,v,[4,24,59,79][i],5,17,16)),
    ...['A','B','X','Y'].map((v,i)=>control('Button',v,v,[79,89,69,79][i],[70,49,49,28][i],9,19,'None',[lime,coral,ice,'#ffcc66'][i])),
    control('Button','START','Start',44,29,12,12)
  ]],
  ['Hybrid keys',[
    ...['Guard','Tool','Attack','Place'].map((v,i)=>control('Button',v,['LB','LT','RB','RT'][i],2+i*24.3,4,23,15,['Shield','Paddle','Bolt','Camera'][i],i>1?coral:lime)),
    control('Stick','Move','LX',2,40,15,33),
    control('Stick','Look','RX',83,40,15,33,'None',ice,'RY'),
    ...['↑','←','↓','→'].map((v,i)=>control('Button',v,['Up','Left','Down','Right'][i],[23,18,23,28][i],[33,49,65,49][i],5,16)),
    ...['Esc','Key E','Tab','Space','Key T'].map((k,i)=>control('Button',['ESC','E','TAB','Jump','Chat'][i],k,[35,45,55,35,50][i],i<3?41:61,i<3?9:14,18,['Clear','Paddle','Keyboard','Arrow','Gamepad'][i])),
    ...['Y','X','A','B'].map((v,i)=>control('Button',v,v,[71,65,71,77][i],[33,51,69,51][i],6,16,'None',i===3?coral:lime))
  ]],
  ['Desktop',[
    control('Touchpad','Cursor','Mouse X',6,15,32,69,'None',lime,'Mouse Y'),
    control('Button','LEFT','Click',45,15,23,43),
    control('Button','RIGHT','Right click',71,15,23,43,'None',ice),
    control('Button','SPACE','Space',45,63,49,21)
  ]]
].map(([name,controls])=>({version:1,orientation:'landscape',name,controls,range:90,delay:5,invert:false,haptic:true,background:'#000000'}))
const clone=obj=>JSON.parse(JSON.stringify(obj))
let layouts=clone(defaults)
try {layouts=JSON.parse(localStorage.getItem('padforge.v1'))||layouts} catch {}
for(const l of layouts)normalizeLayout(l)
function normalizeLayout(l){
  l.orientation=l.orientation==='portrait'?'portrait':'landscape'
  for(const [key,value] of Object.entries(extras))l[key]??=value
  return l
}
let index=0, selected=0, editing=!phone&&!location.search.includes('mobile'), live=false, center=0, dirty=true
let dim,black,previous='',lastSent=0
const held=new Map()
const layout=()=>layouts[index], controls=()=>layout().controls
let lastGyro=0, gyroTime=0
const paddleUntil=[0,0]
function persist(){
  localStorage.setItem('padforge.v1',JSON.stringify(layouts,(k,v)=>k==='value'?undefined:v))
}
function options(id,values){
  $(id).replaceChildren(...values.map(v=>new Option(v,v)))
}
options('kind',kinds)
options('icon',Object.keys(icons))
for(const key of ['bind','secondary','extra','paddleLeft','paddleRight',...directionFields]){
  options(key,['',...Engine.targets])
  $(key).options[0].textContent='Unassigned'
}
function wake(){
  clearTimeout(dim);clearTimeout(black)
  document.body.classList.remove('dim','black')
}
function reset(){
  held.clear()
  paddleUntil.fill(0)
  lastGyro=0;gyroTime=0
  wake()
  for(const c of controls()) delete c.value
  dirty=true
}
function place(el,c){
  Object.assign(el.style,{left:c.x+'%',top:c.y+'%',width:c.w+'%',height:c.h+'%'})
}
const fields=['kind','label','icon','bind','secondary','w','h','color']
function choose(i){
  selected=i
  const c=controls()[i]
  $('fields').hidden=!c||!editing
  Array.from(pad.children).forEach((el,j)=>el.classList.toggle('chosen',editing&&i===j))
  if(!c)return
  $('selectedControl').textContent=c.label||c.kind
  for(const b of $('iconGrid').children)b.setAttribute('aria-pressed',String(b.title===c.icon))
  $('yField').hidden=!['Stick','Touchpad'].includes(c.kind)
  $('bindingField').hidden=c.kind==='D-pad'
  $('extraField').hidden=c.kind==='D-pad'
  $('extra').value=c.extra?.[0]||''
  for(const [i,id] of directionFields.entries()){
    $(id).parentElement.hidden=c.kind!=='D-pad'
    $(id).value=c.directions?.[i]||directions[i]
  }
  $('deadField').hidden=$('curveField').hidden=!['Stick','Pedal','Slider'].includes(c.kind)
  $('dead').value=c.dead??0
  $('curve').value=c.curve??1
  for(const key of fields) $(key).value=c[key]
  $('color').value=accent(c)
}
function accent(c){
  const token=({[lime]:'--primary',[coral]:'--warm',[ice]:'--secondary'})[c.color]
  return token?getComputedStyle(document.documentElement).getPropertyValue(token).trim():c.color
}
function render(){
  reset()
  options('preset',layouts.map(l=>l.name))
  $('preset').selectedIndex=index
  shell()
  $('edit').classList.toggle('active',editing)
  $('test').classList.toggle('active',!editing&&!live)
  $('connect').textContent=live?'Stop':host?'Play':'Pair'
  $('mode').textContent=live?'Connecting…':editing?'Editing':'Simulation'
  $('center').hidden=editing||!phone||!controls().some(c=>c.kind==='Wheel')
  pad.replaceChildren()
  pad.classList.toggle('edit',editing)
  pad.classList.toggle('portrait-layout',layout().orientation==='portrait')
  pad.style.backgroundColor=theme==='oled'||layout().background==='#000000'?'':layout().background
  controls().forEach((c,i)=>{
    const el=document.createElement('section')
    el.className=c.kind
    if(editing){
      el.tabIndex=0
      el.setAttribute('aria-label','Edit '+c.label)
      el.onfocus=()=>choose(i)
    }
    el.style.setProperty('--c',accent(c))
    el.classList.toggle('compact',c.h<21)
    el.classList.toggle('keycap',c.kind==='Button'&&c.w<=14&&!['A','B','X','Y'].includes(c.label))
    el.classList.toggle('face',c.label===c.bind&&['A','B','X','Y'].includes(c.bind))
    if(c.icon!=='None')el.append(glyph(c.icon))
    const label=document.createElement('span'), binding=document.createElement('b')
    label.textContent=c.label
    binding.textContent=c.kind==='D-pad'?'↑  ←  ↓  →':(['Stick','Touchpad'].includes(c.kind)?c.bind+' / '+c.secondary:[c.bind,...(c.extra||[])].join(' + '))
    binding.hidden=c.label.toLowerCase()===c.bind.toLowerCase()||c.w<=14
    if(!binding.textContent)binding.textContent='Unassigned'
    el.append(label,binding,document.createElement('em'))
    place(el,c)
    pad.append(el)
    el.onpointerdown=e=>{
      if([...held.values()].some(t=>t.c===c))return
      el.setPointerCapture(e.pointerId)
      held.set(e.pointerId,{c,x:e.clientX,y:e.clientY,startX:c.x,startY:c.y,lastX:e.clientX,lastY:e.clientY})
      if(editing)return choose(i)
      wake()
      phone?.mutePaddles?.()
      if(layout().haptic)phone?.tap()
      if(c.kind==='Toggle')c.value=c.value?null:[1]
      el.onpointermove(e)
      if(layout().delay){
        dim=setTimeout(()=>document.body.classList.add('dim'),1000)
        black=setTimeout(()=>document.body.classList.add('black'),layout().delay*1000)
      }
      flush()
    }
    el.onpointermove=e=>{
      const t=held.get(e.pointerId)
      if(!t||t.c!==c)return
      if(editing){
        c.x=Engine.clamp(t.startX+100*(e.clientX-t.x)/pad.clientWidth,0,100-c.w)
        c.y=Engine.clamp(t.startY+100*(e.clientY-t.y)/pad.clientHeight,0,100-c.h)
        return place(el,c)
      }
      const r=el.getBoundingClientRect()
      if(c.kind==='Touchpad'){
        const [dx,dy]=c.value||[0,0]
        c.value=[Engine.clamp(dx+(e.clientX-t.lastX)/8),Engine.clamp(dy-(e.clientY-t.lastY)/8)]
        t.lastX=e.clientX
        t.lastY=e.clientY
      }else if(c.kind!=='Toggle'){
        const values=Engine.sample(c.kind,(e.clientX-r.x)/r.width,(e.clientY-r.y)/r.height)
        c.value=values.map(v=>Engine.shape(v,(c.dead||0)/100,c.curve||1))
      }
      dirty=true
    }
    el.onlostpointercapture=e=>{
      if(!held.delete(e.pointerId))return
      if(editing)return persist()
      if(c.kind==='Touchpad'&&c.value)flush()
      if(c.kind!=='Toggle')delete c.value
      if(!held.size)wake()
      dirty=true
      flush()
    }
  })
  choose(selected)
}
function flush(){
  const now=performance.now()
  if(!dirty&&(!live||now-lastSent<24))return
  const pulses=paddleUntil.flatMap((until,side)=>until>now?[{bind:side?layout().paddleRight:layout().paddleLeft,value:[1]}]:[])
  const out=Engine.merge([...controls(),...pulses])
  if(live){
    phone.send(Engine.encode(out))
    lastSent=now
  }
  if(!dirty)return
  dirty=false
  const text=Object.entries(out).map(([k,v])=>k+' '+Math.round(v*100)+'%').join('   ')||'Neutral'
  if(text!==previous){$('monitor').textContent=text;previous=text}
  controls().forEach((c,i)=>{
    const el=pad.children[i],bar=el.lastChild,v=c.value?.[0]||0
    el.classList.toggle('down',!!v)
    if(c.kind==='Stick')bar.style.transform='translate('+v*44+'%,'+(-44*(c.value?.[1]||0))+'%)'
    else if(c.kind==='Wheel'){
      const svg=el.querySelector('svg')
      if(svg)svg.style.transform='rotate('+v*layout().range+'deg)'
    }else if(c.kind==='Slider')Object.assign(bar.style,{width:v*100+'%',height:'100%'})
    else bar.style.height=v*100+'%'
  })
  for(const c of controls())if(c.kind==='Touchpad'&&c.value){
    delete c.value
    dirty=true
  }
}
window.frameTap=side=>{
  if(home||editing||!layout().paddles||$('options').open||side<0||side>1)return
  paddleUntil[side]=performance.now()+90
  dirty=true
}
function tick(){
  if(!home&&!editing&&phone&&!document.hidden){
    const wheels=controls().filter(c=>c.kind==='Wheel'&&![...held.values()].some(t=>t.c===c))
    if(wheels.length){
      const angle=Number(phone.tilt())
      if(Number.isFinite(angle)){
        if(!Number.isFinite(center))center=angle
        const target=Engine.steering(angle,center,layout().range,layout().gyroDead,layout().gyroCurve)*(layout().invert?-1:1)
        const now=performance.now()
        const retain=(layout().gyroSmooth/100)**((now-gyroTime)/16.67)
        const value=target===0?0:target+(lastGyro-target)*retain
        lastGyro=value;gyroTime=now
        for(const wheel of wheels)if(wheel.value?.[0]!==value){wheel.value=[value];dirty=true}
      }
    }
  }
  for(const side of [0,1])if(paddleUntil[side]&&performance.now()>=paddleUntil[side]){
    paddleUntil[side]=0
    dirty=true
  }
  flush()
  requestAnimationFrame(tick)
}
window.disarm=()=>{
  if(checking)forget()
  if(live)phone.send('00'.repeat(23))
  live=false
  render()
}
document.addEventListener('visibilitychange',()=>{if(document.hidden)window.disarm()})
window.addEventListener('blur',()=>{if(live)window.disarm();else reset()})
window.addEventListener('orientationchange',()=>{
  if(phone&&!home){
    reset()
    center=NaN
  }
})
$('center').onclick=()=>{center=Number(phone.tilt())}
$('test').onclick=()=>{editing=false;window.disarm()}
$('edit').onclick=()=>{view='keymaps';home=false;editing=true;window.disarm()}
$('preset').onchange=e=>{
  const next=e.target.selectedIndex
  window.disarm()
  index=next;selected=0;render()
}
$('live').onclick=()=>{
  const ip=$('host').value.trim(),key=$('secret').value.trim()
  if(!/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)||ip.split('.').some(v=>Number(v)>255)||!/^[a-f0-9]{32}$/i.test(key)){
    $('help').textContent='Check the IPv4 address and 32-digit hexadecimal key.'
    return
  }
  $('pair').close()
  checkHost(ip,key)
}
function controlSlots(c){
  const slot=(id,value,assign)=>({owner:c,id,value,assign,label:c.label})
  if(c.kind==='D-pad'){
    c.directions??=[...directions]
    return directionFields.map((id,i)=>slot(id,c.directions[i],value=>{c.directions[i]=value}))
  }
  const slots=[
    slot('bind',c.bind,value=>{c.bind=value}),
    slot('extra',c.extra?.[0]||'',value=>{c.extra=value?[value]:[]})
  ]
  if(c.kind==='Stick'||c.kind==='Touchpad')slots.push(slot('secondary',c.secondary,value=>{c.secondary=value}))
  return slots
}
function paddleSlots(){
  const map=layout()
  return ['paddleLeft','paddleRight'].map((id,i)=>({
    owner:map,id,value:map[id],assign:value=>{map[id]=value},label:i?'Right frame tap':'Left frame tap'
  }))
}
function activeSlots(){
  return [...controls().flatMap(controlSlots),...(layout().paddles?paddleSlots():[])]
}
function bindingConflict(message,accept,restore){
  const dialog=$('bindingConflict')
  $('bindingMessage').textContent=message
  dialog.returnValue='cancel'
  dialog.onclose=()=>{if(dialog.returnValue==='cancel')restore()}
  $('replaceBinding').onclick=()=>{
    dialog.close('replace')
    accept()
  }
  dialog.showModal()
}
function chooseBinding(slot,value,restore){
  const clashes=value?activeSlots().filter(other=>other.value===value&&(other.owner!==slot.owner||other.id!==slot.id)):[]
  const apply=()=>{
    for(const clash of clashes)clash.assign('')
    slot.assign(value)
    persist()
    render()
    if($('options').open)for(const field of ['paddleLeft','paddleRight'])$(field).value=layout()[field]
  }
  if(clashes.length){
    bindingConflict(value+' is assigned to '+[...new Set(clashes.map(clash=>clash.label))].join(', ')+'. Replace it here and clear the previous assignment?',apply,restore)
  }else apply()
}
for(const key of ['bind','secondary','extra',...directionFields])$(key).onchange=()=>{
  const slot=controlSlots(controls()[selected]).find(item=>item.id===key)
  if(slot)chooseBinding(slot,$(key).value,()=>choose(selected))
}
for(const key of fields.filter(key=>!['bind','secondary'].includes(key)))$(key).onchange=()=>{
  const c=controls()[selected]
  if(key==='kind'&&c.kind!==$(key).value){
    if($(key).value==='D-pad')c.directions=['','','','']
    if(c.kind==='D-pad'){c.bind='';c.extra=[]}
    if(!['Stick','Touchpad'].includes(c.kind))c.secondary=''
  }
  c[key]=['w','h'].includes(key)?Number($(key).value):$(key).value
  c.x=Math.min(c.x,100-c.w);c.y=Math.min(c.y,100-c.h)
  persist();render()
}
for(const id of ['dead','curve'])$(id).onchange=()=>{
  const field=$(id)
  controls()[selected][id]=Engine.clamp(field.valueAsNumber||Number(field.min),Number(field.min),Number(field.max))
  persist()
}
function add(c){
  if(controls().length>=64)return
  selected=controls().push(c)-1;persist();render()
}
$('add').onclick=()=>add(control('Button','New','',40,8,20,18,'None',lime,''))
$('copy').onclick=()=>{
  const c=clone(controls()[selected])
  c.bind='';c.secondary='';c.extra=[]
  if(c.kind==='D-pad')c.directions=['','','','']
  c.x=c.x+5<=100-c.w?c.x+5:0
  c.y=c.y+6<=100-c.h?c.y+6:0
  add(c)
}
$('remove').onclick=()=>{controls().splice(selected,1);selected=0;persist();render()}
const settings=[...Object.keys(extras),'orientation','name','range','delay','invert','haptic','background']
$('settings').onclick=()=>{
  window.disarm()
  for(const k of settings)$(k)[$(k).type==='checkbox'?'checked':'value']=layout()[k]
  tabs('option','layout')
  $('options').showModal()
  syncPaddles()
}
for(const key of ['paddleLeft','paddleRight'])$(key).onchange=()=>{
  const slot=paddleSlots().find(entry=>entry.id===key)
  chooseBinding(slot,$(key).value,()=>{$(key).value=slot.value})
}
$('paddles').onchange=()=>{
  const enable=$('paddles').checked
  const slots=paddleSlots()
  const wanted=slots.filter(slot=>slot.value)
  const targets=new Set(wanted.map(slot=>slot.value))
  const clashes=controls().flatMap(controlSlots).filter(slot=>targets.has(slot.value))
  const repeated=wanted.length!==targets.size
  const apply=()=>{
    if(enable){
      for(const clash of clashes)clash.assign('')
      if(repeated){slots[0].assign('');$('paddleLeft').value=''}
    }
    layout().paddles=enable
    persist();render()
  }
  if(enable&&(clashes.length||repeated)){
    const previous=[...new Set(clashes.map(clash=>clash.label))]
    if(repeated)previous.push('Left frame tap')
    bindingConflict('Enabling paddles will clear overlapping bindings on '+previous.join(', ')+'.',apply,()=>{$('paddles').checked=false})
  }else apply()
}
for(const k of settings.filter(key=>!['paddles','paddleLeft','paddleRight'].includes(key)))$(k).onchange=()=>{
  const el=$(k)
  layout()[k]=el.type==='checkbox'?el.checked:el.type==='number'?Engine.clamp(Number(el.value),+el.min,+el.max):el.value.trim()||'Untitled'
  persist();render()
}
function append(l){
  $('options').close()
  home=false
  view='keymaps'
  $('keymapSearch').value=''
  normalizeLayout(l)
  index=layouts.push(l)-1;editing=true;selected=0;persist();render()
}
$('newLayout').onclick=()=>append({...clone(defaults[0]),name:'Custom '+(layouts.length+1),controls:[]})
$('restore').onclick=()=>{
  if(!confirm('Reset the current layout?'))return
  const original=defaults.find(d=>d.name===layout().name)
  if(original)layouts[index]=normalizeLayout(clone(original))
  else layouts[index].controls=[]
  $('options').close();selected=0;persist();render()
}
$('export').onclick=()=>{
  const json=JSON.stringify(layout(),(k,v)=>k==='value'?undefined:v,2)
  if(phone)return phone.save(json)
  const a=document.createElement('a')
  a.href=URL.createObjectURL(new Blob([json],{type:'application/json'}))
  a.download=layout().name+'.json';a.click()
  setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}
$('import').onclick=()=>$('file').click()
$('file').onchange=async e=>{
  const file=e.target.files[0]
  if(!file)return
  e.target.value=''
  try{
    if(file.size>65536||!receiveLayout(await file.text()))throw Error()
  }catch{alert('Invalid PadForge keymap. Choose version 1 JSON under 64 KB.')}
}
function receiveLayout(json){
  const color=v=>typeof v==='string'&&/^#[a-f0-9]{6}$/i.test(v)
  const between=(v,a,b)=>Number.isFinite(v)&&v>=a&&v<=b
  if(new TextEncoder().encode(json).length>65536)return false
  try{
    const l=normalizeLayout(JSON.parse(json))
    if(l.version!==1||typeof l.name!=='string'||l.name.length>26||!color(l.background)||
       !between(l.range,10,180)||!between(l.delay,0,120)||typeof l.invert!=='boolean'||
       typeof l.haptic!=='boolean'||!Array.isArray(l.controls)||l.controls.length>64)throw Error()
    for(const c of l.controls){
      if(!kinds.includes(c.kind)||typeof c.label!=='string'||c.label.length>20||!color(c.color)||
        !Object.keys(icons).includes(c.icon)||![c.bind,c.secondary].every(k=>(k===''||Engine.targets.includes(k)))||
        !between(c.w,5,100)||!between(c.h,8,100)||!between(c.x,0,100-c.w)||!between(c.y,0,100-c.h))throw Error()
      if(c.extra!==undefined&&(!Array.isArray(c.extra)||c.extra.length>1||!c.extra.every(k=>Engine.targets.includes(k))))throw Error()
      if(c.directions!==undefined&&(!Array.isArray(c.directions)||c.directions.length!==4||!c.directions.every(k=>Engine.targets.includes(k))))throw Error()
      if(c.dead!==undefined&&!between(c.dead,0,60)||c.curve!==undefined&&!between(c.curve,.4,3))throw Error()
      delete c.value
    }
    if(!between(l.gyroDead,0,20)||!between(l.gyroCurve,.4,3)||!between(l.gyroSmooth,0,90)||
       typeof l.rumble!=='boolean'||typeof l.paddles!=='boolean'||
       ![l.paddleLeft,l.paddleRight].every(k=>Engine.targets.includes(k)))throw Error()
    if(mobile&&home){
      layouts.push(l)
      persist();render()
    }else append(l)
    return true
  }catch{return false}
}
center=NaN
