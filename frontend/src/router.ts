import { createRouter, createWebHistory } from 'vue-router'
import AskView from './pages/AskView.vue'
import CompareView from './pages/CompareView.vue'
import KBView from './pages/KBView.vue'
import ConfigView from './pages/ConfigView.vue'
import DashboardView from './pages/DashboardView.vue'
import HistoryView from './pages/HistoryView.vue'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/ask' },
    { path: '/ask', name: 'ask', component: AskView, meta: { title: '问答' } },
    { path: '/compare', name: 'compare', component: CompareView, meta: { title: '对比视图' } },
    { path: '/eval', redirect: '/compare' },
    { path: '/kb', name: 'kb', component: KBView, meta: { title: '知识库' } },
    { path: '/settings', name: 'settings', component: ConfigView, meta: { title: '参数设置' } },
    { path: '/dashboard', name: 'dashboard', component: DashboardView, meta: { title: '运行看板' } },
    { path: '/history', name: 'history', component: HistoryView, meta: { title: '历史记录' } }
  ]
})
