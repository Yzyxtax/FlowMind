<script setup lang="ts">
import {ref,computed,onMounted,onUnmounted,watch} from 'vue'
import {ElMessage} from 'element-plus'
import {usePendingChanges} from './leave'
import {consume} from './workflow/stream'
import {inputs,example,type Form} from './callInput'
const props=defineProps<{appId:string,active:number,token:string,examples:boolean,api:<T>(path:string)=>Promise<T>}>()
const emit=defineEmits<{trace:[id:string],logout:[],busy:[value:boolean],refresh:[]}>()
const base='apps/'+props.appId+'/call-test'
const form=ref<Form>(),values=ref<Record<string,string>>(Object.create(null)),empty=ref<string[]>([])
const mode=ref('blocking'),feedback=ref(''),stale=ref(false),loading=ref(false),sending=ref(false)
const trace=ref(''),answer=ref(''),status=ref(''),version=ref<number>(),elapsed=ref<number>()
let controller:AbortController|undefined,alive=true
const edited=computed(()=>empty.value.length>0||Object.values(values.value).some(Boolean))
usePendingChanges(()=>edited.value||sending.value)
const snippet=computed(()=>form.value?example(form.value,mode.value):'')
watch(()=>props.active,v=>{if(form.value&&v!==form.value.releaseVersion)stale.value=true})
async function refresh(){
  if(loading.value||sending.value)return
  if(edited.value&&!confirm('刷新将清空当前输入，继续吗？'))return
  loading.value=true
  feedback.value=''
  try{
    const data=await props.api<Form>(base)
    if(!alive)return
    form.value=data
    empty.value=[]
    values.value=Object.create(null)
    stale.value=false
    if(data.releaseVersion!==props.active)emit('refresh')
  }catch(e){stale.value=true;feedback.value=String(e)}
  finally{loading.value=false}
}
async function copy(value:string){
  try{await navigator.clipboard.writeText(value);ElMessage.success('已复制')}
  catch{ElMessage.warning('复制失败，请手动选择文本复制')}
}
async function send(){
  if(sending.value||loading.value||!form.value||stale.value||props.examples)return
  feedback.value=''
  let payload
  try{payload=inputs(form.value.variables,values.value,empty.value)}
  catch(e){feedback.value=(e as Error).message;return}
  const expectedReleaseVersion=form.value.releaseVersion
  controller=new AbortController()
  const {signal}=controller
  sending.value=true
  emit('busy',true)
  status.value='发送中'
  answer.value=trace.value=''
  elapsed.value=version.value=undefined
  try{
    const res=await fetch('/api/v1/'+base,{method:'POST',signal,
      headers:{Authorization:'Bearer '+props.token,'Content-Type':'application/json'},
      body:JSON.stringify({expectedReleaseVersion,inputs:payload,responseMode:mode.value})})
    if(!alive)return
    if(res.status===401){emit('logout');return}
    if(res.status===409){stale.value=true;emit('refresh')}
    if(res.headers.get('content-type')?.includes('text/event-stream')){
      if(!res.body)throw Error('事件流提前断开')
      answer.value=await consume(res.body,signal,(event,d)=>{
        if(!alive||signal.aborted)return
        if(d.traceId)trace.value=d.traceId
        if(event==='workflowStarted'){status.value='执行中';version.value=expectedReleaseVersion}
        if(event==='textChunk')answer.value+=d.text
        if(event==='workflowFinished')elapsed.value=d.durationMs
        if(event==='workflowFailed')status.value='执行失败'
      })
    }else{
      const body=await res.json()
      if(body.traceId)trace.value=body.traceId
      if(!res.ok){
        status.value=res.status<500?'请求被拒绝':'请求失败'
        feedback.value=body.message||'请核对运行日志'
        return
      }
      version.value=expectedReleaseVersion
      answer.value=body.data.answer
    }
    status.value='执行成功'
  }catch(e){
    if(status.value.includes('执行失败'))feedback.value=(e as Error).message
    else{
      status.value='待核对'
      feedback.value='连接已中断，服务端可能仍在执行。请核对日志，未自动重发。'
    }
  }finally{
    if(alive&&trace.value&&!signal.aborted&&status.value!=='请求被拒绝'){
      try{
        const log=await props.api<{appId:string,releaseVersion:number,durationMs:number}>('logs/traces/'+encodeURIComponent(trace.value))
        if(log.appId===props.appId){version.value=log.releaseVersion;elapsed.value=log.durationMs}
      }catch{ /* The public response remains authoritative if the trace is not yet available. */ }
    }
    sending.value=false
    if(alive)emit('busy',false)
  }
}
onMounted(refresh)
onUnmounted(()=>{alive=false;controller?.abort()})
defineExpose({edited,refresh})
</script>
<template>
  <div class="call">
    <div class="actions">
      <b>{{ examples?'业务服务端请求':'线上调用测试' }} · 生效版本 v{{ active }}</b>
      <button :disabled="loading||sending" @click="refresh">刷新表单</button>
    </div>
    <p v-if="stale">表单已失效，请刷新后重新核对，未自动发送。</p>
    <p v-if="feedback" role="alert">{{ feedback }}</p>
    <div v-if="form" class="grid" :class="{single:examples}">
      <fieldset :disabled="sending||loading||stale">
        <b>输入参数 · v{{ form.releaseVersion }}</b>
        <template v-if="!examples">
          <label v-for="f in form.variables" :key="f.name">
            {{ f.name }} {{ f.required?'*':'' }} · {{ f.type }}
            <small v-if="f.hasDefault">留空使用默认值 {{ f.defaultValue??'（已配置）' }}</small>
            <textarea v-if="['array','object','string'].includes(f.type)" v-model="values[f.name]" :disabled="empty.includes(f.name)" :placeholder="f.type==='string'?'请输入文本':'请输入 JSON'"/>
            <input v-else v-model="values[f.name]" :placeholder="f.type==='boolean'?'true / false':'请输入数字'">
            <span v-if="f.type==='string'"><input v-model="empty" type="checkbox" :value="f.name"> 发送空字符串</span>
          </label>
        </template>
        <div class="actions">
          <button v-for="m in ['blocking','streaming']" :key="m" :aria-pressed="mode===m" @click="mode=m">{{ m==='blocking'?'阻塞':'流式' }}</button>
        </div>
        <template v-if="examples">
          <pre>{{ snippet }}</pre><button @click="copy(snippet)">复制示例</button>
          <small>仅在业务服务端替换占位符。验证指定密钥请用外部客户端。</small>
        </template>
        <template v-else>
          <p>线上请求可能产生模型费用，或触发订单、消息等外部操作。</p>
          <button class="primary" @click="send">发送请求</button>
        </template>
      </fieldset>
      <div v-if="!examples" class="response">
        <b>{{ status||'公开响应' }}</b>
        <small v-if="version">实际 v{{ version }} · {{ elapsed??'—' }} ms</small>
        <pre>{{ answer }}</pre>
        <button v-if="sending" @click="controller?.abort()">停止接收</button>
        <template v-if="trace">
          <small>traceId　{{ trace }}</small>
          <button @click="copy(trace)">复制 traceId</button>
          <button v-if="status!=='请求被拒绝'" :disabled="sending" @click="emit('trace',trace)">查看运行日志</button>
        </template>
        <button v-else-if="status==='待核对'" @click="emit('trace','')">查看最近日志</button>
      </div>
    </div>
  </div>
</template>
<style scoped>
.grid{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.13fr);gap:18px}
fieldset,.response{padding:17px;border:1px solid var(--line);border-radius:11px;min-width:0;margin:0;overflow-wrap:anywhere}
.response,pre{background:#f7f8fc}
.actions{display:flex;gap:10px;margin:14px 0;align-items:center;flex-wrap:wrap}
.actions b{margin-right:auto}
[aria-pressed=true]{color:var(--brand);background:var(--tint)}
label{display:block;margin:12px 0}
span{color:var(--muted);font-size:12px}
textarea,input:not([type=checkbox]){display:block;width:100%;margin:6px 0}
textarea{height:85px;font:inherit;resize:vertical}
pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:300px;overflow:auto;padding:12px}
.single{display:block}
@media(max-width:1100px){.grid{display:block}}
</style>
