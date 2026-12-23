<script setup lang="ts">
defineOptions({name:'WorkflowEditor'})
import {computed,onMounted,onUnmounted,ref,watch,toRaw} from 'vue'
import {Graph} from '@antv/x6'
import {register} from '@antv/x6-vue-shape'
import Card from './Card.vue'
import {CanvasAdapter,labels,shape,upstream,validParams,type Canvas,type Item} from './canvas'
import {consume,type Frame} from './stream'
import {useEditor} from './store'

type Model={id:string,name:string,type:string,isDefault:boolean,status?:string,disableAt?:string}
const props=defineProps<{appId:string,token:string,api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
const emit=defineEmits<{logout:[]}>()
const store=useEditor()
store.$reset()
store.appId=props.appId
const path='apps/'+props.appId
const surface=ref<HTMLElement>(),item=ref<Item>(),models=ref<Model[]>([]),bindings=ref<Model[]>([])
const busy=ref(false),ready=ref(false),message=ref(''),revision=ref(0),values=ref<Record<string,string>>({})
const locked=computed(()=>busy.value||store.running)
let graph:Graph,adapter:CanvasAdapter,controller:AbortController|undefined
const draft=computed(()=>revision.value&&ready.value?adapter.read():undefined)
const variables=computed(()=>draft.value?.nodes.find(n=>n.type==='start')?.config.variables??[])
const options=computed(()=>draft.value?upstream(draft.value,store.selected):[])
const binding=computed(()=>bindings.value.find(m=>m.id===item.value?.config.modelId))
const unavailable=computed(()=>item.value?.config.modelId&&!models.value.some(m=>m.id===item.value?.config.modelId))
watch(item,n=>{
  if(n&&graph.getCellById(n.id)?.isNode()){
    graph.getCellById(n.id).setData(structuredClone(toRaw(n)),{overwrite:true})
    revision.value++
  }
},{deep:true,flush:'sync'})
const bases=ref<{kbId:string,name:string,status:string,disableAt?:string}[]>([])
watch(()=>item.value?.type,async type=>{
  if(type!=='knowledgeRetrieval')return
  try{bases.value=await props.api('knowledge')}catch(e){message.value=String(e)}
})
function select(id=''){
  store.selected=id
  const cell=graph.getCellById(id)
  item.value=cell?.isNode()?structuredClone(cell.getData<Item>()):undefined
}
function add(type:Item['type'],event?:DragEvent){
  if(locked.value||!ready.value)return
  const nodes=graph.getNodes()
  if((type==='start'||type==='end')&&nodes.some(n=>n.getData<Item>().type===type)){message.value='开始和结束节点只能各有一个';return}
  let id:string=type
  for(let i=2;graph.getCellById(id);i++)id=type+i
  const point=event?graph.clientToLocal(event.clientX,event.clientY):{x:36+nodes.length%3*230,y:90+Math.floor(nodes.length/3)*120}
  const config=type==='start'?{variables:[{name:'query',type:'string',required:true}]}:
    type==='knowledgeRetrieval'?{query:'',topK:5}:type==='end'?{output:''}:{modelId:models.value.find(m=>m.isDefault)?.id,prompt:'',maxTokens:512}
  graph.addNode(shape({id,type,name:labels[type],position:{x:point.x,y:point.y},config}))
  select(id)
}
function drop(e:DragEvent){
  const type=e.dataTransfer?.getData('application/flowmind')
  if(type&&Object.hasOwn(labels,type))add(type as Item['type'],e)
}
function remove(){
  if(store.selected)graph.removeCell(store.selected)
  select()
}
function insert(v:string){
  if(!item.value)return
  const key=item.value.type==='end'?'output':item.value.type==='knowledgeRetrieval'?'query':'prompt'
  item.value.config[key]=(item.value.config[key]??'')+v
}
function resetRun(){
  store.results={}
  store.answer=store.trace=''
  graph.getNodes().forEach(n=>n.prop('runState',''))
}
async function perform(action:()=>Promise<void>){
  busy.value=true
  message.value=''
  try{await action()}catch(e){message.value=String(e).replace(/^Error: /,'')}
  finally{busy.value=false}
}
function load(){
  if(ready.value&&!confirm('重新加载将覆盖本地修改，继续吗？'))return
  void perform(async()=>{
    const [data,choices]=await Promise.all([props.api<{canvas:Canvas,canvasVersion:number,bindings:Model[]}>(path+'/canvas'),
      props.api<Model[]>('models/available')])
    if(!surface.value)return
    select()
    adapter.load(data.canvas)
    bindings.value=data.bindings??[]
    models.value=choices.filter(m=>m.type==='CHAT')
    store.version=data.canvasVersion
    ready.value=true
    revision.value++
    resetRun()
  })
}
async function save(){
  const canvas=adapter.read()
  if(canvas.nodes.some(n=>n.type==='llm'&&!validParams(n.config)))throw Error('请检查模型参数')
  if(canvas.nodes.some(n=>n.type==='knowledgeRetrieval'&&(!n.config.kbId||!n.config.query?.trim()||
    !Number.isInteger(n.config.topK??5)||(n.config.topK??5)<1)))throw Error('请选择知识库，填写问题和正整数召回数量')
  const data=await props.api<{canvasVersion:number}>(path+'/canvas','PUT',{canvasVersion:store.version,canvas})
  if(!surface.value)return
  store.version=data.canvasVersion
  message.value='已保存 v'+store.version
}
function frame(name:string,d:Frame,inputs:Record<string,unknown>){
  if(name==='workflowStarted')store.trace=d.traceId
  if(!d.nodeId)return
  const node=graph.getCellById(d.nodeId)
  if(name==='nodeStarted'){
    const n=node.getData<Item>()
    const resolve=(s='')=>s.replace(/\{\{(\w+)\.(\w+)\}\}/g,(_,id,key)=>{
      const value=(store.results[id]?.output as Record<string,unknown>)?.[key]
      if(key==='chunks'&&Array.isArray(value))
        return value.map(hit=>'来源：'+hit.metadata.filename+'\n'+hit.content+'\n').join('')
      return String(value??'')
    })
    const input=n.type==='start'?inputs:n.type==='end'?resolve(n.config.output):
      n.type==='knowledgeRetrieval'?{query:resolve(n.config.query),topK:n.config.topK??5}:
      {systemPrompt:resolve(n.config.systemPrompt),prompt:resolve(n.config.prompt)}
    store.results[d.nodeId]={input,status:d.status,text:''}
  }
  const row=store.results[d.nodeId]
  if(name==='textChunk')row.text+=d.text
  if(name==='nodeFinished')Object.assign(row,{status:d.status,output:d.outputs??d.code,ms:d.durationMs})
  node.prop('runState',row.status)
}
async function debug(){
  const inputs:Record<string,unknown>={}
  for(const v of variables.value){
    const value=values.value[v.name]
    if(!value&&v.required)throw Error('请填写 '+v.name)
    if(value)inputs[v.name]=v.type==='string'?value:JSON.parse(value)
  }
  await save()
  if(!surface.value)return
  resetRun()
  store.running=true
  controller=new AbortController()
  const {signal}=controller
  try{
    const res=await fetch('/api/v1/'+path+'/debug/run',{method:'POST',signal,
      headers:{Authorization:'Bearer '+props.token,'Content-Type':'application/json',Accept:'text/event-stream, application/json'},
      body:JSON.stringify({inputs,canvasVersion:store.version})})
    if(res.status===401)emit('logout')
    if(!res.ok||!res.body)throw Error((await res.json()).message||'运行失败')
    const answer=await consume(res.body,signal,(name,d)=>frame(name,d,inputs))
    if(surface.value)store.answer=answer
  }catch(e){
    if(surface.value){
      for(const [id,row] of Object.entries(store.results))if(row.status==='RUNNING'){
        row.status=signal.aborted?'已中断':'失败'
        graph.getCellById(id)?.prop('runState',row.status)
      }
    }
    throw signal.aborted?Error('已中断'):e
  }finally{if(surface.value)store.running=false}
}
onMounted(()=>{
  register({shape:'workflow-card',width:184,height:74,component:Card})
  graph=new Graph({container:surface.value!,autoResize:true,grid:{visible:true,size:16},panning:true,
    mousewheel:{enabled:true,minScale:.3,maxScale:2},interacting:()=>!locked.value,
    connecting:{allowBlank:false,allowLoop:false,allowEdge:false,allowNode:false,allowMulti:false,
      validateMagnet:({magnet})=>magnet.getAttribute('port')==='output',
      validateConnection:({sourcePort,targetPort})=>sourcePort==='output'&&targetPort==='input'}})
  adapter=new CanvasAdapter(graph)
  graph.on('cell:click',({cell})=>select(cell.id))
  graph.on('blank:click',()=>select())
  graph.on('cell:added',()=>revision.value++)
  graph.on('cell:removed',()=>revision.value++)
  graph.on('edge:connected',()=>revision.value++)
  load()
})
onUnmounted(()=>{controller?.abort();graph.dispose()})
</script>
<template>
  <section class="studio">
    <div class="bar">
      <strong>工作流 · v{{ store.version }}</strong>
      <button :disabled="locked" @click="load">重新加载</button>
      <button :disabled="locked||!ready" @click="perform(save)">保存草稿</button>
      <button v-if="store.running" @click="controller?.abort()">中断</button>
      <button v-else class="primary" :disabled="locked||!ready" @click="perform(debug)">保存并试运行</button>
    </div>
    <p role="status">{{ message || '点击或拖入节点，从右侧端口连到下一个节点左侧。拖动空白处平移，滚轮缩放。' }}</p>
    <div class="layout">
      <div>
        <div class="bar">
          <button v-for="(label,type) in labels" :key="type" draggable="true" :disabled="locked||!ready"
            @dragstart="$event.dataTransfer?.setData('application/flowmind',type)" @click="add(type)">＋ {{ label }}</button>
          <button @click="graph.zoomToFit({padding:36,maxScale:1})">适应画布</button>
          <button :disabled="locked||!store.selected" @click="remove">删除所选</button>
        </div>
        <div class="stage" @dragover.prevent @drop.prevent="drop"><div ref="surface"></div></div>
      </div>
      <aside>
        <fieldset v-if="item" :disabled="locked">
          <legend>节点属性 · {{ item.id }}</legend>
          <label>名称<input v-model="item.name"></label>
          <template v-if="item.type==='start'">
            <div v-for="(v,i) in item.config.variables" :key="i">
              <label>变量名<input v-model="v.name"></label>
              <select v-model="v.type"><option>string</option><option>number</option><option>boolean</option></select>
              <label><input v-model="v.required" type="checkbox">必填</label>
              <button @click="item.config.variables?.splice(i,1)">移除</button>
            </div>
            <button @click="(item.config.variables??=[]).push({name:'',type:'string',required:true})">添加变量</button>
          </template>
          <template v-else>
            <template v-if="item.type==='knowledgeRetrieval'">
              <label>知识库<select v-model="item.config.kbId">
                <option v-for="b in bases" :key="b.kbId" :value="b.kbId" :disabled="['LOCKED','MIGRATING'].includes(b.status)">{{ b.name }} {{ b.status==='LOCKED'?'已锁定':b.status==='MIGRATING'?'迁移中':b.status==='DEPRECATING'?'即将停用 '+b.disableAt:'' }}</option>
              </select></label>
              <label>问题模板<textarea v-model="item.config.query"/></label>
              <label>召回数量<input v-model.number="item.config.topK" type="number" min="1" placeholder="5"></label>
              <small>将 chunks 插入下游提示词，可按相似度顺序引用文件名和正文。</small>
            </template>
            <template v-else-if="item.type==='llm'">
              <label>聊天模型<select v-model="item.config.modelId">
                <option v-if="unavailable" :value="item.config.modelId">{{ binding?.name || item.config.modelId }} · 原引用</option>
                <option v-for="m in models" :key="m.id" :value="m.id">{{ m.name }} {{ m.isDefault?'· 默认':'' }}</option>
              </select></label>
              <p v-if="unavailable">{{ binding?.status==='DEPRECATING'?'计划停用':'已失效' }} {{ binding?.disableAt }}，请在上方更换模型</p>
              <p v-if="!models.length">暂无可选聊天模型，请联系管理员。</p>
              <label>系统提示词<textarea :value="item.config.systemPrompt" @change="item.config.systemPrompt=($event.target as HTMLTextAreaElement).value||undefined"/></label>
              <label>提示词<textarea v-model="item.config.prompt"/></label>
              <label>温度（0–2）<input type="number" step=".1" :value="item.config.temperature" @input="item.config.temperature=($event.target as HTMLInputElement).valueAsNumber"></label>
              <label>最大 Token 数<input v-model.number="item.config.maxTokens" type="number" min="1"></label>
              <p v-if="!validParams(item.config)">温度须在 0–2，Token 数须为正整数。</p>
            </template>
            <label v-else>输出模板<textarea v-model="item.config.output"/></label>
            <small>插入上游变量</small>
            <button v-for="v in options" :key="v" @click="insert(v)">{{ v }}</button>
          </template>
        </fieldset>
        <p v-else>{{ store.selected?'已选中连线，可删除':'选择节点编辑属性' }}</p>
        <h3>试运行输入</h3>
        <label v-for="v in variables" :key="v.name">{{ v.name }} {{ v.required?'*':'' }}<input v-model="values[v.name]" :disabled="locked"></label>
        <h3 v-if="store.answer">最终回答</h3>
        <pre>{{ store.answer }}</pre>
        <small>{{ store.trace }}</small>
        <details v-for="(r,id) in store.results" :key="id" open>
          <summary>{{ id }} · {{ r.status }} {{ r.ms==null?'':r.ms+' ms' }}</summary>
          <pre>输入 {{ r.input }}
输出 {{ r.output ?? r.text }}</pre>
        </details>
      </aside>
    </div>
  </section>
</template>
<style scoped>
.bar{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.layout{display:grid;grid-template-columns:minmax(0,1fr) 310px;gap:20px}
.stage{height:65vh;background:#f4f8fa;border:1px solid #dce6ec;margin-top:14px;overflow:hidden;border-radius:12px}
.stage>div{height:100%;width:100%}
aside{border-left:1px solid #dae4eb;padding-left:20px;max-height:75vh;overflow:auto;overflow-wrap:anywhere}
fieldset{border:0;margin:0;padding:0;min-width:0}
legend,h3{font-weight:650;font-size:16px}
label,small{display:block;margin:10px 0;color:#476274}
input:not([type=checkbox]),select,textarea{display:block;width:100%;box-sizing:border-box;margin-top:5px}
select{padding:10px;border:1px solid #d7e1e6;border-radius:8px}
textarea{height:82px}pre{white-space:pre-wrap;overflow-wrap:anywhere}
p{font-size:14px;color:#775629}button{padding:8px 12px}
@media(max-width:900px){.layout{grid-template-columns:1fr}aside{max-height:none}}
</style>
