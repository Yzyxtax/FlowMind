<script setup lang="ts">
defineOptions({name:'WorkflowEditor'})
import {computed,onMounted,onUnmounted,ref,watch,toRaw} from 'vue'
import {Graph} from '@antv/x6'
import {register} from '@antv/x6-vue-shape'
import Card from './Card.vue'
import {CanvasAdapter,candidates,labels,shape,upstream,validParams,type Canvas,type Item} from './canvas'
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
const httpFields=['headers','query','body'] as const
const operands=['left','right'] as const
const edits=ref<Record<string,{text:string,error:boolean}>>({})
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
function move(n:Item,i:number){
  const list=n.config.candidates?.slice()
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
  const config:Item['config']=type==='start'?{variables:[{name:'query',type:'string',required:true}]}:
    type==='ifElse'?{left:'',operator:'ne',right:''}:type==='variableAggregator'?{candidates:[]}:
    type==='httpRequest'?{method:'GET',url:''}:
    type==='knowledgeRetrieval'?{query:'',topK:5}:type==='end'?{output:''}:{modelId:models.value.find(m=>m.isDefault)?.id,prompt:'',maxTokens:512}
  graph.addNode(shape({id,type,name:labels[type],position:{x:point.x,y:point.y},config}))
  select(id)
}
function drop(e:DragEvent){
  const type=e.dataTransfer?.getData('application/flowmind')
  if(type&&Object.hasOwn(labels,type))add(type as Item['type'],e)
}
function remove(){
  for(const key of httpFields)delete edits.value[store.selected+'/'+key]
  if(store.selected)graph.removeCell(store.selected)
  select()
}
function insert(v:string){
  if(!item.value)return
  const key=item.value.type==='end'?'output':item.value.type==='knowledgeRetrieval'?'query':'prompt'
  item.value.config[key]=String(item.value.config[key]??'')+v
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
    ready.value=false
    try{adapter.load(data.canvas)}finally{ready.value=true}
    edits.value={}
    bindings.value=data.bindings??[]
    models.value=choices.filter(m=>m.type==='CHAT')
    store.version=data.canvasVersion
    ready.value=true
    refreshEdges()
    resetRun()
  })
}
async function save(){
  if(Object.values(edits.value).some(e=>e.error))throw Error('请修正 HTTP 配置中的 JSON')
  const canvas=adapter.read()
  if(canvas.nodes.some(n=>n.type==='llm'&&!validParams(n.config)))throw Error('请检查模型参数')
  if(canvas.nodes.some(n=>n.type==='knowledgeRetrieval'&&(!n.config.kbId||!String(n.config.query??'').trim()||
    !Number.isInteger(n.config.topK??5)||(n.config.topK??5)<1)))throw Error('请选择知识库，填写问题和正整数召回数量')
  const data=await props.api<{canvasVersion:number}>(path+'/canvas','PUT',{canvasVersion:store.version,canvas})
  if(!surface.value)return
  store.version=data.canvasVersion
  message.value='已保存 v'+store.version
}
function frame(name:string,d:Frame){
  if(name==='workflowStarted')store.trace=d.traceId
  if(!d.nodeId)return
  const node=graph.getCellById(d.nodeId)
  if(name==='nodeStarted'){
    const n=node.getData<Item>()
    const resolve=(s='')=>s.replace(/\{\{(\w+)\.(\w+(?:\.\w+|\[\d+\])*)\}\}/g,(_,id,path:string)=>{
      let value=store.results[id]?.output
      for(const key of path.replace(/\[(\d+)\]/g,'.$1').split('.')){
        if(!value||typeof value!=='object'||!Object.hasOwn(value,key))return '—'
        value=(value as Record<string,unknown>)[key]
      }
      if(path==='chunks'&&Array.isArray(value)&&n.type==='llm')
        return value.map(hit=>'来源：'+hit.metadata.filename+'\n'+hit.content+'\n').join('')
      return typeof value==='object'?JSON.stringify(value):String(value)
    })
    const input=n.type==='start'?'—':n.type==='end'?resolve(n.config.output):
      n.type==='knowledgeRetrieval'?{query:resolve(String(n.config.query)),topK:n.config.topK??5}:
      n.type==='httpRequest'?{method:n.config.method,url:n.config.url,queryKeys:Object.keys(n.config.query??{})}:
      n.type==='ifElse'?{left:resolve(String(n.config.left)),operator:n.config.operator,right:resolve(String(n.config.right))}:
      n.type==='variableAggregator'?n.config.candidates:
      {systemPrompt:resolve(n.config.systemPrompt),prompt:resolve(n.config.prompt)}
    store.results[d.nodeId]={input,status:d.status,text:''}
  }
  const row=store.results[d.nodeId]??={input:'—',status:d.status,text:''}
  if(name==='textChunk')row.text+=d.text
  if(name==='nodeFinished')Object.assign(row,{status:d.status,output:d.outputs??d.code,ms:d.durationMs})
  if(d.outputs&&node.getData<Item>().type==='start')row.input=d.outputs
  node.prop('runState',row.status)
}
async function debug(){
  const inputs:Record<string,unknown>={}
  for(const v of variables.value){
    const value=values.value[v.name]
    if(!value&&v.required&&v.defaultValue===undefined)throw Error('请填写 '+v.name)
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
    const answer=await consume(res.body,signal,frame)
    if(surface.value)store.answer=answer
  }catch(e){
    if(surface.value){
      if(store.trace)for(const node of graph.getNodes()){
        const row=store.results[node.id]??={input:'—',status:'CANCELLED',text:''}
        if(row.status==='RUNNING')row.status=signal.aborted?'CANCELLED':'FAILED'
        node.prop('runState',row.status)
      }
    }
    throw signal.aborted?Error('已中断'):e
  }finally{if(surface.value)store.running=false}
}
onMounted(()=>{
  register({shape:'workflow-card',width:184,height:74,component:Card})
  graph=new Graph({container:surface.value!,autoResize:true,grid:{visible:true,size:16},panning:true,
    mousewheel:{enabled:true,minScale:.3,maxScale:2},interacting:()=>!locked.value,
    connecting:{allowBlank:false,allowLoop:false,allowEdge:false,allowNode:false,allowMulti:true,
      validateMagnet:({magnet})=>!locked.value&&['output','true','false'].includes(magnet.getAttribute('port')??''),
      validateConnection:({sourceCell,targetCell,sourcePort,targetPort,edge})=>
        !!sourceCell&&!!targetCell&&['output','true','false'].includes(sourcePort??'')&&targetPort==='input'&&
        !graph.getEdges().some(e=>e!==edge&&(
          e.getSourceCellId()===sourceCell.id&&e.getSourcePortId()===sourcePort||
          e.getTargetCellId()===targetCell.id&&targetCell.getData<Item>().type!=='variableAggregator'))}})
  adapter=new CanvasAdapter(graph)
  graph.on('cell:click',({cell})=>select(cell.id))
  graph.on('blank:click',()=>select())
  graph.on('cell:added',()=>revision.value++)
  graph.on('cell:removed',()=>refreshEdges())
  graph.on('edge:connected',({edge})=>refreshEdges(edge.id))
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
              <select v-model="v.type" @change="delete v.defaultValue"><option>string</option><option>number</option><option>boolean</option><option>object</option><option>array</option></select>
              <template v-if="v.type==='string'">
                <label><input type="checkbox" :checked="v.defaultValue!==undefined" @change="v.defaultValue=v.defaultValue===undefined?'':undefined">启用默认值</label>
                <input v-if="v.defaultValue!==undefined" v-model="v.defaultValue" placeholder="空字符串">
              </template>
              <label><input v-model="v.required" type="checkbox">必填</label>
              <button @click="item.config.variables?.splice(i,1)">移除</button>
            </div>
            <button @click="(item.config.variables??=[]).push({name:'',type:'string',required:true})">添加变量</button>
          </template>
          <template v-else>
            <template v-if="item.type==='ifElse'">
              <small>右上为真，右下为假。完整引用保留类型，大小比较仅限数字。</small>
              <datalist id="refs"><option v-for="v in options" :key="v" :value="v"/></datalist>
              <template v-for="k in operands" :key="k">
                <label>{{ k==='left'?'左值':'右值' }}
                  <select :value="typeof item.config[k]" @change="item.config[k]=($event.target as HTMLSelectElement).value==='number'?0:($event.target as HTMLSelectElement).value==='boolean'?false:''">
                    <option value="string">文本或变量引用</option><option value="number">数字</option><option value="boolean">布尔</option>
                  </select>
                  <select v-if="typeof item.config[k]==='boolean'" v-model="item.config[k]"><option :value="true">true</option><option :value="false">false</option></select>
                  <input v-else-if="typeof item.config[k]==='number'" type="number" v-model.number="item.config[k]">
                  <input v-else v-model="item.config[k]" list="refs" placeholder="空字符串">
                </label>
                <select v-if="k==='left'" v-model="item.config.operator">
                  <option v-for="(label,op) in {eq:'等于',ne:'不等于',gt:'大于',gte:'大于等于',lt:'小于',lte:'小于等于'}" :key="op" :value="op">{{ label }}</option>
                </select>
              </template>
            </template>
            <template v-else-if="item.type==='variableAggregator'&&draft">
              <small>至少接入两条边，按顺序取激活路径的第一个存在值。每条边填写一个完整引用。</small>
              <label v-for="(c,i) in item.config.candidates" :key="c.edgeId">
                {{ draft.edges.find(e=>e.id===c.edgeId)?.source }} · {{ draft.edges.find(e=>e.id===c.edgeId)?.sourcePort }}
                <button v-if="i" @click="move(item,i)">上移</button>
                <input v-model="c.value" :list="'refs'+i" placeholder="选择或输入变量">
                <datalist :id="'refs'+i"><option v-for="v in upstream(draft,item.id,c.edgeId)" :key="v" :value="v"/></datalist>
              </label>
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
              </template>
              <small>可复制的上游变量</small><code v-for="v in options" :key="v">{{ v }} </code>
            </template>
            <template v-else-if="item.type==='knowledgeRetrieval'">
              <label>知识库<select v-model="item.config.kbId">
                <option v-for="b in bases" :key="b.kbId" :value="b.kbId" :disabled="['LOCKED','MIGRATING'].includes(b.status)">{{ b.name }} {{ b.status==='LOCKED'?'已锁定':b.status==='MIGRATING'?'迁移中':b.status==='DEPRECATING'?'即将停用 '+b.disableAt:'' }}</option>
              </select></label>
              <label>问题模板<textarea :value="String(item.config.query??'')" @input="item.config.query=($event.target as HTMLTextAreaElement).value"/></label>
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
            <template v-if="['end','llm','knowledgeRetrieval'].includes(item.type)">
            <small>插入上游变量</small>
            <button v-for="v in options" :key="v" @click="insert(v)">{{ v }}</button>
            </template>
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
