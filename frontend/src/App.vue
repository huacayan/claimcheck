<template>
  <div class="app-shell">
    <header class="topbar">
      <div class="brand" @click="$router.push('/projects')">
        <span class="brand-mark">✓</span>
        <div>
          <div class="brand-name">ClaimCheck</div>
          <div class="brand-sub">文档声明 · 代码事实 对账</div>
        </div>
      </div>
      <nav>
        <router-link to="/projects" class="nav-link">核验项目</router-link>
      </nav>
    </header>
    <main class="main">
      <router-view />
    </main>
  </div>
</template>

<script setup lang="ts">
</script>
