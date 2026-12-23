<script setup lang="ts">
import {ref,onMounted} from 'vue'
const {api}=defineProps<{api:<T>(path:string,method?:string,body?:unknown)=>Promise<T>}>()
type Notice={key:string,body:string,createdAt:string,read:boolean}
const rows=ref<Notice[]>([]),error=ref('')
async function refresh(key?:string){
  error.value=''
  try{
    if(key)await api('knowledge/notices/read?key='+encodeURIComponent(key),'POST')
    rows.value=await api('knowledge/notices')
  }catch(e){error.value=String(e)}
}
onMounted(()=>refresh())
</script>
<template>
  <section>
    <h2>站内通知 · {{ rows.filter(n=>!n.read).length }} 条未读</h2>
    <button @click="refresh()">刷新</button>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-else-if="!rows.length">暂无通知</p>
    <article v-for="n in rows" :key="n.key">
      <small>{{ new Date(n.createdAt).toLocaleString() }}</small>
      <p>{{ n.body }}</p>
      <button v-if="!n.read" @click="refresh(n.key)">标为已读</button>
    </article>
  </section>
</template>
<style scoped>article{padding:12px 0;border-bottom:1px solid #dde6e5;overflow-wrap:anywhere}</style>
