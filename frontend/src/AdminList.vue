<script setup lang="ts" generic="T extends { id:string }">
import PageSize from './PageSize.vue'
import {usePageSize} from './pageSize'
import { computed, ref, watch } from 'vue'
defineSlots<{default(props:{item:T}):unknown,filters?():unknown}>()
const props=defineProps<{list:string,rows:T[], disabledRow:(row:T)=>boolean, text:(row:T)=>string, placeholder:string}>()
const search=ref(''),expanded=ref(false)
const pages=ref([0,0]),matches=ref([0,0])
const query=computed(()=>search.value.trim().toLowerCase())
const size=usePageSize(props.list)
watch(size,()=>{pages.value=[0,0];matches.value=[0,0]})
const groups=computed(()=>{
  const visible=props.rows.filter(row=>props.text(row).toLowerCase().includes(query.value))
  return [false,true].map((off,index)=>{
    const rows=visible.filter(row=>props.disabledRow(row)===off)
    const count=Math.ceil(rows.length/size.value)
    const page=Math.max(0,Math.min((query.value?matches:pages).value[index]??0,count-1))
    return {off,page,count,total:rows.length,items:rows.slice(page*size.value,(page+1)*size.value)}
  })
})
watch(query,()=>{matches.value=[0,0]})
function move(i:number,page:number){ (query.value?matches:pages).value[i]=page }
</script>

<template>
  <div class="bar">
    <slot name="filters"/>
    <PageSize :size="size" @change="size=$event"/>
    <input v-model="search" type="search" :aria-label="placeholder" :placeholder="placeholder">
  </div>
  <template v-for="(group,i) in groups" :key="i">
    <div v-if="!group.off || group.total" class="group">
      <button v-if="group.off" class="toggle" :aria-expanded="!!query||expanded" :disabled="!!query" @click="expanded=!expanded">
        {{ query||expanded?'▾':'▸' }} 已停用 · {{ group.total }} {{ query?'（搜索命中）':'' }}
      </button>
      <h3 v-else>使用中 · {{ group.total }}</h3>
      <div v-show="!group.off || query || expanded">
        <small v-if="!group.total">{{ query?'没有匹配的使用中记录':rows.length?'全部已停用，请展开下方列表':'暂无数据' }}</small>
        <template v-for="item in group.items" :key="item.id">
          <slot :item="item"/>
        </template>
        <div v-if="group.count>1" class="bar">
          <button :disabled="!group.page" @click="move(i,group.page-1)">上一页</button>
          {{ group.page+1 }} / {{ group.count }}
          <button :disabled="group.page+1===group.count" @click="move(i,group.page+1)">下一页</button>
        </div>
      </div>
    </div>
  </template>
</template>

<style scoped>
.bar{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin:18px 0}
input{margin-left:auto;flex:0 1 260px}
.group{background:white;border:1px solid var(--line);border-radius:14px;padding:0 20px;margin:16px 0}
h3,.toggle{font-size:15px;margin:0;padding:16px 0;border:0;font-weight:600}
.toggle{width:100%;text-align:left}
small{padding-bottom:20px}
@media(max-width:600px){input{flex-basis:100%}}
</style>
