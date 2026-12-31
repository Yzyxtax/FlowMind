<script setup lang="ts">
import { ElMessage } from 'element-plus'
import {computed,ref,onMounted} from 'vue'
const {api}=defineProps<{api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
type Target={kind:'kb'|'app',id:string|null,name:string|null,state:string}
type Notice={key:string,body:string,createdAt:string,read:boolean,deadline?:string,targets?:Target[]}
const rows=ref<Notice[]>([]),error=ref(''),busy=ref(false)
const query=ref(''),unread=ref(false)
const filtered=computed(()=>rows.value.filter(n=>(!unread.value||!n.read)&&
  [n.body,...(n.targets??[]).map(t=>t.name)].some(s=>s?.toLowerCase().includes(query.value.trim().toLowerCase()))))
async function refresh(key?:string,all=false){
  if(busy.value)return
  busy.value=true
  error.value=''
  try{
    if(all||key){
      await api(all?'knowledge/notices/read-all':'knowledge/notices/read?key='+encodeURIComponent(key!),'POST')
      for(const n of rows.value)if(all||n.key===key)n.read=true
      ElMessage.success(all?'全部通知已标为已读':'已标为已读')
    }
    rows.value=await api('knowledge/notices')
  }catch(e){error.value=String(e)}
  finally{busy.value=false}
}
onMounted(()=>refresh())
</script>
<template>
  <div>
    <div class="row"><h1>站内通知</h1>
      <button :disabled="busy||!rows.some(n=>!n.read)" title="包括筛选之外的全部通知" @click="refresh(undefined,true)">全部已读</button><button :disabled="busy" @click="refresh()">刷新</button></div>
    <div class="row controls">
      <button :aria-pressed="!unread" @click="unread=false">全部</button>
      <button :aria-pressed="unread" @click="unread=true">未读 {{ rows.filter(n=>!n.read).length }}</button>
      <input v-model="query" type="search" aria-label="搜索通知或关联对象" placeholder="搜索通知或关联对象">
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <section v-else-if="busy&&!rows.length">正在加载通知…</section>
    <section v-else-if="!filtered.length">{{ rows.length?'暂无匹配的通知':'暂无通知' }}</section>
    <section v-for="n in filtered" :key="n.key">
      <div class="row">
        <b :class="{new:!n.read}">{{ n.read?'已读':'未读' }}</b>
        <strong>{{ n.key.startsWith('migration/')?'知识库迁移':n.key.includes('/提醒/')?'模型停用提醒':'模型状态变更' }}</strong>
        <small>{{ new Date(n.createdAt).toLocaleString() }}</small>
      </div>
      <div class="body">{{ n.body }}</div>
      <small v-if="n.deadline">截止时间 · {{ new Date(n.deadline).toLocaleString() }}</small>
      <div v-for="(t,i) in n.targets" :key="i" class="row target">
        <span>{{ t.name }} {{ t.state }}</span>
        <RouterLink v-if="t.id" :to="t.kind==='kb'?{path:'/knowledge',query:{kb:t.id}}:'/apps/'+t.id">{{ t.kind==='kb'?'查看知识库':'查看应用' }}</RouterLink>
        <RouterLink v-if="t.id&&t.kind==='app'" :to="{path:'/apps',query:{repair:t.id}}">批量修复</RouterLink>
      </div>
      <button v-if="!n.read" :disabled="busy" @click="refresh(n.key)">标为已读</button>
    </section>
  </div>
</template>
<style scoped>
.row{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
h1{margin:0 auto 0 0}
.controls{margin:22px 0}
.controls button{border:0;background:transparent}
.controls [aria-pressed=true]{background:var(--tint);color:var(--brand)}
input{margin-left:auto;flex:0 1 260px}
section{margin:14px 0;overflow-wrap:anywhere}
.body,.target{margin:14px 0}
.target{border-top:1px solid var(--line);padding-top:12px;color:var(--muted)}
small,a{margin-left:auto}
b{background:#f1f3f8;color:var(--muted);padding:2px 9px;font-size:12px;border-radius:6px}
.new{background:#fff2d9;color:#975409}
@media(max-width:600px){input{flex-basis:100%}}
</style>
