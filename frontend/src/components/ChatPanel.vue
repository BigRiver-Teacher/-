<template>
  <div class="chat-panel">
    <!-- 会话列表 -->
    <div class="chat-sidebar">
      <div class="chat-sidebar-title">
        <span>会话</span>
        <el-button type="primary" size="small" :icon="Plus" circle title="新建对话" @click="openNewDialog" />
      </div>
      <div class="chat-list">
        <div
          v-for="conv in conversations"
          :key="conv.id"
          class="chat-item"
          :class="{ active: conv.id === activeId }"
          @click="openConversation(conv)"
        >
          <div class="chat-item-head">
            <span class="chat-item-name">
              {{ conv.peerName }}
              <el-tag v-if="conv.status === 'CLOSED'" size="small" type="info" effect="plain">已结束</el-tag>
            </span>
            <el-badge v-if="conv.unreadCount" :value="conv.unreadCount" type="danger" />
          </div>
          <div class="chat-item-sub">{{ conv.elderName }} · {{ typeText }}</div>
          <div class="chat-item-last">{{ conv.lastMessage || '暂无消息' }}</div>
        </div>
        <el-empty v-if="!conversations.length" description="暂无会话" :image-size="60">
          <el-button type="primary" size="small" @click="openNewDialog">新建对话</el-button>
        </el-empty>
      </div>
    </div>

    <!-- 消息区 -->
    <div class="chat-main">
      <div v-if="!activeId" class="chat-empty">
        <el-empty description="选择左侧会话开始聊天，或新建一个对话">
          <el-button type="primary" @click="openNewDialog">新建对话</el-button>
        </el-empty>
      </div>
      <template v-else>
        <div class="chat-header">
          <div class="chat-header-name">{{ activeConv?.peerName }}</div>
          <div class="chat-header-sub">{{ activeConv?.elderName }}</div>
        </div>
        <div ref="msgListRef" class="chat-messages">
          <div v-if="!messages.length" class="chat-no-msg">还没有消息，发送第一条打个招呼吧</div>
          <div
            v-for="msg in messages"
            :key="msg.id"
            class="msg-row"
            :class="msg.senderId === currentUserId ? 'mine' : 'theirs'"
          >
            <div class="msg-bubble">
              <div v-if="msg.senderId !== currentUserId" class="msg-sender">{{ msg.senderName }}</div>
              <div v-if="msg.content" class="msg-content">{{ msg.content }}</div>
              <div v-for="att in msg.attachments || []" :key="att.id || att.filePath" class="msg-attachment">
                <img
                  v-if="isImage(att)"
                  :src="fileUrl(att)"
                  class="msg-img"
                  @click="previewImage(att)"
                />
                <a v-else :href="fileUrl(att)" target="_blank" class="msg-file">{{ att.fileName }}</a>
              </div>
            </div>
          </div>
        </div>
        <div class="chat-input">
          <el-upload
            :show-file-list="false"
            :auto-upload="false"
            :on-change="onFileChange"
            accept=".jpg,.jpeg,.png,.gif,.webp,.bmp,.pdf,.doc,.docx"
          >
            <el-button :icon="Picture" circle text title="发送图片/文件" />
          </el-upload>
          <div v-if="pendingAttachments.length" class="pending-files">
            <el-tag
              v-for="(att, i) in pendingAttachments"
              :key="att.filePath"
              closable
              size="small"
              @close="pendingAttachments.splice(i, 1)"
            >
              {{ att.fileName }}
            </el-tag>
          </div>
          <el-input
            v-model="inputText"
            placeholder="输入消息..."
            @keyup.enter="handleSend"
            clearable
          />
          <el-button
            type="primary"
            :disabled="!inputText.trim() && !pendingAttachments.length"
            @click="handleSend"
          >
            发送
          </el-button>
        </div>
      </template>
    </div>

    <!-- 新建对话 -->
    <el-dialog v-model="newVisible" :title="`新建对话 · ${typeText}`" width="480px" :close-on-click-modal="false">
      <el-form label-width="88px">
        <el-form-item label="对话对象">
          <el-select
            v-model="selectedPeerKey"
            :loading="peerLoading"
            filterable
            placeholder="请选择对话对象"
            style="width: 100%"
          >
            <el-option
              v-for="p in peers"
              :key="peerValue(p)"
              :label="`${p.peerName} · ${p.elderName}`"
              :value="peerValue(p)"
            >
              <span>{{ p.peerName }} · {{ p.elderName }}</span>
              <span class="opt-sub">{{ p.subtitle }}</span>
            </el-option>
          </el-select>
          <div v-if="!peerLoading && !peers.length" class="peer-empty">
            暂无可发起对话的联系人，请确认服务关系（elder_family / elder_expert / elder_caregiver）已配置。
          </div>
        </el-form-item>
        <el-form-item label="首条消息">
          <el-input
            v-model="firstMessage"
            type="textarea"
            :rows="3"
            maxlength="200"
            show-word-limit
            placeholder="可不填，创建后再发送"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="newVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitNew">创建并进入</el-button>
      </template>
    </el-dialog>

    <!-- 图片预览 -->
    <el-dialog v-model="previewVisible" width="600px" append-to-body>
      <img :src="previewUrl" style="width: 100%" />
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { useRoute } from 'vue-router'
import { ref, computed, onMounted, nextTick, watch } from 'vue'
import { Picture, Plus } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import {
  getConversations,
  getMessages,
  sendMessage,
  createConversation,
  getChatPeers,
  markConversationRead,
  uploadFile,
  type ConversationVO,
  type ChatPeer,
  type MessageVO,
  type Attachment,
} from '@/api/chat'

