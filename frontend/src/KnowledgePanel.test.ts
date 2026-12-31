// @vitest-environment jsdom
import {createApp,nextTick} from 'vue'
import {it,expect,vi} from 'vitest'
import KnowledgePanel from './KnowledgePanel.vue'
import {upstream,type Canvas} from './workflow/canvas'

it('M5-1/3 retries failed documents and searches with five hits by default',async()=>{
  const api=vi.fn().mockResolvedValueOnce([{kbId:'2',name:'手册'}])
    .mockResolvedValueOnce([{docId:'3',filename:'规则.md',status:'FAILED'}])
    .mockResolvedValueOnce([])
    .mockResolvedValueOnce(null)
    .mockResolvedValueOnce([{docId:'3',filename:'规则.md',status:'READY'}])
    .mockResolvedValueOnce([{metadata:{filename:'规则.md',docId:'3'},content:'提交申请表',score:1}])
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api,initialId:'2'})
  document.body.append(root)
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('失败'))
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='重试')!.click()
    await vi.waitFor(()=>expect(root.textContent).toContain('已就绪'))
    expect(api).toHaveBeenCalledWith('knowledge/2/documents/3/retry','POST')
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='检索测试')!.click()
    await nextTick()
    const input=root.querySelector<HTMLInputElement>('input[placeholder="输入问题"]')!
    input.value='如何请假'
    input.dispatchEvent(new Event('input'))
    await nextTick()
    input.form!.dispatchEvent(new Event('submit'))
    await vi.waitFor(()=>expect(root.textContent).toContain('提交申请表'))
    const hit=root.querySelector<HTMLDetailsElement>('details.hit')!
    expect(hit.open).toBe(false)
    expect(hit.querySelector('strong')?.textContent).toBe('规则.md')
    expect(hit.querySelector('.tag')?.textContent).toContain('1.0000')
    hit.querySelector('summary')!.click()
    await vi.waitFor(()=>expect(hit.open).toBe(true))
    expect(hit.querySelector('small')?.textContent).toContain('3')
    expect(hit.querySelector('.source')?.textContent).toBe('提交申请表')
    expect(api).toHaveBeenCalledWith('knowledge/2/retrieval-test','POST',{query:'如何请假',topK:5})
  }finally{app.unmount();root.remove()}
})
it('M5-3 exposes retrieval outputs',()=>{
  const canvas={nodes:[{type:'knowledgeRetrieval',id:'r'}],edges:[{source:'r',target:'m'}]} as Canvas
  expect(upstream(canvas,'m')).toEqual(['{{r.chunks}}','{{r.count}}'])
})

it('M5-4/5 requires confirmation and shows migration progress',async()=>{
  const base={kbId:'4',name:'甲',modelName:'A',embeddingModelId:'1',status:'LOCKED'}
  const api=vi.fn().mockResolvedValueOnce([base]).mockResolvedValueOnce([])
    .mockResolvedValueOnce([{id:'2',type:'EMBEDDING',name:'B'}])
    .mockResolvedValueOnce({previewId:'p',provider:'mock.invalid',fee:'费用未知',chunks:3,documents:1,tokens:60})
    .mockResolvedValueOnce(null).mockResolvedValueOnce([{...base,status:'MIGRATING',progress:50}])
    .mockResolvedValueOnce([]).mockResolvedValueOnce([{...base,status:'MIGRATING',progress:50}])
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api,initialId:'4'})
  const confirm=vi.spyOn(window,'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true)
  document.body.append(root)
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('已锁定'))
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='模型迁移')!.click()
    await nextTick()
    const select=root.querySelector<HTMLSelectElement>('[aria-label="迁移目标"]')!
    select.value='2'
    select.dispatchEvent(new Event('change'))
    await nextTick()
    await vi.waitFor(()=>expect(root.textContent).toContain('费用未知'))
    expect(api).toHaveBeenCalledWith('knowledge/4/migrations/preview','POST',{targetId:'2'})
    const button=Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='迁移知识库')!
    button.click()
    expect(button.disabled).toBe(true)
    expect(confirm).not.toHaveBeenCalled()
    root.querySelector<HTMLInputElement>('input[type=checkbox]')!.click()
    await nextTick()
    expect(button.disabled).toBe(false)
    button.click()
    expect(confirm).toHaveBeenCalledTimes(1)
    expect(api).toHaveBeenCalledTimes(4)
    expect(api.mock.calls.filter(([url])=>url.endsWith('/migrations'))).toHaveLength(0)
    button.click()
    expect(confirm).toHaveBeenCalledTimes(2)
    await vi.waitFor(()=>expect(root.textContent).toContain('50%'))
    expect(api).toHaveBeenCalledWith('knowledge/4/migrations','POST',{targetId:'2',confirmed:true,previewId:'p'})
    expect(root.querySelector<HTMLInputElement>('input[type=file]')!.disabled).toBe(true)
  }finally{confirm.mockRestore();app.unmount();root.remove()}
})

