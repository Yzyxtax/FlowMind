<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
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
const canvas = ref(''), version = ref(0), busy = ref(false)

function clearSession() {
  sessionStorage.removeItem('session')
  session.value = null
  apps.value = []
  users.value = []
  canvas.value = ''
  void router.replace('/login')
}

async function api<T>(path:string, method='GET', body?:unknown):Promise<T> {
  const res = await fetch('/api/v1/'+path, {
    method, headers: { 'Content-Type':'application/json',
      ...(session.value ? { Authorization:'Bearer '+session.value.token } : {}) },
    body: JSON.stringify(body)
  })
  if (res.status===401 && session.value) clearSession()
  const result = await res.json()
  if (!res.ok) throw new Error(result.message || '请求失败')
  return result.data
}

async function run(action:()=>Promise<void>) {
  message.value = ''
  busy.value = true
  try { await action() }
  catch (e) { message.value = e instanceof SyntaxError ? '请检查 JSON 格式' : String(e).replace(/^Error: /,'') }
  finally { busy.value = false }
}

function edit(app?:AppInfo) {
  editing.value = app?.id || ''
  name.value = app?.name || ''
  description.value = app?.description || ''
}

async function load() {
  const path = route.path
  if (path==='/apps') {
    const data = await api<AppInfo[]>('apps')
    if (path===route.path) apps.value = data
  } else if (path==='/users') {
    const data = await api<User[]>('users')
    if (path===route.path) users.value = data
  } else if (route.params.id) {
    const data = await api<{canvas:unknown;canvasVersion:number}>('apps/'+route.params.id+'/canvas')
    if (path!==route.path) return
    canvas.value = JSON.stringify(data.canvas,null,2)
    version.value = data.canvasVersion
  }
}

watch(()=>route.path,()=>{
  edit()
  username.value = password.value = canvas.value = ''
  void run(load)
},{immediate:true})

async function account() {
  const body = {username:username.value,password:password.value}
  password.value = ''
  if (!session.value) {
    session.value = await api<Session>('auth/login','POST',body)
    sessionStorage.setItem('session',JSON.stringify(session.value))
    await router.replace('/apps')
  } else {
    await api('users','POST',body)
    username.value = ''
    await load()
  }
}

async function saveApp() {
  await api(editing.value?'apps/'+editing.value:'apps',editing.value?'PUT':'POST',
    {name:name.value,description:description.value})
  edit()
  await load()
}

async function saveDraft() {
  const path = route.path
  const data = await api<{canvasVersion:number}>('apps/'+route.params.id+'/canvas','PUT',
    {canvasVersion:version.value,canvas:JSON.parse(canvas.value)})
  if (path===route.path) {
    version.value = data.canvasVersion
    message.value = '草稿已保存'
  }
}

function remove(id:string, user=false) {
  if (confirm(user?'确认停用该开发者并注销其会话？':'确认删除此应用？'))
    void run(async()=>{
      await api(user?'users/'+id+'/disable':'apps/'+id,user?'POST':'DELETE')
      await load()
    })
}
async function logout() {
  await api('auth/logout','POST')
  clearSession()
}
</script>

<template>
  <header><strong>FlowMind</strong>
    <template v-if="session">
      <RouterLink to="/apps">我的应用</RouterLink>
      <RouterLink v-if="session.role==='ADMIN'" to="/users">开发者管理</RouterLink>
      <RouterLink v-if="session.role==='ADMIN'" to="/models">模型管理</RouterLink>
      <span>{{ session.username }}</span><button :disabled="busy" @click="run(logout)">退出</button>
    </template>
  </header>
  <main :class="{login:!session}">
    <p v-if="message" role="status">{{ message }}</p>
    <section v-if="!session || route.path==='/users'">
      <h1>{{ session?'开发者管理':'登录工作台' }}</h1>
      <form @submit.prevent="run(account)">
        <input v-model.trim="username" required maxlength="64" pattern="[A-Za-z0-9_.\-]+" placeholder="账号（字母、数字、_.-）">
        <input v-model="password" type="password" required minlength="8" maxlength="128" placeholder="密码（至少 8 位）" :autocomplete="session?'new-password':'current-password'">
        <button class="primary" :disabled="busy">{{ session?'创建开发者':'登录' }}</button>
      </form>
      <article v-for="user in users" :key="user.id">
        <b>{{ user.username }}</b>
        <button :disabled="busy || !user.enabled" @click="remove(user.id,true)">{{ user.enabled?'停用':'已停用' }}</button>
      </article>
    </section>
    <ModelPanel v-else-if="route.path==='/models' && session.role==='ADMIN'" :api="api" />
    <section v-else-if="route.path==='/apps'">
      <h1>我的应用</h1>
      <form @submit.prevent="run(saveApp)">
        <input v-model.trim="name" required maxlength="100" placeholder="应用名称">
        <input v-model="description" maxlength="4000" placeholder="描述（选填）">
        <button class="primary" :disabled="busy">{{ editing?'保存修改':'创建应用' }}</button>
        <button v-if="editing" type="button" @click="edit()">取消</button>
      </form>
      <p v-if="!apps.length && !busy">还没有应用，创建后即可编辑草稿。</p>
      <article v-for="app in apps" :key="app.id">
        <div><b>{{ app.name }}</b><small>{{ app.description }}</small></div>
        <RouterLink :to="'/apps/'+app.id">编辑草稿</RouterLink>
        <button @click="edit(app)">编辑</button>
        <button :disabled="busy" @click="remove(app.id)">删除</button>
      </article>
    </section>
    <section v-else-if="route.params.id">
      <h1>画布草稿 · v{{ version }}</h1>
      <textarea v-model="canvas" aria-label="画布 JSON" spellcheck="false" :disabled="busy" />
      <button class="primary" :disabled="busy || !canvas" @click="run(saveDraft)">保存草稿</button>
      <button :disabled="busy" @click="run(load)">重新加载并覆盖本地内容</button>
    </section>
  </main>
</template>

<style>
body{margin:0;background:#f4f7fa;color:#193246;font:15px system-ui,sans-serif}
header,article,form{display:flex;align-items:center;gap:16px;flex-wrap:wrap}
header{padding:16px 5%;background:#102d3e;color:white}
strong{font-size:22px;margin-right:24px}
header span{margin-left:auto}
a{color:#007469;text-decoration:none}
header a{color:#ccdce1}
header .router-link-active{color:#67ead2}
main{max-width:960px;margin:5vh auto;padding:0 20px}
section{padding:28px;border-radius:16px;background:white;box-shadow:0 5px 25px #18324709}
.login{max-width:360px;margin-top:14vh}
.login form{align-items:stretch;flex-direction:column}
h1{margin:0 0 24px;font-size:23px}
input,button,textarea{font:inherit;border:1px solid #d7e1e6;border-radius:8px;padding:10px 14px;min-width:0}
input,article div,article b{flex:1}
button{cursor:pointer;background:#edf3f6;color:inherit}
header button,.primary{background:#00786b;color:white;border-color:transparent}
button:disabled{opacity:.5;cursor:default}
article{border-top:1px solid #eef1f4;padding:20px 0;overflow-wrap:anywhere}
small{display:block;color:#526977;margin-top:6px}
form{margin-bottom:24px}
textarea{box-sizing:border-box;width:100%;height:50vh;font:15px/1.6 monospace;margin-bottom:16px}
p{color:#69521b;background:#fff6db;padding:12px;border-radius:8px}
</style>
