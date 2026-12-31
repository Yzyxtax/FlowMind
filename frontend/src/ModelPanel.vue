<script setup lang="ts">
import { usePendingChanges } from './leave'
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import AdminList from './AdminList.vue'
import ModelImpact from './ModelImpact.vue'

type Kind = 'CHAT' | 'EMBEDDING'
type Config = { type:Kind; name:string; modelName:string; baseUrl:string; timeoutMs:number }
type Model = Config & { id:string; enabled:boolean; isDefault:boolean; maskedKey:string; dimension:number|null
  status:'ACTIVE'|'DEPRECATING'|'DISABLED'; planVersion:number; disableAt:string|null; disableReason:string|null
  reminders?:string[];unitPrice?:string|null;currency?:string|null;tokenUnit?:number|null
  dependencyCount:number; draftApps:number; liveApps:number; nodeCount:number }
const { api } = defineProps<{api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
const presets = {
  CHAT: {modelName:'deepseek-flash',baseUrl:'https://api.deepseek.com'},
  EMBEDDING: {modelName:'text-embedding-v4',baseUrl:'https://dashscope.aliyuncs.com/compatible-mode/v1'}
}
const config = ref<Config>({ type:'CHAT',name:'',timeoutMs:30000,...presets.CHAT })
const entries = ref<Model[]>([])
const key = ref(''), message = ref(''), busy = ref(false)
const error = ref(false)
const adding=ref(false),impact=ref(''),pricing=ref(''),kindFilter=ref('全部')
const reminders=ref<string[]>([])
const previews=new Map<string,Promise<unknown>>()
function impactApi<T>(path:string):Promise<T>{
  const previous=previews.get(path)
  if(previous)return previous as Promise<T>
  const pending=api<T>(path)
  previews.set(path,pending)
  void pending.catch(()=>{if(previews.get(path)===pending)previews.delete(path)})
  return pending
}
function inspect(id:string){
  impact.value=impact.value===id?'':id
}
const amount=ref(''),currency=ref(''),unit=ref('')
const filtered=computed(()=>entries.value.filter(m=>kindFilter.value==='全部'||m.type===(kindFilter.value==='聊天'?'CHAT':'EMBEDDING')))
const retiring=computed(()=>entries.value.filter(m=>m.status==='DEPRECATING'))
function editPrice(item:Model){
  pricing.value=item.id
  amount.value=item.unitPrice??''
  currency.value=item.currency??'CNY'
  unit.value=String(item.tokenUnit??1000000)
}
function savePrice(clear=false){
  if(clear&&!confirm('清除单价后将显示费用未知，确定继续？'))return
  void run(async()=>{
    await api('models/'+pricing.value+'/price','PUT',clear?{unitPrice:null,currency:null,tokenUnit:null}:
      {unitPrice:amount.value,currency:currency.value,tokenUnit:Number(unit.value)})
    pricing.value=''
    await refresh()
    ElMessage.success(clear?'价格已清除':'单价已保存')
  })
}

let savedConfig = JSON.stringify(config.value)
usePendingChanges(()=>!!pricing.value || !!key.value || JSON.stringify(config.value)!==savedConfig ||
  !!(editing.value && (reason.value || deadline.value || replacement.value || reminders.value.length)))

function preset() {
  Object.assign(config.value,presets[config.value.type])
  key.value = message.value = ''
}

async function refresh() {
  entries.value = await api<Model[]>('models')
  previews.clear()
  impact.value=''
}

async function run(action:()=>Promise<void>) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  error.value = false
  try { await action() }
  catch (e) {
    error.value = true
    message.value = String(e).replace(/^Error: /,'')
  } finally { busy.value = false }
}

function submit(event:SubmitEvent) {
  const save = event.submitter?.getAttribute('value')==='save'
  void run(async()=>{
    const body = {...config.value, apiKey:key.value}
    if (save) {
      await api('models','POST',body)
      key.value = config.value.name = ''
      adding.value=false
      savedConfig = JSON.stringify(config.value)
      ElMessage.success('验证通过，已设为默认模型')
      await refresh()
    } else {
      const data = await api<{modelName:string;dimension:number|null}>('models/test','POST',body)
      ElMessage.success(data.modelName+' 测试通过'+(data.dimension?' · '+data.dimension+' 维':' · 收到文本回复'))
    }
  })
}

