<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from 'vue'
type Base={kbId:string,name:string,description:string|null,embeddingModelId:string,modelName:string,status:string,disableAt?:string,progress:number,migrationError?:string,targetId?:string}
type Doc={docId:string,filename:string,status:string,error?:string,attempt:number}
type Hit={metadata:{filename:string,docId:string},content:string,score:number}
const {api}=defineProps<{api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
const bases=ref<Base[]>([]),docs=ref<Doc[]>([]),hits=ref<Hit[]>([])
const selected=ref(''),name=ref(''),description=ref(''),query=ref(''),topK=ref(5)
const busy=ref(false),message=ref(''),searched=ref(false)
const base=computed(()=>bases.value.find(b=>b.kbId===selected.value))
type Model={id:string,name:string,type:string,isDefault:boolean}
const models=ref<Model[]>([]),model=ref(''),target=ref('')
const migrating=computed(()=>base.value?.status==='MIGRATING')
const locked=computed(()=>base.value?.status==='LOCKED')
const labels:Record<string,string>={ACTIVE:'正常',DEPRECATING:'即将停用',LOCKED:'已锁定',MIGRATING:'迁移中'}
function migrate(){
  const destination=models.value.find(m=>m.id===target.value)
  if(!destination||!confirm('将已有就绪切片正文发送至 '+destination.name+'，可能产生费用并改变召回效果。迁移期间暂停检索和文档变更，确认继续？'))return
  void run(async()=>{
    await api(path.value+'/migrations','POST',{targetId:destination.id,confirmed:true})
    await load(selected.value)
  })
}
const path=computed(()=>'knowledge/'+selected.value)
const states:Record<string,string>={UPLOADED:'排队中',PARSING:'解析中',CHUNKING:'切片中',EMBEDDING:'向量化中',READY:'已就绪',FAILED:'失败'}
let timer:number|undefined,version=0
onUnmounted(()=>{version++;clearTimeout(timer)})
async function run(fn:()=>Promise<void>){
  busy.value=true
  message.value=''
  try{await fn()}catch(e){message.value=String(e).replace(/^Error: /,'')}
  finally{busy.value=false}
}
async function refresh(){
  clearTimeout(timer)
  const current=++version
  if(!selected.value)return
  const rows=await api<Doc[]>(path.value+'/documents')
  if(version!==current)return
  if(migrating.value){
    const fresh=await api<Base[]>('knowledge')
    if(version!==current)return
    bases.value=fresh
  }
  docs.value=rows
  if(migrating.value||rows.some(d=>!['READY','FAILED'].includes(d.status)))
    timer=window.setTimeout(()=>refresh().catch(e=>message.value=String(e)),2000)
}
async function select(id:string){
  target.value=model.value=''
  selected.value=id
  name.value=base.value?.name??''
  description.value=base.value?.description??''
  docs.value=[]
  searched.value=false
  await refresh()
}
async function load(id?:string){
  bases.value=await api<Base[]>('knowledge')
  await select(id??bases.value[0]?.kbId??'')
}
onMounted(()=>run(async()=>{
  await load()
  models.value=(await api<Model[]>('models/available')).filter(m=>m.type==='EMBEDDING')
}))
function choose(event:Event){
  const id=(event.target as HTMLSelectElement).value
  void run(()=>select(id))
}
function save(){
  void run(async()=>{
    const body={name:name.value,description:description.value,embeddingModelId:model.value||undefined}
    if(selected.value){
      await api(path.value,'PUT',body)
      await load(selected.value)
    }else await load((await api<{kbId:string}>('knowledge','POST',body)).kbId)
  })
}
function remove(doc?:Doc){
  if(!confirm(doc?'确认删除该文档？':'确认删除知识库及全部文档？'))return
  void run(async()=>{
    await api(path.value+(doc?'/documents/'+doc.docId:''),'DELETE')
    await load(doc?selected.value:undefined)
  })
}
function upload(event:Event){
  const input=event.target as HTMLInputElement
  const file=input.files?.[0]
  input.value=''
  if(!file)return
  void run(async()=>{
    if(!file.size||file.size>52428800)throw Error('请选择非空且不超过 50 MB 的文件')
    const data=new FormData()
    data.append('file',file)
    await api(path.value+'/documents','POST',data)
    await refresh()
  })
}
function retry(doc:Doc){
  void run(async()=>{
    await api(path.value+'/documents/'+doc.docId+'/retry','POST')
    await refresh()
  })
}
function search(){
  searched.value=false
  void run(async()=>{
    hits.value=await api<Hit[]>(path.value+'/retrieval-test','POST',{query:query.value,topK:topK.value})
    searched.value=true
  })
}
</script>
<template>
  <section>
    <h2>知识库</h2>
    <p v-if="message" role="alert">{{ message }}</p>
    <fieldset :disabled="busy">
      <label>当前知识库 <select :value="selected" @change="choose">
        <option value="">＋ 新建知识库</option>
        <option v-for="b in bases" :key="b.kbId" :value="b.kbId">{{ b.name }} · {{ b.modelName }} · {{ labels[b.status] }} {{ b.disableAt?new Date(b.disableAt).toLocaleString():'' }}</option>
      </select></label>
      <form @submit.prevent="save">
        <input v-model.trim="name" required maxlength="100" placeholder="知识库名称">
        <input v-model="description" maxlength="4000" placeholder="说明（可选）">
        <select v-if="!base" v-model="model" aria-label="向量模型">
          <option value="">使用当前默认向量模型</option>
          <option v-for="m in models" :key="m.id" :value="m.id">{{ m.name }} {{ m.isDefault?'· 默认':'' }}</option>
        </select>
        <button>{{ base?'保存修改':'创建知识库' }}</button>
        <button v-if="base" :disabled="migrating" type="button" @click="remove()">删除知识库</button>
      </form>
      <template v-if="base">
        <h3>{{ base.modelName }} · {{ labels[base.status] }} {{ base.disableAt?new Date(base.disableAt).toLocaleString():'' }}</h3>
        <p v-if="locked">向量模型已停用，请迁移以恢复检索。</p>
        <p v-if="base.migrationError" role="alert">{{ base.migrationError }}</p>
        <p v-if="migrating">迁移至 {{ models.find(m=>m.id===base?.targetId)?.name??base.targetId }} · {{ base.progress }}%
          <progress :value="base.progress" max="100"/></p>
        <template v-else>
          <select v-model="target" aria-label="迁移目标">
            <option value="">选择迁移目标</option>
            <option v-for="m in models.filter(m=>m.id!==base?.embeddingModelId)" :key="m.id" :value="m.id">{{ m.name }}</option>
          </select>
          <button :disabled="!target" @click="migrate">{{ base.migrationError?'重试迁移':'迁移知识库' }}</button>
        </template>
        <h3>文档 · {{ docs.length }}</h3>
        <label>上传 PDF、DOCX、TXT 或 MD（最大 50 MB） <input type="file" :disabled="locked||migrating" accept=".pdf,.docx,.txt,.md" @change="upload"></label>
        <button @click="run(refresh)">刷新状态</button>
        <article v-for="d in docs" :key="d.docId">
          <strong>{{ d.filename }}</strong> · {{ states[d.status] }} {{ d.error }}
          <button v-if="d.status==='FAILED'" :disabled="locked||migrating" @click="retry(d)">重试</button>
          <button :disabled="migrating" @click="remove(d)">删除</button>
        </article>
        <h3>检索测试</h3>
        <form @submit.prevent="search">
          <input v-model.trim="query" required placeholder="输入问题">
          <label>召回数量 <input v-model.number="topK" type="number" min="1" required></label>
          <button :disabled="locked||migrating">检索</button>
        </form>
        <template v-if="searched">
          <p v-if="!hits.length">已就绪文档中没有命中片段。</p>
          <article v-for="(hit,i) in hits" :key="i">
            <strong>{{ hit.metadata.filename }}</strong> · 相似度 {{ hit.score.toFixed(4) }}
            <p>{{ hit.content }}</p>
          </article>
        </template>
      </template>
    </fieldset>
  </section>
</template>
<style scoped>
fieldset{border:0;padding:0}form,article{display:flex;align-items:center;gap:12px;flex-wrap:wrap;padding:16px 0;border-bottom:1px solid #dde6e5}
article,p{overflow-wrap:anywhere}article p{width:100%;white-space:pre-wrap}input[type=number]{width:85px}
[role=alert]{color:#aa3520}
</style>
