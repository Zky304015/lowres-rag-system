import { createRouter, createWebHistory } from 'vue-router'

const AskView = () => import('./pages/AskView.vue')
const CompareView = () => import('./pages/CompareView.vue')
const KBView = () => import('./pages/KBView.vue')
const ConfigView = () => import('./pages/ConfigView.vue')
const DashboardView = () => import('./pages/DashboardView.vue')
const HistoryView = () => import('./pages/HistoryView.vue')

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/ask' },
    { path: '/ask', name: 'ask', component: AskView, meta: { title: '问答' } },
    { path: '/compare', name: 'compare', component: CompareView, meta: { title: '对比视图' } },
    { path: '/eval', redirect: '/compare' },
    { path: '/kb', name: 'kb', component: KBView, meta: { title: '知识库' } },
    { path: '/settings', alias: '/config', name: 'settings', component: ConfigView, meta: { title: '参数设置' } },
    { path: '/dashboard', name: 'dashboard', component: DashboardView, meta: { title: '运行看板' } },
    { path: '/history', name: 'history', component: HistoryView, meta: { title: '历史记录' } },
    { path: '/:pathMatch(.*)*', redirect: '/ask' }
  ]
})

router.afterEach(to => {
  document.title = `${to.meta.title || '问答'} · 低资源 RAG`
})
