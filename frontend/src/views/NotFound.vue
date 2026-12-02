<template>
  <div class="not-found">
    <div class="nf-card">
      <div class="nf-code">404</div>
      <div class="nf-title">页面不存在或已下线</div>
      <div class="nf-desc">
        你访问的地址<code>{{ path }}</code>没有对应的页面。<br />
        可能是通知、邮件里的旧链接指向了已调整的功能入口。
      </div>
      <div class="nf-actions">
        <el-button @click="goBack">返回上一页</el-button>
        <el-button type="primary" @click="goHome">回到首页</el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()

const path = computed(() => route.fullPath)

function goHome() {
  // 交给全局守卫按角色分发到对应端首页
  router.replace('/')
}

function goBack() {
  if (window.history.length > 1) {
    router.back()
  } else {
    goHome()
  }
}
</script>

<style scoped>
.not-found {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f5f7fa;
  padding: 24px;
}

.nf-card {
  width: 100%;
  max-width: 520px;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.08);
  padding: 40px 36px;
  text-align: center;
}

.nf-code {
  font-size: 64px;
  font-weight: 700;
  line-height: 1;
  color: #409eff;
  letter-spacing: 2px;
}

.nf-title {
  margin-top: 12px;
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.nf-desc {
  margin-top: 12px;
  font-size: 13px;
  line-height: 1.8;
  color: #909399;
}

.nf-desc code {
  margin: 0 4px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #f2f3f5;
  color: #606266;
  word-break: break-all;
}

.nf-actions {
  margin-top: 24px;
  display: flex;
  gap: 12px;
  justify-content: center;
}
</style>
