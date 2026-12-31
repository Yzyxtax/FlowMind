<script setup lang="ts">
import { ref } from 'vue'
defineProps<{busy:boolean,error:string}>()
const emit=defineEmits<{login:[username:string,password:string]}>()
const username=ref(''),password=ref('')
function submit(){
  emit('login',username.value,password.value)
  password.value=''
}
</script>

<template>
  <main class="entry">
    <section>
      <div class="art">
        <strong><svg width="34" height="34" viewBox="0 0 36 36" aria-hidden="true">
          <rect width="36" height="36" rx="11" fill="var(--brand)"/>
          <path d="M9 26V14a5 5 0 015-5h12M9 24l7-7h9" fill="none" stroke="white" stroke-width="3.5" stroke-linecap="round"/>
          <circle cx="25" cy="24.5" r="3.5" fill="#b9f2df"/>
        </svg>FlowMind</strong>
        <svg class="map" viewBox="0 0 320 190" aria-hidden="true">
          <path d="M50 95H95Q115 95 115 75V60Q115 40 135 40H250M95 95Q115 95 115 115V133Q115 153 135 153H250" fill="none" stroke="#948eef" stroke-width="3"/>
          <g fill="white" stroke="#d2d0ff"><rect x="5" y="70" width="80" height="50" rx="14"/><rect x="160" y="14" width="144" height="52" rx="14" fill="#5148d9"/><rect x="160" y="127" width="144" height="52" rx="14"/></g>
          <g font-size="15" text-anchor="middle" fill="#4038bc"><text x="45" y="101">输入</text><text x="232" y="46" fill="white">✦　模型推理</text><text x="232" y="159">知识库检索</text></g>
        </svg>
        <h2>可视化编排 AI 应用</h2>连接模型、知识库与工作流
      </div>
      <form @submit.prevent="submit">
        <h1>登录 FlowMind</h1><span>请使用管理员分配的账号</span>
        <label>账号<input v-model.trim="username" required maxlength="64" pattern="[A-Za-z0-9_.\-]+" autocomplete="username"></label>
        <label>密码<input v-model="password" type="password" required minlength="8" maxlength="128" autocomplete="current-password"></label>
        <p v-if="error" role="alert">{{ error }}</p>
        <button class="primary" :disabled="busy">{{ busy?'登录中…':'登录' }}</button>
      </form>
    </section>
  </main>
</template>

<style scoped>
.entry{min-height:100vh;display:grid;place-items:center;padding:22px;background:radial-gradient(ellipse at 15% 10%,#e7e6ff,transparent 58%),#f7f8fc}
section{display:grid;grid-template-columns:1fr 1fr;width:min(900px,100%);overflow:hidden;padding:0;box-shadow:0 20px 70px #352e8910}
.art,form{padding:48px;min-width:0}
.art{background:radial-gradient(#7168db2b 1px,transparent 1px) 0 0/16px 16px,linear-gradient(145deg,#fafaff,#e4e5ff)}
strong{display:flex;gap:12px;align-items:center;font-size:22px}
.map{width:100%;margin:36px 0 12px}
form,label{display:grid;gap:8px;margin:0}
form{gap:18px;align-content:center}
h1,h2,p{margin:0}
span{color:var(--muted)}
@media(max-width:760px){section{display:block}.art,form{padding:24px}.art{font-size:0}.map,h2{display:none}}
</style>
