import '@quasar/extras/material-icons/material-icons.css'
import '@quasar/extras/roboto-font/roboto-font.css'
import 'quasar/src/css/index.sass'
import './css/app.css'
import { createPinia } from 'pinia'
import { Dialog, Notify, QSelect, Quasar } from 'quasar'
import langZhTw from 'quasar/lang/zh-TW'
import { createApp } from 'vue'
import App from './App.vue'
import { createAppRouter } from './router'

// 下拉選單關閉的動畫結束時，會把游標搶回原欄位，使接著輸入的文字遺失；取消動畫後游標立即就位
Object.assign((QSelect as unknown as { props: object }).props, { transitionDuration: { type: [String, Number], default: 0 } })

createApp(App)
  .use(createPinia())
  .use(createAppRouter())
  .use(Quasar, { plugins: { Dialog, Notify }, lang: langZhTw })
  .mount('#app')
