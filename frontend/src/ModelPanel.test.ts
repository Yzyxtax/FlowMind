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
