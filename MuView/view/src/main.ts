import {createApp} from 'vue'
import {createPinia} from 'pinia'
import App from '@/App.vue'
import {router} from '@/router'
import {i18n} from '@/lib/app'

// 应用信息、i18n、菜单等都在 @/lib/app，这里保持导出，老路径 import 不炸。
export * from '@/lib/app'

const app = createApp(App)
const pinia = createPinia()

app.use(pinia)
app.use(i18n)
app.use(router)

app.mount('#app')
