const Engine = (() => {
  const buttons = {Up:1,Down:2,Left:4,Right:8,Start:16,Back:32,LS:64,RS:128,LB:256,RB:512,A:4096,B:8192,X:16384,Y:32768}
  const keys = {Space:32,Enter:13,Shift:16,Ctrl:17,Alt:18,Tab:9,Esc:27,ArrowLeft:37,ArrowUp:38,ArrowRight:39,ArrowDown:40}
  for (const c of 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789') keys['Key '+c] = c.charCodeAt(0)
  const targets = ['LX','LY','RX','RY','LT','RT',...Object.keys(buttons),'Mouse X','Mouse Y','Click','Right click','Middle click',...Object.keys(keys)]
  const clamp = (v,min=-1,max=1) => Math.max(min,Math.min(max,v))
  function steering(angle,center,range=90,dead=2,curve=1) {
    const d = ((angle-center+540)%360)-180
    dead=Math.min(dead,range-1)
    return Math.sign(d)*clamp((Math.abs(d)-dead)/(range-dead),0)**curve
  }
  function sample(kind,x,y) {
    if (kind==='Pedal') return [clamp(1-y,0)]
    if (kind==='Slider') return [clamp(x,0)]
    if (kind==='Wheel') return [clamp(x*2-1)]
    if (kind==='D-pad') {
      const horizontal=x-.5,vertical=y-.5
      if(Math.max(Math.abs(horizontal),Math.abs(vertical))<.14)return [0,0,0,0]
      if(Math.abs(horizontal)>Math.abs(vertical))return [0,0,+(horizontal<0),+(horizontal>0)]
      return [+(vertical<0),+(vertical>0),0,0]
    }
    if (kind==='Stick') {
      const a=x*2-1,b=1-y*2,n=Math.max(1,Math.hypot(a,b))
      return [a/n,b/n]
    }
    return [1]
  }
  function shape(value,dead=0,curve=1) {
    return Math.sign(value)*clamp((Math.abs(value)-dead)/(1-dead),0)**curve
  }
  function merge(controls) {
    const out = Object.create(null)
    for (const c of controls) {
      const groups=c.kind==='D-pad'?(c.directions||['Up','Down','Left','Right']).map(key=>[key]):
        [[c.bind,...(c.extra||[])],[c.secondary]]
      c.value?.forEach((v,i)=>{
        for(const key of groups[i]) {
          if (key && Math.abs(v)>Math.abs(out[key]||0)) out[key]=v
        }
      })
    }
    return out
  }
  function encode(o) {
    const frame=new Uint8Array(23), view=new DataView(frame.buffer)
    let mask=0, slot=15
    for (const [name,value] of Object.entries(o)) {
      if (Math.abs(value)<.5) continue
      mask|=buttons[name]||0
      if (keys[name] && slot<23) frame[slot++]=keys[name]
    }
    view.setUint16(0,mask,true)
    frame[2]=Math.round(clamp(o.LT||0,0)*255)
    frame[3]=Math.round(clamp(o.RT||0,0)*255)
    ;['LX','LY','RX','RY'].forEach((k,i)=>view.setInt16(4+2*i,Math.round((o[k]||0)*32767),true))
    frame[12]=Math.round((o['Mouse X']||0)*16)
    frame[13]=Math.round((o['Mouse Y']||0)*-16)
    frame[14]=(o.Click?1:0)|(o['Right click']?2:0)|(o['Middle click']?4:0)
    return Array.from(frame,v=>v.toString(16).padStart(2,'0')).join('')
  }
  function decode(frame) {
    const view=new DataView(Uint8Array.from(frame).buffer)
    const out={LT:frame[2]/255,RT:frame[3]/255}
    const mask=view.getUint16(0,true)
    for(const [name,bit] of Object.entries(buttons))if(mask&bit)out[name]=1
    ;['LX','LY','RX','RY'].forEach((name,i)=>out[name]=view.getInt16(4+i*2,true)/32767)
    out['Mouse X']=view.getInt8(12)
    out['Mouse Y']=view.getInt8(13)
    ;['Click','Right click','Middle click'].forEach((name,i)=>{if(frame[14]&(1<<i))out[name]=1})
    for(const [name,key] of Object.entries(keys))if(frame.slice(15).includes(key))out[name]=1
    return out
  }
  return {targets,clamp,shape,steering,sample,merge,encode,decode}
})()
if (typeof module!=='undefined') module.exports=Engine