type Action = 'DEFAULT'|'ENABLE'|'CANCEL'|'DISABLE'|'SCHEDULE'
const labels = { ACTIVE:'已启用', DEPRECATING:'即将停用', DISABLED:'已停用' }
const editing = ref('')
const planned = ref(true)
const reason = ref(''), deadline = ref(''), replacement = ref('')

function alternatives(item:Model) {
  return entries.value.filter(m=>m.type===item.type && m.id!==item.id && m.status==='ACTIVE')
}
function prepare(item:Model, schedule:boolean) {
  if(editing.value && editing.value!==item.id && !confirm('切换模型会放弃当前停用表单，确定继续？'))return
  reminders.value=[]
  editing.value = item.id
  planned.value = schedule
  reason.value = deadline.value = replacement.value = ''
}
function change(item:Model, action:Action) {
  if(editing.value && editing.value!==item.id){
    error.value=true
    message.value='请先完成或取消正在编辑的停用计划'
    return
  }
  if(action==='CANCEL'&&!confirm('撤销计划将取消所有尚未发送的提醒，确定继续？'))return
  if (action==='ENABLE' && !confirm('重新验证会调用供应商，可能产生费用。确认启用？')) return
  if (action==='DISABLE' && !confirm('立即停用「'+item.name+'」将影响 '+item.dependencyCount+' 个关联资源，确认停用？')) return
  void run(async()=>{
    const stopping = action==='SCHEDULE' || action==='DISABLE'
    const times=action==='SCHEDULE'?reminders.value.map(t=>new Date(t).toISOString()):[]
    if(new Set(times).size!==times.length)throw new Error('提醒时间不能重复')
    if(action==='SCHEDULE' && (Date.parse(deadline.value)<=Date.now() ||
        times.some(t=>Date.parse(t)<=Date.now()||Date.parse(t)>=Date.parse(deadline.value))))
      throw new Error('截止时间须在未来，提醒须晚于现在且早于截止时间')
    await api('models/'+item.id+'/lifecycle','POST',{
      ...(times.length?{reminders:times}:{}),
      action, planVersion:item.planVersion,
      reason:stopping ? reason.value : undefined,
      disableAt:action==='SCHEDULE' ? new Date(deadline.value).toISOString() : undefined,
      replacementId:stopping && item.isDefault ? replacement.value || undefined : undefined
    })
    editing.value=impact.value=''
    await refresh()
    ElMessage.success('已更新「'+item.name+'」')
  })
}
onMounted(()=>run(refresh))
</script>

