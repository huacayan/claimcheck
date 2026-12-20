import { createRouter, createWebHashHistory } from 'vue-router'
import Projects from '../views/Projects.vue'
import RunReport from '../views/RunReport.vue'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', redirect: '/projects' },
    { path: '/projects', name: 'projects', component: Projects },
    { path: '/runs/:id', name: 'run', component: RunReport }
  ]
})

export default router
