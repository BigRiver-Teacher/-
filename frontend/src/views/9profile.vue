<template>
  <div class="profile-page">
    <!-- ===== 页面标题 ===== -->
    <div class="page-header">
      <h2 class="page-title">
        <el-icon><Avatar /></el-icon>
        个人主页
      </h2>
      <div class="header-actions">
        <el-button v-if="userInfo.role==='admin'" type="primary" @click="handlePublish">发布通知</el-button>
        <el-button v-if="userInfo.role==='admin'" plain @click="showHistory=true">发布记录</el-button>
        <el-button type="primary" plain @click="handleNotification">
          <el-icon><Bell /></el-icon>
          通知中心
          <el-badge v-if="notificationStore.unreadCount > 0" :value="notificationStore.unreadCount" class="badge" />
        </el-button>
        <el-button type="primary" plain @click="handleTodo">
          <el-icon><List /></el-icon>
          待办事项
          <el-badge v-if="todoCount > 0" :value="todoCount" class="badge" />
        </el-button>
        <el-button type="primary" plain @click="refreshData">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
      </div>
    </div>

    <!-- ===== 用户信息区域 ===== -->
    <div class="user-section">
      <div class="user-card">
        <div class="user-avatar">
          <el-avatar :size="80" :src="userInfo.avatar" />
          <el-button
            type="primary"
            size="small"
            class="avatar-upload-btn"
            @click="handleUploadAvatar"
          >
            <el-icon><Camera /></el-icon>
            更换头像
          </el-button>
        </div>
        <div class="user-info">
          <div class="user-name">{{ userInfo.name }}</div>
          <div class="user-role">{{ statusText(userInfo.role, 'role') }}</div>
          <div class="user-contact">
            <span
              ><el-icon><Message /></el-icon> {{ userInfo.email }}</span
            >
            <span
              ><el-icon><Phone /></el-icon> {{ userInfo.phone }}</span
            >
          </div>
        </div>
        <div class="user-actions">
          <el-button type="primary" @click="handleEditProfile">
            <el-icon><Edit /></el-icon>
            编辑资料
          </el-button>
        </div>
      </div>

      <!-- ===== 统计卡片（使用 StatsCard 公共组件，颜色由父级控制） ===== -->
      <div class="stats-grid">
        <StatsCard
          icon-component="Notification"
          :value="userInfo.role==='admin' ? stats.noticeCount : notificationStore.unreadCount"
          :label="userInfo.role==='admin' ? '发布通知' : '未读通知'"
          icon-bg-color="#e6f7ff"
          icon-color="#409eff"
          card-bg-color="#f8f9fa"
        />
        <StatsCard
          icon-component="Monitor"
          :value="stats.deviceCount"
          label="管理设备"
          icon-bg-color="#f0f9eb"
          icon-color="#67c23a"
          card-bg-color="#f8f9fa"
        />
        <StatsCard
          icon-component="User"
          :value="stats.elderCount"
          label="老人数量"
          icon-bg-color="#fdf6ec"
          icon-color="#e6a23c"
          card-bg-color="#f8f9fa"
        />
        <StatsCard
          icon-component="Warning"
          :value="stats.warningCount"
          label="待处理预警"
          icon-bg-color="#fef0f0"
          icon-color="#f56c6c"
          card-bg-color="#f8f9fa"
        />
      </div>
    </div>

    <!-- ===== 下部分：最近活动 + 系统概览 + 快速操作 ===== -->
    <div class="bottom-section">
      <!-- 左：最近活动 -->
      <div class="activity-section">
        <div class="section-header">
          <span class="section-title"
            ><el-icon><Clock /></el-icon>最近活动</span
          >
        </div>
        <div class="activity-list">
          <div v-for="(item, index) in recentActivities" :key="index" class="activity-item">
            <div class="activity-icon" :class="item.type">
              <el-icon v-if="item.type === 'notice'"><Notification /></el-icon>
              <el-icon v-else-if="item.type === 'device'"><Monitor /></el-icon>
              <el-icon v-else-if="item.type === 'warning'"><Warning /></el-icon>
              <el-icon v-else><Document /></el-icon>
            </div>
            <div class="activity-content">
              <div class="activity-text">{{ item.content }}</div>
              <div class="activity-time">{{ item.time }}</div>
            </div>
          </div>
        </div>
      </div>

      <!-- 右：系统概览 + 快速操作 -->
      <div class="right-section">
        <!-- 系统概览 -->
        <div class="overview-section">
          <div class="section-header">
            <span class="section-title"
              ><el-icon><DataAnalysis /></el-icon>系统概览</span
            >
          </div>
          <div class="overview-grid">
            <div class="overview-item">
              <div class="overview-number">{{ overview.registeredUsers }}</div>
              <div class="overview-label">注册用户</div>
            </div>
            <div class="overview-item">
              <div class="overview-number">{{ overview.onlineDevices }}</div>
              <div class="overview-label">在线设备</div>
            </div>
            <div class="overview-item">
              <div class="overview-number">{{ overview.pendingWarnings }}</div>
              <div class="overview-label">待处理预警</div>
            </div>
            <div class="overview-item">
              <div class="overview-number">{{ overview.generatedReports }}</div>
              <div class="overview-label">生成报告</div>
            </div>
          </div>
        </div>

        <!-- 快速操作 -->
        <div class="quick-actions">
          <div class="section-header">
            <span class="section-title"
              ><el-icon><Operation /></el-icon>快速操作</span
            >
          </div>
          <div class="quick-grid">
            <div class="quick-item" @click="goToDevice">
              <el-icon><Connection /></el-icon>
              <span>传感设备管理</span>
            </div>
            <div class="quick-item" @click="goToExpert">
              <el-icon><Headset /></el-icon>
              <span>专家康养咨询</span>
            </div>
            <div class="quick-item" @click="goToCaregiver">
              <el-icon><UserFilled /></el-icon>
              <span>陪护人员管理</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- ===== 编辑资料弹框 ===== -->
    <el-dialog
      v-model="editDialogVisible"
      title="编辑资料"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-form ref="editFormRef" :model="editFormData" label-width="100px">
        <el-form-item label="头像">
          <div class="edit-avatar">
            <el-avatar :size="60" :src="editFormData.avatar" />
            <el-button size="small" @click="handleUploadAvatar">更换头像</el-button>
          </div>
        </el-form-item>
        <el-form-item label="姓名" prop="name">
          <el-input v-model="editFormData.name" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="角色">
          <el-input :model-value="statusText(userInfo.role, 'role')" disabled />
        </el-form-item>
        <el-form-item label="邮箱">
          <el-input v-model.trim="editFormData.email" maxlength="100" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="editFormData.phone" disabled />
          <span class="field-hint">手机号不可更改</span>
        </el-form-item>
        <el-form-item label="修改密码">
          <el-button type="warning" @click="handleChangePassword">
            <el-icon><Lock /></el-icon>
            修改密码
          </el-button>
        </el-form-item>
        <el-divider />
        <el-form-item label="账号操作">
          <div style="display: flex; gap: 12px">
            <el-button type="danger" @click="handleLogout">
              <el-icon><SwitchButton /></el-icon>
              退出登录
            </el-button>
            <el-button type="info" @click="handleSwitchAccount">
              <el-icon><RefreshRight /></el-icon>
              切换账号
            </el-button>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitEditProfile">保存</el-button>
      </template>
    </el-dialog>

    <!-- ===== 修改密码弹框 ===== -->
    <el-dialog
      v-model="passwordDialogVisible"
      title="修改密码"
      width="420px"
      :close-on-click-modal="false"
    >
      <el-form
        ref="passwordFormRef"
        :model="passwordForm"
        :rules="passwordRules"
        label-width="100px"
      >
        <el-form-item label="当前密码" prop="oldPassword">
          <el-input
            v-model="passwordForm.oldPassword"
            type="password"
            placeholder="请输入当前密码"
            show-password
          />
        </el-form-item>
        <el-form-item label="新密码" prop="newPassword">
          <el-input
            v-model="passwordForm.newPassword"
            type="password"
            placeholder="请输入新密码"
            show-password
          />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input
            v-model="passwordForm.confirmPassword"
            type="password"
            placeholder="请再次输入新密码"
            show-password
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="passwordDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="submitPassword">确认修改</el-button>
      </template>
    </el-dialog>

    <!-- ===== 通知中心弹窗（使用 NotificationCenter 公共组件） ===== -->
    <NotificationCenter v-model="notificationDialogVisible" />

    <!-- ===== 待办事项弹框 ===== -->
    <el-dialog v-model="todoDialogVisible" title="待办事项" width="500px">
      <el-empty v-if="!todoCount" description="暂无待处理告警或异常设备" />
      <div v-for="item in todoList" :key="item.path" class="todo-item">
        <span>{{ item.content }}</span>
        <el-button type="primary" link @click="router.push(item.path)">去处理</el-button>
      </div>
      <template #footer>
        <el-button @click="todoDialogVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="showHistory" title="最近 50 次发布记录" width="min(94vw,820px)">
      <el-table :data="publications">
        <el-table-column prop="title" label="通知标题"/>
        <el-table-column label="接收范围"><template #default="{row}">{{targetLabels[row.target]}}</template></el-table-column>
        <el-table-column prop="publisher_id" label="发布人编号"/>
        <el-table-column prop="published_at" label="发布时间" width="170"/>
        <el-table-column label="投递结果"><template #default="{row}">{{row.result==='SENT'?'已投递 '+row.recipients+' 人':'无接收人'}}</template></el-table-column>
      </el-table>
    </el-dialog>
    <!-- ===== 发布通知弹框 ===== -->
    <el-dialog
      v-model="publishDialogVisible"
      title="发布通知"
      width="520px"
      :close-on-click-modal="false"
    >
      <el-form ref="publishFormRef" :model="publishForm" :rules="publishRules" label-width="100px">
        <el-form-item label="通知标题" prop="title">
          <el-input v-model="publishForm.title" placeholder="请输入通知标题" />
        </el-form-item>
        <el-form-item label="通知类型" prop="type">
          <el-select v-model="publishForm.type" placeholder="请选择通知类型" style="width: 100%">
            <el-option label="系统通知" value="system" />
            <el-option label="预警通知" value="warning" />
            <el-option label="公告通知" value="notice" />
          </el-select>
        </el-form-item>
        <el-form-item label="通知对象" prop="target">
          <el-select v-model="publishForm.target" placeholder="请选择通知对象" style="width: 100%">
            <el-option v-for="(label,value) in targetLabels" :key="value" :value="value" :label="label"/>
          </el-select>
        </el-form-item>
        <el-form-item label="通知内容" prop="content">
          <el-input
            v-model="publishForm.content"
            type="textarea"
            :rows="4"
            placeholder="请输入通知内容"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="publishDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="publishing" @click="submitPublish">发布通知</el-button>
      </template>
    </el-dialog>

    <!-- ===== 隐藏的文件上传input ===== -->
    <input
      ref="avatarInput"
      type="file"
      accept="image/*"
      style="display: none"
      @change="handleFileChange"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, onActivated } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import {
  Avatar,
  Refresh,
  Bell,
  List,
  Edit,
  Camera,
  Message,
  Phone,
  Notification,
  Monitor,
  User,
  Warning,
  Clock,
  DataAnalysis,
  Operation,
  Connection,
  Headset,
  UserFilled,
  Lock,
  SwitchButton,
  RefreshRight,
  Document,
  Check,
  Close,
  Plus,
} from '@element-plus/icons-vue'
import StatsCard from '@/components/StatsCard.vue'
import NotificationCenter from '@/components/NotificationCenter.vue'
import { useNotificationStore } from '@/stores/notificationStore'
import { useUserStore } from '@/stores/user'
import { getSystemOverview } from '@/api/stats'
import request from '@/utils/request'
import { publishNotification } from '@/api/notification'
import { updateProfile,changePassword } from '@/api/user'
import { statusText } from '@/utils/statusText'

