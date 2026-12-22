// @vitest-environment jsdom
import {createApp,nextTick} from 'vue'
import {createPinia} from 'pinia'
import {it,vi,expect} from 'vitest'
import Editor from './Editor.vue'
import sample from './sample.json'

// Keep the X6 model while replacing the SVG view in jsdom.
vi.mock('@antv/x6',async importOriginal=>{
  const x6=await importOriginal<typeof import('@antv/x6')>()
  class Headless extends x6.Model {
    static registerNode=x6.Graph.registerNode.bind(x6.Graph)
    constructor(){super();Object.assign(this,{translate:()=>({tx:0,ty:0})})}
    getCellById(id:string){return this.getCell(id)}
    zoomTo(){}
    zoom(){return 1}

  }
  return {...x6,Graph:Headless}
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
    click('＋ 大语言模型')
    await nextTick()
    expect(root.querySelector('select')?.value).toBe('456')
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
