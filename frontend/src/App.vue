<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink, RouterView } from 'vue-router'

const navItems = [
  { to: '/ask', label: '问答' },
  { to: '/compare', label: '对比视图' },
  { to: '/kb', label: '知识库' },
  { to: '/settings', label: '参数设置' },
  { to: '/dashboard', label: '运行看板' },
  { to: '/history', label: '历史记录' }
]

const colorWeak = ref(localStorage.getItem('color-weak-mode') === 'true')
watch(colorWeak, value => localStorage.setItem('color-weak-mode', String(value)))
</script>

<template>
  <div class="app-layout" :class="{ 'color-weak': colorWeak }">
    <aside class="app-sidebar">
      <h1 class="app-brand">低资源 RAG</h1>
      <div class="app-subtitle">对比式语义约束检索增强生成</div>
      <nav class="app-nav" aria-label="主导航">
        <RouterLink v-for="item in navItems" :key="item.to" :to="item.to">{{ item.label }}</RouterLink>
      </nav>
      <button class="btn accessibility-toggle" :aria-pressed="colorWeak" @click="colorWeak = !colorWeak">
        {{ colorWeak ? '退出色弱模式' : '开启色弱模式' }}
      </button>
    </aside>
    <main class="app-main">
      <RouterView />
    </main>
  </div>
</template>