<template>
  <div class="models">
    <div class="heading"><h1>模型管理</h1><button class="primary" @click="adding=!adding">{{ adding?'收起配置表单':'＋ 新增模型' }}</button></div>
    <p v-if="retiring.length">有 {{ retiring.length }} 个模型处于停用宽限期，已有绑定可用至截止时间。
    </p>
    <div class="defaults">
      <div v-for="kind in (['CHAT','EMBEDDING'] as const)" :key="kind">
        <small>{{ kind==='CHAT'?'默认聊天模型':'默认向量模型 · 1024 维' }}</small>
        <strong>{{ entries.find(m=>m.type===kind && m.isDefault)?.name || '尚未配置' }}</strong>
      </div>
    </div>
    <section v-show="adding">
    <form @submit.prevent="submit">
      <fieldset :disabled="busy">
        <label>用途<select v-model="config.type" @change="preset">
          <option value="CHAT">聊天</option><option value="EMBEDDING">向量生成</option>
        </select></label>
        <label>配置名称<input v-model.trim="config.name" required maxlength="100" placeholder="唯一名称"></label>
        <label>模型 ID<input v-model.trim="config.modelName" required maxlength="128"></label>
        <label>超时（毫秒）<input v-model.number="config.timeoutMs" type="number" required min="500" max="60000"></label>
        <label class="wide">服务地址<input v-model.trim="config.baseUrl" type="url" required @input="key=''"></label>
        <label class="wide">API Key<input v-model.trim="key" type="password" required autocomplete="off" maxlength="2048"></label>
      </fieldset>
      <small class="hint">测试和保存都会请求供应商，可能产生费用。切换默认仅影响新绑定，已有配置继续保留。</small>
      <button :disabled="busy" value="test">测试连接</button>
      <button class="primary" :disabled="busy" value="save">验证并设为默认</button>
    </form>
    </section>
    <output v-if="busy||message" :class="{error}" aria-live="polite">{{ busy?'请求中…':message }}</output>
    <button v-if="error&&!entries.length" :disabled="busy" @click="run(refresh)">重新加载</button>
    <AdminList list="models" v-if="entries.length||(!busy&&!error)" :rows="filtered" :text="m=>m.name+' '+m.modelName" :disabled-row="m=>m.status==='DISABLED'" placeholder="搜索配置名称或模型 ID">
      <template #filters>
        <button v-for="k in ['全部','聊天','向量生成']" :key="k" :aria-pressed="kindFilter===k" @click="kindFilter=k">{{ k }}</button>
        <button :disabled="busy" @click="run(refresh)">刷新</button>
      </template>
      <template #default="{item}">
    <article>
      <div><b>{{ item.name }}</b> · {{ item.isDefault?'默认 · ':'' }}<span :class="item.status">{{ labels[item.status] }}</span>
        <small v-if="item.type==='CHAT'">关联 {{ item.dependencyCount }} 个应用（草稿 {{ item.draftApps }} 个，线上 {{ item.liveApps }} 个） · {{ item.nodeCount }} 个节点引用</small>
        <small v-else>向量生成 · 关联 {{ item.dependencyCount }} 个知识库 · {{ item.unitPrice==null?'费用未知':item.unitPrice+' '+item.currency+' / '+item.tokenUnit+' Token' }}</small>
        <small v-if="item.reminders?.length">待发送提醒 · {{ item.reminders.map(t=>new Date(t).toLocaleString()).join('、') }}</small>
        <small v-if="item.disableAt">停用时间 {{ new Date(item.disableAt).toLocaleString() }}</small>
        <small v-if="item.disableReason">原因 · {{ item.disableReason }}</small>
        <small>{{ item.modelName }} · {{ item.dimension?item.dimension+' 维':'聊天' }} · {{ item.timeoutMs }} ms</small>
        <small>{{ item.baseUrl }} · {{ item.maskedKey }}</small>
      </div>
      <div class="actions" v-if="editing!==item.id">
        <button v-if="item.status==='ACTIVE' && !item.isDefault" :disabled="busy" @click="change(item,'DEFAULT')">设为默认</button>
        <button v-if="item.status==='ACTIVE'" :disabled="busy" @click="prepare(item,true)">计划停用</button>
        <button v-if="item.status==='DEPRECATING'" :disabled="busy" @click="change(item,'CANCEL')">撤销计划</button>
        <button v-if="item.status==='DISABLED'" :disabled="busy" @click="change(item,'ENABLE')">验证并启用</button>
        <button v-else class="error" :disabled="busy" @click="prepare(item,false)">紧急停用</button>
        <button :aria-expanded="impact===item.id" @click="inspect(item.id)">{{ impact===item.id?'收起影响':'查看影响' }}</button>
        <button v-if="item.type==='EMBEDDING'" :disabled="busy||!!pricing" @click="editPrice(item)">维护单价</button>
      </div>
      <form v-else class="plan" @submit.prevent="change(item,planned?'SCHEDULE':'DISABLE')">
        <button type="button" :aria-expanded="impact===item.id" @click="inspect(item.id)">{{ impact===item.id?'收起影响':'查看影响' }}</button>
        <small v-if="error" role="alert" class="error">{{ message }}</small>
        <b>{{ planned?'计划停用':'紧急停用' }} · {{ item.name }}</b>
        <small>{{ item.type==='CHAT'?'停用后引用节点将失效':'停用后关联知识库将锁定' }}，不会自动替换已有绑定。</small>
        <label v-if="planned">截止时间（本地时间）<input required type="datetime-local" v-model="deadline"></label>
        <label>停用原因<input v-model.trim="reason" maxlength="300" required></label>
        <div v-if="planned" class="times">
          <b>站内提醒（可选，本地时间）</b>
          <small>发送前复核实际依赖，同一所有者每个时点最多收到一次。</small>
          <div v-for="(_,index) in reminders" :key="index">
            <input v-model="reminders[index]" type="datetime-local" required :aria-label="'提醒时间 '+(index+1)">
            <button type="button" @click="reminders.splice(index,1)">移除</button>
          </div>
          <button type="button" @click="reminders.push('')">＋ 添加提醒</button>
        </div>
        <label v-if="item.isDefault && alternatives(item).length">替代默认模型
          <select required v-model="replacement"><option value="">请选择</option>
            <option v-for="m in alternatives(item)" :key="m.id" :value="m.id">{{ m.name }}</option>
          </select>
        </label>
        <small v-else-if="item.isDefault" class="error">{{ planned?'请先新增同用途替代配置':'停用后该用途无法新增绑定' }}</small>
        <button class="primary" :disabled="busy || (planned && item.isDefault && !alternatives(item).length)">确认{{ planned?'计划':'停用' }}</button>
        <button type="button" :disabled="busy" @click="editing=impact=''">取消</button>
      </form>
      <ModelImpact v-if="impact===item.id" :api="impactApi" :id="item.id" :deadline="item.disableAt"/>
      <form v-if="pricing===item.id" class="plan" @submit.prevent="savePrice()">
        <label>单价<input v-model.trim="amount" required inputmode="decimal" pattern="[0-9]{1,18}(\.[0-9]{1,12})?" placeholder="填 0 表示免费"></label>
        <label>币种<input v-model.trim="currency" required maxlength="3" pattern="[A-Z]{3}"></label>
        <label>计价单位（Token）<input v-model="unit" type="number" required min="1" max="2147483647" step="1"></label>
        <button class="primary" :disabled="busy">保存单价</button>
        <button type="button" :disabled="busy" @click="savePrice(true)">清除价格</button>
        <button type="button" :disabled="busy" @click="pricing=''">取消</button>
      </form>
    </article>
      </template>
    </AdminList>
  </div>
