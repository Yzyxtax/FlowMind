<script setup lang="ts">
import { usePendingChanges } from '../leave'
defineOptions({name:'WorkflowEditor'})
import {computed,onMounted,onUnmounted,ref,watch,toRaw} from 'vue'
import {ElMessage} from 'element-plus'
import {useWire} from './wire'
import {categoryError,groups,icons,checkDraft,matchesType,type Variable,outputNames,referenceType,newMapping,fieldTypes,mappingError} from './canvas'
import {Graph} from '@antv/x6'
import {register} from '@antv/x6-vue-shape'
import RunResults from './RunResults.vue'
import Card from './Card.vue'
import {CanvasAdapter,candidates,labels,shape,upstream,validParams,type Canvas,type Item} from './canvas'
import {consume,type Frame} from './stream'
import {useEditor} from './store'

type Model={id:string,name:string,type:string,isDefault:boolean,status?:string,disableAt?:string}
const props=defineProps<{appId:string,appName?:string,token:string,api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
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
const httpFields=['headers','query','body'] as const
const operands=['left','right'] as const
const edits=ref<Record<string,{text:string,error:boolean}>>({})
function fingerprint(canvas:Canvas){
  return JSON.stringify(canvas,(_,value)=>value && typeof value==='object' && !Array.isArray(value)
    ?Object.fromEntries(Object.keys(value).sort().map(key=>[key,value[key]])):value)
}
// X6 may normalize the viewport or omit optional fields on load.
let persisted:Canvas
const savedCanvas=ref('')
const dirty=computed(()=>ready.value && (Object.values(edits.value).some(edit=>edit.error) ||
  (!!draft.value && fingerprint(draft.value)!==savedCanvas.value)))
usePendingChanges(()=>ready.value && (dirty.value || Object.values(values.value).some(Boolean)))

function jsonEdit(n:Item,key:typeof httpFields[number],text:string){
  edits.value[n.id+'/'+key]={text,error:false}
  try{
    if(!text.trim()){delete n.config[key];return}
    const value=JSON.parse(text)
    if(key!=='body'&&(!value||typeof value!=='object'||Array.isArray(value)))throw Error()
    n.config[key]=value
  }catch{edits.value[n.id+'/'+key].error=true}
}
function methodChanged(n:Item){
  if(n.config.method==='GET'){delete n.config.body;delete edits.value[n.id+'/body']}
}
function newCategory(){
  return {id:'c_'+crypto.randomUUID().replaceAll('-',''),name:'',description:''}
}
function moveCategory(n:Item,i:number){
  const list=toRaw(n.config.categories)?.slice()
  if(list&&i>0){list.splice(i-1,0,...list.splice(i,1));n.config.categories=list}
}
function removeCategory(n:Item,id:string){
  const edges=adapter.read().edges.filter(e=>e.source===n.id&&e.sourcePort===id)
  if(edges.length&&!window.confirm('删除类别将移除以下连线，保留下游节点：\n'+edges.map(e=>e.id+' → '+e.target).join('\n')))return
  for(const edge of edges)graph.removeCell(edge.id)
  n.config.categories=toRaw(n.config.categories)?.filter(c=>c.id!==id)
}
function move(n:Item,i:number){
  const list=toRaw(n.config.candidates)?.slice()
  if(list&&i>0){list.splice(i-1,0,...list.splice(i,1));n.config.candidates=list}
}
function refreshEdges(reset?:string){
  revision.value++
  if(!ready.value)return
  const canvas=adapter.read()
  for(const n of canvas.nodes.filter(n=>n.type==='variableAggregator')){
    const next=candidates(canvas,n,reset)
    if(JSON.stringify(next)===JSON.stringify(n.config.candidates))continue
    if(item.value?.id===n.id)item.value.config.candidates=next
    else graph.getCellById(n.id).setData({...n,config:{...n.config,candidates:next}},{overwrite:true})
    message.value='聚合入边已变化，请检查候选变量'
  }
}
const binding=computed(()=>bindings.value.find(m=>m.id===item.value?.config.modelId))
const unavailable=computed(()=>item.value?.config.modelId&&!models.value.some(m=>m.id===item.value?.config.modelId))
watch(item,n=>{
  if(n&&graph.getCellById(n.id)?.isNode()){
    const cell=graph.getCellById(n.id)
    if(JSON.stringify(cell.getData())===JSON.stringify(n))return
    if(n.type==='questionClassifier'&&cell.isNode()){
      const layout=shape(n)
      if(cell.getPorts().map(p=>p.id).join()!==layout.ports.items.map(p=>p.id).join()){
        cell.setProp('ports',layout.ports,{rewrite:true})
        cell.resize(layout.width!,layout.height!)
      }
    }
    cell.setData(structuredClone(toRaw(n)),{overwrite:true})
    revision.value++
  }
},{deep:true,flush:'sync'})
const bases=ref<{kbId:string,name:string,status:string,disableAt?:string}[]>([])
watch(()=>item.value?.type,async type=>{
  if(type!=='knowledgeRetrieval'||bases.value.length)return
  try{bases.value=await props.api('knowledge')}catch(e){message.value=String(e)}
})
function select(id=''){
  const before=graph.getCellById(store.selected)
  if(before?.isNode())before.prop('chosen',false)
  if(before?.isEdge())before.attr('line',{stroke:'#95a3bc',strokeWidth:2})
  store.selected=id
  if(id&&compact())showLibrary.value=false
  const cell=graph.getCellById(id)
  if(cell?.isNode())cell.prop('chosen',true)
  if(cell?.isEdge())cell.attr('line',{stroke:'#5148d9',strokeWidth:4})
  item.value=cell?.isNode()?structuredClone(cell.getData<Item>()):undefined
}
function add(type:Item['type'],event?:DragEvent){
  if(locked.value||!ready.value)return
  const nodes=graph.getNodes()
  if((type==='start'||type==='end')&&nodes.some(n=>n.getData<Item>().type===type)){message.value='开始和结束节点只能各有一个';return}
  let id:string=type
  for(let i=2;graph.getCellById(id);i++)id=type+i
  const rect=surface.value!.getBoundingClientRect()
  const p=graph.clientToLocal?.(event?.clientX??rect.left+rect.width/2,event?.clientY??rect.top+rect.height/2)
  const point={x:(p?.x??128)-92,y:(p?.y??135)-47}
  if(!event)while(nodes.some(n=>Math.abs(n.position().x-point.x)<200&&Math.abs(n.position().y-point.y)<105))point.y+=124
  const config:Item['config']=type==='start'?{variables:[{name:'query',type:'string',required:true}]}:
    type==='ifElse'?{left:'',operator:'ne',right:''}:type==='variableAggregator'?{candidates:[]}:
    type==='questionClassifier'?{modelId:models.value.find(m=>m.isDefault)?.id,question:'',categories:[newCategory()]}:
    type==='parameterExtractor'?{modelId:models.value.find(m=>m.isDefault)?.id,input:'',fields:[newMapping(true)]}:
    type==='jsonParse'?{input:'',fields:[newMapping()]}:
    type==='templateTransform'?{template:''}:
    type==='httpRequest'?{method:'GET',url:''}:
    type==='knowledgeRetrieval'?{query:'',topK:5}:type==='end'?{output:''}:{modelId:models.value.find(m=>m.isDefault)?.id,prompt:'',maxTokens:512}
  graph.addNode(shape({id,type,name:labels[type],position:{x:point.x,y:point.y},config}))
  if(!event)locate(id)
  else select(id)
}
function drop(e:DragEvent){
  const type=e.dataTransfer?.getData('application/flowmind')
  if(type&&Object.hasOwn(labels,type))add(type as Item['type'],e)
}
function remove(){
  clearDefaults(store.selected)
  for(const key of httpFields)delete edits.value[store.selected+'/'+key]
  if(store.selected)graph.removeCell(store.selected)
  select()
}
const showLibrary=ref(window.innerWidth>1280)
const compact=()=>window.innerWidth<=1000
const search=ref(''),scale=ref(100),large=ref(false)
const panel=ref<''|'inputs'|'problems'|'results'>('')
const issues=computed(()=>{
  const problems=draft.value?checkDraft(draft.value):[]
  for(const [key,edit] of Object.entries(edits.value))if(edit.error)problems.push({id:key.split('/')[0],message:'请检查 JSON 格式与数据类型'})
  return problems
})
const visibleGroups=computed(()=>groups.map(g=>({...g,types:g.types.filter(t=>labels[t].toLowerCase().includes(search.value.trim().toLowerCase()))})).filter(g=>g.types.length))
const wire=useWire(surface,()=>graph,()=>adapter.read(),locked,s=>message.value=s,id=>{
  refreshEdges(id)
  select(id)
})
const wirePath=wire.path
function locate(id:string){
  select(id)
  if(id&&graph.getCellById(id))graph.centerCell?.(graph.getCellById(id))
  else showLibrary.value=true
}
function toggleLibrary(){
  showLibrary.value=!showLibrary.value
  if(showLibrary.value&&compact())select()
}
const picker=ref<HTMLDialogElement>(),filter=ref(''),scopeEdge=ref('')
let target:HTMLInputElement|HTMLTextAreaElement|undefined
const choices=computed(()=>{
  const c=draft.value
  if(!c)return []
  return upstream(c,store.selected,scopeEdge.value||undefined).map(value=>{
    const [id]=value.slice(2,-2).split('.')
    const n=c.nodes.find(n=>n.id===id)!
    const kind=referenceType(c,value)
    return {value,name:n.name,kind:kind==='any'?'动态类型':kind}
  }).filter(o=>(o.name+o.value).toLowerCase().includes(filter.value.trim().toLowerCase()))
})
function pick(e:Event,edgeId=''){
  const button=e.currentTarget as HTMLButtonElement
  target=button.previousElementSibling?.querySelector('textarea,input') as typeof target
  if(!target)return
  scopeEdge.value=edgeId
  filter.value=''
  picker.value?.showModal()
}
function insert(value:string){
  picker.value?.close()
  if(!target)return
  target.focus()
  if(scopeEdge.value||target instanceof HTMLInputElement)target.value=value
  else target.setRangeText(value,target.selectionStart??0,target.selectionEnd??0,'end')
  target.dispatchEvent(new Event('input',{bubbles:true}))
}
const runError=ref(''),runState=ref(''),inputError=ref(''),live=ref('')
let epoch=0,flush:ReturnType<typeof setTimeout>|undefined
function openInputs(){
  inputError.value=''
  panel.value='inputs'
}
function typedDefault(v:Variable,text:string,key:string){
  edits.value[key]={text,error:false}
  if(!text.trim()){delete v.defaultValue;return}
  try{
    const value=JSON.parse(text)
    if(!matchesType(value,v.type))throw Error()
    v.defaultValue=value
  }catch{edits.value[key].error=true}
}
function clearDefaults(id:string){
  for(const key of Object.keys(edits.value))if(key.startsWith(id+'/default/'))delete edits.value[key]
}
function resetRun(){
  clearTimeout(flush)
  flush=undefined
  store.order=[]
  store.results={}
  live.value=runState.value=runError.value=''
  store.answer=store.trace=''
  graph.getNodes().forEach(n=>{n.prop('runState','');n.prop('hit','')})
}
async function perform(action:()=>Promise<void>){
  busy.value=true
  message.value=''
  try{await action()}catch(e){message.value=String(e).replace(/^Error: /,'')}
  finally{busy.value=false}
}
async function load(){
  if(ready.value&&!confirm('重新加载将覆盖本地修改，继续吗？'))return
  await loadSaved()
}
async function loadSaved(){
  await perform(async()=>{
    const [data,choices]=await Promise.all([props.api<{canvas:Canvas,canvasVersion:number,bindings:Model[]}>(path+'/canvas'),
      props.api<Model[]>('models/available')])
    if(!surface.value)return
    select()
    ready.value=false
    try{adapter.load(data.canvas)}finally{ready.value=true}
    edits.value={}
    bases.value=[]
    values.value={}
    bindings.value=data.bindings??[]
    models.value=choices.filter(m=>m.type==='CHAT')
    store.version=data.canvasVersion
    ready.value=true
    refreshEdges()
    scale.value=Math.round(graph.zoom()*100)
    persisted=data.canvas
    savedCanvas.value=fingerprint(adapter.read())
    panel.value=''
    resetRun()
  })
}
function checkedCanvas(){
  if(Object.values(edits.value).some(e=>e.error))throw Error('请修正变量默认值或 HTTP 配置中的 JSON')
  const canvas=adapter.read()
  if(canvas.nodes.some(n=>n.type==='llm'&&!validParams(n.config)))throw Error('请检查模型参数')
  if(canvas.nodes.some(n=>n.type==='knowledgeRetrieval'&&(!n.config.kbId||!String(n.config.query??'').trim()||
    !Number.isInteger(n.config.topK??5)||(n.config.topK??5)<1)))throw Error('请选择知识库，填写问题和正整数召回数量')
  return fingerprint(canvas)===savedCanvas.value?persisted:canvas
}
async function save(){
  const canvas=checkedCanvas()
  const canvasVersion=store.version
  let data
  try{
    data=await props.api<{canvasVersion:number}>(path+'/canvas','PUT',{canvasVersion,canvas})
  }catch(error){
    if(error instanceof Error && 'code' in error && error.code===40901){
      message.value='草稿已在其他窗口更新，本地修改已保留，可继续试运行。'
      if(confirm(message.value+' 是否放弃本地修改并重新加载？'))await loadSaved()
      return
    }
    throw error
  }
  if(!surface.value)return
  store.version=data.canvasVersion
  if(canvas!==persisted){
    persisted=canvas
    savedCanvas.value=fingerprint(canvas)
  }
  if(data.canvasVersion===canvasVersion){message.value='没有需要保存的修改';return}
  message.value='已保存 v'+store.version
  ElMessage.success(message.value)
}
function frame(name:string,d:Frame){
  if(name==='workflowStarted')store.trace=d.traceId
  if(!d.nodeId)return
  const node=graph.getCellById(d.nodeId)
  if(!node?.isNode())return
  if(!Object.hasOwn(store.results,d.nodeId)){
    const n=node.getData<Item>()
    const sources=(draft.value?.edges??[]).filter(e=>e.target===n.id).map(e=>e.source)
    store.order.push(d.nodeId)
    store.results[d.nodeId]={name:n.name,input:d.status==='SKIPPED'?'未执行':
      n.type==='start'?d.outputs??'未提供':sources.map(id=>({id,output:store.results[id]?.output??'未提供'})),
      status:d.status,text:''}
  }
  const row=store.results[d.nodeId]
  if(name==='textChunk'){
    row.text+=d.text
    if(!flush)flush=setTimeout(()=>{
      live.value=row.text
      flush=undefined
    },50)
    return
  }
  if(name==='nodeFinished'){
    if(node.getData<Item>().type==='questionClassifier')node.prop('hit',(d.outputs as {categoryId?:string})?.categoryId??'')
    Object.assign(row,{status:d.status,output:d.outputs??d.code,raw:d,ms:d.durationMs})
    if(node.getData<Item>().type==='start'&&d.outputs)row.input=d.outputs
  }
  node.prop('runState',row.status)
}
async function debug(){
  if(issues.value.length){panel.value='problems';return}
  const inputs:Record<string,unknown>=Object.create(null)
  inputError.value=''
  for(const v of variables.value){
    const value=values.value[v.name]
    if(!value&&v.required&&v.defaultValue===undefined){inputError.value='请填写 '+v.name;return}
    if(value){
      try{
        inputs[v.name]=v.type==='string'?value:JSON.parse(value)
        if(!matchesType(inputs[v.name],v.type))throw Error()
      }catch{inputError.value=v.name+' 应为 '+v.type+' 类型';return}
    }
  }
  const canvas=checkedCanvas()
  if(!surface.value)return
  resetRun()
  panel.value='results'
  const current=++epoch
  runState.value='运行中'
  store.running=true
  controller=new AbortController()
  const {signal}=controller
  try{
    const res=await fetch('/api/v1/'+path+'/debug/run',{method:'POST',signal,
      headers:{Authorization:'Bearer '+props.token,'Content-Type':'application/json',Accept:'text/event-stream, application/json'},
      body:JSON.stringify({inputs,canvasVersion:store.version,canvas})})
    if(current!==epoch)return
    if(res.status===401)emit('logout')
    if(!res.ok||!res.body)throw Error((await res.json()).message||'运行失败')
    const answer=await consume(res.body,signal,(name,data)=>{
      if(current===epoch&&!signal.aborted)frame(name,data)
    })
    if(current===epoch){
      store.answer=answer
      runState.value='运行成功'
    }
  }catch(e){
    if(current!==epoch)return
    if(store.order.length)live.value=store.results[store.order.at(-1)!].text||live.value
    runState.value=signal.aborted?'已中断':String(e).includes('断开')||e instanceof TypeError?'连接中断':'运行失败'
    for(const id of store.order){
      const row=store.results[id]
      if(row.status==='RUNNING'){
        row.status=signal.aborted?'CANCELLED':'FAILED'
        graph.getCellById(id).prop('runState',row.status)
      }
    }
    runError.value=signal.aborted?'':String(e).replace(/^Error: /,'')
  }finally{
    clearTimeout(flush)
    flush=undefined
    if(current===epoch)store.running=false
  }
}
function escapeWire(e:KeyboardEvent){if(e.key==='Escape')wire.cancel()}
function changed(){
  if(!ready.value)return
  revision.value++
}
onMounted(()=>{
  window.addEventListener('keydown',escapeWire)
  register({shape:'workflow-card',width:184,height:94,component:Card})
  graph=new Graph({container:surface.value!,autoResize:true,grid:{visible:true,size:16},panning:true,
    mousewheel:{enabled:true,minScale:.3,maxScale:2},interacting:()=>!locked.value,
    connecting:{allowBlank:false,allowLoop:false,allowEdge:false,validateMagnet:()=>false}})
  adapter=new CanvasAdapter(graph)
  graph.on('cell:click',({cell})=>select(cell.id))
  graph.on('blank:click',()=>select())
  graph.on('cell:added',({cell})=>{
    if(cell.isEdge())cell.attr('line',{stroke:'#95a3bc',strokeWidth:2})
    changed()
  })
  graph.on('node:moved',changed)
  graph.on('scale',({sx})=>{scale.value=Math.round(sx*100);changed()})
  graph.on('translate',changed)
  graph.on('cell:removed',()=>{changed();refreshEdges()})
  load()
})
onUnmounted(()=>{
  window.removeEventListener('keydown',escapeWire)
  clearTimeout(flush)
  epoch++
  controller?.abort()
  graph.dispose()
})
</script>
<template>
  <div class="studio">
    <header class="bar">
      <b class="app" :title="appName">F</b><strong>{{ appName||'工作流 '+appId }}</strong>
      <small>草稿 v{{ store.version }} · {{ dirty?'未保存':'已保存' }}</small>
      <span class="grow"></span>
      <button :disabled="locked" @click="load">重新加载</button>
      <button @click="toggleLibrary">＋ 节点</button>
      <button :disabled="!ready" @click="panel='problems'">检查草稿</button>
      <button :disabled="locked||!ready" @click="perform(save)">保存草稿</button>
      <button v-if="store.running" class="danger" @click="controller?.abort()">中断运行</button>
      <button v-else class="primary" :disabled="locked||!ready" @click="openInputs">▷ 试运行</button>
    </header>
    <div v-if="message" role="status" class="notice" :class="{ok:message.startsWith('已保存')}">
      {{ message }} <button class="plain" aria-label="关闭提示" @click="message=''">×</button>
    </div>
    <div class="layout">
      <aside v-show="showLibrary" class="library">
        <div class="title"><strong>节点库</strong><button class="plain" aria-label="收起节点库" @click="showLibrary=false">«</button></div>
        <input v-model="search" placeholder="搜索节点" aria-label="搜索节点">
        <div v-for="group in visibleGroups" :key="group.title">
          <small>{{ group.title }}</small>
          <button v-for="type in group.types" :key="type" class="lib" draggable="true"
            :disabled="locked||!ready||((type==='start'||type==='end')&&draft?.nodes.some(n=>n.type===type))"
            @dragstart="$event.dataTransfer?.setData('application/flowmind',type)" @click="add(type)">
            <i :class="type">{{ icons[type] }}</i><span>{{ labels[type] }}</span><span class="plus">＋</span>
          </button>
        </div>
        <small>{{ visibleGroups.length?'点击添加，或拖入画布':'无匹配节点' }}</small>
      </aside>
      <div class="middle">
        <div class="stage" @dragover.prevent @drop.prevent="drop"
          @pointerdown.capture="wire.begin($event,store.selected)" @pointermove="wire.move"
          @pointerup="wire.finish" @pointercancel="wire.cancel" @lostpointercapture="wire.cancel">
          <div ref="surface" class="surface"></div>
          <svg v-if="wirePath" class="wire"><path :d="wirePath" stroke="#5148d9" stroke-width="3" stroke-dasharray="6 4" fill="none"/></svg>
          <small class="hint">拖动空白平移，滚轮缩放<br>从右侧圆点拖至目标节点正文</small>
          <div class="tools">
            <button class="plain" aria-label="缩小" @click="graph.zoomTo(Math.max(.3,graph.zoom()-.1))">−</button>
            <button class="plain" @click="graph.zoomTo(1)">{{ scale }}%</button>
            <button class="plain" aria-label="放大" @click="graph.zoomTo(Math.min(2,graph.zoom()+.1))">＋</button>
            <button class="plain" @click="graph.zoomToFit({padding:48,maxScale:1})">适配画布</button>
            <select aria-label="定位节点" value="" @change="locate(($event.target as HTMLSelectElement).value);($event.target as HTMLSelectElement).value=''">
              <option value="" disabled>定位节点</option>
              <option v-for="n in draft?.nodes" :key="n.id" :value="n.id">{{ n.name }} · {{ n.id }}</option>
            </select>
          </div>
        </div>
        <footer class="bar">
          <button class="plain" :class="{active:panel==='results'}" @click="panel='results'">运行结果</button>
          <button class="plain" :class="{active:panel==='problems'}" @click="panel='problems'">校验问题</button>
          <small class="grow" aria-live="polite">{{ runState }}</small>
          <template v-if="panel">
            <button class="plain" @click="large=!large">{{ large?'还原':'放大' }}</button>
            <button class="plain" @click="panel=''">收起 ↓</button>
          </template>
        </footer>
        <div v-if="panel" class="tray" :class="{large}">
          <template v-if="panel==='problems'">
            <strong>草稿检查 · {{ issues.length }} 个问题</strong>
            <small v-if="!issues.length">本地检查通过，试运行时将由服务端完整校验。</small>
            <button v-for="(issue,index) in issues" :key="index" class="problem" @click="locate(issue.id)">
              {{ issue.id||'节点库' }} · {{ issue.message }}
            </button>
          </template>
          <template v-else-if="panel==='inputs'">
            <strong>试运行输入</strong>
            <small>仅运行当前画布，不会保存修改。模型调用可能产生费用，HTTP 请求可能触发外部操作。</small>
            <label v-for="v in variables" :key="v.name">{{ v.name }} {{ v.required?'*':'' }} · {{ v.type }}
              <input v-model="values[v.name]" :disabled="locked" :placeholder="v.defaultValue===undefined?'请输入值':'留空使用默认值'">
            </label>
            <p v-if="inputError" role="alert">{{ inputError }}</p>
            <button class="primary" :disabled="locked" @click="perform(debug)">开始试运行</button>
          </template>
          <RunResults v-else :state="runState" :live="live" :error="runError"/>
        </div>
      </div>
      <aside v-if="store.selected" class="properties">
        <div class="title"><strong>{{ item?'节点属性':'连线属性' }}</strong><button class="plain" aria-label="关闭属性" @click="select()">×</button></div>
        <fieldset v-if="item" :key="item.id" :disabled="locked">
          <legend>{{ labels[item.type] }} · {{ item.id }}</legend>
          <label>名称<input v-model="item.name"></label>
          <template v-if="item.type==='start'">
            <div v-for="(v,i) in item.config.variables" :key="i">
              <label>变量名<input v-model="v.name"></label>
              <select v-model="v.type" @change="delete v.defaultValue;clearDefaults(item.id)"><option>string</option><option>number</option><option>boolean</option><option>object</option><option>array</option></select>
              <template v-if="v.type==='string'">
                <label><input type="checkbox" :checked="v.defaultValue!==undefined" @change="v.defaultValue=v.defaultValue===undefined?'':undefined">启用默认值</label>
                <input v-if="v.defaultValue!==undefined" v-model="v.defaultValue" placeholder="空字符串">
              </template>
              <label v-else>默认值（JSON，留空不设置）
                <input :value="edits[item.id+'/default/'+i]?.text??JSON.stringify(v.defaultValue)" @input="typedDefault(v,($event.target as HTMLInputElement).value,item.id+'/default/'+i)">
                <small v-if="edits[item.id+'/default/'+i]?.error" class="danger">请检查 JSON 类型</small>
              </label>
              <label><input v-model="v.required" type="checkbox">必填</label>
              <button @click="item.config.variables?.splice(i,1);clearDefaults(item.id)">移除</button>
            </div>
            <button @click="(item.config.variables??=[]).push({name:'',type:'string',required:true})">添加变量</button>
          </template>
          <template v-else>
            <template v-if="item.type==='ifElse'">
              <small>右上为真，右下为假。完整引用保留类型，大小比较仅限数字。</small>

              <template v-for="k in operands" :key="k">
                <label>{{ k==='left'?'左值':'右值' }}
                  <select :value="typeof item.config[k]" @change="item.config[k]=($event.target as HTMLSelectElement).value==='number'?0:($event.target as HTMLSelectElement).value==='boolean'?false:''">
                    <option value="string">文本或变量引用</option><option value="number">数字</option><option value="boolean">布尔</option>
                  </select>
                  <select v-if="typeof item.config[k]==='boolean'" v-model="item.config[k]"><option :value="true">true</option><option :value="false">false</option></select>
                  <input v-else-if="typeof item.config[k]==='number'" type="number" v-model.number="item.config[k]">
                  <input v-else v-model="item.config[k]" placeholder="空字符串">
                </label>
                <button v-if="typeof item.config[k]==='string'" class="plain link" @click="pick($event)">选择变量</button>
                <select v-if="k==='left'" v-model="item.config.operator">
                  <option v-for="(label,op) in {eq:'等于',ne:'不等于',gt:'大于',gte:'大于等于',lt:'小于',lte:'小于等于'}" :key="op" :value="op">{{ label }}</option>
                </select>
              </template>
            </template>
            <template v-else-if="item.type==='variableAggregator'&&draft">
              <small>至少接入两条边，按顺序取激活路径的第一个存在值。每条边填写一个完整引用。</small>
              <div v-for="(c,i) in item.config.candidates" :key="c.edgeId">
                {{ draft.edges.find(e=>e.id===c.edgeId)?.source }} · {{ draft.edges.find(e=>e.id===c.edgeId)?.sourcePort }}
                <button v-if="i" @click="move(item,i)">上移</button>
                <label><input v-model="c.value" placeholder="选择或输入变量"></label>
                <button class="plain link" @click="pick($event,c.edgeId)">选择变量</button>
              </div>
            </template>
            <template v-else-if="item.type==='httpRequest'">
              <label>请求方法<select v-model="item.config.method" @change="methodChanged(item)"><option>GET</option><option>POST</option></select></label>
              <label>允许的 HTTPS 地址<input v-model.trim="item.config.url" placeholder="不含查询串"></label>
              <small>请求头仅支持静态 Accept、Accept-Language 和 Content-Type（application/json）。勿填写凭据。仅查询值与请求体支持引用。</small>
              <template v-for="k in httpFields" :key="k">
                <label v-if="k!=='body'||item.config.method==='POST'">
                  {{ k==='headers'?'请求头对象':k==='query'?'查询参数对象':'请求体' }} · JSON
                  <textarea :value="edits[item.id+'/'+k]?.text??JSON.stringify(item.config[k],null,2)" @input="jsonEdit(item,k,($event.target as HTMLTextAreaElement).value)"/>
                  <small v-if="edits[item.id+'/'+k]?.error">请检查 JSON 格式和类型</small>
                </label>
                <button v-if="k==='query'||k==='body'&&item.config.method==='POST'" class="plain link" @click="pick($event)">＋ 插入变量</button>
              </template>
            </template>
            <template v-else-if="item.type==='knowledgeRetrieval'">
              <label>知识库<select v-model="item.config.kbId">
                <option v-for="b in bases" :key="b.kbId" :value="b.kbId" :disabled="['LOCKED','MIGRATING'].includes(b.status)">{{ b.name }} {{ b.status==='LOCKED'?'已锁定':b.status==='MIGRATING'?'迁移中':b.status==='DEPRECATING'?'即将停用 '+b.disableAt:'' }}</option>
              </select></label>
              <label>问题模板<textarea :value="String(item.config.query??'')" @input="item.config.query=($event.target as HTMLTextAreaElement).value"/></label>
              <button class="plain link" @click="pick($event)">＋ 插入变量</button>
              <label>召回数量<input v-model.number="item.config.topK" type="number" min="1" placeholder="5"></label>
              <small>将 chunks 插入下游提示词，可按相似度顺序引用文件名和正文。</small>
            </template>
            <template v-else-if="item.type==='llm'||item.type==='parameterExtractor'||item.type==='questionClassifier'">
              <label>聊天模型<select v-model="item.config.modelId">
                <option v-if="unavailable" :value="item.config.modelId">{{ binding?.name || item.config.modelId }} · 原引用</option>
                <option v-for="m in models" :key="m.id" :value="m.id">{{ m.name }} {{ m.isDefault?'· 默认':'' }}</option>
              </select></label>
              <p v-if="unavailable">{{ binding?.status==='DEPRECATING'?'计划停用':'已失效' }} {{ binding?.disableAt }}，请在上方更换模型</p>
              <p v-if="!models.length">暂无可选聊天模型，请联系管理员。</p>
            </template>
            <template v-if="item.type==='llm'">
              <label>用户提示词<textarea v-model="item.config.prompt"/></label>
              <button class="plain link" @click="pick($event)">＋ 插入变量</button>
              <details><summary>系统提示词与模型参数</summary>
              <label>系统提示词<textarea :value="item.config.systemPrompt" @input="item.config.systemPrompt=($event.target as HTMLTextAreaElement).value||undefined"/></label>
              <button class="plain link" @click="pick($event)">＋ 插入变量</button>
              <label>温度（0–2）<input type="number" step=".1" :value="item.config.temperature" @input="item.config.temperature=($event.target as HTMLInputElement).value===''?undefined:($event.target as HTMLInputElement).valueAsNumber"></label>
              <label>最大 Token 数<input :value="item.config.maxTokens" @input="item.config.maxTokens=($event.target as HTMLInputElement).value===''?undefined:($event.target as HTMLInputElement).valueAsNumber" type="number" min="1"></label>
              </details>
              <p v-if="!validParams(item.config)">温度须在 0–2，Token 数须为正整数。</p>
            </template>
            <template v-else-if="item.type==='questionClassifier'">
              <label>分类问题<textarea v-model="item.config.question" rows="4" placeholder="插入上游问题"/></label>
              <button class="plain link" @click="pick($event)">＋ 插入变量</button>
              <small>模型按描述选择一个出口，试运行和正式调用都可能计费。</small>
              <div v-for="(c,i) in item.config.categories" :key="c.id" class="category">
                <label>类别 {{ i+1 }}<input v-model="c.name" maxlength="32" placeholder="如规定咨询"></label>
                <label>描述<textarea v-model="c.description" maxlength="256" placeholder="如询问借用所需证件"/></label>
                <small>{{ c.id }}</small>
                <small v-if="item.config.categories" class="danger">{{ categoryError(item.config.categories,i) }}</small>
                <button :disabled="!i" @click="moveCategory(item,i)">上移</button>
                <button @click="removeCategory(item,c.id)">删除类别</button>
              </div>
              <button :disabled="(item.config.categories?.length??0)>=8" @click="(item.config.categories??=[]).push(newCategory())">添加类别</button>
              <p>其他 · other（固定出口）</p>
            </template>
            <template v-else-if="item.type==='jsonParse'||item.type==='parameterExtractor'">
              <template v-if="item.type==='parameterExtractor'">
                <label>提取文本<textarea v-model="item.config.input" rows="4" placeholder="输入借用需求，或插入变量"/></label>
                <button class="plain link" @click="pick($event)">＋ 插入变量</button>
                <small>仅向聊天模型发送渲染后的文本、字段定义与提取规则。试运行和正式调用都可能计费。缺失的可选字段会省略。</small>
              </template>
              <template v-else>
                <label>JSON 输入<input v-model="item.config.input" placeholder="单个完整变量引用"></label>
                <button class="plain link" @click="pick($event)">选择变量</button>
                <small>支持文本、对象或数组，最多 1 MiB、32 层。可选路径缺失时省略，值为 null 时失败。</small>
              </template>
              <div v-for="(f,i) in item.config.fields" :key="i">
                <strong>字段 {{ i+1 }}</strong>
                <label v-if="item.type==='parameterExtractor'">提取描述<textarea v-model="f.description" maxlength="256" placeholder="如借用设备的台数"/></label>
                <label v-else>路径<input v-model="f.path" placeholder="items[0].stock"></label>
                <label>输出名<input v-model="f.name" placeholder="stock" maxlength="64"></label>
                <label>类型<select v-model="f.type"><option v-for="t in fieldTypes" :key="t">{{ t }}</option></select></label>
                <label><input v-model="f.required" type="checkbox">必填</label>
                <small v-if="item.config.fields && draft" class="danger">{{ mappingError(item.config.fields,i,referenceType(draft,item.config.input),item.type==='parameterExtractor') }}</small>
                <button @click="item.config.fields?.splice(i,1)">移除字段</button>
              </div>
              <button :disabled="(item.config.fields?.length??0)>=32" @click="(item.config.fields??=[]).push(newMapping(item.type==='parameterExtractor'))">添加字段</button>
            </template>
            <template v-else-if="item.type==='templateTransform'">
              <label>转换模板<textarea v-model="item.config.template" rows="6" placeholder="输入文本，或插入上游变量"/></label>
              <button class="plain link" @click="pick($event)">＋ 插入变量</button>
              <small>输出为文本，对象和数组按 JSON 格式显示。</small>
            </template>
            <label v-else-if="item.type==='end'">输出模板<textarea v-model="item.config.output"/></label>
            <button v-if="item.type==='end'" class="plain link" @click="pick($event)">＋ 插入变量</button>
          </template>

          <small v-if="item.type!=='end'">输出变量</small>
          <span class="link">{{ outputNames(item).join(' · ') }}</span>
        </fieldset>
        <template v-else>
          <div v-for="edge in draft?.edges.filter(e=>e.id===store.selected)" :key="edge.id">
            {{ edge.source }} · {{ edge.sourcePort }} → {{ edge.target }} · input
          </div>
          <small>从原输出端口拖至新目标即可改接，取消时保留原连线。</small>
        </template>
        <button class="danger" :disabled="locked" @click="remove">删除{{ item?'节点':'连线' }}</button>
      </aside>
    </div>
    <dialog ref="picker" @click.self="picker?.close()">
      <div class="title"><strong>选择上游变量</strong><button class="plain" aria-label="关闭变量选择" @click="picker?.close()">×</button></div>
      <input v-model="filter" autofocus placeholder="搜索节点或字段">
      <button v-for="o in choices" :key="o.value" class="pick" @click="insert(o.value)">
        {{ o.name }} · {{ o.kind }}<br><span class="link">{{ o.value }}</span>
      </button>
      <small v-if="!choices.length">没有匹配的上游变量</small>
    </dialog>
  </div>
</template>
<style scoped src="./editor.css"></style>
