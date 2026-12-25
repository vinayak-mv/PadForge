// Device preferences stay local. Keymap orientation travels with the exported file.
const previewParams=new URLSearchParams(location.search)
const mobile=!!phone||previewParams.has('mobile')
const themes={light:'Light mint',dark:'Dark teal',oled:'OLED Black'}
let home=mobile,filter='All',host=null,checking=0
let view=mobile?'connection':'keymaps'
const previewView=previewParams.get('view')
if(mobile&&!phone&&['keymaps','settings'].includes(previewView))view=previewView
let theme=localStorage.getItem('padforge.theme')||'light'
document.body.classList.toggle('mobile',mobile)
if(mobile){
  // Match the tab order to the visual order on handheld screens.
  $('tabs').querySelector('[data-view="simulation"]').remove()
  $('receiverBadge').remove()
  $('mainArea').after($('tabs'))
  $('keymapActions').prepend($('loadFile'))
  $('pageHeader').append($('keymapActions'))
  $('importLabel').textContent='Import'
}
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
  const colors=document.createElement('span')
  colors.className='themeColors'
  colors.setAttribute('aria-hidden','true')
  b.prepend(colors)
  $('swatches').append(b)
}
setTheme(Object.hasOwn(themes,theme)?theme:'light')
function tabs(attribute,selected){
  for(const button of document.querySelectorAll('button[data-'+attribute+']')){
    button.setAttribute('aria-pressed',String(button.dataset[attribute]===selected))
  }
  for(const panel of document.querySelectorAll('[data-'+attribute+'-panel]')){
    panel.hidden=panel.getAttribute('data-'+attribute+'-panel')!==selected
  }
}
function setView(next){
  if(view==='settings'&&next!=='settings')phone?.micAction?.('stop')
  home=mobile
  view=next
  editing=next==='keymaps'&&!mobile
  window.disarm()
}
for(const b of document.querySelectorAll('#tabs button[data-view]'))b.onclick=()=>setView(b.dataset.view)
for(const b of document.querySelectorAll('[data-preference]'))b.onclick=()=>tabs('preference',b.dataset.preference)
for(const b of document.querySelectorAll('[data-option]'))b.onclick=()=>tabs('option',b.dataset.option)
for(const b of document.querySelectorAll('[data-inspector]'))b.onclick=()=>tabs('inspector',b.dataset.inspector)
if(!mobile){
  $('receiverBadge').onclick=()=>setView('connection')
  $('hostTitle').textContent='Receiver'
  $('settingsTitle').textContent='Preferences'
  tabs('preference','theme')
}else{
  $('preferenceTabs').hidden=true
  for(const group of document.querySelectorAll('.preference-group'))group.hidden=false
  $('micControls').hidden=!phone?.micAction
  $('micUnavailable').hidden=!!phone?.micAction
}
tabs('inspector','binding')
tabs('option','layout')
function savedDevices(){
  try{return JSON.parse(localStorage.getItem('padforge.devices')||'[]')}catch{return []}
}
function rememberDevice(ip){
  if(savedDevices()[0]===ip)return
  localStorage.setItem('padforge.devices',JSON.stringify([ip,...savedDevices().filter(item=>item!==ip)].slice(0,8)))
  showDevices()
}
function showDevices(){
  $('devices').replaceChildren()
  const addresses=savedDevices()
  $('deviceHint').textContent=addresses.length===0?'No saved devices.':
    mobile?'Choose an address to pair again. Session keys stay in memory.':'Previously connected phones'
  for(const ip of addresses){
    const row=document.createElement('div')
    row.className='row detail'
    const label=document.createElement('span')
    label.textContent=ip
    row.append(label)
    if(mobile)row.append(button('Pair',()=>{setView('connection');$('host').value=ip;$('pairHost').click()}))
    row.append(button('Remove',()=>{
      localStorage.setItem('padforge.devices',JSON.stringify(savedDevices().filter(item=>item!==ip)))
      showDevices()
    }))
    $('devices').append(row)
  }
}
showDevices()
for(const icon of Object.keys(icons).filter(k=>!k.startsWith('Window')&&!['Logo','Tune','Import','Export','Back','Wifi','Monitor','Clear','Scan'].includes(k))){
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
function keymapThumbnail(layout){
  const thumbnail=document.createElement('span')
  thumbnail.className='map-thumbnail'
  thumbnail.setAttribute('aria-hidden','true')
  const outline=document.createElement('span')
  outline.className='map-outline'
  outline.classList.toggle('vertical',layout.orientation==='portrait')
  for(const control of layout.controls){
    const key=document.createElement('span')
    key.className='map-key'
    key.dataset.kind=control.kind
    if(control.kind==='Wheel')key.append(glyph('Steering'))
    if(control.label===control.bind&&['A','B','X','Y'].includes(control.bind))key.classList.add('round')
    place(key,control)
    outline.append(key)
  }
  thumbnail.append(outline)
  return thumbnail
}
function library(){
  $('count').textContent=layouts.length
  const categories=['All',...new Set(layouts.map(category))]
  if(!categories.includes(filter))filter='All'
  const filters=$('filters')
  if([...filters.children].map(b=>b.textContent).join('|')!==categories.join('|')){
    filters.replaceChildren(...categories.map(type=>button(type,()=>{filter=type;library()})))
  }
  for(const b of filters.children)b.setAttribute('aria-pressed',String(b.textContent===filter))
  $('cards').replaceChildren()
  layouts.forEach((l,i)=>{
    const type=category(l)
    if(filter!=='All'&&filter!==type)return
    const b=button('',()=>openMap(i))
    b.dataset.layoutIndex=i
    b.classList.toggle('current',i===index)
    const name=document.createElement('b'),meta=document.createElement('small')
    name.textContent=l.name
    const orientation=l.orientation==='portrait'?'Portrait':'Landscape'
    if(mobile){
      const count=l.controls.length
      meta.textContent=orientation+' · '+count+(count===1?' control':' controls')
      b.append(keymapThumbnail(l),name,meta)
      $('cards').append(b)
      return
    }
    if(i===index)b.setAttribute('aria-current','true')
    const tile=document.createElement('i')
    tile.append(glyph({Racing:'Steering',Gamepad:'Gamepad',Desktop:'Monitor',Hybrid:'Keyboard'}[type]))
    if(type==='Hybrid')tile.className='warm'
    const size=document.createElement('code')
    meta.textContent=orientation
    size.textContent=l.controls.length
    b.append(tile,name,meta,size)
    $('cards').append(b)
  })
}
function openMap(i){
  if(checking)forget()
  reset()
  home=false
  view='keymaps'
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
  document.body.dataset.view=view
  tabs('view',view)
  $('pageTitle').textContent={keymaps:mobile?'Keymaps':'Keymap studio',connection:'Connection',simulation:'Simulation',settings:'Settings'}[view]
  $('sendFile').hidden=view!=='keymaps'
  if(mobile)$('keymapActions').hidden=view!=='keymaps'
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
  if(!mobile||(home&&view==='keymaps'))library()
}
$('back').onclick=event=>{
  filter='All'
  setView('keymaps')
  if(event.detail===0)$('cards').querySelector('[data-layout-index="'+index+'"]')?.focus({preventScroll:true})
}
window.goBack=()=>{
  const modal=document.querySelector('dialog[open]')
  if(modal)modal.close()
  else if(!home&&mobile)$('back').click()
  else if(view!=='connection')setView('connection')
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
  $('pairGuide').hidden=!mobile
  $('forget').hidden=true
  $('pairHost').lastChild.textContent='Enter IP'
}
if(mobile){
  forget()
  $('host').value=localStorage.getItem('padforge.ip')||''
  $('forget').onclick=()=>{forget();$('host').value='';localStorage.removeItem('padforge.ip')}
  $('scan').hidden=!phone?.scan
  if(phone?.scan)$('pairGuideMethod').textContent='Scan the QR code or enter the PC address and session key.'
  $('scan').onclick=()=>phone.scan()

  $('options').addEventListener('close',()=>{
    phone?.listenPaddles?.(false)
    listening=false
    syncPaddles()
  })
}
const microphoneActions={startMeters:'meters',stopMic:'stop',firstMic:'first',secondMic:'second',calibratePaddles:'grip',testPaddles:'test'}
for(const [id,action] of Object.entries(microphoneActions))$(id).onclick=()=>phone?.micAction?.(action)
$('openMicSettings').hidden=!phone?.micAction
$('openMicSettings').onclick=()=>{
  $('options').close()
  setView('settings')
  const heading=$('micHeading')
  heading.scrollIntoView({block:'start'})
  heading.focus({preventScroll:true})
}
window.paddleStatus=message=>{$('paddleStatus').textContent=message}
window.micLevels=(left,right)=>{$('micLeft').value=left;$('micRight').value=right}
window.micStage=stage=>{
  $('firstMic').disabled=stage!==1&&stage!==3
  $('secondMic').disabled=stage!==2
  $('calibratePaddles').disabled=stage!==3
}
window.scanError=message=>{$('hostText').textContent=message}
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
  $('pairGuide').hidden=true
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
  rememberDevice(host.ip)
  $('hostText').textContent=message==='Xbox connected'?'Xbox 360 · Keyboard · Mouse':message
  $('hostState').textContent='Verified'
  $('forget').hidden=false
  $('pairHost').lastChild.textContent='Switch PC'
}
$('connect').onclick=()=>{
  if(live)return window.disarm()
  if(!host||checking){
    setView('connection')
    if(!checking)$('pairHost').click()
    return
  }
  home=false;editing=false;live=true
  center=Number(phone.tilt())
  render()
}
render()
tick()
