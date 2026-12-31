<script setup lang="ts">
import { computed,onMounted,onUnmounted,ref } from 'vue'
const {api,id,deadline}=defineProps<{id:string,deadline:string|null,api:<T>(path:string)=>Promise<T>}>()
const labels={KB:'直接绑定的知识库',DRAFT:'草稿',LIVE:'当前线上',HISTORY:'历史版本 · 不计入当前影响'}
type Hit={source:keyof typeof labels,resourceId:string,name:string,owner:string,version:number|null,nodeId:string|null,nodeName:string|null,via:string|null,calls:number|null}
type Impact={start:string,end:string,references:Hit[]}
const result=ref<Impact>(),error=ref(''),now=ref(Date.now())
const remaining=computed(()=>deadline?Math.ceil((Date.parse(deadline)-now.value)/60000):0)
const timer=window.setInterval(()=>now.value=Date.now(),30000)
onUnmounted(()=>clearInterval(timer))
const groups=computed(()=>Object.entries(labels).map(([source,label])=>({
  source,label,hits:result.value?.references?.filter(row=>row.source===source)??[]
})))
async function load(){
  error.value=''
  try{result.value=await api<Impact>('models/'+id+'/impact')}
  catch(e){error.value=String(e)}
}
onMounted(load)
</script>
<template>
  <div class="impact">
    <b>停用影响</b>
    <span v-if="deadline"> · {{ remaining>0?'剩余 '+Math.floor(remaining/60)+' 小时 '+remaining%60+' 分钟':'已到截止时间' }}</span>
    <p v-if="error" role="alert">{{ error }} <button type="button" @click="load">重试</button></p>
    <small v-else-if="!result">正在查询依赖…</small>
    <template v-else>
      <small>{{ new Date(result.start).toLocaleString() }} 至 {{ new Date(result.end).toLocaleString() }} · 近 7 天按应用统计 API 调用，同一应用不重复相加。</small>
      <small v-if="!result.references?.length">暂无引用</small>
      <template v-for="g in groups" :key="g.source">
        <details v-if="g.hits.length">
          <summary>{{ g.label }} · {{ g.hits.length }} 条引用</summary>
          <div v-for="r in g.hits" :key="[r.resourceId,r.version,r.nodeId].join('/')">
            {{ r.name }} {{ r.version!==null?'v'+r.version:'' }} · 所有者 {{ r.owner }}
            <small v-if="r.nodeId">节点 {{ r.nodeName }}（{{ r.nodeId }}）{{ r.via?'经知识库「'+r.via+'」':'' }} · 应用调用 {{ r.calls }} 次</small>
          </div>
        </details>
      </template>
    </template>
  </div>
</template>
<style scoped>
.impact{flex:1 0 100%;background:#f7f8fc;border-radius:10px;padding:16px;box-sizing:border-box}
details{margin-top:12px;background:white;padding:12px;border:1px solid var(--line);border-radius:8px}
summary{cursor:pointer;font-weight:600}
details div{margin-top:12px;padding-top:10px;border-top:1px solid var(--line)}
</style>