const router = useRouter()
const notificationStore = useNotificationStore()
const userStore = useUserStore()
// ===== 用户信息（从 store 获取） =====
const userInfo = computed(() => ({
  name: userStore.userInfo?.realName || userStore.userInfo?.username || '管理员',
  role: userStore.userInfo?.role || '系统管理员',
  email:userStore.userInfo?.email || '',
  phone:userStore.userInfo?.phone || userStore.userInfo?.username || '',
  avatar:userStore.avatarUrl,
}))

// ===== 统计数据（从 store 获取） =====
const stats = reactive({
  noticeCount: '--' as number | string,
  deviceCount: '--' as number | string,
  elderCount: '--' as number | string,
  warningCount: '--' as number | string,
})

// ===== 系统概览 =====
const overview = reactive({
  registeredUsers: '--' as number | string,
  onlineDevices: '--' as number | string,
  pendingWarnings: '--' as number | string,
  offlineOrFault: 0,
  generatedReports: '--' as number | string,
})

// ===== 最近活动（从通知列表生成） =====
const recentActivities = computed(() => {
  return notificationStore.notifications.slice(0, 8).map((n) => ({
    type: n.type === 'warning' ? 'warning' : n.type === 'system' ? 'notice' : 'report',
    content: n.title,
    time: n.time,
  }))
})

