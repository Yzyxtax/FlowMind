<script setup lang="ts">
import {ElMessage} from 'element-plus'
import PageSize from './PageSize.vue'
import {usePageSize} from './pageSize'
import {watch} from 'vue'
import { usePendingChanges } from './leave'
import {computed,onMounted,onUnmounted,ref} from 'vue'
import {Reading} from "@element-plus/icons-vue"
type Base={documentCount:number,kbId:string,name:string,description:string|null,embeddingModelId:string,modelName:string,status:string,disableAt?:string,progress:number,migrationError?:string,targetId?:string,migrationResult?:string}
type Doc={docId:string,filename:string,status:string,error?:string,attempt:number}
type Hit={metadata:{filename:string,docId:string},content:string,score:number}
const {api,initialId}=defineProps<{initialId?:string,api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
const bases=ref<Base[]>([]),docs=ref<Doc[]>([]),hits=ref<Hit[]>([])
const selected=ref(''),name=ref(''),description=ref(''),query=ref(''),topK=ref(5)
const editing=ref(false)
const uploadInput=ref<HTMLInputElement>()
const busy=ref(false),message=ref(''),searched=ref(false)
const base=computed(()=>bases.value.find(b=>b.kbId===selected.value))
type Model={id:string,name:string,type:string,isDefault:boolean}
const models=ref<Model[]>([]),model=ref(''),target=ref('')
const migrating=computed(()=>base.value?.status==='MIGRATING')
const locked=computed(()=>base.value?.status==='LOCKED')
const labels:Record<string,string>={ACTIVE:'正常',DEPRECATING:'即将停用',LOCKED:'已锁定',MIGRATING:'迁移中'}
function badge(b:Base){
  if(!b.disableAt||b.status!=='DEPRECATING')return labels[b.status]
  const time=new Date(b.disableAt).toLocaleString('sv-SE',{dateStyle:'short',timeStyle:'short'})
  return labels[b.status]+' · '+time
}
const dirty=()=>name.value!==(base.value?.name??'') ||
  description.value!==(base.value?.description??'') || !!(model.value || target.value || query.value)
usePendingChanges(dirty)


type Estimate={previewId:string,provider:string,documents:number,chunks:number,tokens:number,price?:string,unit?:number,currency?:string,fee:string,seconds?:number,rate?:number}
const preview=ref<Estimate>(),accepted=ref(false),tab=ref('文档管理'),listing=ref(!initialId)
const keyword=ref(''),status=ref(''),page=ref(1),size=usePageSize('knowledge')
const docPage=ref(1),docSize=usePageSize('documents')
const filtered=computed(()=>bases.value.filter(b=>(!status.value||b.status===status.value)&&
  (b.name+' '+b.modelName).toLowerCase().includes(keyword.value.trim().toLowerCase())))
watch([size,status,keyword],()=>page.value=1)
watch(docSize,()=>docPage.value=1)
watch([query,topK],()=>searched.value=false)
function clearPreview(){
  preview.value=undefined
  accepted.value=false
}
function open(id:string,next='文档管理'){
  editing.value=false
  tab.value=next
  listing.value=false
  void run(()=>select(id))
}
function back(){
  if(dirty()&&!confirm('有未保存的输入，确定返回列表吗？'))return
  listing.value=true
  void run(async()=>{
    await select('')
    bases.value=await api<Base[]>('knowledge')
  })
}
function estimate(){
  clearPreview()
  if(target.value)void run(async()=>{
    preview.value=await api<Estimate>(path.value+'/migrations/preview','POST',{targetId:target.value})
  })
}
function migrate(){
  const current=preview.value
  if(!current||!accepted.value||busy.value)return
  if(name.value!==base.value?.name||description.value!==(base.value?.description??'')){
    message.value='请先保存或撤销知识库资料修改'
    return
  }
  if(!confirm('确认启动迁移？期间暂停检索和文档变更。'))return
  clearPreview()
  void run(async()=>{
    await api(path.value+'/migrations','POST',{targetId:target.value,confirmed:true,previewId:current.previewId})
    ElMessage.success('迁移已启动')
    target.value=''
    searched.value=false
    hits.value=[]
    bases.value=await api<Base[]>('knowledge')
    await refresh()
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
  clearPreview()
  docPage.value=1
  query.value=''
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
  if(id && !bases.value.some(b=>b.kbId===id))throw new Error('知识库已删除或无权访问')
  await select(id??'')
}
onMounted(()=>run(async()=>{
  await load(initialId)
  models.value=(await api<Model[]>('models/available')).filter(m=>m.type==='EMBEDDING')
}))
function save(){
  void run(async()=>{
    const body={name:name.value,description:description.value,embeddingModelId:model.value||undefined}
    if(selected.value){
      await api(path.value,'PUT',body)
      bases.value=await api<Base[]>('knowledge')
    }else await load((await api<{kbId:string}>('knowledge','POST',body)).kbId)
    editing.value=false
    ElMessage.success('知识库已保存')
  })
}
function remove(doc?:Doc){
  if(!confirm(doc?'确认删除该文档？':'确认删除知识库及全部文档？'))return
  void run(async()=>{
    await api(path.value+(doc?'/documents/'+doc.docId:''),'DELETE')
    ElMessage.success('删除成功')
    if(doc){clearPreview();searched.value=false;await refresh();docPage.value=1}
    else{listing.value=true;page.value=1;await load()}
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
    clearPreview();searched.value=false;ElMessage.success('文档已上传')
    await refresh()
  })
}
function retry(doc:Doc){
  void run(async()=>{
    await api(path.value+'/documents/'+doc.docId+'/retry','POST')
    clearPreview();ElMessage.success('已重新提交处理')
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
  <div class="knowledge">
    <p v-if="message" role="alert">{{ message }}</p>
    <button v-if="listing&&message" :disabled="busy" @click="run(()=>load())">重新加载</button>
    <fieldset :disabled="busy">
      <template v-if="listing">
        <div class="bar"><h1>知识库</h1><button class="primary" @click="open('')">＋ 创建知识库</button></div>
        <div class="bar tools">
          <div class="tabs" aria-label="知识库状态">
            <button :aria-pressed="!status" @click="status=''">全部</button>
            <button v-for="(label,key) in labels" :key="key" :aria-pressed="status===key" @click="status=key">{{ label }}</button>
          </div>
          <input type="search" v-model="keyword" placeholder="搜索知识库或模型">
          <PageSize :size="size" @change="size=$event"/>
        </div>
        <p v-if="!filtered.length&&!busy&&!message">暂无符合条件的知识库</p>
        <article class="card library" v-for="b in filtered.slice((page-1)*size,page*size)" :key="b.kbId">
          <div class="row">
            <Reading class="book" aria-hidden="true"/>
            <h3>{{ b.name }}</h3>
            <span class="tag" :class="b.status">{{ badge(b) }}</span>
            <div class="actions">
              <button class="link" @click="open(b.kbId)">管理文档</button>
              <button class="link" @click="open(b.kbId,'模型迁移')">模型迁移</button>
            </div>
          </div>
          <div class="meta">{{ b.modelName }}　·　{{ b.documentCount }} 份文档</div>
        </article>
        <div v-if="filtered.length>size" class="bar">
          <button :disabled="page===1" @click="page--">上一页</button>{{ page }} / {{ Math.ceil(filtered.length/size) }}
          <button :disabled="page*size>=filtered.length" @click="page++">下一页</button>
        </div>
      </template>
      <template v-else>
      <button class="link" @click="back">← 知识库</button>
      <div class="row title">
        <h1>{{ base?.name||'创建知识库' }}</h1>
        <span v-if="base" class="tag" :class="base.status">{{ badge(base) }}</span>
        <button v-if="base" style="margin-left:auto" :aria-expanded="editing" @click="editing=!editing">{{ editing?'收起资料':'编辑资料' }}</button>
      </div>
      <div v-if="base" class="muted">{{ base.modelName }}</div>
      <form v-if="!base||editing" class="card" @submit.prevent="save">
        <input v-model.trim="name" required maxlength="100" placeholder="知识库名称">
        <input v-model="description" maxlength="4000" placeholder="说明（可选）">
        <select v-if="!base" v-model="model" aria-label="向量模型">
          <option value="">使用当前默认向量模型</option>
          <option v-for="m in models" :key="m.id" :value="m.id">{{ m.name }} {{ m.isDefault?'· 默认':'' }}</option>
        </select>
        <button class="primary">{{ base?'保存修改':'创建知识库' }}</button>
        <button v-if="base" :disabled="migrating" type="button" @click="remove()">删除知识库</button>
      </form>
      <template v-if="base">
        <p class="note" v-if="locked">向量模型已停用，请迁移以恢复检索。</p>
        <div class="tabs"><button v-for="t in ['文档管理','检索测试','模型迁移']" :key="t" :aria-pressed="t===tab" @click="tab=t">{{ t }}</button></div>
        <div class="card" v-show="tab==='模型迁移'">
        <p class="note" v-if="base.migrationResult">{{ base.migrationResult }}
          <button v-if="!base.migrationError&&!locked&&!migrating" @click="tab='检索测试'">核对检索来源</button>
        </p>
        <p v-if="base.migrationError" role="alert">{{ base.migrationError }}</p>
        <p v-if="migrating">迁移至 {{ models.find(m=>m.id===base?.targetId)?.name??base.targetId }} · {{ base.progress }}%
          <progress :value="base.progress" max="100"/></p>
        <template v-else>
          <div class="row"><h2>选择目标向量模型</h2><span class="tag ACTIVE">预览不会外发文本</span></div>
          <p class="muted">仅列出其他正常启用的向量模型。</p>
          <p v-if="docs.some(d=>!['READY','FAILED'].includes(d.status))">文档处理中，请完成后再预览。</p>
          <select :disabled="docs.some(d=>!['READY','FAILED'].includes(d.status))" v-model="target" @change="estimate" aria-label="迁移目标">
            <option value="">选择迁移目标</option>
            <option v-for="m in models.filter(m=>m.id!==base?.embeddingModelId)" :key="m.id" :value="m.id">{{ m.name }}</option>
          </select>
          <button v-if="target&&!preview" @click="estimate">重新预览</button>
          <div v-if="preview" class="estimate">
            <p>接收方 {{ preview.provider }} · 仅发送 {{ preview.documents }} 份就绪文档的切片正文，不发送原文件。</p>
            <div class="metrics">
              <div>切片数<b>{{ preview.chunks }}</b></div>
              <div>估算 Token<b>{{ preview.tokens.toLocaleString() }}</b></div>
              <div>预计费用<b>{{ preview.fee }}</b></div>
              <div>预计耗时<b>{{ preview.seconds==null?'未知':preview.seconds+' 秒' }}</b></div>
            </div>
            <details><summary>估算依据与误差</summary>
              <p>本地按每汉字 1 Token、每 4 个其他字符 1 Token 逐片向上取整。实际分词可能不同，估算不作为账单。</p>
              <p>{{ preview.price==null?'目标未配置价格':preview.tokens+' ÷ '+preview.unit+' × '+preview.price+' '+preview.currency }}</p>
              <p>{{ preview.rate?'切片数 ÷ 近期同配置中位吞吐 '+preview.rate+' 片/秒，向上取整':'暂无同配置成功记录，耗时未知' }}</p>
            </details>
            <p class="note">迁移期间暂停检索和文档变更。预览有效期 10 分钟。</p>
            <label><input v-model="accepted" type="checkbox">我确认发送切片正文，了解可能产生费用并改变召回效果。</label>
            <div class="actions"><button @click="target='';clearPreview()">取消</button>
          <button class="primary" :disabled="!accepted" @click="migrate">{{ base.migrationError?'重试迁移':'迁移知识库' }}</button></div>
          </div>
        </template>
        </div>
        <div class="card" v-show="tab==='文档管理'">
        <div class="row">
          <h2>文档 · {{ docs.length }}</h2>
          <div class="actions">
            <PageSize :size="docSize" @change="docSize=$event"/>
            <button class="link" @click="run(refresh)">刷新状态</button>
            <input ref="uploadInput" hidden type="file" :disabled="locked||migrating" accept=".pdf,.docx,.txt,.md" @change="upload">
            <button class="primary" :disabled="locked||migrating" @click="uploadInput?.click()">＋ 上传文档</button>
          </div>
        </div>
        <p class="muted">PDF、DOCX、TXT、MD　·　单文件不超过 50 MB</p>
        <p v-if="!docs.length&&!busy">暂无文档</p>
        <article class="row line" v-for="d in docs.slice((docPage-1)*docSize,docPage*docSize)" :key="d.docId">
          <div><strong>{{ d.filename }}</strong><small>第 {{ d.attempt }} 批</small><p v-if="d.error" role="alert">{{ d.error }}</p></div>
          <span class="tag" :class="d.status">{{ states[d.status] }}</span>
          <button class="link" v-if="d.status==='FAILED'" :disabled="locked||migrating" @click="retry(d)">重试</button>
          <button class="link" :disabled="migrating" @click="remove(d)">删除</button>
        </article>
        <div class="bar" v-if="docs.length>docSize">
          <button :disabled="docPage===1" @click="docPage--">上一页</button>{{ docPage }} / {{ Math.ceil(docs.length/docSize) }}
          <button :disabled="docPage*docSize>=docs.length" @click="docPage++">下一页</button>
        </div></div>
        <div class="card" v-show="tab==='检索测试'">
        <h2>检索测试</h2>
        <p class="muted">查看与问题最相关的文档片段。</p>
        <form @submit.prevent="search">
          <input v-model.trim="query" required placeholder="输入问题">
          <label>召回数量 <input v-model.number="topK" type="number" min="1" required></label>
          <button class="primary" :disabled="locked||migrating">开始检索</button>
        </form>
        <template v-if="searched">
          <p v-if="!hits.length">已就绪文档中没有命中片段。</p>
          <details class="line hit" v-for="(hit,i) in hits" :key="i">
            <summary>
              <span class="row">
                <strong>{{ hit.metadata.filename }}</strong>
                <span class="tag ACTIVE">相似度 {{ hit.score.toFixed(4) }}</span>
                <span class="toggle"><span>查看来源</span><span>收起</span></span>
              </span>
              <span class="excerpt">{{ hit.content.slice(0,160).replace(/\s+/g,' ') }}{{ hit.content.length>160?'…':'' }}</span>
            </summary>
            <small>文档 ID　{{ hit.metadata.docId }}</small>
            <p class="source">{{ hit.content }}</p>
          </details>
        </template>
        </div>
      </template>
      </template>
    </fieldset>
  </div>
</template>
<style scoped>
.knowledge,fieldset{min-width:0;overflow-wrap:anywhere}
fieldset{border:0;margin:0;padding:0}
h1,h2,h3,form{margin:0}
h3{font-size:16px}
.row,.bar,.tabs,.actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap;min-width:0}
.row>*{min-width:0}
.bar,.tabs{margin:22px 0}
.bar:first-child{margin-top:0}
.bar h1{margin-right:auto}
.tools .tabs{margin:0 auto 0 0}
.tools input[type=search]{flex:0 1 210px}
.tabs{gap:5px}
.tabs button,.link{background:transparent;border:none;color:var(--muted);padding:6px 12px}
.tabs [aria-pressed=true]{background:#e8e7fc;color:#4941bb;font-weight:600}
.link{color:var(--brand);font-size:13px;padding:4px;font-weight:500}
.card{display:block;background:white;padding:21px;border:1px solid var(--line);border-radius:14px;margin:16px 0;box-shadow:0 2px 5px #28376304}
.library:hover{box-shadow:0 5px 18px #2535630e;border-color:#cdd2e2}
.book{width:19px;height:19px;flex:none}
.actions{margin-left:auto;flex:0 0 auto;max-width:100%}
.meta{margin-top:3px}
.tag{font-size:12px;border-radius:5px;background:#fff2d9;color:#975409;padding:2px 8px}
.ACTIVE,.READY{background:#e5f8f1;color:#0d7555}
.MIGRATING{background:var(--tint);color:var(--brand)}
.FAILED{background:#fff0ee;color:#aa3520}
.title{margin:10px 0;padding-right:0}

form.card{display:flex}
.muted,.excerpt{color:var(--muted)}
.note,.metrics,.source{margin:18px 0;padding:16px;border-radius:10px;background:#f1f2fe;color:#48469b}
.metrics{display:grid;grid-template-columns:repeat(auto-fit,minmax(135px,1fr));gap:14px;color:var(--muted);font-size:12px}
.metrics b{display:block;font-size:18px;color:var(--ink)}
.estimate .actions{justify-content:flex-end;margin-top:18px}
progress{width:100%;accent-color:var(--brand)}
.line,.estimate{border-top:1px solid var(--line);margin-top:16px;padding:16px 0 4px}
summary{cursor:pointer;color:var(--brand)}
.hit summary{list-style:none;color:var(--ink)}
.hit strong{flex:1}
.toggle{color:var(--brand);font-size:13px}
.toggle span:last-child,.hit[open] .toggle span:first-child{display:none}
.hit[open] .toggle span:last-child{display:inline}
.excerpt{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;margin-top:8px}
.hit[open] .excerpt{display:none}
.source,.metrics{background:#f7f8fc}
.source{white-space:pre-wrap;color:var(--ink);line-height:1.8}
input[type=number]{width:85px}
[role=alert]{color:#aa3520}
@media(max-width:650px){
.card{padding:15px}.tools input[type=search],form input[placeholder="输入问题"]{flex-basis:100%}
.library .actions{order:3;margin:0;width:100%}
.hit strong,.line>div{flex-basis:100%}
.toggle{margin-left:auto}
.title{padding:0}
}
</style>
