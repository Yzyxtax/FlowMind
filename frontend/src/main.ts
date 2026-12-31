import 'element-plus/es/components/message/style/css'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { createWebHashHistory } from 'vue-router'
import App from './App.vue'
import { workspaceRouter } from './router'

createApp(App).use(createPinia()).use(workspaceRouter(createWebHashHistory())).mount('#app')