const isNoticeOpen = ref(false)
const notificationDialogVisible = ref(false)

function handleNotification() {
  notificationDialogVisible.value = true
}

// ===== 待办事项 =====
const todoDialogVisible = ref(false)
const todoList = computed(() => [
  { count: Number(overview.pendingWarnings), content: '待处理告警 '+overview.pendingWarnings+' 条', path: '/home/alert/list' },
  { count: overview.offlineOrFault, content: '离线或故障设备 '+overview.offlineOrFault+' 台', path: '/home/device' },
].filter(item => item.count > 0))
const todoCount = computed(() => todoList.value.reduce((n,item)=>n+item.count,0))

function handleTodo() {
  todoDialogVisible.value = true
}

// ===== 发布通知 =====
const publishDialogVisible = ref(false)
const publishForm = reactive({
  title: '',
  type: '',
  target: '',
  content: '',
})

const publishRules = {
  title: [{ required: true, message: '请输入通知标题', trigger: 'blur' }],
  type: [{ required: true, message: '请选择通知类型', trigger: 'change' }],
  target: [{ required: true, message: '请选择通知对象', trigger: 'change' }],
  content: [{ required: true, message: '请输入通知内容', trigger: 'blur' }],
}

const publishFormRef = ref<any>(null)

function handlePublish() {
  publishDialogVisible.value = true
}

