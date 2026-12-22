export interface Frame {
  nodeId:string,status:string,text:string,durationMs:number,outputs?:unknown,code?:string,
  result:{answer:string},message:string,traceId:string
}
export async function consume(body:ReadableStream<Uint8Array>,signal:AbortSignal,onFrame:(name:string,data:Frame)=>void){
  const reader=body.getReader(), decoder=new TextDecoder()
  const stop=()=>{void reader.cancel().catch(()=>{})}
  signal.addEventListener('abort',stop)
  let pending=''
  try{
    while(true){
      signal.throwIfAborted()
      const {value,done}=await reader.read()
      signal.throwIfAborted()
      pending+=decoder.decode(value,{stream:!done})
      const frames=pending.split(/\r?\n\r?\n/)
      pending=frames.pop()!
      for(const raw of frames){
        const name=raw.match(/^event: *(.*)$/m)?.[1]
        if(!name) continue
        const data:Frame=JSON.parse(raw.split(/\r?\n/).filter(l=>l.startsWith('data:')).map(l=>l.slice(5)).join('\n'))
        onFrame(name,data)
        if(name==='workflowFailed') throw Error(data.message||data.code)
        if(name==='workflowFinished') return data.result.answer
      }
      if(done) throw Error('事件流提前断开')
    }
  }finally{
    signal.removeEventListener('abort',stop)
    stop()
    reader.releaseLock()
  }
}
