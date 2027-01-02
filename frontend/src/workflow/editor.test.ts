// @vitest-environment jsdom
import {createApp,nextTick} from 'vue'
import {createPinia} from 'pinia'
import {it,vi,expect} from 'vitest'
import Editor from './Editor.vue'
import borrow from '../../../docs/development/m10-borrow.json'
import sample from './sample.json'
import order from '../../../backend/flowmind-server/src/test/resources/m6-order.json'
import {candidates,checkDraft,shape,upstream,type Canvas} from './canvas'

// Keep the X6 model while replacing the SVG view in jsdom.
const harness:{graph?:import('@antv/x6').Model}={}
vi.mock('@antv/x6',async importOriginal=>{
  const x6=await importOriginal<typeof import('@antv/x6')>()
  class Headless extends x6.Model {
    static registerNode=x6.Graph.registerNode.bind(x6.Graph)
    constructor(){super();harness.graph=this;Object.assign(this,{translate:()=>({tx:0,ty:0})})}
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

it('M10-3 校验解析输入、字段及下游引用，重命名不自动改接',()=>{
  const c=structuredClone(sample) as Canvas
  const parse=c.nodes[1]
  parse.type='jsonParse'
  const f={name:'stock',path:'[0].items[1].stock',type:'number',required:true}
  parse.config={input:'{{start.query}}',fields:[f]}
  c.nodes[2].config.output='库存 {{reply.stock}}'
  expect(checkDraft(c)).toEqual([])
  expect(upstream(c,'end')).toContain('{{reply.stock}}')
  for(const output of ['{{reply.stock}}','库存 {{reply.stock.n}}']){
    c.nodes[2].config.output=output
    expect(checkDraft(c)[0].id).toBe('end')
  }
  c.nodes[2].config.output='库存 {{reply.stock}}'
  expect(shape(parse).ports.items.map(p=>p.id)).toEqual(['input','output'])
  for(const bad of ['{{reply.stock}}','前缀{{start.query}}','{{start.query}}{{start.query}}']){
    parse.config.input=bad
    expect(checkDraft(c)[0].id).toBe('reply')
  }
  parse.config.input='{{start.query}}'
  for(const path of ['a..b','[1234567890]','$.x','a[*]','a'+'.b'.repeat(32)]){
    parse.config.fields=[{...f,path}]
    expect(checkDraft(c)[0].message).toContain('第 1 行')
  }
  for(const name of ['stock','usage','constructor','__proto__','prototype','a'.repeat(65)]){
    parse.config.fields=[f,{...f,name}]
    expect(checkDraft(c)[0].message).toContain('第 2 行')
  }
  parse.config.fields=[{...f,name:'qty'}]
  expect(checkDraft(c)[0].id).toBe('end')
  expect(c.nodes[2].config.output).toBe('库存 {{reply.stock}}')
  parse.config.fields=[]
  expect(checkDraft(c).map(i=>i.id)).toEqual(['reply','end'])
})

it('M10-3 从数据处理添加解析节点，保留字段类型、必填开关和路径',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:sample,canvasVersion:1})
    .mockResolvedValueOnce([]).mockResolvedValueOnce({canvasVersion:2})
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  const click=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(text))!.click()
  document.body.append(root)
  const fill=(placeholder:string,value:string)=>{
    const input=root.querySelector<HTMLInputElement>('input[placeholder="'+placeholder+'"]')!
    input.value=value
    input.dispatchEvent(new Event('input'))
  }
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    click('JSON 解析')
    await nextTick()
    fill('单个完整变量引用','{{start.query}}')
    fill('items[0].stock','items[0].n')
    fill('stock','stock')
    const select=root.querySelector<HTMLSelectElement>('fieldset select')!
    select.value='number'
    select.dispatchEvent(new Event('change'))
    const required=root.querySelector<HTMLInputElement>('fieldset input[type="checkbox"]')!
    expect(required.checked).toBe(true)
    required.click()
    await nextTick()
    expect(required.checked).toBe(false)
    click('添加字段')
    await nextTick()
    expect(root.textContent).toContain('字段 2')
    const buttons=root.querySelectorAll<HTMLButtonElement>('fieldset button')
    Array.from(buttons).filter(b=>b.textContent==='移除字段')[1].click()
    await nextTick()
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('已保存 v2'))
    const node=api.mock.calls[2][2].canvas.nodes[3]
    expect(node.type).toBe('jsonParse')
    expect(node.config).toEqual({input:'{{start.query}}',fields:[{name:'stock',path:'items[0].n',type:'number',required:false}]})
  }finally{app.unmount();root.remove()}
})

