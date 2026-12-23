<script setup lang="ts">
defineOptions({name:'WorkflowCard'})
import {inject,onUnmounted,shallowRef} from 'vue'
import type {Node} from '@antv/x6'
import type {Item} from './canvas'
const node=inject<()=>Node>('getNode')!()
const item=shallowRef(node.getData<Item>())
const state=shallowRef(node.prop('runState'))
function refresh(){item.value=node.getData<Item>();state.value=node.prop('runState')}
node.on('change:data',refresh)
node.on('change:runState',refresh)
onUnmounted(()=>{node.off('change:data',refresh);node.off('change:runState',refresh)})
</script>
<template>
  <div class="card" :class="item.type">
    <small>{{ state || item.type.toUpperCase() }} · {{ item.id }}</small>
    <span v-if="item.type==='ifElse'">真<br>假</span>
    <b>{{ item.name }}</b>
  </div>
</template>
<style scoped>
.card{background:white;border:1px solid #cad9df;border-left:5px solid #097e73;border-radius:12px;padding:12px;height:100%;box-sizing:border-box;cursor:move}
.llm{border-left-color:#6456ce}.end{border-left-color:#cf792e}
.ifElse{padding-right:30px;border-left-color:#ae5d21}.ifElse span{position:absolute;right:10px;top:12px;line-height:25px;color:#087c77;font-size:12px}
small,b{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}small{color:#526d80;font-size:11px;letter-spacing:.6px;margin-bottom:5px}
</style>
