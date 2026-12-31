<script setup lang="ts">
import {ref,watch} from 'vue'
import {useEditor} from './store'
const props=defineProps<{state:string,live:string,error:string}>()
const store=useEditor()
const open=ref<string[]>([]),raw=ref<string[]>([])
const answer=ref<HTMLElement>()
let follow=true
function toggle(e:Event,id:string,list:string[]){
  if((e.target as HTMLDetailsElement).open){
    if(!list.includes(id))list.push(id)
  }else if(list.includes(id))list.splice(list.indexOf(id),1)
}
function scroll(){
  const el=answer.value!
  follow=el.scrollHeight-el.scrollTop-el.clientHeight<30
}
watch(()=>props.live,()=>{
  if(answer.value&&follow)answer.value.scrollTop=answer.value.scrollHeight
},{flush:'post'})
function format(value:unknown){
  return JSON.stringify(value,null,2)??'未提供'
}
</script>
<template>
  <div class="run">
    <div>
      <b>节点轨迹</b>
      <small v-if="store.trace">traceId · {{ store.trace }}</small>
      <details v-for="id in store.order" :key="id" @toggle="toggle($event,id,open)">
        <summary>{{ store.results[id].name }}　{{ id }} · {{ store.results[id].status }} {{ store.results[id].ms==null?'':store.results[id].ms+' ms' }}</summary>
        <template v-if="open.includes(id)">
          <small>输入摘要 · 根据脱敏事件推导</small>
          <pre>{{ format(store.results[id].input) }}</pre>
          <small>输出</small>
          <pre>{{ format(store.results[id].output) }}</pre>
          <details v-if="store.results[id].raw" @toggle="toggle($event,id,raw)">
            <summary>原始脱敏 JSON</summary>
            <pre v-if="raw.includes(id)">{{ format(store.results[id].raw) }}</pre>
          </details>
        </template>
      </details>
    </div>
    <div>
      <b>{{ state==='运行成功'?'最终回答':state||'尚未运行' }}</b>
      <p v-if="error" role="alert">{{ error }}</p>
      <small v-if="live&&!store.answer&&state!=='运行成功'">模型增量预览</small>
      <pre ref="answer" class="answer" @scroll="scroll">{{ state==='运行成功'?store.answer:live }}</pre>
    </div>
  </div>
</template>
<style scoped>
.run{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1.2fr);gap:22px;height:100%}
.run>div{overflow:auto;overflow-wrap:anywhere}
summary{cursor:pointer;padding:7px 0}
pre{font:inherit;white-space:pre-wrap;overflow-wrap:anywhere;background:#f7f8fc;padding:9px;border-radius:8px}
.answer{background:white;padding:0;max-height:calc(100% - 62px);overflow:auto}
</style>
