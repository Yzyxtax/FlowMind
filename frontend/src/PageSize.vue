<script setup lang="ts">
import {useId} from 'vue'
const props=defineProps<{size:number,busy?:boolean}>()
const emit=defineEmits<{change:[size:number]}>()
const id=useId()
function commit(event:Event){
  const input=event.target as HTMLInputElement
  const n=input.valueAsNumber
  if(Number.isSafeInteger(n)&&n>0&&n!==props.size)emit('change',n)
  input.value=String(props.size)
}
</script>
<template>
  <label>每页
    <input type="number" min="1" step="1" :value="size" :list="id" :disabled="busy"
      aria-label="每页条数" @change="commit" @keydown.enter.prevent="($event.target as HTMLInputElement).blur()">
    条
    <datalist :id="id"><option v-for="n in [5,10,15,20,50,100]" :key="n" :value="n"/></datalist>
  </label>
</template>
<style scoped>
label{display:inline-flex;gap:6px;align-items:center;color:var(--muted)}
input{width:94px;padding:6px 8px}
</style>
