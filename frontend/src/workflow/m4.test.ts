// @vitest-environment jsdom
import {it,expect,vi} from 'vitest'
import {Model,Node,type Graph} from '@antv/x6'
import {CanvasAdapter,upstream,validParams,type Canvas} from './canvas'
import {consume} from './stream'
import sample from './sample.json'

it('M4-1/2 preserves business fields and viewport through X6 model',()=>{
  Node.registry.register('workflow-card',Node.define({shape:'workflow-card'}),true)
  const model=new Model()
  let zoom=1,tx=0,ty=0
  const graph=Object.assign(model,{zoomTo:(z:number)=>zoom=z,zoom:()=>zoom,
    translate:(x=tx,y=ty)=>({tx:tx=x,ty:ty=y})})
  const adapter=new CanvasAdapter(graph as unknown as Graph)
  const canvas=sample as Canvas
  adapter.load(canvas)
  expect(adapter.read()).toEqual(canvas)
  expect(upstream(adapter.read(),'end')).toEqual(['{{start.query}}','{{reply.text}}'])
  model.getNodes()[1].position(50,80)
  expect(adapter.read().nodes[1].position).toEqual({x:50,y:80})
})
it('M4-4 validates model limits',()=>{
  expect(validParams({temperature:2,maxTokens:1})).toBe(true)
  for(const config of [{temperature:-1},{temperature:2.1},{maxTokens:0},{maxTokens:1.5}])
    expect(validParams(config)).toBe(false)
})
function stream(raw:string){
  return new ReadableStream<Uint8Array>({start(c){
    for(const byte of new TextEncoder().encode(raw))c.enqueue(Uint8Array.of(byte))
    c.close()
  }})
}
it('M4-3 decodes split UTF-8 and returns the final answer once',async()=>{
  const frame=vi.fn()
  const raw='event:textChunk\r\ndata:{"text":"你好"}\r\n\r\nevent: workflowFinished\ndata: {"result":{"answer":"你好"}}\n\n'
  expect(await consume(stream(raw),new AbortController().signal,frame)).toBe('你好')
  expect(frame).toHaveBeenCalledWith('textChunk',{text:'你好'})
  expect(frame).toHaveBeenCalledTimes(2)
})
it('M4-3 handles failure, EOF and cancellation',async()=>{
  const ac=new AbortController()
  await expect(consume(stream('event:workflowFailed\ndata:{"message":"超时"}\n\n'),ac.signal,vi.fn())).rejects.toThrow('超时')
  await expect(consume(stream(''),ac.signal,vi.fn())).rejects.toThrow('断开')
  const cancel=vi.fn()
  const p=consume(new ReadableStream({cancel}),ac.signal,vi.fn())
  ac.abort()
  await expect(p).rejects.toMatchObject({name:'AbortError'})
  expect(cancel).toHaveBeenCalled()
})
