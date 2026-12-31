// @vitest-environment jsdom
import { createApp, nextTick } from 'vue'
import { expect, it, vi } from 'vitest'
import ModelPanel from './ModelPanel.vue'

it('clears credentials on provider change and after activation', async () => {
  const api = vi.fn().mockResolvedValue([])
  const root = document.createElement('div')
  const app = createApp(ModelPanel, { api })
  app.mount(root)
  try {
    await nextTick()
    const password = root.querySelector<HTMLInputElement>('input[type=password]')!
    const type = root.querySelector('select')!
    const fill = (input:HTMLInputElement) => {
      input.value = 'test'
      input.dispatchEvent(new Event('input'))
    }
    fill(password)
    type.value = 'EMBEDDING'
    type.dispatchEvent(new Event('change'))
    await nextTick()
    expect(password.value).toBe('')
    fill(root.querySelector('input')!)
    fill(password)
    const submitter = root.querySelector<HTMLButtonElement>('button[value=save]')!
    root.querySelector('form')!.dispatchEvent(new SubmitEvent('submit',{submitter,cancelable:true}))
    await vi.waitFor(()=>expect(api).toHaveBeenCalledTimes(3))
    expect(api.mock.calls[1]?.[2]).toMatchObject({type:'EMBEDDING',modelName:'text-embedding-v4'})
    expect(password.value).toBe('')
  } finally { app.unmount() }
})

it('requires a replacement when scheduling the default and sends a timestamp and version', async () => {
  const model = {id:'101',type:'CHAT',name:'A',status:'ACTIVE',isDefault:true,planVersion:4}
  const api = vi.fn().mockResolvedValue([model,{...model,id:'102',name:'B',isDefault:false},
    {...model,id:'103',type:'EMBEDDING'},{...model,id:'104',isDefault:false,status:'DISABLED'}])
  const root = document.createElement('div')
  const app = createApp(ModelPanel,{api})
  app.mount(root)
  try {
    await vi.waitFor(()=>expect(root.querySelectorAll('article')).toHaveLength(4))
    const article = root.querySelector('article')!
    article.querySelector('button')!.click()
    await nextTick()
    const select = article.querySelector('select')!
    expect(Array.from(select.options,o=>o.value)).toEqual(['','102'])
    select.value='102'
    select.dispatchEvent(new Event('change'))
    const [time, reason] = article.querySelectorAll('input')
    time!.value='2035-01-01T10:30'
    reason!.value='下线'
    for (const el of [time!,reason!]) el.dispatchEvent(new Event('input'))
    article.querySelector('form')!.dispatchEvent(new Event('submit',{cancelable:true}))
    await vi.waitFor(()=>expect(api).toHaveBeenCalledWith('models/101/lifecycle','POST',{
      action:'SCHEDULE',planVersion:4,replacementId:'102',reason:'下线',disableAt:new Date(time!.value).toISOString()
    }))
  } finally { app.unmount() }
})

it('M9-2 拒绝重复与越界提醒，保留输入并按时间戳提交',async()=>{
  const model={id:'42',name:'客服',type:'CHAT',planVersion:2,status:'ACTIVE'}
  const api=vi.fn().mockResolvedValue([model])
  const root=document.createElement('div')
  const app=createApp(ModelPanel,{api})
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.querySelector('article')).not.toBeNull())
    const click=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent===text)!.click()
    click('计划停用')
    await nextTick()
    click('＋ 添加提醒')
    click('＋ 添加提醒')
    await nextTick()
    const inputs=root.querySelectorAll<HTMLInputElement>('.plan input')
    function fill(i:number,value:string){
      inputs[i].value=value
      inputs[i].dispatchEvent(new Event('input'))
    }
    fill(0,'2090-05-01T00:00')
    fill(1,'下线')
    fill(2,'2090-04-01T00:00')
    fill(3,'2090-04-01T00:00')
    const submit=()=>root.querySelector('.plan')!.dispatchEvent(new Event('submit',{cancelable:true}))
    submit()
    await vi.waitFor(()=>expect(root.textContent).toContain('提醒时间不能重复'))
    fill(3,'2090-05-01T00:00')
    submit()
    await vi.waitFor(()=>expect(root.textContent).toContain('早于截止时间'))
    expect(api.mock.calls.filter(c=>c[1]==='POST')).toHaveLength(0)
    fill(3,'2090-04-20T00:00')
    submit()
    await vi.waitFor(()=>expect(api).toHaveBeenCalledWith('models/42/lifecycle','POST',
      expect.objectContaining({reason:'下线',reminders:[2,3].map(i=>new Date(inputs[i].value).toISOString())})))
  }finally{app.unmount()}
})

it('M9-2 影响明细按需请求、行内折叠、刷新后失效',async()=>{
  const api=vi.fn(async (path:string)=>path==='models'?[{id:'7',name:'客服',status:'ACTIVE',type:'CHAT',disableAt:null}]:
    {start:'2026-01-01',end:'2026-01-08',references:[{source:'LIVE',resourceId:'1',name:'应用'}]})
  const root=document.createElement('div')
  const app=createApp(ModelPanel,{api:api as unknown as <T>(path:string)=>Promise<T>})
  app.mount(root)
  const click=async(text:string)=>{
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent===text)!.click()
    await nextTick()
  }
  try{
    await vi.waitFor(()=>expect(root.querySelector('article')).not.toBeNull())
    expect(api).toHaveBeenCalledTimes(1)
    await click('查看影响')
    await vi.waitFor(()=>expect(root.querySelector('article details')?.hasAttribute('open')).toBe(false))
    await click('收起影响')
    await click('查看影响')
    expect(api).toHaveBeenCalledTimes(2)
    await click('刷新')
    await vi.waitFor(()=>expect(root.querySelector('.impact')).toBeNull())
    await click('查看影响')
    expect(api.mock.calls.filter(([path])=>path.endsWith('/impact'))).toHaveLength(2)
  }finally{app.unmount()}
})
