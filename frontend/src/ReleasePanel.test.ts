// @vitest-environment jsdom
import { createApp, nextTick } from 'vue'
import { expect, it, vi } from 'vitest'
import ReleasePanel from './ReleasePanel.vue'

const snapshot={releaseVersion:1,canvasVersion:1,createdAt:'2026-12-20T12:00:00Z',issues:['模型即将停用']}
const overview={active:1,canvasVersion:2,issues:[],history:[snapshot],keys:[],url:'/openapi/v1/chat-messages'}

function mount() {
  const api=vi.fn().mockResolvedValue(overview)
  const root=document.createElement('div')
  const app=createApp(ReleasePanel,{api,appId:'123'})
  app.mount(root)
  const click=async (label:string)=>{
    const button=Array.from(root.querySelectorAll('button')).find(b=>b.textContent===label)
    expect(button?.disabled).toBe(false)
    button!.click()
    await new Promise(resolve=>setTimeout(resolve,0))
  }
  return {api,root,app,click}
}

it('keeps the active warning separate and hides the once-only key on close',async()=>{
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(true)
  const {api,root,app,click}=mount()
  try {
    await vi.waitFor(()=>expect(root.textContent).toContain('线上依赖 · 模型即将停用'))
    expect(root.textContent).toContain('草稿 v2 · 未发现依赖异常')
    await click('发布与日志')
    api.mockResolvedValueOnce({apiKey:'test-once',warnings:[]})
    await click('发布已保存草稿 v2')
    expect(api).toHaveBeenCalledWith('apps/123/publish','POST',{canvasVersion:2})
    expect(root.querySelector('code')?.textContent).toBe('test-once')
    await click('收起')
    await click('发布与日志')
    expect(root.textContent).not.toContain('test-once')
  } finally { confirm.mockRestore(); app.unmount() }
})

it('loads API logs and displays node errors only for this application',async()=>{
  const {api,root,app,click}=mount()
  try {
    await vi.waitFor(()=>expect(root.textContent).toContain('线上 v1'))
    await click('发布与日志')
    const row={traceId:'trace-1',version:1,runType:'API',status:'FAILED',startedAt:snapshot.createdAt}
    api.mockResolvedValueOnce([row,{...row,traceId:'local',runType:'DEBUG',debugLocal:true},
      {...row,traceId:'saved',runType:'DEBUG',debugLocal:false},{...row,traceId:'console',runType:'CONSOLE'}])
    await click('日志')
    for(const label of ['业务 API · 发布版本 v1','内置测试 · 发布版本 v1','临时画布（基于草稿 v1）','草稿 v1'])
      expect(root.textContent).toContain(label)
    expect(root.querySelector('.tab[aria-pressed=true]')?.textContent).toBe('日志')
    expect(root.querySelector('.tab.primary')).toBeNull()
    expect(api).toHaveBeenCalledWith('logs?appId=123&page=1')
    api.mockResolvedValueOnce({...row,appId:'123',releaseVersion:1,nodes:[{nodeId:'m',code:'MODEL_DISABLED'}]})
    await click('详情')
    expect(root.textContent).toContain('MODEL_DISABLED')
    const calls=api.mock.calls.length
    await click('收起详情')
    expect(root.querySelector('.trace')).toBeNull()
    expect(root.textContent).toContain('trace-1')
    expect(api).toHaveBeenCalledTimes(calls)
    api.mockResolvedValueOnce({...row,appId:'123',releaseVersion:1,nodes:[{nodeId:'m',code:'MODEL_DISABLED'}]})
    await click('详情')
    expect(root.textContent).toContain('MODEL_DISABLED')
    api.mockResolvedValueOnce({...row,appId:'456',nodes:[]})
    await click('详情')
    await nextTick()
    expect(root.textContent).not.toContain('MODEL_DISABLED')
    expect(root.textContent).toContain('其他应用')
  } finally { app.unmount() }
})
