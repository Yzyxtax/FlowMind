<script setup lang="ts">
import CallTest from './CallTest.vue'
import {ElMessage} from 'element-plus'
import PageSize from './PageSize.vue'
import {usePageSize} from './pageSize'
import { usePendingChanges } from './leave'
import { computed, onMounted, ref, watch } from 'vue'

type Snapshot = {releaseVersion:number; canvasVersion:number; createdAt:string; issues:string[]}
type KeyInfo = {id:string; prefix:string; name:string; qpm:number; revoked:boolean}
type Overview = {active:number|null; canvasVersion:number; issues:string[]; history:Snapshot[]; keys:KeyInfo[]; url:string}
type Run = {traceId:string; runType:string; debugLocal:boolean; version:number; startedAt:string; status:string; durationMs:number|null; code:string|null}
type Detail = Omit<Run,'version'> & {appId:string; releaseVersion:number|null; canvasVersion:number|null; totalTokens:number|null;
  nodes:{nodeId:string; type:string; status:string; durationMs:number; totalTokens:number|null; code:string|null}[]}
const props = defineProps<{appId:string; revision?:number; focus?:boolean; token?:string; api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
const emit = defineEmits<{ logout:[],published:[value:boolean],risk:[value:boolean] }>()
const base='apps/'+props.appId
const info=ref<Overview>(), detail=ref<Detail>(), logs=ref<Run[]>([])
const page=ref(1), query=ref(''), keyName=ref(''), secret=ref(''), message=ref('')
const busy=ref(false), opened=ref(false), tab=ref('版本')
const call=ref<InstanceType<typeof CallTest>>(),testing=ref(false),visited=ref(false)
const sources:Record<string,string>={CONSOLE:'内置测试',API:'业务 API'}
function source(run:Pick<Run,'runType'|'debugLocal'>,version:number|null){
  if(run.runType==='DEBUG')return run.debugLocal?'临时画布（基于草稿 v'+version+'）':'草稿 v'+version
  return (sources[run.runType]??run.runType)+' · 发布版本 v'+version
}
function jump(id:string){
  tab.value='日志'
  query.value=id
  void run(async()=>{await loadLogs(1);if(id)await trace(id)})
}
const once=ref<HTMLDialogElement>()
watch(secret,value=>{
  if(value&&once.value?.isConnected)once.value.showModal?.()
  else if(once.value?.open)once.value.close()
},{flush:'post'})
const live=computed(()=>info.value?.history.find(item=>item.releaseVersion===info.value?.active))
const date=(value:string)=>new Date(value).toLocaleString()
const state=(issues:string[])=>issues.length?issues.join('、'):'未发现依赖异常'

usePendingChanges(()=>!!(secret.value || keyName.value))

async function run(action:()=>Promise<void>) {
  if(busy.value) return
  busy.value=true
  message.value=''
  try { await action() }
  catch(e) { message.value=e instanceof Error?e.message:'操作失败，请刷新' }
  finally { busy.value=false }
}
async function refresh() {
  info.value=await props.api<Overview>(base+'/releases'+(opened.value?'':'?summary=true'))
  emit('risk',!!live.value?.issues.length)
  emit('published',info.value.active!==null)
}
onMounted(()=>run(refresh))
watch(()=>props.revision,()=>run(refresh))
watch(()=>props.focus,value=>{
  if(value&&!testing.value){
    opened.value=true
    select('版本')
  }
})
function toggle() {
  if(opened.value&&call.value?.edited&&!confirm('收起将清空调用表单，继续吗？'))return
  visited.value=false
  opened.value=!opened.value
  if(!opened.value) { secret.value=''; detail.value=undefined; tab.value='版本' }
  else void run(refresh)
}
async function activate(target?:Snapshot) {
  const data=info.value!
  const label=target?'回滚到线上版本 v'+target.releaseVersion:'发布已保存草稿 v'+data.canvasVersion
  const issues=target?.issues??data.issues
  if(!confirm(label+'？当前线上版本为 '+(data.active?'v'+data.active:'未发布')+'，保留草稿 v'+data.canvasVersion+' 和已有密钥。'+(issues.length?'\n'+state(issues):''))) return
  const result=await props.api<{apiKey:string|null;warnings:string[]}>(base+(target?'/rollback':'/publish'),'POST',
    target?{releaseVersion:target.releaseVersion}:{canvasVersion:data.canvasVersion})
  secret.value=result.apiKey??''
  ElMessage.success(target?'已回滚':'发布成功')
  message.value=result.warnings.join('、')
  await refresh()
}
async function issue() {
  const result=await props.api<{apiKey:string}>(base+'/keys','POST',{name:keyName.value.trim()})
  secret.value=result.apiKey
  ElMessage.success('已增发密钥')
  keyName.value=''
  await refresh()
}
async function revoke(key:KeyInfo) {
  if(!confirm('吊销 '+key.name+'（'+key.prefix+'…）？使用它的新请求将立即失效。')) return
  await props.api(base+'/keys/'+key.id,'DELETE')
  ElMessage.success('密钥已吊销')
  await refresh()
}
const size=usePageSize('logs.'+props.appId)
const hasNext=ref(false)
async function loadLogs(next:number,limit=size.value) {
  // 日志接口固定返回 20 条。多取一条判断是否还有下一页。
  const offset=(next-1)*limit
  let batch=Math.floor(offset/20)+1
  const rows:Run[]=[]
  while(rows.length<=limit){
    const part=await props.api<Run[]>('logs?appId='+props.appId+'&page='+batch)
    rows.push(...part.slice(rows.length?0:offset%20))
    if(part.length<20)break
    batch++
  }
  logs.value=rows.slice(0,limit)
  hasNext.value=rows.length>limit
  size.value=limit
  page.value=next
  detail.value=undefined
}
async function trace(id:string) {
  detail.value=undefined
  const result=await props.api<Detail>('logs/traces/'+encodeURIComponent(id.trim()))
  if(result.appId!==props.appId) throw new Error('该记录属于其他应用')
  detail.value=result
}
function select(name:string) {
  tab.value=name
  if(name==='调用测试'||name==='调用示例')visited.value=true
  if(name==='日志') void run(()=>loadLogs(1))
  else void run(refresh)
}
</script>

<template>
  <div class="release">
    <div class="bar">
      <b>{{ info ? (live?'线上 v'+live.releaseVersion:'未发布') : '发布状态待查询' }}</b>
      <button :disabled="busy||testing" @click="toggle">{{ opened?'收起':'发布与日志' }}</button>
    </div>
    <template v-if="info">
      <small>草稿 v{{ info.canvasVersion }} · {{ state(info.issues) }}</small>
      <strong v-if="live?.issues.length&&!info.issues.length" style="color:#975409">仅线上版本受影响，请核对草稿后重新发布</strong>
      <small v-if="live">线上依赖 · {{ state(live.issues) }} · 源草稿 v{{ live.canvasVersion }}</small>
    </template>
    <p v-if="message" role="status">{{ message }}</p>
    <div v-if="opened && info" class="panel">
      <div class="bar tabs">
        <button class="tab" v-for="name in ['版本','密钥','调用测试','调用示例','日志']" :key="name" :aria-pressed="tab===name" :disabled="busy||testing||!!secret" @click="select(name)">{{ name }}</button>
        <button :disabled="busy||testing||!!secret" @click="select(tab)">刷新</button>
      </div>
      <CallTest v-if="visited&&info.active" v-show="tab==='调用测试'||tab==='调用示例'" ref="call"
        :app-id="appId" :token="token??''" :active="info.active" :examples="tab==='调用示例'" :api="api"
        @trace="jump" @busy="testing=$event" @logout="emit('logout')" @refresh="run(refresh)"/>
      <p v-if="!info.active&&(tab==='调用测试'||tab==='调用示例')">尚未发布，请先发布已保存的草稿。</p>
      <dialog v-if="secret" ref="once" class="once" aria-label="一次性密钥" @cancel.prevent><b>密钥仅展示一次</b><br>请立即保存到业务服务端。关闭后无法再次查看。
        <code>{{ secret }}</code><button @click="secret=''">已保存，隐藏</button>
      </dialog>
      <template v-if="tab==='版本'">
        <button class="primary" :disabled="busy || !!secret" @click="run(()=>activate())">发布已保存草稿 v{{ info.canvasVersion }}</button>
        <small>回滚保留草稿和密钥，知识库使用当前数据。</small>
        <div v-for="item in info.history" :key="item.releaseVersion" class="row">
          <div>v{{ item.releaseVersion }} · 草稿 v{{ item.canvasVersion }} · {{ date(item.createdAt) }}
            <small>{{ state(item.issues) }}</small>
          </div>
          <b v-if="item.releaseVersion===info.active">生效中</b>
          <button v-else :disabled="busy || !!secret" @click="run(()=>activate(item))">回滚</button>
        </div>
      </template>
      <template v-if="tab==='密钥'">
        <form v-if="live" @submit.prevent="run(issue)">
          <input v-model="keyName" required maxlength="100" placeholder="密钥用途" aria-label="密钥用途">
          <button :disabled="busy || !!secret || !keyName.trim()">增发密钥</button>
        </form>
        <small v-else>首次发布时自动签发密钥。</small>
        <div v-for="key in info.keys" :key="key.id" class="row">
          <div>{{ key.name }} · {{ key.prefix }}… · {{ key.qpm }} 次/分钟</div>
          <button :disabled="busy || key.revoked || !!secret" @click="run(()=>revoke(key))">{{ key.revoked?'已吊销':'吊销' }}</button>
        </div>
      </template>
      <template v-if="tab==='日志'">
        <form @submit.prevent="run(()=>trace(query))">
          <input v-model="query" placeholder="输入 traceId" aria-label="运行标识" required>
          <button :disabled="busy || !query.trim()">查询</button>
        </form>
        <div v-if="detail" class="trace">
          <div class="trace-heading">
            <b>{{ source(detail,detail.releaseVersion??detail.canvasVersion) }} · {{ detail.status }} {{ detail.code }}</b>
            <button type="button" @click="detail=undefined">收起详情</button>
          </div>
          <small>{{ detail.traceId }} · {{ detail.durationMs??'—' }} ms · {{ detail.totalTokens??'未知' }} tokens</small>
          <small v-for="node in detail.nodes" :key="node.nodeId">{{ node.nodeId }} · {{ node.type }} · {{ node.status }} · {{ node.durationMs }} ms {{ node.code }} <span v-if="node.totalTokens!=null">· {{ node.totalTokens }} tokens</span></small>
          <small v-if="!detail.nodes.length">暂无节点详情，详情保留 7 天。</small>
        </div>
        <div v-for="log in logs" :key="log.traceId" class="row">
          <div>{{ date(log.startedAt) }} · {{ source(log,log.version) }} · {{ log.status }} {{ log.code }}
            <small>{{ log.traceId }}</small>
          </div>
          <button :disabled="busy" @click="run(()=>trace(log.traceId))">详情</button>
        </div>
        <small v-if="!logs.length">本页暂无记录，摘要保留 30 天。</small>
        <div class="bar">
          <PageSize :size="size" :busy="busy" @change="n=>run(()=>loadLogs(1,n))"/>
          <button :disabled="busy || page===1" @click="run(()=>loadLogs(page-1))">上一页</button>
          {{ page }}
          <button :disabled="busy || !hasNext" @click="run(()=>loadLogs(page+1))">下一页</button>
        </div>
      </template>
      <small v-else-if="tab!=='调用测试'&&tab!=='调用示例'">业务服务端调用 POST {{ info.url }}，使用 Bearer 应用密钥。</small>
    </div>
  </div>
</template>

<style scoped>
.release{flex:1 0 100%;min-width:0}
.bar,.row{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.bar b{color:#00786b}
.row{padding:12px 0;border-bottom:1px solid #dae6eb}
.panel,.trace{padding:16px;border-radius:12px;background:#f4f7fa;margin-top:12px}
.trace{background:white}
.bar{margin:8px 0 14px}
code{display:block;overflow-wrap:anywhere;padding:10px 0;user-select:all}
.panel{background:white;border:1px solid var(--line);overflow-wrap:anywhere}
.panel>.bar:first-child{border-bottom:1px solid var(--line);padding-bottom:8px}
.tab{border:none;padding:9px 10px}
.tab[aria-pressed=true]{color:var(--brand);box-shadow:0 2px var(--brand)}
.tab:not(:disabled):hover{background:var(--tint);color:var(--brand)}
.trace-heading{display:flex;align-items:center;justify-content:space-between;gap:10px;flex-wrap:wrap}
.row>div{flex:1;min-width:140px}
.trace{background:#f7f8fc}
.once{width:min(490px,94vw);padding:23px;border:1px solid var(--line);border-radius:14px;color:inherit}
.once::backdrop{background:#17223b55}
</style>
