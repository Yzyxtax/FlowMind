<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {ElMessage} from 'element-plus'
import {usePendingChanges} from './leave'
import PageSize from './PageSize.vue'
import {usePageSize} from './pageSize'
type Binding={nodeId:string,name:string,sourceId:string,source:string,temperature:number|null,maxTokens:number|null}
type Preview={appId:string,name:string,canvasVersion:number,nodes:Binding[],liveSources:string[]}
type Outcome={appId:string,success:boolean,canvasVersion:number|null,message:string}
type Model={id:string,name:string,type:string}
const props=defineProps<{api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>,focus?:string}>()
const emit=defineEmits<{close:[],changed:[ids:string[]],versions:[id:string]}>()
const rows=ref<Preview[]>([]),models=ref<Model[]>([]),results=ref<Outcome[]>([])
const source=ref(''),target=ref(''),selected=ref<string[]>([]),busy=ref(false),error=ref('')
const page=ref(1),size=usePageSize('model-replacements')
const names=computed(()=>{
  const options=new Map<string,string>()
  for(const row of rows.value)for(const n of row.nodes)options.set(n.sourceId,n.source)
  for(const row of rows.value)for(const id of row.liveSources)if(!options.has(id))options.set(id,'仅线上引用')
  return options
})
const affected=computed(()=>rows.value.map(r=>({...r,nodes:r.nodes.filter(n=>n.sourceId===source.value)}))
  .filter(r=>r.nodes.length||r.liveSources.includes(source.value)))
const choices=computed(()=>models.value.filter(m=>m.type==='CHAT'&&m.id!==source.value))
const applications=computed(()=>affected.value.map(r=>({appId:r.appId,canvasVersion:r.canvasVersion,
  nodeIds:r.nodes.filter(n=>selected.value.includes(r.appId+':'+n.nodeId)).map(n=>n.nodeId)})).filter(a=>a.nodeIds.length))
