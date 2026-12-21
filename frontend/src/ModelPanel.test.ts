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
