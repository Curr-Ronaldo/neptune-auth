import { createApp } from 'vue'
import App from './App.vue'
import router from './router'
import { setUnauthorizedHandler, clearToken } from './api'
import './styles/fonts.css'
import './styles/tokens.css'
import './styles/components.css'
import './styles/trend-chart.css'
import './styles/admin-ui.css'
import './styles/logs-ui.css'
import './styles/admin-pro.css'

const app = createApp(App)

setUnauthorizedHandler(() => {
  clearToken()
  router.push({ name: 'login' })
})

app.use(router)
app.mount('#app')