const targetLabels={all:'全部用户',admin:'管理员',staff:'工作人员',caregiver:'陪护人员',supervisor:'陪护主管',expert:'专家',elder:'老人及家属',family:'已关联家属'}
const publications=ref([]), showHistory=ref(false),publishing=ref(false)
async function loadHistory(){
  if(userInfo.value.role!=='admin') return
  const {data}=await request.get('/notification/publications')
  stats.noticeCount=data.data.total
  publications.value=data.data.list
}
async function submitPublish() {
  if(publishing.value || !await publishFormRef.value?.validate().catch(()=>false))return
  publishing.value=true
  try{
    const {data}=await publishNotification(publishForm)
    ElMessage.success('已投递到 '+data.data+' 位用户的站内信')
    publishDialogVisible.value=false
    Object.assign(publishForm,{title:'',type:'',target:'',content:''})
    window.dispatchEvent(new Event('care-changed'))
  }catch{/* 后端返回失败原因 */}finally{publishing.value=false;await loadHistory()}
}

// ===== 编辑资料 =====
const editDialogVisible = ref(false)
const editFormData = reactive({
  name: '',
  role: '',
  email: '',
  phone: '',
  avatar: '',
})

const editFormRef = ref<any>(null)

function handleEditProfile() {
  Object.assign(editFormData, {
    name: userInfo.value.name,
    role: userInfo.value.role,
    email: userInfo.value.email,
    phone: userInfo.value.phone,
    avatar: userInfo.value.avatar,
  })
  editDialogVisible.value = true
}

