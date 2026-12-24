<script setup lang="ts">
import { onMounted, ref } from 'vue'

type Kind = 'CHAT' | 'EMBEDDING'
type Config = { type:Kind; name:string; modelName:string; baseUrl:string; timeoutMs:number }
type Model = Config & { id:string; enabled:boolean; isDefault:boolean; maskedKey:string; dimension:number|null
  status:'ACTIVE'|'DEPRECATING'|'DISABLED'; planVersion:number; disableAt:string|null; disableReason:string|null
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

function preset() {
  Object.assign(config.value,presets[config.value.type])
  key.value = message.value = ''
}

async function refresh() {
  entries.value = await api<Model[]>('models')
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
      message.value = '验证通过，已设为默认模型'
      await refresh()
    } else {
      const data = await api<{modelName:string;dimension:number|null}>('models/test','POST',body)
      message.value = data.modelName+' 测试通过'+(data.dimension?' · '+data.dimension+' 维':' · 收到文本回复')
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
  editing.value = item.id
  planned.value = schedule
  reason.value = deadline.value = replacement.value = ''
}
function change(item:Model, action:Action) {
  if (action==='ENABLE' && !confirm('重新验证会调用供应商，可能产生费用。确认启用？')) return
  if (action==='DISABLE' && !confirm('立即停用「'+item.name+'」将影响 '+item.dependencyCount+' 个关联资源，确认停用？')) return
  void run(async()=>{
    const stopping = action==='SCHEDULE' || action==='DISABLE'
    await api('models/'+item.id+'/lifecycle','POST',{
      action, planVersion:item.planVersion,
      reason:stopping ? reason.value : undefined,
      disableAt:action==='SCHEDULE' ? new Date(deadline.value).toISOString() : undefined,
      replacementId:stopping && item.isDefault ? replacement.value || undefined : undefined
    })
    editing.value=''
    await refresh()
    message.value='已更新「'+item.name+'」'
  })
}
onMounted(()=>run(refresh))
</script>

<template>
  <section>
    <h1>模型管理</h1>
    <div class="defaults">
      <div v-for="kind in (['CHAT','EMBEDDING'] as const)" :key="kind">
        <small>{{ kind==='CHAT'?'默认聊天模型':'默认向量模型 · 1024 维' }}</small>
        <strong>{{ entries.find(m=>m.type===kind && m.isDefault)?.name || '尚未配置' }}</strong>
      </div>
    </div>
    <h2>新增配置</h2>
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
      <output :class="{error}" aria-live="polite">{{ busy?'请求中…':message }}</output>
    </form>
    <h2>已保存配置 <button :disabled="busy" @click="editing='';run(refresh)">刷新</button></h2>
    <article v-for="item in entries" :key="item.id">
      <div><b>{{ item.name }}</b> · {{ item.isDefault?'默认 · ':'' }}<span :class="item.status">{{ labels[item.status] }}</span>
        <small v-if="item.type==='CHAT'">关联 {{ item.dependencyCount }} 个应用（草稿 {{ item.draftApps }} 个，线上 {{ item.liveApps }} 个） · {{ item.nodeCount }} 个节点引用</small>
        <small v-else>关联 {{ item.dependencyCount }} 个知识库</small>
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
      </div>
      <form v-else class="plan" @submit.prevent="change(item,planned?'SCHEDULE':'DISABLE')">
        <b>{{ planned?'计划停用':'紧急停用' }} · {{ item.name }}</b>
        <small>{{ item.type==='CHAT'?'停用后引用节点将失效':'停用后关联知识库将锁定' }}，不会自动替换已有绑定。</small>
        <label v-if="planned">截止时间（本地时间）<input required type="datetime-local" v-model="deadline"></label>
        <label>停用原因<input v-model.trim="reason" maxlength="300" required></label>
        <label v-if="item.isDefault && alternatives(item).length">替代默认模型
          <select required v-model="replacement"><option value="">请选择</option>
            <option v-for="m in alternatives(item)" :key="m.id" :value="m.id">{{ m.name }}</option>
          </select>
        </label>
        <small v-else-if="item.isDefault" class="error">{{ planned?'请先新增同用途替代配置':'停用后该用途无法新增绑定' }}</small>
        <button class="primary" :disabled="busy || (planned && item.isDefault && !alternatives(item).length)">确认{{ planned?'计划':'停用' }}</button>
        <button type="button" :disabled="busy" @click="editing=''">取消</button>
      </form>
    </article>
    <small v-if="!entries.length && !busy">暂无模型配置</small>
  </section>
</template>

<style scoped>
.defaults,fieldset{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,300px),1fr));gap:14px}
.defaults div{background:#e7f5f2;border-radius:12px;padding:14px;overflow-wrap:anywhere}
.defaults strong{font-size:18px;display:block;margin-top:8px;color:#006659}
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
