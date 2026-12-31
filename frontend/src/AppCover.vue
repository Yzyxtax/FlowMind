<script setup lang="ts">
import { VideoPlay, Connection, ChatLineSquare } from '@element-plus/icons-vue'

defineProps<{index:number}>()
const colors = ['#6456cd','#128978','#b75820','#3679c6','#a44488','#7556bb']
</script>

<template>
  <div class="cover" aria-hidden="true" :style="{color:colors[index%colors.length]}">
    <svg viewBox="0 0 300 100" class="diagram">
      <path d="M60 34 C120 34 90 50 150 50 S185 66 240 66" fill="none" stroke="currentColor" stroke-opacity=".55" stroke-width="2"/>
      <g v-for="(icon,i) in [VideoPlay,Connection,ChatLineSquare]" :key="i" :transform="'translate('+(40+i*90)+' '+(14+i*16)+')'">
        <rect width="40" height="40" rx="11" :fill="i===1?'currentColor':'white'" stroke="currentColor" stroke-opacity=".22"/>
        <component :is="icon" x="9" y="9" width="22" height="22" :style="{color:i===1?'white':'inherit'}"/>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.cover{background-color:color-mix(in srgb,currentColor 10%,white);background-image:radial-gradient(#52659224 .85px,transparent 1px);background-size:13px 13px;padding:6px 0}
.diagram{display:block;width:100%;height:100px}
</style>
