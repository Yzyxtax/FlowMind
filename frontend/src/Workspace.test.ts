// @vitest-environment jsdom
import { createApp, nextTick } from 'vue'
import { createMemoryHistory } from 'vue-router'
import { afterEach, expect, it, vi } from 'vitest'
import App from './App.vue'
import { workspaceRouter } from './router'

vi.mock('./workflow/Editor.vue',()=>({default:{template:'<div>画布</div>'}}))
const root = document.createElement('div')
const response = (data:unknown,status=200) => Response.json({data},{status})
const fetchMock = vi.fn(async()=>response([]))
let unmount:()=>void

async function mount(role:string,path='/apps') {
  vi.stubGlobal('fetch',fetchMock)
  if(role) sessionStorage.setItem('session',JSON.stringify({role,username:'viewer',token:'mock'}))
  const router = workspaceRouter(createMemoryHistory())
  await router.push(path)
  const app = createApp(App).use(router)
  app.mount(root)
  unmount = ()=>app.unmount()
  await nextTick()
  return router
}
afterEach(()=>{
  unmount()
  sessionStorage.clear()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  fetchMock.mockClear()
})

it('M9-1 未登录深链接跳转登录且不加载业务数据',async()=>{
  const router=await mount('','/apps/42')
  expect(router.currentRoute.value.path).toBe('/login')
  expect(root.querySelector('nav')).toBeNull()
  expect(fetchMock).not.toHaveBeenCalled()
})
it('M9-1 开发者不能从地址栏直达管理路由',async()=>{
  const router=await mount('DEVELOPER','/users')
  await router.push('/models')
  expect(router.currentRoute.value.path).toBe('/apps')
  expect(root.querySelector('nav')?.textContent).not.toContain('平台管理')
  expect(fetchMock).toHaveBeenCalledTimes(1)
  expect(fetchMock.mock.calls[0]).toContain('/api/v1/apps')
})
it('M9-1 管理员保留工作空间和管理入口，画布全屏可返回',async()=>{
  const router=await mount('ADMIN','/users')
  expect(root.querySelectorAll('.rail nav a')).toHaveLength(5)
  await router.push('/apps/42')
  expect(root.querySelector('.rail')).toBeNull()
  expect(root.querySelector('header a')?.textContent).toContain('返回我的应用')
})
it('M9-1 取消离开保留输入，刷新受保护，明确放弃后才跳转',async()=>{
  const router=await mount('DEVELOPER')
  await vi.waitFor(()=>expect(root.textContent).toContain('还没有应用'))
  const create=Array.from(root.querySelectorAll<HTMLButtonElement>('.heading button')).find(b=>b.textContent?.includes('创建应用'))
  expect(create?.disabled).toBe(false)
  create!.click()
  await nextTick()
  const input=root.querySelector<HTMLInputElement>('form input')!
  input.value='待保存'
  input.dispatchEvent(new Event('input'))
  const confirm=vi.spyOn(window,'confirm').mockReturnValue(false)
  await router.push('/notices')
  expect(router.currentRoute.value.path).toBe('/apps')
  expect(input.value).toBe('待保存')
  expect(root.querySelector('form input')).toBe(input)
  expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(false)
  confirm.mockReturnValue(true)
  await router.push('/notices')
  expect(router.currentRoute.value.path).toBe('/notices')
  expect(window.dispatchEvent(new Event('beforeunload',{cancelable:true}))).toBe(true)
})
it('M9-1 按真实发布摘要筛选应用，搜索和清除条件不重复请求',async()=>{
  fetchMock.mockResolvedValueOnce(response([{id:'1',name:'订单查询'},{id:'2',name:'制度问答'}]))
    .mockResolvedValueOnce(response({active:1,history:[{releaseVersion:1,issues:[]}],issues:[],canvasVersion:1}))
    .mockResolvedValueOnce(response({active:null,history:[],issues:[],canvasVersion:0}))
  await mount('DEVELOPER')
  await vi.waitFor(()=>expect(root.textContent).toContain('线上 v1'))
  const cards=root.querySelectorAll('article')
  root.querySelectorAll('button[aria-pressed]')[1].dispatchEvent(new MouseEvent('click'))
  await nextTick()
  expect(cards[0].style.display).not.toBe('none')
  expect(cards[1].style.display).toBe('none')
  const search=root.querySelector<HTMLInputElement>('input[type=search]')!
  search.value='制度'
  search.dispatchEvent(new Event('input'))
  await nextTick()
  expect(root.textContent).toContain('暂无匹配的应用')
  root.querySelector<HTMLButtonElement>('[role=status] button')!.click()
  await nextTick()
  expect(cards[1].style.display).not.toBe('none')
  expect(fetchMock).toHaveBeenCalledTimes(3)
})
it('M9-1 加载失败可以重试，空态与错误互斥',async()=>{
  fetchMock.mockRejectedValueOnce(new TypeError())
  await mount('DEVELOPER')
  await vi.waitFor(()=>expect(root.querySelector('[role=alert]')).toBeTruthy())
  expect(root.textContent).not.toContain('还没有应用')
  root.querySelector<HTMLButtonElement>('[role=alert] button')!.click()
  await vi.waitFor(()=>expect(root.textContent).toContain('还没有应用'))
  expect(fetchMock).toHaveBeenCalledTimes(2)
})
it('M9-1 登录失效清空会话并返回登录页',async()=>{
  fetchMock.mockResolvedValueOnce(response(null,401))
  const router=await mount('ADMIN')
  await vi.waitFor(()=>expect(router.currentRoute.value.path).toBe('/login'))
  expect(sessionStorage.getItem('session')).toBeNull()
  expect(root.querySelector('.rail')).toBeNull()
})