it('M10-4 校验模型、提取描述和动态输出引用',()=>{
  const c=structuredClone(sample) as Canvas
  const node=c.nodes[1]
  node.type='parameterExtractor'
  const f={name:'quantity',description:'台数',type:'number',required:true}
  node.config={modelId:'1',input:'需求 {{start.query}}',fields:[f]}
  c.nodes[2].config.output='数量 {{reply.quantity}}'
  expect(checkDraft(c)).toEqual([])
  expect(upstream(c,'end')).toContain('{{reply.quantity}}')
  expect(upstream(c,'end')).not.toContain('{{reply.usage}}')
  for(const modelId of ['0','','-1','9223372036854775808']){
    node.config.modelId=modelId
    expect(checkDraft(c)[0].id).toBe('reply')
  }
  node.config.modelId='1'
  for(const description of [' ','a'.repeat(257)]){
    f.description=description
    expect(checkDraft(c)[0].message).toContain('第 1 行')
  }
  f.description='台数'
  f.name='qty'
  expect(checkDraft(c)[0].id).toBe('end')
  node.config.fields=[f,{...f}]
  expect(checkDraft(c)[0].message).toContain('第 2 行')
})

it('M10-4 智能处理添加参数提取器并保存模型及描述',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:sample,canvasVersion:1})
    .mockResolvedValueOnce([{type:'CHAT',isDefault:true,id:'7',name:'模拟模型'}]).mockResolvedValueOnce({canvasVersion:2})
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  document.body.append(root)
  const click=(s:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent?.includes(s))!.click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    click('参数提取器')
    await nextTick()
    expect(root.textContent).toContain('可能计费')
    expect(root.textContent).toContain('模拟模型')
    const fill=(selector:string,value:string)=>{
      const field=root.querySelector<HTMLInputElement>('fieldset '+selector)!
      field.value=value
      field.dispatchEvent(new Event('input'))
    }
    fill('textarea[rows="4"]','{{start.query}}')
    fill('textarea[maxlength="256"]','设备名称')
    fill('input[maxlength="64"]','device')
    await nextTick()
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('已保存 v2'))
    const node=api.mock.calls[2][2].canvas.nodes[3]
    expect(node.type).toBe('parameterExtractor')
    expect(node.config).toEqual({modelId:'7',input:'{{start.query}}',fields:[{name:'device',description:'设备名称',type:'string',required:true}]})
  }finally{app.unmount();root.remove()}
})

it('M10-5 分类器端口按实例校验，聚合后仅暴露公共变量',()=>{
  const canvas=structuredClone(borrow) as Canvas
  const route=canvas.nodes[1]
  expect(checkDraft(canvas)).toEqual([])
  expect(upstream(canvas,'end')).toContain('{{route.categoryId}}')
  expect(upstream(canvas,'end')).not.toContain('{{extract.quantity}}')
  expect(shape(route).ports.items.map(p=>p.id)).toEqual(['input','c_rules','c_apply','other'])
  route.config.categories![1].name=' 规定咨询 '
  expect(checkDraft(canvas).some(e=>e.message.includes('唯一'))).toBe(true)
  canvas.edges[1].sourcePort='true'
  expect(checkDraft(canvas).some(e=>e.message.includes('端口'))).toBe(true)
})

it('M10-5 重排保留连线，删除确认只影响对应出口',async()=>{
  const api=vi.fn().mockResolvedValueOnce({canvas:structuredClone(borrow),canvasVersion:1})
    .mockResolvedValueOnce([{type:'CHAT',id:'1',name:'测试'}]).mockResolvedValueOnce({canvasVersion:2})
  const root=document.createElement('div')
  const app=createApp(Editor,{appId:'12',api,token:'test'}).use(createPinia())
  app.mount(root)
  document.body.append(root)
  const confirm=vi.spyOn(window,'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true)
  const click=(s:string,index=0)=>Array.from(root.querySelectorAll('button')).filter(b=>b.textContent?.includes(s))[index].click()
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('v1'))
    const current=harness.graph!
    const cell=current.getCell('route')
    if(!cell.isNode())throw Error()
    current.trigger('cell:click' as never,{cell} as never)
    await nextTick()
    click('上移',1)
    await nextTick()
    expect(cell.getPorts().map(p=>p.id)).toEqual(['input','c_apply','c_rules','other'])
    expect(current.getEdges().find(e=>e.id==='e2')?.getSourcePortId()).toBe('c_rules')
    click('删除类别',1)
    expect(confirm).toHaveBeenCalledWith(expect.stringContaining('e2'))
    expect(current.getCell('e2')).toBeTruthy()
    click('删除类别',1)
    await nextTick()
    expect(current.getCell('e2')).toBeFalsy()
    expect(current.getCell('rules')).toBeTruthy()
    click('添加类别')
    await nextTick()
    expect(cell.getPorts()[2].id).toMatch(/^c_[a-f0-9]{32}$/)
    click('保存草稿')
    await vi.waitFor(()=>expect(root.textContent).toContain('已保存 v2'))
    const saved=api.mock.calls[2][2].canvas as Canvas
    expect(saved.edges).toEqual(borrow.edges.filter(e=>e.id!=='e2'))
    expect(shape(saved.nodes[1]).ports.items.map(p=>p.id)).toEqual(cell.getPorts().map(p=>p.id))
  }finally{confirm.mockRestore();app.unmount();root.remove()}
})
