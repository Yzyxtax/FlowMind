<script setup lang="ts">
import { Collection, Grid, Bell, Cpu, User } from '@element-plus/icons-vue'
defineProps<{admin:boolean}>()
const workspace = [
  ['/apps','我的应用',Grid], ['/knowledge','知识库',Collection], ['/notices','站内通知',Bell]
] as const
const management = [['/models','模型管理',Cpu], ['/users','开发者管理',User]] as const
</script>

<template>
  <div class="brand">
    <svg viewBox="0 0 36 36" aria-hidden="true">
      <rect width="36" height="36" rx="11" fill="var(--brand)"/>
      <path d="M9 26V14a5 5 0 015-5h12M9 24l7-7h9" fill="none" stroke="white" stroke-width="3.5" stroke-linecap="round"/>
      <circle cx="25" cy="24.5" r="3.5" fill="#b9f2df"/>
    </svg>FlowMind
  </div>
  <nav aria-label="工作空间">
    <small>工作空间</small>
    <RouterLink v-for="[path,title,icon] in workspace" :key="path" :to="path">
      <component :is="icon" aria-hidden="true"/>{{ title }}
    </RouterLink>
    <template v-if="admin">
      <small>平台管理</small>
      <RouterLink v-for="[path,title,icon] in management" :key="path" :to="path">
        <component :is="icon" aria-hidden="true"/>{{ title }}
      </RouterLink>
    </template>
  </nav>
</template>

<style scoped>
.brand,nav a{display:flex;align-items:center;gap:12px}
.brand{height:78px;padding:0 10px;font-size:22px;font-weight:700;letter-spacing:-.7px}
.brand svg{width:34px;height:34px}
small{margin:24px 12px 9px;letter-spacing:1px}
nav svg{width:19px}
nav a{border-radius:8px;padding:11px 14px;color:#526078;margin-bottom:4px}
nav a:hover{background:#f3f4fa}
nav .router-link-active{background:var(--tint);color:var(--brand);font-weight:600}
</style>