const userStore = useUserStore()
const currentUserId = computed(() => userStore.userInfo?.id ?? 0)

// 可选：按会话类型过滤（CONSULT 专家咨询 / CAREGIVER 联系陪护）
const props = withDefaults(defineProps<{ type?: string }>(), { type: 'CONSULT' })
// 新建会话后通知父页面刷新（如老人端的评价下拉需要同步会话列表）
const emit = defineEmits<{ (e: 'update:conversation'): void }>()
const convType = computed(() => props.type || 'CONSULT')
const typeText = computed(() => (convType.value === 'CAREGIVER' ? '联系陪护' : '专家咨询'))

const conversations = ref<ConversationVO[]>([])
const messages = ref<MessageVO[]>([])
const activeId = ref<number | null>(null)
const inputText = ref('')
const pendingAttachments = ref<Attachment[]>([])
const msgListRef = ref<HTMLElement | null>(null)
const previewVisible = ref(false)
const previewUrl = ref('')

// 新建对话
const newVisible = ref(false)
const peers = ref<ChatPeer[]>([])
const selectedPeerKey = ref('')
const firstMessage = ref('')
const peerLoading = ref(false)
const creating = ref(false)

const activeConv = computed(() => conversations.value.find((c) => c.id === activeId.value) || null)

async function loadConversations() {
  try {
    const res = await getConversations()
    if (res.data.code === 200) {
      let list = res.data.data || []
      if (props.type) {
        list = list.filter((c) => c.type === props.type)
      }
      conversations.value = list
    }
  } catch (e) {
    console.warn('加载会话失败', e)
  }
}

async function openConversation(conv: ConversationVO) {
  activeId.value = conv.id
  await loadMessages(conv.id)
  try {
    await markConversationRead(conv.id)
  } catch (e) {
    /* 忽略 */
  }
  conv.unreadCount = 0
}

async function loadMessages(id: number) {
  try {
    const res = await getMessages(id)
    if (res.data.code === 200) {
      messages.value = res.data.data || []
      scrollToBottom()
    }
  } catch (e) {
    messages.value = []
    console.warn('加载消息失败', e)
  }
}

function scrollToBottom() {
  nextTick(() => {
    msgListRef.value?.scrollTo({ top: msgListRef.value.scrollHeight })
  })
}

// ===== 新建对话 =====
function peerValue(p: ChatPeer) {
  return `${p.elderId}-${p.peerUserId}`
}

async function openNewDialog() {
  newVisible.value = true
  selectedPeerKey.value = ''
  firstMessage.value = ''
  peerLoading.value = true
  try {
    const res = await getChatPeers(convType.value)
    peers.value = res.data.code === 200 ? res.data.data || [] : []
  } catch (e) {
    peers.value = []
    console.warn('加载联系人失败', e)
  } finally {
    peerLoading.value = false
  }
}

async function submitNew() {
  const peer = peers.value.find((p) => peerValue(p) === selectedPeerKey.value)
  if (!peer) {
    ElMessage.warning('请选择对话对象')
    return
  }
  creating.value = true
  try {
    const res = await createConversation({
      type: convType.value,
      elderId: peer.elderId,
      // 家属端发起：服务方账号；服务方发起：后端按 familyUserId 判定，serviceUserId 忽略
      serviceUserId: peer.peerRole === 'elder' ? undefined : peer.peerUserId,
      familyUserId: peer.familyUserId,
      serviceId: peer.serviceId,
    })
    const newId = res.data.data
    const text = firstMessage.value.trim()
    if (text) {
      await sendMessage(newId, { content: text, contentType: 'TEXT' })
    }
    newVisible.value = false
    await loadConversations()
    const target = conversations.value.find((c) => c.id === newId)
    if (target) {
      await openConversation(target)
    } else {
      // 类型过滤等原因未出现在当前列表时，直接切换到新会话 ID
      activeId.value = newId
      await loadMessages(newId)
    }
    ElMessage.success('已创建新对话')
    emit('update:conversation')
  } catch (e) {
    // 错误提示由 axios 拦截器统一给出，这里只记录
    console.warn('创建会话失败', e)
  } finally {
    creating.value = false
  }
}

