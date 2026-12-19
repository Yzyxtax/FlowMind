<script setup lang="ts">
import { onMounted, ref } from 'vue'

type Kind = 'CHAT' | 'EMBEDDING'
type Config = { type:Kind; name:string; modelName:string; baseUrl:string; timeoutMs:number }
type Model = Config & { id:string; enabled:boolean; isDefault:boolean; maskedKey:string; dimension:number|null }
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

function disable(model:Model) {
  if (!confirm('停用「'+model.name+'」后将无法调用，确认停用？')) return
  void run(async()=>{
    await api('models/'+model.id+'/disable','POST')
    await refresh()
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
      <small class="hint">测试和保存都会请求供应商，可能产生费用。保存向量配置会停用旧向量模型，已有向量需重建。</small>
      <button :disabled="busy" value="test">测试连接</button>
      <button class="primary" :disabled="busy" value="save">验证并设为默认</button>
      <output :class="{error}" aria-live="polite">{{ busy?'请求中…':message }}</output>
    </form>
    <h2>已保存配置</h2>
    <article v-for="item in entries" :key="item.id">
      <div><b>{{ item.name }}</b> · {{ item.isDefault?'默认':item.enabled?'已启用':'已停用' }}
        <small>{{ item.modelName }} · {{ item.dimension?item.dimension+' 维':'聊天' }} · {{ item.timeoutMs }} ms</small>
        <small>{{ item.baseUrl }} · {{ item.maskedKey }}</small>
      </div>
      <button :disabled="busy || !item.enabled" @click="disable(item)">停用</button>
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
.error{color:#ae3016}
</style>
