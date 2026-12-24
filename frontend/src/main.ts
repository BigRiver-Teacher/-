// main.ts
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus, { ElMessage } from 'element-plus'

import zhCn from 'element-plus/dist/locale/zh-cn.mjs'
import 'element-plus/dist/index.css'

import * as ElementPlusIconsVue from '@element-plus/icons-vue'

import { clearTabs } from './utils/tabSession'
import App from './App.vue'
import router from './router'
import './assets/main.css'

const app = createApp(App)

// 注册 Element Plus 图标
for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
  app.component(key, component)
}

// 使用插件
app.use(createPinia())
app.use(router)
app.use(ElementPlus, {
  locale: zhCn,
})

// 阶段2：全局渲染异常兜底，避免组件异常导致整页空白
app.config.errorHandler = (err, _instance, info) => {
  console.error('[全局错误]', err, info)
  ElMessage.error('页面加载异常，请刷新重试或联系管理员')
}

// 其他窗口登出或切换账号时，销毁本窗口的旧页面缓存并重新校验身份。
window.addEventListener('storage', (event) => {
  if (event.storageArea !== localStorage || (event.key !== 'token' && event.key !== null)) return
  // The mobile demonstration shell only contains an iframe. Keep its URL in place
  // when the framed app logs in or out; the framed app still handles storage changes.
  if (router.currentRoute.value.path === '/mobile') return
  clearTabs()
  window.location.replace(localStorage.getItem('token') ? '/' : '/login')
})

app.mount('#app')
