// Device preferences stay local. Keymap orientation travels with the exported file.
const mobile=!!phone||location.search.includes('mobile')
const themes={light:'Light mint',dark:'Dark teal',oled:'OLED Black'}
let home=mobile,filter='All',host=null,checking=0
let theme=localStorage.getItem('padforge.theme')||'light'
document.body.classList.toggle('mobile',mobile)
function glyph(name){
  const svg=document.createElementNS('http://www.w3.org/2000/svg','svg')
  svg.setAttribute('viewBox','0 0 24 24')
  svg.setAttribute('aria-hidden','true')
  const path=document.createElementNS(svg.namespaceURI,'path')
  path.setAttribute('d',icons[name])
  svg.append(path)
  return svg
}
for(const el of document.querySelectorAll('[data-icon]'))el.prepend(glyph(el.dataset.icon))
function button(text,action){
  const el=document.createElement('button')
  el.textContent=text
  el.onclick=action
  return el
}
function setTheme(id){
  theme=id
  document.documentElement.dataset.theme=id
  document.querySelector('meta[name=theme-color]').content=getComputedStyle(document.documentElement).getPropertyValue('--bg').trim()
  localStorage.setItem('padforge.theme',id)
  for(const b of $('swatches').children)b.setAttribute('aria-pressed',String(b.dataset.theme===id))
}
for(const [id,title] of Object.entries(themes)){
  const b=button(title,()=>{setTheme(id);render()})
  b.dataset.theme=id
  b.prepend(glyph('Logo'))
  $('swatches').append(b)
}
setTheme(Object.hasOwn(themes,theme)?theme:'light')
$('appearance').onclick=()=>$('themes').showModal()
for(const icon of Object.keys(icons).filter(k=>!['Logo','Tune','Import','Export','Back','Wifi','Monitor','Clear'].includes(k))){
  const b=button('',()=>{$('icon').value=icon;$('icon').onchange()})
  b.title=icon
  b.setAttribute('aria-label',icon)
  b.append(glyph(icon==='None'?'Clear':icon))
  $('iconGrid').append(b)
}
function category(l){
  if(l.controls.some(c=>c.kind==='Wheel'))return 'Racing'
  const bindings=l.controls.flatMap(c=>{
    if(c.kind==='D-pad')return c.directions||directions
    return [c.bind,...(c.extra||[]),...(['Stick','Touchpad'].includes(c.kind)?[c.secondary]:[])]
  })
  const desktop=bindings.filter(k=>Engine.targets.indexOf(k)>=Engine.targets.indexOf('Mouse X')).length
  return desktop===bindings.length?'Desktop':desktop?'Hybrid':'Gamepad'
}
function library(){
  $('count').textContent=layouts.length
  $('filters').replaceChildren()
  $('cards').replaceChildren()
  for(const type of new Set(['All',...layouts.map(category)])){
    const b=button(type,()=>{filter=type;library()})
    b.classList.toggle('primary',filter===type)
    $('filters').append(b)
  }
  layouts.forEach((l,i)=>{
    const type=category(l)
    if(filter!=='All'&&filter!==type)return
    const b=button('',()=>openMap(i))
    b.classList.toggle('current',i===index)
    const tile=document.createElement('i')
    tile.append(glyph({Racing:'Steering',Gamepad:'Gamepad',Desktop:'Monitor',Hybrid:'Keyboard'}[type]))
    if(type==='Hybrid')tile.className='warm'
    const name=document.createElement('b'),meta=document.createElement('small'),size=document.createElement('code')
    name.textContent=l.name
    meta.textContent=type+' · '+(l.orientation==='portrait'?'Portrait':'Landscape')
    size.textContent=l.controls.length+(mobile?' keys':'')
    b.append(tile,name,meta,size)
    $('cards').append(b)
  })
}
function openMap(i){
  if(checking)forget()
  reset()
  home=false
  index=i;selected=0;center=NaN
  editing=!mobile
  render()
}
let lastOrientation=''
let listening=false
function syncPaddles(){
  const enable=!home&&!editing&&layout().paddles&&!document.hidden&&!$('options').open
  if(enable!==listening){
    listening=enable
    phone?.listenPaddles?.(enable)
  }
}
function shell(){
  document.body.classList.toggle('home',home)
  document.body.classList.toggle('editing',editing)
  document.body.classList.toggle('playing',live)
  const orientation=home?'portrait':layout().orientation
  document.body.classList.toggle('portrait',orientation==='portrait')
  phone?.keepAwake(!home)
  phone?.allowRumble?.(!home&&live&&layout().rumble)
  if(phone&&lastOrientation!==orientation){
    lastOrientation=orientation
    center=NaN
    phone.orient(orientation)
  }
  $('empty').hidden=editing&&controls().length>0
  $('empty').textContent=editing?'Add a key to begin.':'Switch to Edit to change controls.'
  $('add').hidden=!editing
  syncPaddles()
  if(home||!mobile)library()
}
$('back').onclick=()=>{
  home=true;editing=false;filter='All'
  window.disarm()
}
window.goBack=()=>{
  const modal=document.querySelector('dialog[open]')
  if(modal)modal.close()
  else if(!home)$('back').click()
  else return false
  return true
}
$('create').onclick=()=>$('newLayout').click()
$('loadFile').onclick=()=>$('import').click()
$('sendFile').onclick=()=>$('export').click()
$('pairHost').onclick=()=>{
  if(!mobile){
    $('help').textContent='Run padforge.exe, then enter its IPv4 address and session key on your phone. Export a keymap here and import the JSON on Android. The receiver console shows connected devices.'
    $('credentials').hidden=true
  }
  $('pair').showModal()
}
function cancelCheck(){
  if(!checking)return
  clearInterval(checking)
  checking=0
  $('pairHost').disabled=false
}
function forget(message='Offline'){
  cancelCheck()
  if(host)phone?.stop()
  host=null
  $('secret').value=''
  $('hostState').textContent=message
  $('hostName').textContent='No paired PC'
  $('hostText').textContent='Use the same Wi-Fi as your PC'
  $('forget').hidden=true
  $('pairHost').lastChild.textContent='Enter IP'
}
if(mobile){
  forget()
  $('host').value=localStorage.getItem('padforge.ip')||''
  $('forget').onclick=()=>{forget();$('host').value='';localStorage.removeItem('padforge.ip')}
  $('scan').hidden=!phone?.scan
  $('scan').onclick=()=>phone.scan()
  $('calibratePaddles').hidden=!phone?.calibratePaddles
  $('calibratePaddles').onclick=()=>phone.calibratePaddles()
  $('options').addEventListener('close',()=>{
    phone?.listenPaddles?.(false)
    listening=false
    syncPaddles()
  })
}else $('tagline').textContent='Keymap studio · UDP 47982'
window.paddleStatus=message=>{$('paddleStatus').textContent=message}
window.scanResult=value=>{
  const match=/^padforge:(\d{1,3}(?:\.\d{1,3}){3}):([a-f0-9]{32})$/i.exec(value)
  if(!match)return forget('Invalid pairing code')
  if(match[1].split('.').some(part=>Number(part)>255))return forget('Invalid PC address')
  $('host').value=match[1]
  if($('pair').open)$('pair').close()
  checkHost(match[1],match[2])
}
window.linkSuspended=()=>{
  forget()
  window.disarm()
  syncPaddles()
}
window.keymapReceived=(revision,json)=>{
  const accepted=receiveLayout(json)
  $('hostText').textContent=accepted?'New keymap received':'Invalid keymap received'
  phone.finishTransfer(String(revision),accepted)
}
setInterval(()=>{
  if(phone?.poll&&host&&!checking&&home&&!document.hidden)phone.poll()
},120)
function checkHost(ip,key){
  if(!phone)return forget('Android only')
  forget('Checking…')
  host={ip,key}
  $('pairHost').disabled=true
  $('hostName').textContent=ip
  $('hostText').textContent='Waiting for the receiver'
  phone.connect(ip,key)
  const start=performance.now()
  checking=setInterval(()=>{
    if(performance.now()-start>3500)return forget('No reply')
    phone.send('00'.repeat(23))
  },100)
}
window.linkStatus=message=>{
  if(live){$('mode').textContent=message;return}
  if(!checking){
    if(host&&home)$('hostState').textContent=message==='No reply'?'Offline':'Verified'
    return
  }
  if(message==='No reply')return
  if(!['Xbox connected','Keyboard + mouse'].includes(message))return forget(message)
  cancelCheck()
  localStorage.setItem('padforge.ip',host.ip)
  $('hostText').textContent=message==='Xbox connected'?'Xbox 360 · Keyboard · Mouse':message
  $('hostState').textContent='Verified'
  $('forget').hidden=false
  $('pairHost').lastChild.textContent='Switch PC'
}
$('connect').onclick=()=>{
  if(live)return window.disarm()
  if(!host||checking){
    $('back').click()
    if(!checking)$('pairHost').click()
    return
  }
  editing=false;live=true
  center=Number(phone.tilt())
  render()
}
render()
tick()
