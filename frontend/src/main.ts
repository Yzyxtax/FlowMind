import { createApp } from 'vue'
import { createRouter, createWebHashHistory } from 'vue-router'
import App from './App.vue'

const router = createRouter({
  history:createWebHashHistory(),
  routes:['/login','/apps','/apps/:id(\\d+)','/users'].map(path=>({path,component:App}))
})
router.beforeEach(to=>{
  const session = JSON.parse(sessionStorage.getItem('session') || 'null')
  if (!session) return to.path==='/login' || '/login'
  if (!to.matched.length || to.path==='/login' || (to.path==='/users' && session.role!=='ADMIN')) return '/apps'
})
createApp(App).use(router).mount('#app')
