// @vitest-environment jsdom
import {createApp,nextTick} from 'vue'
import {createPinia} from 'pinia'
import {it,vi,expect} from 'vitest'
import Editor from './Editor.vue'
import sample from './sample.json'
import order from '../../../backend/flowmind-server/src/test/resources/m6-order.json'
import {candidates,checkDraft,shape,upstream,type Canvas} from './canvas'

// Keep the X6 model while replacing the SVG view in jsdom.
vi.mock('@antv/x6',async importOriginal=>{
  const x6=await importOriginal<typeof import('@antv/x6')>()
  class Headless extends x6.Model {
    static registerNode=x6.Graph.registerNode.bind(x6.Graph)
    constructor(){super();Object.assign(this,{translate:()=>({tx:0,ty:0})})}
    getCellById(id:string){return this.getCell(id)}
    private ratio=1
    zoomTo(value:number){
      this.ratio=value
      this.emitScale(value)
    }
    emitScale(value:number){
      const events=this as unknown as {trigger:(key:string,event:{sx:number})=>void}
      events.trigger('scale',{sx:value})
    }
    zoom(){return this.ratio}

  }
  return {...x6,Graph:Headless}
})
it('M10-2 模板只读上游字段，下游可重复使用 text',()=>{
  const c=structuredClone(sample) as Canvas
  const transform=c.nodes[1]
  transform.type='templateTransform'
  transform.config={template:'{{start.query}}'}
  c.nodes[2].config.output='{{reply.text}} / {{reply.text}}'
  expect(checkDraft(c)).toEqual([])
  expect(upstream(c,'reply')).toEqual(['{{start.query}}'])
  expect(upstream(c,'end')).toContain('{{reply.text}}')
  expect(shape(transform).ports.items.map(p=>p.id)).toEqual(['input','output'])
  for(const bad of ['  ','{{start.query','{{reply.text}}','{{start.missing}}','{{end.output}}']){
    transform.config.template=bad
    expect(checkDraft(c)).toHaveLength(1)
  }
})

it('M10-2 从数据处理添加多行模板，保存时不绑定模型',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:sample,canvasVersion:1})
    .mockResolvedValueOnce([{id:'456',type:'CHAT',isDefault:true}]).mockResolvedValueOnce({canvasVersion:2})
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  const click=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(text))!.click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    expect(root.textContent).toContain('数据处理')
    click('模板转换')
    await nextTick()
    const area=root.querySelector<HTMLTextAreaElement>('fieldset textarea')!
    expect(area.value).toBe('')
    area.value='设备清单\n库存 2'
    area.dispatchEvent(new Event('input'))
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('已保存 v2'))
    const node=api.mock.calls[2][2].canvas.nodes[3]
    expect(node.type).toBe('templateTransform')
    expect(node.config).toEqual({template:'设备清单\n库存 2'})
  }finally{app.unmount()}
})

it('M4-2/4 preserves retired IDs and local edits on conflict',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:sample,canvasVersion:4,
    bindings:[{id:'123',name:'旧模型',status:'DISABLED'}]})
    .mockResolvedValueOnce([{id:'456',name:'默认模型',type:'CHAT',isDefault:true}])
    .mockRejectedValueOnce(Error('版本冲突'))
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  const click=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(text))!.click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v4'))
    click('大语言模型')
    await nextTick()
    expect(root.querySelector<HTMLSelectElement>('fieldset select')?.value).toBe('456')
    const input=root.querySelector<HTMLInputElement>('fieldset input')!
    input.value='本地修改'
    input.dispatchEvent(new Event('input'))
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('版本冲突'))
    const body=api.mock.calls[2][2]
    expect(body.canvasVersion).toBe(4)
    expect(body.canvas.nodes[1].config.modelId).toBe('123')
    expect(body.canvas.nodes[3].name).toBe('本地修改')
    expect(input.value).toBe('本地修改')
    expect(root.textContent).toContain('v4')
  }finally{app.unmount()}
})

it('M6-1 restricts references by edge and clears reconnected bindings',()=>{
  const c=structuredClone(order) as Canvas
  const merge=c.nodes[5]
  expect(shape(c.nodes[1]).ports.items.map(p=>p.id)).toEqual(['input','true','false'])
  expect(upstream(c,'end')).toEqual(['{{start.orderId}}','{{check.conditionResult}}','{{merge.merged}}'])
  expect(upstream(c,'merge','e5')).toContain('{{lookup.body}}')
  expect(upstream(c,'merge','e6')).not.toContain('{{lookup.body}}')
  expect(candidates(c,merge,'e5')).toEqual([{edgeId:'e6',value:'{{ask.text}}'},{edgeId:'e5',value:''}])
  c.edges.splice(4,1)
  expect(candidates(c,merge)).toEqual([{edgeId:'e6',value:'{{ask.text}}'}])
})

