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
    .mockResolvedValueOnce([{metadata:{filename:'规则.md'},content:'提交申请表',score:1}])
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api})
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('失败'))
    Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='重试')!.click()
    await vi.waitFor(()=>expect(root.textContent).toContain('已就绪'))
    expect(api).toHaveBeenCalledWith('knowledge/2/documents/3/retry','POST')
    const input=root.querySelector<HTMLInputElement>('input[placeholder="输入问题"]')!
    input.value='如何请假'
    input.dispatchEvent(new Event('input'))
    await nextTick()
    input.form!.dispatchEvent(new Event('submit'))
    await vi.waitFor(()=>expect(root.textContent).toContain('提交申请表'))
    expect(api).toHaveBeenCalledWith('knowledge/2/retrieval-test','POST',{query:'如何请假',topK:5})
  }finally{app.unmount()}
})
it('M5-3 exposes retrieval outputs',()=>{
  const canvas={nodes:[{type:'knowledgeRetrieval',id:'r'}],edges:[{source:'r',target:'m'}]} as Canvas
  expect(upstream(canvas,'m')).toEqual(['{{r.chunks}}','{{r.count}}'])
})

it('M5-4/5 requires confirmation and shows migration progress',async()=>{
  const base={kbId:'4',name:'甲',modelName:'A',embeddingModelId:'1',status:'LOCKED'}
  const api=vi.fn().mockResolvedValueOnce([base]).mockResolvedValueOnce([])
    .mockResolvedValueOnce([{id:'2',type:'EMBEDDING',name:'B'}])
    .mockResolvedValueOnce(null).mockResolvedValueOnce([{...base,status:'MIGRATING',progress:50}])
    .mockResolvedValueOnce([]).mockResolvedValueOnce([{...base,status:'MIGRATING',progress:50}])
  const root=document.createElement('div')
  const app=createApp(KnowledgePanel,{api})
  const confirm=vi.spyOn(window,'confirm').mockReturnValueOnce(false).mockReturnValueOnce(true)
  app.mount(root)
  try{
    await vi.waitFor(()=>expect(root.textContent).toContain('已锁定'))
    const select=root.querySelector<HTMLSelectElement>('[aria-label="迁移目标"]')!
    select.value='2'
    select.dispatchEvent(new Event('change'))
    await nextTick()
    const button=Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='迁移知识库')!
    button.click()
    expect(api).toHaveBeenCalledTimes(3)
    button.click()
    await vi.waitFor(()=>expect(root.textContent).toContain('50%'))
    expect(api).toHaveBeenCalledWith('knowledge/4/migrations','POST',{targetId:'2',confirmed:true})
    expect(root.querySelector<HTMLInputElement>('input[type=file]')!.disabled).toBe(true)
  }finally{confirm.mockRestore();app.unmount()}
})
