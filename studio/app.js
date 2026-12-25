'use strict'
const $ = id => document.getElementById(id)
const pad=$('pad'), phone=window.Phone
const lime='#c5fb69', coral='#ff805f', ice='#88cbff'
const icons={
  None:'',
  Steering:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0M2 11q10-4 20 0M3 13q7 0 8 9m10-9q-7 0-8 9M14 12a2 2 0 1 1-4 0 2 2 0 1 1 4 0M12 2v3',
  Paddle:'M6 5l10-2 2 4-4 14H9L6 5M10 8h4m-3 4h2',
  Throttle:'M8 2h8l2 20H6L8 2m3 4-1 12m3-12 1 12',
  Brake:'M3 5h18v14H3zM7 9l-1 6m6-6-1 6m6-6-1 6',
  Power:'M12 2v9M7 5a9 9 0 1 0 10 0',
  Plus:'M4 12h16M12 4v16',Minus:'M4 12h16',
  Camera:'M3 7h5l2-3h4l2 3h5v13H3zM16 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0'
}
const kinds=['Button','Toggle','Pedal','Slider','Wheel','Stick']
function control(kind,label,bind,x,y,w,h,icon='None',color=lime,secondary='LY'){
  return {kind,label,bind,x,y,w,h,icon,color,secondary}
}
const defaults=[
  ['Racing',[
    control('Button','DOWNSHIFT','LB',3,5,24,19,'Minus'),
    control('Button','UPSHIFT','RB',73,5,24,19,'Plus'),
    control('Pedal','BRAKE','LT',3,29,19,65,'Brake',coral),
    control('Wheel','STEERING','LX',29,12,42,62,'Steering'),
    control('Toggle','IGNITION','Key I',39,78,22,17,'Power'),
    control('Pedal','THROTTLE','RT',78,29,19,65,'Throttle'),
    control('Button','CAM','Key C',26,78,10,17,'Camera',ice),
    control('Button','E-BRAKE','A',64,78,10,17,'Paddle',ice)
  ]],
  ['Gamepad',[
    control('Stick','MOVE','LX',5,29,27,58),
    control('Stick','LOOK','RX',41,48,21,45,'None',ice,'RY'),
    ...['LB','LT','RT','RB'].map((v,i)=>control('Button',v,v,[4,24,59,79][i],5,17,16)),
    ...['A','B','X','Y'].map((v,i)=>control('Button',v,v,[79,89,69,79][i],[70,49,49,28][i],9,19,'None',[lime,coral,ice,'#ffcc66'][i])),
    control('Button','START','Start',44,29,12,12)
  ]],
  ['Desktop',[
    control('Stick','CURSOR','Mouse X',6,15,32,69,'None',lime,'Mouse Y'),
    control('Button','LEFT','Click',45,15,23,43),
    control('Button','RIGHT','Right click',71,15,23,43,'None',ice),
    control('Button','SPACE','Space',45,63,49,21)
  ]]
].map(([name,controls])=>({version:1,name,controls,range:90,delay:5,invert:false,haptic:true,background:'#000000'}))
const clone=obj=>JSON.parse(JSON.stringify(obj))
let layouts=clone(defaults)
try {layouts=JSON.parse(localStorage.getItem('padforge.v1'))||layouts} catch {}
let index=0, selected=0, editing=false, live=false, center=0, dirty=true
let dim,black,previous='',lastSent=0
const held=new Map()
const layout=()=>layouts[index], controls=()=>layout().controls
function persist(){
  localStorage.setItem('padforge.v1',JSON.stringify(layouts,(k,v)=>k==='value'?undefined:v))
}
function options(id,values){
  $(id).replaceChildren(...values.map(v=>new Option(v,v)))
}
options('kind',kinds)
options('icon',Object.keys(icons))
for(const key of ['bind','secondary']) options(key,Engine.targets)
function wake(){
  clearTimeout(dim);clearTimeout(black)
  document.body.classList.remove('dim','black')
}
function reset(){
  held.clear()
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
  $('fields').hidden=!c
  Array.from(pad.children).forEach((el,j)=>el.classList.toggle('chosen',editing&&i===j))
  if(!c)return
  $('yField').hidden=c.kind!=='Stick'
  for(const key of fields) $(key).value=c[key]
}
function render(){
  reset()
  options('preset',layouts.map(l=>l.name))
  $('preset').selectedIndex=index
  $('editor').hidden=!editing
  $('edit').classList.toggle('active',editing)
  $('test').classList.toggle('active',!editing&&!live)
  $('connect').textContent=live?'Stop':'Connect'
  $('mode').textContent=live?'Connecting…':editing?'EDITING':'SIMULATION'
  $('center').hidden=editing||!phone||!controls().some(c=>c.kind==='Wheel')
  pad.replaceChildren()
  pad.classList.toggle('edit',editing)
  pad.style.backgroundColor=layout().background
  controls().forEach((c,i)=>{
    const el=document.createElement('section')
    el.className=c.kind
    el.style.setProperty('--c',c.color)
    if(c.icon!=='None'){
      const svg=document.createElementNS('http://www.w3.org/2000/svg','svg')
      svg.setAttribute('viewBox','0 0 24 24')
      const path=document.createElementNS(svg.namespaceURI,'path')
      path.setAttribute('d',icons[c.icon])
      svg.append(path);el.append(svg)
    }
    const label=document.createElement('span'), binding=document.createElement('b')
    label.textContent=c.label
    binding.textContent=c.kind==='Stick'?c.bind+' / '+c.secondary:c.bind
    el.append(label,binding,document.createElement('em'))
    place(el,c)
    pad.append(el)
    el.onpointerdown=e=>{
      if([...held.values()].some(t=>t.c===c))return
      el.setPointerCapture(e.pointerId)
      held.set(e.pointerId,{c,x:e.clientX,y:e.clientY,startX:c.x,startY:c.y})
      if(editing)return choose(i)
      wake()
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
      if(c.kind!=='Toggle')c.value=Engine.sample(c.kind,(e.clientX-r.x)/r.width,(e.clientY-r.y)/r.height)
      dirty=true
    }
    el.onlostpointercapture=e=>{
      if(!held.delete(e.pointerId))return
      if(editing)return persist()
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
  const out=Engine.merge(controls())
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
    if(c.kind==='Stick')bar.style.transform='translate('+v*85+'%,'+(-85*(c.value?.[1]||0))+'%)'
    else if(c.kind==='Wheel'){
      const svg=el.querySelector('svg')
      if(svg)svg.style.transform='rotate('+v*layout().range+'deg)'
    }else if(c.kind==='Slider')Object.assign(bar.style,{width:v*100+'%',height:'100%'})
    else bar.style.height=v*100+'%'
  })
}
function tick(){
  if(!editing&&phone&&!document.hidden){
    const wheels=controls().filter(c=>c.kind==='Wheel'&&![...held.values()].some(t=>t.c===c))
    if(wheels.length){
      const angle=Number(phone.tilt())
      if(Number.isFinite(angle)){
        if(!Number.isFinite(center))center=angle
        const value=Engine.steering(angle,center,layout().range)*(layout().invert?-1:1)
        for(const wheel of wheels)if(wheel.value?.[0]!==value){wheel.value=[value];dirty=true}
      }
    }
  }
  flush()
  requestAnimationFrame(tick)
}
window.disarm=()=>{
  if(live)phone.stop()
  live=false
  render()
}
window.linkStatus=message=>{if(live)$('mode').textContent=message}
document.addEventListener('visibilitychange',()=>{if(document.hidden)window.disarm()})
window.addEventListener('blur',()=>{if(live)window.disarm();else reset()})
$('center').onclick=()=>{center=Number(phone.tilt())}
$('test').onclick=()=>{editing=false;window.disarm()}
$('edit').onclick=()=>{editing=true;window.disarm()}
$('preset').onchange=e=>{
  const next=e.target.selectedIndex
  window.disarm()
  index=next;selected=0;render()
}
$('connect').onclick=()=>{
  if(live)return window.disarm()
  if(!phone){
    $('help').textContent='This desktop studio edits and tests layouts locally. Export JSON in Settings, then import it on Android. Run padforge.exe on your PC and connect from the phone.'
    $('credentials').hidden=true
  }
  $('pair').showModal()
}
$('live').onclick=()=>{
  const ip=$('host').value.trim(),key=$('secret').value.trim()
  if(!/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)||ip.split('.').some(v=>Number(v)>255)||!/^[a-f0-9]{32}$/i.test(key)){
    $('help').textContent='Check the IPv4 address and 32-digit hexadecimal key.'
    return
  }
  $('pair').close()
  editing=false;live=true
  center=Number(phone.tilt())
  phone.connect(ip,key)
  render()
}
for(const key of fields)$(key).onchange=()=>{
  const c=controls()[selected]
  c[key]=['w','h'].includes(key)?Number($(key).value):$(key).value
  c.x=Math.min(c.x,100-c.w);c.y=Math.min(c.y,100-c.h)
  persist();render()
}
function add(c){
  if(controls().length>=64)return
  selected=controls().push(c)-1;persist();render()
}
$('add').onclick=()=>add(control('Button','New','A',40,8,20,18))
$('copy').onclick=()=>{
  const c=clone(controls()[selected])
  c.x=c.x+5<=100-c.w?c.x+5:0
  c.y=c.y+6<=100-c.h?c.y+6:0
  add(c)
}
$('remove').onclick=()=>{controls().splice(selected,1);selected=0;persist();render()}
const settings=['name','range','delay','invert','haptic','background']
$('settings').onclick=()=>{
  window.disarm()
  for(const k of settings)$(k)[$(k).type==='checkbox'?'checked':'value']=layout()[k]
  $('options').showModal()
}
for(const k of settings)$(k).onchange=()=>{
  const el=$(k)
  layout()[k]=el.type==='checkbox'?el.checked:el.type==='number'?Engine.clamp(Number(el.value),+el.min,+el.max):el.value.trim()||'Untitled'
  persist();render()
}
function append(l){
  $('options').close()
  index=layouts.push(l)-1;editing=true;selected=0;persist();render()
}
$('newLayout').onclick=()=>append({...clone(defaults[0]),name:'Custom '+(layouts.length-2),controls:[]})
$('restore').onclick=()=>{
  if(!confirm('Reset the current layout?'))return
  if(index<3)layouts[index]=clone(defaults[index])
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
  const color=v=>typeof v==='string'&&/^#[a-f0-9]{6}$/i.test(v)
  const between=(v,a,b)=>Number.isFinite(v)&&v>=a&&v<=b
  try{
    if(file.size>65536)throw Error()
    const l=JSON.parse(await file.text())
    if(l.version!==1||typeof l.name!=='string'||l.name.length>26||!color(l.background)||
       !between(l.range,10,180)||!between(l.delay,0,120)||typeof l.invert!=='boolean'||
       typeof l.haptic!=='boolean'||!Array.isArray(l.controls)||l.controls.length>64)throw Error()
    for(const c of l.controls){
      if(!kinds.includes(c.kind)||typeof c.label!=='string'||c.label.length>20||!color(c.color)||
        !Object.keys(icons).includes(c.icon)||![c.bind,c.secondary].every(k=>Engine.targets.includes(k))||
        !between(c.w,5,100)||!between(c.h,8,100)||!between(c.x,0,100-c.w)||!between(c.y,0,100-c.h))throw Error()
      delete c.value
    }
    append(l)
  }catch{alert('Invalid PadForge layout. Choose a version 1 JSON file under 64 KB.')}
}
center=NaN
render()
tick()
