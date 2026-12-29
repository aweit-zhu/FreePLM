import '@quasar/extras/material-icons/material-icons.css'
import '@quasar/extras/roboto-font/roboto-font.css'
import 'quasar/src/css/index.sass'
import './css/app.css'
import { createPinia } from 'pinia'
import { Dialog, Notify, Quasar } from 'quasar'
import langZhTw from 'quasar/lang/zh-TW'
import { createApp } from 'vue'
import App from './App.vue'
import { createAppRouter } from './router'

createApp(App)
  .use(createPinia())
  .use(createAppRouter())
  .use(Quasar, { plugins: { Dialog, Notify }, lang: langZhTw })
  .mount('#app')