it('M9-2 管理员登录后默认进入模型管理',async()=>{
  fetchMock.mockResolvedValueOnce(response({role:'ADMIN',username:'admin',token:'mock'}))
  const router=await mount('','/login')
  const inputs=root.querySelectorAll<HTMLInputElement>('form input')
  for(const input of inputs){
    input.value=input.type==='password'?'test-only':'admin'
    input.dispatchEvent(new Event('input'))
  }
  root.querySelector('form')!.dispatchEvent(new Event('submit',{cancelable:true}))
  await vi.waitFor(()=>expect(router.currentRoute.value.path).toBe('/models'))
  expect(fetchMock.mock.calls[1]).toContain('/api/v1/models')
})
it('M9-2 账号独立分页、命中展开、清空恢复与重新启用',async()=>{
  localStorage.setItem('flowmind.pageSize.users','8')
  const users=Array.from({length:18},(_,i)=>({id:String(i+1),enabled:i<9,username:'dev'+i}))
  fetchMock.mockResolvedValueOnce(response(users))
  await mount('ADMIN','/users')
  await vi.waitFor(()=>expect(root.querySelector('.toggle')).not.toBeNull())
  const button=(text:string)=>Array.from(root.querySelectorAll('button')).find(b=>b.textContent===text)!
  expect(root.querySelector<HTMLInputElement>('[aria-label="每页条数"]')?.value).toBe('8')
  localStorage.removeItem('flowmind.pageSize.users')
  button('下一页').click()
  await nextTick()
  expect(root.textContent).toContain('dev8')
  const search=root.querySelector<HTMLInputElement>('input[type=search]')!
  async function find(value:string){
    search.value=value
    search.dispatchEvent(new Event('input'))
    await nextTick()
  }
  await find('dev17')
  expect(root.querySelector('.toggle')?.getAttribute('aria-expanded')).toBe('true')
  await find('')
  expect(root.querySelector('.toggle')?.getAttribute('aria-expanded')).toBe('false')
  expect(root.textContent).toContain('dev8')
  await find('dev17')
  vi.spyOn(window,'confirm').mockReturnValue(true)
  button('恢复账号').click()
  await vi.waitFor(()=>expect(fetchMock.mock.calls[1]).toContain('/api/v1/users/18/enable'))
})
it('M9-2 通知区分已读与已处理并隐藏无权访问入口',async()=>{
  fetchMock.mockResolvedValueOnce(response([
    {key:'old',body:'旧通知',read:true,createdAt:'2026-01-01'},
    {key:'new',body:'模型停用',read:false,createdAt:'2026-01-02',
      targets:[{kind:'app',id:'41',state:'线上仍受影响，请重新发布'},{kind:'kb',id:null,state:'无访问权限'}]}
  ]))
  await mount('DEVELOPER','/notices')
  await vi.waitFor(()=>expect(root.textContent).toContain('无访问权限'))
  const links=Array.from(root.querySelectorAll('.target a'),a=>a.getAttribute('href'))
  expect(links).toHaveLength(2)
  expect(links.some(h=>h?.endsWith('/apps/41'))).toBe(true)
  expect(links.some(h=>h?.endsWith('/apps?repair=41'))).toBe(true)
  expect(links.some(h=>h?.includes('knowledge'))).toBe(false)
  root.querySelectorAll<HTMLButtonElement>('.controls button')[1].click()
  await nextTick()
  expect(root.textContent).not.toContain('旧通知')
  expect(root.textContent).toContain('重新发布')
})

it('M9-2 全部已读包括搜索范围外的通知',async()=>{
  const rows=['甲','乙'].map(key=>({key,body:key,read:false,createdAt:'2026-01-01'}))
  fetchMock.mockResolvedValueOnce(response(rows)).mockResolvedValueOnce(response(null))
    .mockResolvedValueOnce(response(rows.map(n=>({...n,read:true}))))
  await mount('DEVELOPER','/notices')
  await vi.waitFor(()=>expect(root.textContent).toContain('未读 2'))
  const input=root.querySelector<HTMLInputElement>('input[type=search]')!
  input.value='甲'
  input.dispatchEvent(new Event('input'))
  await nextTick()
  expect(root.textContent).not.toContain('乙')
  const button=Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='全部已读')!
  button.click()
  await vi.waitFor(()=>expect(fetchMock).toHaveBeenCalledWith('/api/v1/knowledge/notices/read-all',expect.objectContaining({method:'POST'})))
  const refresh=Array.from(root.querySelectorAll('button')).find(b=>b.textContent==='刷新')!
  await vi.waitFor(()=>{
    expect(fetchMock).toHaveBeenNthCalledWith(3,'/api/v1/knowledge/notices',expect.objectContaining({method:'GET'}))
    expect(refresh.disabled).toBe(false)
    expect(button.disabled).toBe(true)
    expect(root.textContent).toContain('未读 0')
  })
  input.value=''
  input.dispatchEvent(new Event('input'))
  await nextTick()
  expect(root.textContent).toContain('乙')
  expect(root.textContent).not.toContain('标为已读')
})