async function submitEditProfile() {
  if (!editFormData.name) {
    ElMessage.warning('请输入姓名')
    return
  }
  await updateProfile({realName:editFormData.name,email:editFormData.email})
  await userStore.fetchUserInfo()
  ElMessage.success('资料更新成功')
  editDialogVisible.value = false
}

// ===== 更换头像 =====
const avatarInput = ref<HTMLInputElement | null>(null)

function handleUploadAvatar() {
  avatarInput.value?.click()
}

async function handleFileChange(event: Event) {
  const input=event.target as HTMLInputElement
  const file=input.files?.[0]
  input.value=''
  if(!file)return
  if(!['image/png','image/jpeg'].includes(file.type)||file.size>2097152)return ElMessage.warning('请选择2MB以内的JPEG或PNG图片')
  const body=new FormData()
  body.append('file',file)
  await request.post('/user/avatar',body)
  await userStore.fetchUserInfo()
  editFormData.avatar=userStore.avatarUrl
  ElMessage.success('头像更换成功')
}

// ===== 修改密码 =====
const passwordDialogVisible = ref(false)
const passwordForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: '',
})

const passwordRules = {
  oldPassword: [{ required: true, message: '请输入当前密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 8, message: '密码长度不能少于8位', trigger: 'blur' },
  ],
  confirmPassword: [
    { required: true, message: '请确认新密码', trigger: 'blur' },
    {
      validator: (_rule: any, value: string, callback: (err?: Error) => void) => {
        if (value !== passwordForm.newPassword) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur',
    },
  ],
}

const passwordFormRef = ref<any>(null)

function handleChangePassword() {
  Object.assign(passwordForm, { oldPassword: '', newPassword: '', confirmPassword: '' })
  passwordFormRef.value?.resetFields()
  passwordDialogVisible.value = true
}

async function submitPassword(){
  if(!await passwordFormRef.value?.validate().catch(()=>false))return
  await changePassword(passwordForm)
  passwordDialogVisible.value=false
  ElMessage.success('密码已修改，请重新登录')
  userStore.clearToken()
  await router.replace('/login')
}

// ===== 退出登录 =====
function handleLogout() {
  ElMessageBox.confirm('确定要退出登录吗？', '退出确认', {
    confirmButtonText: '确定退出',
    cancelButtonText: '取消',
    type: 'warning',
  })
    .then(() => {
      userStore.clearToken()
      ElMessage.success('已退出登录')
      setTimeout(() => {
        router.push('/login')
      }, 500)
    })
    .catch(() => {})
}

// ===== 切换账号 =====
function handleSwitchAccount() {
  handleLogout()
}

// ===== 快速操作跳转 =====
function goToDevice() {
  router.push('/home/device')
}

function goToExpert() {
  router.push('/home/expert')
}

function goToCaregiver() {
  router.push('/home/caregiver')
}

// ===== 刷新数据（从后端获取真实数据） =====
async function refreshData() {
  try {
    const [response] = await Promise.all([
      getSystemOverview(),
      userStore.fetchUserInfo(),
      notificationStore.fetchNotifications({ pageNum: 1, pageSize: 10 }),
      notificationStore.fetchUnreadCount(),
      loadHistory(),
    ])
    const data=response.data.data
    Object.assign(overview,data)
    stats.deviceCount=data.totalDevices
    stats.elderCount=data.totalElders
    stats.warningCount=data.pendingWarnings
  } catch {
    ElMessage.error('刷新数据失败')
  }
}

onMounted(async () => {
  await refreshData()
  checkExpandNotice()
})

// keep-alive 场景下 onMounted 不会重复触发，需要通过 onActivated 检测铃铛跳转
onActivated(() => {
  checkExpandNotice()
})

/** 检测铃铛图标跳转带来的 expandNotice 标记 */
function checkExpandNotice() {
  if (window.history.state?.expandNotice) {
    isNoticeOpen.value = true
    notificationDialogVisible.value = true
    history.replaceState({ ...window.history.state, expandNotice: false }, '')
  }
}
</script>

<style scoped>
.profile-page {
  padding: 20px;
  background-color: #f0f2f5;
  min-height: 100%;
}

/* ===== 页面标题 ===== */
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.page-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 22px;
  font-weight: 700;
  color: #1a1a1a;
  margin: 0;
}

.page-title .el-icon {
  font-size: 26px;
  color: #409eff;
}

.header-actions {
  display: flex;
  gap: 10px;
  align-items: center;
}

.badge {
  margin-left: 4px;
}

:deep(.el-badge__content) {
  border: none;
}

/* ===== 用户信息区域 ===== */
.user-section {
  background: #fff;
  border-radius: 12px;
  padding: 24px;
  margin-bottom: 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.user-card {
  display: flex;
  align-items: center;
  gap: 24px;
  padding-bottom: 20px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 20px;
}

.user-avatar {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.avatar-upload-btn {
  font-size: 12px;
  padding: 4px 12px;
}

.user-info {
  flex: 1;
}

.user-name {
  font-size: 24px;
  font-weight: 700;
  color: #1a1a1a;
}

.user-role {
  font-size: 14px;
  color: #999;
  margin: 4px 0 8px 0;
}

.user-contact {
  display: flex;
  gap: 24px;
  font-size: 14px;
  color: #666;
}

.user-contact span {
  display: flex;
  align-items: center;
  gap: 6px;
}

.user-actions {
  display: flex;
  gap: 10px;
}

/* ===== 统计卡片 ===== */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}

.stat-card {
  display: flex;
  align-items: center;
  background: #f8f9fa;
  border-radius: 10px;
  padding: 16px 20px;
  transition: all 0.3s;
  cursor: pointer;
}

.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.08);
}

