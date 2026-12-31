<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Bell, Fold, Close, Back } from '@element-plus/icons-vue'
import WorkspaceNav from './WorkspaceNav.vue'

defineProps<{username:string;admin:boolean;busy:boolean}>()
defineEmits<{logout:[]}>()
const route = useRoute()
const titles:Record<string,string> = {
  '/apps':'我的应用','/knowledge':'知识库','/notices':'站内通知','/users':'开发者管理','/models':'模型管理'
}
const drawer = ref<HTMLDialogElement>()
const account = ref<HTMLDialogElement>()
watch(() => route.path, () => {
  if (drawer.value?.open) drawer.value.close()
  if (account.value?.open) account.value.close()
})
</script>

<template>
  <div :class="route.params.id ? 'canvas-shell' : 'workspace'">
    <template v-if="!route.params.id">
      <aside class="rail"><WorkspaceNav :admin="admin"/></aside>
      <dialog ref="drawer" class="drawer" aria-label="导航" @click.self="drawer?.close()">
        <button class="close" aria-label="关闭导航" @click="drawer?.close()"><Close/></button>
        <WorkspaceNav :admin="admin"/>
      </dialog>
    </template>
    <header v-if="route.params.id" class="back">
      <RouterLink to="/apps"><Back/>返回我的应用</RouterLink>
    </header>
    <header v-else>
        <button class="menu" aria-label="打开导航" @click="drawer?.showModal()"><Fold/></button>
        <span class="crumb">工作台　/</span><b>{{ titles[route.path] }}</b>
      <RouterLink class="bell" to="/notices" aria-label="站内通知"><Bell/></RouterLink>
      <button aria-label="账号菜单" @click="account?.showModal()">
        <span class="avatar">{{ username.slice(0,1).toUpperCase() }}</span>
        <span class="username">{{ username }}</span>
      </button>
    </header>
    <dialog ref="account" aria-label="账号菜单">
      <button class="close" aria-label="关闭" @click="account?.close()"><Close/></button>
      <h2>{{ username }}</h2><small>{{ admin?'管理员':'开发者' }}</small>
      <button :disabled="busy" @click="account?.close(); $emit('logout')">退出登录</button>
    </dialog>
    <main><slot/></main>
  </div>
</template>

<style scoped>
.workspace{margin-left:222px}
.rail,.drawer{width:222px;background:white;border-right:1px solid var(--line);padding:0 15px;overflow:auto}
.rail{position:fixed;inset:0 auto 0 0}
header,header a,header button{display:flex;align-items:center;gap:10px}
header{height:68px;background:white;border-bottom:1px solid var(--line);padding:0 3.4%;gap:16px}
header button,button.close,.bell{border:0;background:transparent;padding:7px}
header svg,.close svg{width:19px;height:19px}
.bell{margin-left:auto;color:inherit}
.crumb{color:var(--muted)}
.avatar{display:grid;place-items:center;border-radius:50%;background:#dfebff;color:#2856a1;width:33px;height:33px;font-weight:600}
.username{max-width:24vw;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
main{max-width:1460px;margin:auto;padding:32px 3.4%}
.canvas-shell main{max-width:none;padding:0}
header.back{position:absolute;top:0;left:0;z-index:2;height:65px;padding:0 10px;border:0}
dialog{border:none;border-radius:16px;padding:26px;width:min(380px,92vw);color:inherit;overflow-wrap:anywhere}
dialog::backdrop{background:#15233d52}
dialog small{margin-bottom:24px}
dialog h2{margin:4px 32px 0 0}
.drawer{margin:0;height:100dvh;max-height:none;border-radius:0}
.close{position:absolute;right:4px;top:4px}
header .menu{display:none}
@media(max-width:950px){
  .rail{display:none}.workspace{margin:0}header .menu{display:flex}main{padding:22px}
}
@media(max-width:600px){
  header{gap:6px}.crumb,.username{display:none}main{padding:18px 14px}
}
</style>