it('M6-2/3 restores order config and renders skipped nodes without start events',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:order,canvasVersion:1})
    .mockResolvedValueOnce([]).mockResolvedValueOnce({canvasVersion:2})
  const frames=[
    ['workflowStarted',{traceId:'t'}],['nodeFinished',{nodeId:'lookup',status:'SKIPPED',durationMs:0}],
    ['nodeFinished',{nodeId:'answer',status:'SKIPPED',durationMs:0}],
    ['nodeStarted',{nodeId:'ask',status:'RUNNING'}],
    ['nodeFinished',{nodeId:'ask',status:'SUCCEEDED',durationMs:1,outputs:{text:'请补充订单号'}}],
    ['workflowFinished',{result:{answer:'请补充订单号'}}],
  ].map(([event,data])=>'event:'+event+'\ndata:'+JSON.stringify(data)+'\n\n').join('')
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(frames)))
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    root.querySelector<HTMLButtonElement>('button.primary')!.click()
    await nextTick()
    root.querySelector<HTMLButtonElement>('.tray button.primary')!.click()
    await vi.waitFor(()=>expect(root.textContent).toContain('请补充订单号'))
    expect(root.textContent?.split('请补充订单号')).toHaveLength(2)
    expect(root.querySelectorAll('.tray details[open]')).toHaveLength(0)
    expect(root.textContent).toContain('lookup · SKIPPED 0 ms')
    expect(root.textContent).toContain('ask · SUCCEEDED 1 ms')
    expect(api).toHaveBeenCalledTimes(2)
    expect(JSON.parse(vi.mocked(fetch).mock.calls[0][1]!.body as string)).toMatchObject({canvasVersion:1,canvas:order})
    expect(root.textContent).toContain('草稿 v1 · 已保存')
  }finally{app.unmount();vi.unstubAllGlobals()}
})

it('M6-2 rejects malformed JSON and saves typed POST fields',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:sample,canvasVersion:1})
    .mockResolvedValueOnce([]).mockResolvedValueOnce({canvasVersion:2})
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  const click=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(text))!.click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    click('HTTP 请求')
    await nextTick()
    const method=root.querySelector<HTMLSelectElement>('fieldset select')!
    method.value='POST'
    method.dispatchEvent(new Event('change'))
    await nextTick()
    const body=root.querySelectorAll('textarea')[2]
    body.value='{'
    body.dispatchEvent(new Event('input'))
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('请修正'))
    expect(api).toHaveBeenCalledTimes(2)
    body.value='{"id":"{{start.query}}","list":[false,0]}'
    body.dispatchEvent(new Event('input'))
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('已保存 v2'))
    expect(api.mock.calls[2][2].canvas.nodes[3].config).toMatchObject({method:'POST',body:JSON.parse(body.value)})
  }finally{app.unmount()}
})

it('M10-2a 恢复视口消除未保存标记，冲突取消后仍可试运行当前画布',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:order,canvasVersion:0}).mockResolvedValueOnce([])
    .mockResolvedValueOnce({canvasVersion:0})
    .mockRejectedValueOnce(Object.assign(Error('版本冲突'),{code:40901}))
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(false)
  vi.stubGlobal('fetch',vi.fn().mockRejectedValue(new TypeError('网络中断')))
  app.mount(root)
  const click=(label:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(label))!.click()
  const zoom=(label:string)=>root.querySelector<HTMLButtonElement>('[aria-label="'+label+'"]')!.click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('有订单号 · check'))
    expect(root.textContent).toContain('草稿 v0 · 已保存')
    zoom('放大')
    await nextTick()
    expect(root.textContent).toContain('草稿 v0 · 未保存')
    zoom('缩小')
    await nextTick()
    expect(root.textContent).toContain('草稿 v0 · 已保存')
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('没有需要保存的修改'))
    zoom('放大')
    click('保存草稿')
    await vi.waitFor(()=>expect(confirm).toHaveBeenCalledOnce())
    click('▷ 试运行')
    await nextTick()
    click('开始试运行')
    await vi.waitFor(()=>expect(root.textContent).toContain('连接中断'))
    expect(root.textContent).toContain('草稿 v0 · 未保存')
    expect(api).toHaveBeenCalledTimes(4)
    expect(fetch).toHaveBeenCalledOnce()
    expect(JSON.parse(vi.mocked(fetch).mock.calls[0][1]!.body as string)).toMatchObject({
      canvasVersion:0,canvas:{viewport:{zoom:1.1}}})
    vi.mocked(fetch).mockResolvedValueOnce(new Response(new ReadableStream()))
    click('▷ 试运行')
    await nextTick()
    click('开始试运行')
    await nextTick()
    click('中断运行')
    await vi.waitFor(()=>expect(root.textContent).toContain('已中断'))
    expect(root.textContent).toContain('草稿 v0 · 未保存')
    expect(fetch).toHaveBeenCalledTimes(2)
    expect(api).toHaveBeenCalledTimes(4)
  }finally{app.unmount();confirm.mockRestore();vi.unstubAllGlobals()}
})