.stat-icon {
  width: 44px;
  height: 44px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  margin-right: 14px;
  flex-shrink: 0;
}

.stat-icon.blue {
  background: #e6f7ff;
  color: #409eff;
}
.stat-icon.green {
  background: #f0f9eb;
  color: #67c23a;
}
.stat-icon.orange {
  background: #fdf6ec;
  color: #e6a23c;
}
.stat-icon.red {
  background: #fef0f0;
  color: #f56c6c;
}

.stat-info {
  flex: 1;
}

.stat-number {
  font-size: 24px;
  font-weight: 700;
  color: #1a1a1a;
  line-height: 1.2;
}

.stat-label {
  font-size: 13px;
  color: #999;
}

/* ===== 下部分 ===== */
.bottom-section {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px;
}

/* ===== 最近活动 ===== */
.activity-section {
  background: #fff;
  border-radius: 12px;
  padding: 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.section-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 12px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.section-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.activity-list {
  max-height: 400px;
  overflow-y: auto;
}

.activity-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 10px 0;
  border-bottom: 1px solid #f5f5f5;
}

.activity-item:last-child {
  border-bottom: none;
}

.activity-icon {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14px;
  flex-shrink: 0;
  color: #fff;
}

.activity-icon.notice {
  background: #409eff;
}
.activity-icon.device {
  background: #67c23a;
}
.activity-icon.warning {
  background: #f56c6c;
}
.activity-icon.report {
  background: #e6a23c;
}

.activity-content {
  flex: 1;
}

.activity-text {
  font-size: 14px;
  color: #333;
  line-height: 1.4;
}

.activity-time {
  font-size: 12px;
  color: #999;
  margin-top: 2px;
}