</template>

<style scoped>
.heading,.times>div{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px;margin-bottom:16px}
.heading h1{margin:0}
section,.times,output{display:block;margin:14px 0}
.times{flex-basis:100%}
.times>div{margin:10px 0}
[aria-pressed=true]{background:var(--tint);color:var(--brand)}
.actions{flex:1 1 310px;justify-content:flex-end}
article>div:first-child{flex:2 1 300px}
.plan label{max-width:100%}
.plan input,.plan select{min-width:0;max-width:100%}
output{overflow-wrap:anywhere}
article button{padding:6px 10px}
.defaults,fieldset{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));gap:14px}
.defaults div{background:var(--tint);border-radius:12px;padding:14px;overflow-wrap:anywhere}
.defaults strong{font-size:18px;display:block;margin-top:8px;color:var(--brand)}
fieldset{margin:0;border:none;padding:0;width:100%;min-width:0}
label{display:grid;gap:6px;font-size:14px}
select{background:white;border:1px solid #d7e1e6;border-radius:8px;padding:10px;font:inherit}
.wide{grid-column:1/-1}
.hint{width:100%}
h2{margin:24px 0 16px;font-size:17px}
output{color:#007469}
article{flex-wrap:wrap;overflow-wrap:anywhere}
.actions{display:flex;flex-wrap:wrap;gap:6px}
.plan{width:100%;padding:14px;background:#f6f9fa;border-radius:10px}
.plan small,.plan b{width:100%}
.DEPRECATING{color:#935400}
.ACTIVE{color:#006659}
.DISABLED,.error{color:#ae3016}
</style>
