const Engine = (() => {
  const buttons = {Up:1,Down:2,Left:4,Right:8,Start:16,Back:32,LS:64,RS:128,LB:256,RB:512,A:4096,B:8192,X:16384,Y:32768}
  const keys = {Space:32,Enter:13,Shift:16,Ctrl:17,Alt:18,Tab:9,Esc:27,ArrowLeft:37,ArrowUp:38,ArrowRight:39,ArrowDown:40}
  for (const c of 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789') keys['Key '+c] = c.charCodeAt(0)
  const targets = ['LX','LY','RX','RY','LT','RT',...Object.keys(buttons),'Mouse X','Mouse Y','Click','Right click','Middle click',...Object.keys(keys)]
  const clamp = (v,min=-1,max=1) => Math.max(min,Math.min(max,v))
  function steering(angle,center,range=90,dead=2) {
    const d = ((angle-center+540)%360)-180
    return Math.sign(d)*clamp((Math.abs(d)-dead)/(range-dead),0)
  }
  function sample(kind,x,y) {
    if (kind==='Pedal') return [clamp(1-y,0)]
    if (kind==='Slider') return [clamp(x,0)]
    if (kind==='Wheel') return [clamp(x*2-1)]
    if (kind==='Stick') {
      const a=x*2-1,b=1-y*2,n=Math.max(1,Math.hypot(a,b))
      return [a/n,b/n]
    }
    return [1]
  }
  function merge(controls) {
    const out = Object.create(null)
    for (const c of controls) c.value?.forEach((v,i)=>{
      const key=i?c.secondary:c.bind
      if (key && Math.abs(v)>Math.abs(out[key]||0)) out[key]=v
    })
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
  return {targets,clamp,steering,sample,merge,encode}
})()
if (typeof module!=='undefined') module.exports=Engine