/* ===== 右侧区域 ===== */
.right-section {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

/* ===== 系统概览 ===== */
.overview-section {
  background: #fff;
  border-radius: 12px;
  padding: 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.overview-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
}

.overview-item {
  text-align: center;
  padding: 8px 0;
}

.overview-number {
  font-size: 26px;
  font-weight: 700;
  color: #409eff;
}

.overview-label {
  font-size: 13px;
  color: #999;
  margin-top: 2px;
}

/* ===== 快速操作 ===== */
.quick-actions {
  background: #fff;
  border-radius: 12px;
  padding: 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.quick-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
}

.quick-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 16px 12px;
  background: #f8f9fa;
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.3s;
  border: 2px solid transparent;
}

.quick-item:hover {
  border-color: #409eff;
  background: #e6f7ff;
  transform: translateY(-2px);
}

.quick-item .el-icon {
  font-size: 28px;
  color: #409eff;
}

.quick-item span {
  font-size: 13px;
  color: #666;
  text-align: center;
}

/* ===== 编辑资料弹框 ===== */
.edit-avatar {
  display: flex;
  align-items: center;
  gap: 16px;
}

.field-hint {
  font-size: 12px;
  color: #999;
  display: block;
  margin-top: 2px;
}

/* ===== 通知中心 ===== */
.notification-list {
  max-height: 400px;
  overflow-y: auto;
}

.notification-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 0;
  border-bottom: 1px solid #f5f5f5;
  cursor: pointer;
  transition: background 0.2s;
}

.notification-item:hover {
  background: #f8f9fa;
  margin: 0 -16px;
  padding: 12px 16px;
}

.notification-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
  background: #dcdfe6;
}

.notification-dot.unread {
  background: #409eff;
}

.notification-content {
  flex: 1;
}

.notification-title {
  font-size: 14px;
  color: #333;
}

.notification-time {
  font-size: 12px;
  color: #999;
}

/* ===== 通知详情 ===== */
.notification-detail {
  padding: 8px 0;
}

.detail-title {
  font-size: 18px;
  font-weight: 600;
  color: #1a1a1a;
}

.detail-time {
  font-size: 13px;
  color: #999;
  margin: 8px 0 16px 0;
}

.detail-content {
  font-size: 14px;
  color: #666;
  line-height: 1.8;
  padding: 16px;
  background: #f8f9fa;
  border-radius: 8px;
}

.detail-type {
  margin-top: 16px;
  font-size: 13px;
  color: #999;
}

/* ===== 待办事项 ===== */
.todo-list {
  max-height: 400px;
  overflow-y: auto;
}

.todo-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 0;
  border-bottom: 1px solid #f5f5f5;
}

.todo-item:last-child {
  border-bottom: none;
}

.todo-done {
  text-decoration: line-through;
  color: #999;
}

/* ===== 响应式 ===== */
@media (max-width: 1200px) {
  .bottom-section {
    grid-template-columns: 1fr;
  }

  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .overview-grid {
    grid-template-columns: repeat(2, 1fr);
  }

  .quick-grid {
    grid-template-columns: repeat(3, 1fr);
  }
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }

  .user-card {
    flex-direction: column;
    text-align: center;
  }

  .user-contact {
    flex-direction: column;
    gap: 8px;
    align-items: center;
  }

  .stats-grid {
    grid-template-columns: 1fr 1fr;
  }

  .overview-grid {
    grid-template-columns: 1fr 1fr;
  }

  .quick-grid {
    grid-template-columns: 1fr 1fr;
  }

  .profile-page {
    padding: 12px;
  }
}

@media (max-width: 480px) {
  .stats-grid {
    grid-template-columns: 1fr;
  }

  .overview-grid {
    grid-template-columns: 1fr;
  }

  .quick-grid {
    grid-template-columns: 1fr;
  }

  .header-actions {
    flex-wrap: wrap;
  }

  .page-title {
    font-size: 18px;
  }

  .user-name {
    font-size: 20px;
  }
}
</style>
