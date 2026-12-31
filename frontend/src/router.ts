import { createRouter, type RouterHistory } from 'vue-router'
import App from './App.vue'

export function workspaceRouter(history:RouterHistory) {
  const router = createRouter({
    history,
    routes:['/login','/notices','/knowledge','/apps','/apps/:id(\\d+)','/users','/models'].map(path=>({path,component:App}))
  })
  router.beforeEach(to=>{
    const session = JSON.parse(sessionStorage.getItem('session') || 'null')
    if (!session) return to.path==='/login' || {path:'/login',query:to.matched.length?{next:to.path}:{}}
    if (!to.matched.length || to.path==='/login' || (['/users','/models'].includes(to.path) && session.role!=='ADMIN')) return '/apps'
  })
  return router
}
