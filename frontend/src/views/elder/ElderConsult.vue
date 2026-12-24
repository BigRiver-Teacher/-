<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import ChatPanel from '@/components/ChatPanel.vue'
import { getConversations } from '@/api/chat'
import { rateConsult } from '@/api/elderPortal'
import type { ConversationVO } from '@/api/chat'

const consultConversations = ref<ConversationVO[]>([])
const rateConversationId = ref<number | null>(null)
const rateValue = ref(0)
const feedback = ref('')
const submitting = ref(false)

async function loadConversations() {
  try {
    const res = await getConversations()
    if (res.data.code === 200) {
      consultConversations.value = (res.data.data || []).filter((c) => c.type === 'CONSULT')
    }
  } catch (e) {
    console.warn('加载会话失败', e)
  }
}

async function submitRate() {
  if (!rateConversationId.value) {
    ElMessage.warning('请选择要评价的咨询会话')
    return
  }
  if (!rateValue.value) {
    ElMessage.warning('请选择评分')
    return
  }
  submitting.value = true
  try {
    await rateConsult({
      conversationId: rateConversationId.value,
      rating: rateValue.value,
      feedback: feedback.value,
    })
    ElMessage.success('评价已提交，感谢您的反馈！')
    rateValue.value = 0
    feedback.value = ''
    rateConversationId.value = null
  } catch (e) {
    ElMessage.error('提交评价失败')
  } finally {
    submitting.value = false
  }
}

onMounted(loadConversations)
</script>

<template>
  <div class="elder-consult">
    <div class="rate-bar">
      <span class="rate-label">评价本次咨询</span>
      <el-select v-model="rateConversationId" placeholder="选择咨询会话" style="width: 200px" clearable>
        <el-option v-for="c in consultConversations" :key="c.id" :label="`${c.peerName} · ${c.elderName}`" :value="c.id" />
      </el-select>
      <el-rate v-model="rateValue" />
      <el-button type="primary" size="small" :loading="submitting" @click="submitRate">提交评价</el-button>
      <span class="rate-tip">在左侧「会话」栏点击右上角 + 可发起新的咨询</span>
    </div>
    <div class="chat-wrap">
      <ChatPanel type="CONSULT" @update:conversation="loadConversations" />
    </div>
  </div>
</template>

<style scoped>
.elder-consult {
  height: calc(100vh - 150px);
  min-height: 480px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rate-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  background: #fff;
  border-radius: 8px;
  padding: 12px 16px;
  box-shadow: 0 1px 6px rgba(0, 0, 0, 0.06);
  flex-wrap: wrap;
}
.rate-label {
  font-weight: 600;
  color: #303133;
  white-space: nowrap;
}
.rate-tip {
  flex: 1;
  text-align: right;
  color: #909399;
  font-size: 12px;
}
.chat-wrap {
  flex: 1;
  min-height: 400px;
}
</style>
