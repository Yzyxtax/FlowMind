<script setup lang="ts">
import { ElMessage } from 'element-plus'
import LoginPanel from './LoginPanel.vue'
import AdminList from './AdminList.vue'
import PageSize from './PageSize.vue'
import {usePageSize} from './pageSize'
import AppCover from './AppCover.vue'
import WorkspaceShell from './WorkspaceShell.vue'
import PageFeedback from './PageFeedback.vue'
import { useLeaveGuard } from './leave'
import { computed, ref, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import BatchRepair from './BatchRepair.vue'
import ReleasePanel from './ReleasePanel.vue'
import Editor from './workflow/Editor.vue'
import NoticePanel from './NoticePanel.vue'
import KnowledgePanel from './KnowledgePanel.vue'
import ModelPanel from './ModelPanel.vue'

type Session = { username:string; role:string; token:string }
type AppInfo = { id:string; name:string; description:string|null }
type User = { id:string; username:string; enabled:boolean }
const route = useRoute()
const router = useRouter()
const session = ref<Session|null>(JSON.parse(sessionStorage.getItem('session') || 'null'))
const username = ref(''), password = ref(''), message = ref('')
const apps = ref<AppInfo[]>([]), users = ref<User[]>([])
const editing = ref(''), name = ref(''), description = ref('')
const busy = ref(false)

const repair=ref(false),focusApp=ref('')
const revisions=ref<Record<string,number>>({})
function changedDrafts(ids:string[]){
  for(const id of ids)revisions.value[id]=(revisions.value[id]??0)+1
}
async function showVersion(id:string){
  repair.value=false
  resetFilter()
  await nextTick()
  appPage.value=Math.floor(apps.value.findIndex(a=>a.id===id)/appSize.value)+1
  focusApp.value=id
  await nextTick()
  document.getElementById('release-'+id)?.scrollIntoView({block:'start'})
  focusApp.value=''
}
const formOpen = ref(false)
const search = ref('')
const filter = ref('全部')
const published = ref<Record<string,boolean>>({})
const risks=ref<Record<string,boolean>>({})
const appSize=usePageSize('apps'),appPage=ref(1)
watch([search,filter,appSize],()=>appPage.value=1)
const visibleIds = computed(()=>new Set(apps.value.filter(app=>{
  const state = published.value[app.id]
  return (filter.value==='全部' || (filter.value==='线上受影响'?risks.value[app.id]:state===(filter.value==='已发布'))) &&
    [app.name,app.description].some(field=>field?.toLowerCase().includes(search.value.trim().toLowerCase()))
}).map(app=>app.id)))
const pageIds=computed(()=>new Set([...visibleIds.value].slice((appPage.value-1)*appSize.value,appPage.value*appSize.value)))
watch(visibleIds,ids=>appPage.value=Math.min(appPage.value,Math.ceil(ids.size/appSize.value)||1))
function updateStatus(id:string,live:boolean) {
  if (published.value[id]===false && live && filter.value==='草稿') filter.value='全部'
  published.value[id]=live
}
function resetFilter() {
  search.value = ''
  filter.value = '全部'
}
const loadFailed = ref(false)
function changedApp() {
  const original = apps.value.find(a=>a.id===editing.value)
  return name.value!==(original?.name??'') || description.value!==(original?.description??'')
}
const allowLeave = useLeaveGuard(()=>!!session.value, ()=>
  route.path==='/apps' ? changedApp() : route.path==='/users' && !!(username.value||password.value))

function clearSession() {
  edit()
  username.value = password.value = message.value = ''
  sessionStorage.removeItem('session')
  session.value = null
  risks.value = {}
  published.value = {}
  apps.value = []
  users.value = []

  void router.replace('/login')
}

async function api<T>(path:string, method='GET', body?:unknown):Promise<T> {
  const current = session.value
  const res = await fetch('/api/v1/'+path, {
    method, headers: { ...(body instanceof FormData?{}:{'Content-Type':'application/json'}),
      ...(session.value ? { Authorization:'Bearer '+session.value.token } : {}) },
    body: body instanceof FormData?body:JSON.stringify(body)
  })
  if (res.status===401 && current===session.value && current) clearSession()
  if (!res.ok && !res.headers.get('content-type')?.includes('json')) throw new Error('服务暂时不可用，请稍后重试')
  const result = await res.json()
  if (current!==session.value) throw new Error('会话已失效，请重新登录')
  if (!res.ok) throw Object.assign(new Error(result.message || '请求失败'),{code:result.code})
  return result.data
}

let request = 0
async function run(action:()=>Promise<void>) {
  const id = ++request
  loadFailed.value = false
  message.value = ''
  busy.value = true
  try { await action() }
  catch (e) {
    if (id!==request) return
    loadFailed.value = action===load
    message.value = e instanceof TypeError ? '网络异常，请检查连接' : String(e).replace(/^Error: /,'')
  }
  finally { if (id===request) busy.value = false }
}

function openForm(app?:AppInfo) {
  if (changedApp() && !window.confirm('切换应用会覆盖未保存的输入，确定继续？')) return
  edit(app)
  formOpen.value = true
}
function edit(app?:AppInfo) {
  formOpen.value = false
  editing.value = app?.id || ''
  name.value = app?.name || ''
  description.value = app?.description || ''
}

async function load() {
  const path = route.path
  if (!session.value) return
  if (path==='/apps') {
    const data = await api<AppInfo[]>('apps')
    if (path===route.path) apps.value = data
  } else if (path==='/users') {
    const data = await api<User[]>('users')
    if (path===route.path) users.value = data
  }
}

watch(()=>route.path,()=>{
  repair.value=route.path==='/apps'&&!!route.query.repair
  edit()
  resetFilter()
  username.value = password.value = ''
  void run(load)
},{immediate:true})

function login(username:string,password:string) {
  void run(async()=>{
    const user=await api<Session>('auth/login','POST',{username,password})
    session.value=user
    sessionStorage.setItem('session',JSON.stringify(user))
    const target=route.query.next
    await router.replace(typeof target==='string' && /^\/(apps(?:\/\d+)?|knowledge|notices|users|models)$/.test(target)
      ?target:user.role==='ADMIN'?'/models':'/apps')
  })
}

async function account() {
  const body = {username:username.value,password:password.value}
  password.value = ''
  await api('users','POST',body)
  ElMessage.success('开发者已创建')
  username.value = ''
  formOpen.value=false
  await load()
}
function restore(id:string) {
  if (confirm('恢复账号后可使用原密码重新登录，旧会话保持失效。确定恢复？'))
    void run(async()=>{await api('users/'+id+'/enable','POST');ElMessage.success('账号已恢复');await load()})
}

async function saveApp() {
  await api(editing.value?'apps/'+editing.value:'apps',editing.value?'PUT':'POST',
    {name:name.value,description:description.value})
  edit()
  resetFilter()
  await load()
}

function remove(id:string, user=false) {
  if (confirm(user?'确认停用该开发者并注销其会话？':'确认删除此应用？'))
    void run(async()=>{
      await api(user?'users/'+id+'/disable':'apps/'+id,user?'POST':'DELETE')
      if(user)ElMessage.success('账号已停用')
      if (!user && editing.value===id) edit()
      await load()
    })
}
async function logout() {
  if (!allowLeave()) return
  await api('auth/logout','POST')
  clearSession()
}
</script>

<template>
  <LoginPanel v-if="!session" :busy="busy" :error="message" @login="login"/>
  <WorkspaceShell v-else :username="session.username" :admin="session.role==='ADMIN'" :busy="busy" @logout="run(logout)">
    <PageFeedback :error="message" :loading="busy && ((route.path==='/apps' && !apps.length) || (route.path==='/users' && !users.length))" :retry="loadFailed" @reload="run(load)"/>
    <div v-if="route.path==='/users' && session.role==='ADMIN'">
      <div class="heading"><h1>开发者管理</h1>
        <button class="primary" @click="formOpen=true">＋ 创建开发者</button>
      </div>
      <form v-if="formOpen" @submit.prevent="run(account)">
        <input v-model.trim="username" required maxlength="64" pattern="[A-Za-z0-9_.\-]+" placeholder="账号（字母、数字、_.-）">
        <input v-model="password" type="password" required minlength="8" maxlength="128" placeholder="密码（至少 8 位）" autocomplete="new-password">
        <button class="primary" :disabled="busy">创建开发者</button>
        <button type="button" :disabled="busy" @click="username=password='';formOpen=false">取消</button>
      </form>
      <AdminList list="users" v-if="users.length || (!busy&&!message)" :rows="users" :disabled-row="u=>!u.enabled" :text="u=>u.username" placeholder="搜索账号">
        <template #default="{item:user}">
          <article>
            <b>{{ user.username }}<small>开发者</small></b>
            <span>{{ user.enabled?'已启用':'已停用' }}</span>
            <button v-if="user.enabled" :disabled="busy" @click="remove(user.id,true)">停用</button>
            <button v-else :disabled="busy" @click="restore(user.id)">恢复账号</button>
          </article>
        </template>
      </AdminList>
    </div>
    <NoticePanel v-else-if="route.path==='/notices'" :api="api" />
    <KnowledgePanel v-else-if="route.path==='/knowledge'" :initial-id="typeof route.query.kb==='string'?route.query.kb:undefined" :api="api" />
    <ModelPanel v-else-if="route.path==='/models' && session.role==='ADMIN'" :api="api" />
    <div v-else-if="route.path==='/apps'" class="apps">
      <BatchRepair v-if="repair" :api="api" :focus="String(route.query.repair??'')" @close="repair=false" @changed="changedDrafts" @versions="showVersion"/>
      <div v-show="!repair">
      <div class="heading">
        <h1>我的应用</h1>
        <button :disabled="busy" @click="repair=true">批量修复</button>
        <button class="primary" :disabled="busy" @click="openForm()">＋　创建应用</button>
      </div>
      <form v-if="formOpen" @submit.prevent="run(saveApp)">
        <input v-model.trim="name" required maxlength="100" placeholder="应用名称">
        <input v-model="description" maxlength="4000" placeholder="描述（选填）">
        <button class="primary" :disabled="busy">{{ editing?'保存修改':'创建应用' }}</button>
        <button type="button" :disabled="busy" @click="edit()">取消</button>
      </form>
      <PageFeedback v-if="!apps.length && !busy && !message" error="" :loading="false" empty="还没有应用，创建后即可编辑草稿。"/>
      <div v-if="apps.length" class="filters">
        <button v-for="label in ['全部','已发布','草稿','线上受影响']" :key="label" :aria-pressed="filter===label" @click="filter=label">{{ label }}</button>
        <PageSize :size="appSize" @change="appSize=$event"/>
        <template v-if="visibleIds.size>appSize">
          <button :disabled="appPage===1" @click="appPage--">上一页</button>{{ appPage }} / {{ Math.ceil(visibleIds.size/appSize) }}
          <button :disabled="appPage*appSize>=visibleIds.size" @click="appPage++">下一页</button>
        </template>
        <input v-model="search" type="search" aria-label="搜索应用" placeholder="搜索应用">
      </div>
      <div v-if="apps.length && !visibleIds.size" role="status">
        暂无匹配的应用 <button @click="resetFilter">清除筛选</button>
      </div>
      <div class="cards">
      <article v-for="(app,index) in apps" v-show="pageIds.has(app.id)" :key="app.id">
        <AppCover :index="index"/>
        <div class="summary">
        <div><b>{{ app.name }}</b><small>{{ app.description }}</small></div>
        <RouterLink :to="'/apps/'+app.id">编辑草稿</RouterLink>
        <button :disabled="busy" @click="openForm(app)">编辑</button>
        <button :disabled="busy" @click="remove(app.id)">删除</button>
        <ReleasePanel :id="'release-'+app.id" :revision="revisions[app.id]" :focus="focusApp===app.id" :token="session.token" @logout="clearSession" :app-id="app.id" :api="api" @risk="risks[app.id]=$event" @published="updateStatus(app.id,$event)"/>
        </div>
      </article>
      </div>

      </div>
    </div>
    <Editor v-else-if="route.params.id" :key="route.path" :app-id="String(route.params.id)"
      :app-name="apps.find(a=>a.id===String(route.params.id))?.name" :api="api" :token="session.token" @logout="clearSession" />
  </WorkspaceShell>
</template>

<style src="./theme.css"></style>
<style scoped>
.heading,.filters,.summary{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.heading{justify-content:space-between;margin-bottom:22px}
.heading h1{margin:0}
.filters{margin-bottom:22px}
.filters button{background:transparent;border:none;color:var(--muted)}
.filters [aria-pressed=true]{color:var(--brand);background:var(--tint);font-weight:600}
.filters input{flex:0 1 220px;margin-left:auto}
.cards{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(294px,100%),1fr));gap:20px;align-items:start}
.cards article{display:block;min-width:0;padding:0;background:white;border:1px solid var(--line);border-radius:14px;overflow:hidden}
.cards article:has(:deep(.panel)){grid-column:1/-1}
.summary{padding:18px}
.summary>div:first-child{flex-basis:100%;font-size:16px}
.summary button{padding:4px 10px}
.summary a{margin-right:auto}
@media(max-width:600px){.filters input{flex-basis:100%}}
</style>
