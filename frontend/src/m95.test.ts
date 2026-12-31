// @vitest-environment jsdom
import {it,expect,vi} from 'vitest'
import {createApp,nextTick} from 'vue'
import {example,inputs} from './callInput'
import CallTest from './CallTest.vue'
import BatchRepair from './BatchRepair.vue'

const form={releaseVersion:3,variables:[{name:'q',type:'string',required:true,hasDefault:false}]}
it('M9-5 示例只用占位符，空串与缺省分开，保留 JSON 类型',()=>{
  expect(example(form,'streaming')).toContain('Bearer <APP_API_KEY>')
  expect(()=>inputs(form.variables,{},[])).toThrow('q')
  expect(inputs(form.variables,{},['q'])).toEqual({q:''})
  const fields=['boolean','number','object','array'].map(type=>({name:type,type,required:false,hasDefault:true}))
  expect(inputs(fields,{boolean:'false',number:'0',object:'{}',array:'[]'},[])).toEqual({boolean:false,number:0,object:{},array:[]})
  expect(()=>inputs(fields,{array:'{}'},[])).toThrow('array')
  expect(inputs(fields,{},[])).toEqual({})
})
function click(root:HTMLElement,name:string){
  const b=[...root.querySelectorAll('button')].find(b=>b.textContent===name)!
  expect(b.disabled).toBe(false)
  b.click()
}
for(const conflict of [true,false])it('M9-5 '+(conflict?'冲突保留输入并禁止重发':'流式终态替换增量并跳转日志'),async()=>{
  const api=vi.fn().mockResolvedValueOnce(form).mockResolvedValue({appId:'5',releaseVersion:3,durationMs:19})
  const trace=vi.fn()
  const frames='event: workflowStarted\ndata: {"traceId":"x"}\n\nevent: textChunk\ndata: {"text":"回答"}\n\nevent: workflowFinished\ndata: {"result":{"answer":"回答"},"durationMs":19,"traceId":"x"}\n\n'
  const fetcher=vi.fn().mockResolvedValue(conflict?Response.json({message:'版本冲突'},{status:409}):new Response(frames,{headers:{'Content-Type':'text/event-stream'}}))
  vi.stubGlobal('fetch',fetcher)
  const root=document.createElement('div')
  const app=createApp(CallTest,{appId:'5',api,active:3,token:'login-only',examples:false,onTrace:trace})
  try{
    app.mount(root)
    await vi.waitFor(()=>expect(root.querySelector('textarea')).toBeTruthy())
    const q=root.querySelector('textarea')!
    q.value='测试'
    q.dispatchEvent(new Event('input'))
    click(root,'流式')
    await nextTick()
    click(root,'发送请求')
    await vi.waitFor(()=>expect(root.textContent).toContain(conflict?'版本冲突':'执行成功'))
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({inputs:{q:'测试'},responseMode:'streaming',expectedReleaseVersion:3})
    if(conflict){
      expect(q.value).toBe('测试')
      expect(root.querySelector('fieldset')?.disabled).toBe(true)
    }else{
      expect(root.querySelector('pre')?.textContent).toBe('回答')
      click(root,'查看运行日志')
      expect(trace).toHaveBeenCalledWith('x')
    }
  }finally{app.unmount();vi.unstubAllGlobals()}
})
it('M9-5 未经勾选不可替换，部分成功后仅重新预览失败项',async()=>{
  const rows=['1','2'].map(appId=>({appId,name:'应用'+appId,canvasVersion:4,liveSources:['7'],
    nodes:[{nodeId:'m',name:'模型',sourceId:'7',source:'原配置'}]}))
  const api=vi.fn(async(path:string,_method?:string,body?:unknown)=>{
    if(path==='models/available')return [{id:'8',name:'新配置',type:'CHAT'}]
    if(path.endsWith('preview'))return (body as {appIds:string[]}).appIds.length?[rows[1]]:rows
    return [{appId:'1',success:true,canvasVersion:5},{appId:'2',success:false,message:'冲突'}]
  })
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(true)
  // jsdom only dispatches the checkbox change event for connected inputs.
  const root=document.body.appendChild(document.createElement('div'))
  const app=createApp(BatchRepair,{api})
  app.component('RouterLink',{template:'<a><slot/></a>'})
  try{
    app.mount(root)
    await vi.waitFor(()=>expect(root.querySelectorAll('input[type=checkbox]')).toHaveLength(2))
    const target=root.querySelectorAll('select')[1]
    target.value='8';target.dispatchEvent(new Event('change'))
    await nextTick()
    expect(root.querySelector<HTMLButtonElement>('.primary')?.disabled).toBe(true)
    const boxes=root.querySelectorAll<HTMLInputElement>('input[type=checkbox]')
    for(const box of boxes){
      expect(box.matches(':disabled')).toBe(false)
      box.click()
      await nextTick()
      expect(box.checked).toBe(true)
    }
    expect(root.textContent).toContain('已选 2 个应用 · 2 个节点')
    click(root,'确认替换')
    await vi.waitFor(()=>expect(root.textContent).toContain('冲突'))
    expect(api).toHaveBeenCalledWith('apps/model-replacements/apply','POST',{
      sourceId:'7',targetId:'8',applications:rows.map(r=>({appId:r.appId,canvasVersion:4,nodeIds:['m']}))
    })
    click(root,'仅重新预览失败项')
    expect(api).toHaveBeenCalledWith('apps/model-replacements/preview','POST',{appIds:['2']})
    await vi.waitFor(()=>expect(root.querySelectorAll('input[type=checkbox]')).toHaveLength(1))
    expect(root.textContent).not.toContain('应用1')
    expect(root.textContent).toContain('应用2')
  }finally{app.unmount();root.remove();confirm.mockRestore()}
})