const failed=computed(()=>results.value.filter(r=>!r.success).map(r=>r.appId))
const visible=computed(()=>affected.value.slice((page.value-1)*size.value,page.value*size.value))
watch([source,target,size],([s,t],[oldS,oldT])=>{
  page.value=1
  if(s!==oldS||t!==oldT)selected.value=[]
})
usePendingChanges(()=>!!selected.value.length||busy.value)
function close(){
  if(!selected.value.length||confirm('放弃当前勾选并返回？'))emit('close')
}
async function preview(ids:string[]=[]){
  if(busy.value)return
  busy.value=true
  error.value=''
  try{
    const [data,available]=await Promise.all([
      props.api<Preview[]>('apps/model-replacements/preview','POST',{appIds:ids}),
      props.api<Model[]>('models/available')])
    rows.value=data
    models.value=available
    const focused=data.find(a=>a.appId===props.focus)
    if(!names.value.has(source.value))source.value=focused?.nodes[0]?.sourceId??focused?.liveSources[0]??[...names.value.keys()][0]??''
    if(!choices.value.some(m=>m.id===target.value))target.value=''
    selected.value=[]
    results.value=[]
    page.value=1
  }catch(e){error.value=String(e)}
  finally{busy.value=false}
}
async function apply(){
  if(busy.value||!target.value||!applications.value.length)return
  const summary=applications.value.map(a=>rows.value.find(r=>r.appId===a.appId)?.name+' v'+a.canvasVersion+' · '+a.nodeIds.join('、'))
  if(!confirm('将 '+selected.value.length+' 个节点替换为 '+choices.value.find(m=>m.id===target.value)?.name+'？逐应用保存，不会自动发布。\n'+summary.join('\n')))return
  busy.value=true
  error.value=''
  try{
    results.value=await props.api<Outcome[]>('apps/model-replacements/apply','POST',{
      sourceId:source.value,targetId:target.value,applications:applications.value})
    selected.value=[]
    const done=results.value.filter(r=>r.success).map(r=>r.appId)
    if(done.length){ElMessage.success('已更新 '+done.length+' 份草稿');emit('changed',done)}
  }catch(e){error.value=String(e)+'。请重新预览并核对版本。';selected.value=[]}
  finally{busy.value=false}
}
onMounted(()=>preview())
</script>
<template>
  <section class="repair">
    <div class="line"><button :disabled="busy" @click="close">← 我的应用</button><h2>批量修复草稿</h2></div>
    <p v-if="error" role="alert">{{ error }}</p>
    <div v-if="results.length">
      <div class="line"><b>处理结果 · {{ results.length-failed.length }} 个成功，{{ failed.length }} 个失败</b>
        <button v-if="failed.length" class="primary" :disabled="busy" @click="preview(failed)">仅重新预览失败项</button>
      </div>
      <div v-for="r in results" :key="r.appId" class="line box">
        <b>{{ rows.find(a=>a.appId===r.appId)?.name }}</b>
        <span :class="{bad:!r.success}">{{ r.success?'草稿 v'+r.canvasVersion:'未写入' }} · {{ r.message }}</span>
        <template v-if="r.success"><RouterLink :to="'/apps/'+r.appId">进入调试</RouterLink>
          <button @click="emit('versions',r.appId)">查看版本</button></template>
      </div>
    </div>
    <fieldset v-else :disabled="busy">
      <div class="line">
        <label>受影响的配置<select v-model="source"><option v-for="[id,name] in names" :key="id" :value="id">{{ name }} · {{ id }}</option></select></label>
        <label>目标配置<select v-model="target"><option value="">请选择正常启用的聊天模型</option>
          <option v-for="m in choices" :key="m.id" :value="m.id">{{ m.name }}</option></select></label>
        <button @click="preview()">重新预览</button>
      </div>
      <p>只更新所选草稿节点的模型绑定，保留提示词、参数、变量、布局和连线。请调试后重新发布，线上和历史版本不会自动更新。</p>
      <div class="line">
        <b>节点预览</b> 已选 {{ applications.length }} 个应用 · {{ selected.length }} 个节点
        <button class="primary" :disabled="!target||!selected.length" @click="apply">确认替换</button>
      </div>
      <small v-if="!affected.length">{{ busy?'正在读取草稿…':error?'暂时无法读取':'没有待修复的草稿节点，请核对线上版本' }}</small>
      <div v-for="a in visible" :key="a.appId" class="box">
        <b>{{ a.name }} · 草稿 v{{ a.canvasVersion }}</b>
        <span v-if="a.liveSources.includes(source)" class="bad">　线上仍受影响</span>
        <small v-if="!a.nodes.length">仅线上引用，不能修改发布快照。</small>
        <label v-for="n in a.nodes" :key="n.nodeId">
          <input v-model="selected" type="checkbox" :disabled="!target" :value="a.appId+':'+n.nodeId">
          {{ n.name }} · {{ n.nodeId }}　温度 {{ n.temperature??'默认' }} · {{ n.maxTokens??'默认' }} Token
          <span v-if="target">　{{ n.source }} → {{ choices.find(m=>m.id===target)?.name }}</span>
        </label>
      </div>
      <div class="line"><PageSize :size="size" :busy="busy" @change="size=$event"/>
        <button :disabled="page===1" @click="page--">上一页</button>{{ page }}
        <button :disabled="page*size>=affected.length" @click="page++">下一页</button>
      </div>
    </fieldset>
  </section>
</template>
<style scoped>
fieldset{padding:0;border:0;min-width:0}
.line{display:flex;align-items:center;gap:14px;flex-wrap:wrap;margin:14px 0}
label{display:block;min-width:0;margin:10px 0}
.line label{flex:1 1 220px}
select{display:block;width:100%;margin-top:6px}
.box{border:1px solid var(--line);padding:16px;border-radius:12px;margin-top:12px;overflow-wrap:anywhere}
.bad{color:#995612}
h2{margin:0}
</style>
