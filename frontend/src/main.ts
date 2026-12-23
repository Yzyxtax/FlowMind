import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'
import App from './App.vue'

const router = createRouter({
  history:createWebHashHistory(),
  routes:['/login','/notices','/knowledge','/apps','/apps/:id(\\d+)','/users','/models'].map(path=>({path,component:App}))
})
router.beforeEach(to=>{
  const session = JSON.parse(sessionStorage.getItem('session') || 'null')
  if (!session) return to.path==='/login' || '/login'
  if (!to.matched.length || to.path==='/login' || (['/users','/models'].includes(to.path) && session.role!=='ADMIN')) return '/apps'
})
createApp(App).use(createPinia()).use(router).mount('#app')