async function onFileChange(file: any) {
  const raw = file.raw as File
  if (!raw) return
  try {
    const res = await uploadFile(raw)
    if (res.data.code === 200) {
      pendingAttachments.value.push(res.data.data)
    }
  } catch (e) {
    console.warn('上传失败', e)
  }
}

async function handleSend() {
  const content = inputText.value.trim()
  if (!content && !pendingAttachments.value.length) return
  if (!activeId.value) return
  const payload = {
    content: content || '[图片]',
    contentType: pendingAttachments.value.length ? 'IMAGE' : 'TEXT',
    attachments: pendingAttachments.value,
  }
  try {
    const res = await sendMessage(activeId.value, payload)
    if (res.data.code === 200) {
      messages.value.push(res.data.data)
      inputText.value = ''
      pendingAttachments.value = []
      scrollToBottom()
      loadConversations()
    }
  } catch (e) {
    console.warn('发送失败', e)
  }
}

function isImage(att: Attachment) {
  return !!att.fileType?.startsWith('image')
}

function fileUrl(att: Attachment) {
  return '/' + (att.filePath || '').replace(/\\/g, '/')
}

function previewImage(att: Attachment) {
  previewUrl.value = fileUrl(att)
  previewVisible.value = true
}

const route=useRoute()
async function openFromWork(){
  await loadConversations()
  if(route?.query.id && route.path.endsWith('/consult')){
    const conversation=conversations.value.find(c=>String(c.id)===route.query.id)
    if(conversation)await openConversation(conversation)
  }
}
onMounted(openFromWork)
watch(()=>route?.fullPath,()=>{if(route?.path.endsWith('/consult'))void openFromWork()})
</script>

<style scoped>
.chat-panel {
  display: flex;
  height: 100%;
  min-height: 480px;
  border: 1px solid #e8e8e8;
  border-radius: 8px;
  overflow: hidden;
  background: #fff;
}

.chat-sidebar {
  width: 240px;
  min-width: 240px;
  border-right: 1px solid #f0f0f0;
  display: flex;
  flex-direction: column;
  background: #fafafa;
}

.chat-sidebar-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px 10px 16px;
  font-weight: 600;
  border-bottom: 1px solid #f0f0f0;
  color: #333;
}

.chat-list {
  flex: 1;
  overflow-y: auto;
}

.chat-item {
  padding: 12px 16px;
  cursor: pointer;
  border-bottom: 1px solid #f5f5f5;
  transition: background 0.2s;
}

.chat-item:hover {
  background: #f0f7ff;
}

.chat-item.active {
  background: #e6f4ff;
}

.chat-item-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
}

.chat-item-name {
  font-weight: 500;
  color: #333;
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.chat-item-sub {
  margin-top: 2px;
  font-size: 12px;
  color: #409eff;
}

.chat-item-last {
  margin-top: 4px;
  font-size: 12px;
  color: #999;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.chat-empty {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
}

.chat-header {
  padding: 10px 16px;
  border-bottom: 1px solid #f0f0f0;
  background: #fff;
}

.chat-header-name {
  font-weight: 600;
  color: #303133;
}

.chat-header-sub {
  font-size: 12px;
  color: #909399;
  margin-top: 2px;
}

.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
  background: #f5f7fa;
}

.chat-no-msg {
  text-align: center;
  color: #b1b3b8;
  font-size: 13px;
  margin-top: 24px;
}

.msg-row {
  display: flex;
  margin-bottom: 12px;
}

.msg-row.mine {
  justify-content: flex-end;
}

.msg-row.theirs {
  justify-content: flex-start;
}

.msg-bubble {
  max-width: 70%;
  padding: 10px 14px;
  border-radius: 8px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.05);
  word-break: break-word;
}

.msg-row.mine .msg-bubble {
  background: #409eff;
  color: #fff;
}

.msg-sender {
  font-size: 12px;
  color: #999;
  margin-bottom: 4px;
}

.msg-content {
  line-height: 1.5;
  white-space: pre-wrap;
}

.msg-attachment {
  margin-top: 8px;
}

.msg-img {
  max-width: 200px;
  max-height: 200px;
  border-radius: 6px;
  cursor: pointer;
  display: block;
}

.msg-file {
  color: #409eff;
  text-decoration: none;
  font-size: 13px;
}

.msg-row.mine .msg-file {
  color: #fff;
}

.chat-input {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px;
  border-top: 1px solid #f0f0f0;
  flex-wrap: wrap;
}

.chat-input .el-input {
  flex: 1;
  min-width: 160px;
}

.pending-files {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
  width: 100%;
  order: -1;
}

.opt-sub {
  float: right;
  color: #909399;
  font-size: 12px;
}

.peer-empty {
  margin-top: 6px;
  font-size: 12px;
  color: #e6a23c;
  line-height: 1.5;
}
</style>