it('M9-3 取消预览不启动迁移，更换目标后重新确认',async()=>{
  const api=vi.fn().mockResolvedValueOnce([{kbId:'4',name:'手册',embeddingModelId:'1',status:'ACTIVE'}])
    .mockResolvedValueOnce([]).mockResolvedValueOnce(['2','3'].map(id=>({id,name:id,type:'EMBEDDING'})))
    .mockResolvedValueOnce({previewId:'first',provider:'first.invalid',documents:1,chunks:3,tokens:60,
      price:'0',currency:'CNY',unit:1000,fee:'CNY 0'})
    .mockResolvedValueOnce({previewId:'second',provider:'second.invalid',documents:1,chunks:3,tokens:60,fee:'费用未知'})
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api,initialId:'4'})
  document.body.append(root)
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.querySelectorAll('[aria-label="迁移目标"] option')).toHaveLength(3))
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='模型迁移')!.click()
    await nextTick()
    const select=root.querySelector<HTMLSelectElement>('[aria-label="迁移目标"]')!
    select.value='2'
    select.dispatchEvent(new Event('change'))
    await vi.waitFor(()=>expect(root.textContent).toContain('CNY 0'))
    expect(root.querySelector('.metrics')?.textContent).toContain('估算 Token60')
    root.querySelector<HTMLInputElement>('input[type=checkbox]')!.click()
    await nextTick()
    expect(root.querySelector<HTMLButtonElement>('.estimate .primary')!.disabled).toBe(false)
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='取消')!.click()
    await nextTick()
    expect(root.textContent).not.toContain('CNY 0')
    select.value='3'
    select.dispatchEvent(new Event('change'))
    await vi.waitFor(()=>expect(root.textContent).toContain('费用未知'))
    expect(root.querySelector('.estimate')?.textContent).toContain('second.invalid')
    expect(root.querySelector<HTMLInputElement>('input[type=checkbox]')!.checked).toBe(false)
    expect(api.mock.calls.filter(([url])=>url.endsWith('/migrations'))).toHaveLength(0)
  }finally{app.unmount();root.remove()}
})

it('M9-3 知识库卡片按四种状态筛选并保留文档数',async()=>{
  const rows=['ACTIVE','DEPRECATING','LOCKED','MIGRATING'].map((status,i)=>({
    kbId:String(i+1),name:'知识库'+i,status,modelName:'向量模型',documentCount:i+1
  }))
  const api=vi.fn().mockResolvedValueOnce(rows).mockResolvedValueOnce([])
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api})
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.querySelectorAll('.library')).toHaveLength(4))
    const tabs=Array.from(root.querySelectorAll<HTMLButtonElement>('.tabs button'))
    expect(tabs.map(b=>b.textContent)).toEqual(['全部','正常','即将停用','已锁定','迁移中'])
    for(const [i,button] of tabs.slice(1).entries()){
      button.click()
      await nextTick()
      expect(root.querySelectorAll('.library')).toHaveLength(1)
      expect(root.querySelector('.library h3')?.textContent).toBe('知识库'+i)
      expect(root.querySelector('.meta')?.textContent).toContain((i+1)+' 份文档')
    }
    expect(api).toHaveBeenCalledTimes(2)
  }finally{app.unmount()}
})
