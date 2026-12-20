<script setup lang="ts">
defineProps<{ title: string; icon: string }>()
</script>
<template>
  <header class="page-header">
    <h2 class="page-title">
      <el-icon aria-hidden="true"><component :is="icon" /></el-icon>{{ title }}
    </h2>
    <div v-if="$slots.default" class="header-actions"><slot /></div>
  </header>
</template>
<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
  gap: 12px;
  flex-wrap: wrap;
}
.page-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 22px;
  font-weight: 700;
  color: #1a1a1a;
  margin: 0;
  line-height: 1.6;
  letter-spacing: normal;
}
.page-title .el-icon {
  font-size: 26px;
  color: var(--el-color-primary);
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
  }
}
@media (max-width: 480px) {
  .page-title {
    font-size: 18px;
  }
}
</style>
