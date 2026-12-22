<template>
  <div class="preference-page">
    <!-- ===== 页面标题 ===== -->
    <div class="page-header">
      <h2 class="page-title">
        <el-icon><Setting /></el-icon>
        通知偏好设置
      </h2>
      <div class="header-actions">
        <el-button type="primary" @click="handleTestPush">
          <el-icon><Message /></el-icon>
          测试推送
        </el-button>
        <el-button type="danger" plain @click="handleResetDefault">
          <el-icon><Refresh /></el-icon>
          恢复默认
        </el-button>
        <el-button type="primary" plain @click="saveAllSettings">
          <el-icon><Check /></el-icon>
          保存设置
        </el-button>
      </div>
    </div>

    <!-- ===== 1. 推送渠道设置 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><Iphone /></el-icon>推送渠道</span
        >
        <span class="section-desc">管理端共享设置 · APP 写入站内信。外部渠道需部署适配器、凭据及审核模板，否则仅模拟。</span>
      </div>
      <div class="channel-grid">
        <div
          v-for="channel in channelSettings"
          :key="channel.key"
          class="channel-item"
          :class="{ active: channel.enabled }"
        >
          <div class="channel-icon" :style="{ background: channel.color }">
            <el-icon><component :is="channel.icon" /></el-icon>
          </div>
          <div class="channel-info">
            <div class="channel-name">{{ channel.name }}</div>
            <div class="channel-desc">{{ channel.desc }}</div>
          </div>
          <el-switch v-if="supportedChannel(channel.key)" v-model="channel.enabled" size="large" />
          <span v-else>未接入</span>
        </div>
      </div>
    </div>

    <!-- ===== 2. 告警级别过滤 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><Filter /></el-icon>告警级别过滤</span
        >
        <span class="section-desc">按告警级别配置推送渠道</span>
      </div>
      <div class="level-grid">
        <div v-for="level in levelSettings" :key="level.key" class="level-item">
          <div class="level-header">
            <el-tag :type="level.tagType" size="large" effect="dark">
              {{ level.label }}
            </el-tag>
            <span class="level-desc">{{ level.desc }}</span>
          </div>
          <div class="level-channels">
            <el-checkbox-group v-model="level.channels">
              <el-checkbox
                v-for="ch in availableChannels"
                :key="ch.key"
                :label="ch.key"
                :disabled="level.key === 'normal' && ch.key !== 'app'"
              >
                <el-icon><component :is="ch.icon" /></el-icon>
                {{ ch.name }}
              </el-checkbox>
            </el-checkbox-group>
            <span v-if="level.key === 'normal'" class="level-hint"> ⚠️ 普通告警仅支持APP推送 </span>
          </div>
        </div>
      </div>
    </div>

    <!-- ===== 3. 推送场景配置 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><List /></el-icon>推送场景配置</span
        >
        <span class="section-desc">仅投递场景、等级和全局同时选中的渠道。普通消息仅支持 APP，紧急告警跳过延迟和静默。</span>
      </div>
      <div class="scene-table-wrapper">
        <el-table :data="sceneSettings" border style="width: 100%">
          <el-table-column prop="scene" label="推送场景" width="120" align="center">
            <template #default="{ row }">
              <el-tag :type="getSceneTagType(row.scene)" size="small">
                {{ row.scene }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="推送开关" width="90" align="center">
            <template #default="{ row }">
              <el-switch v-if="activeScene(row.scene)" v-model="row.enabled" size="small" />
              <span v-else>未接入</span>
            </template>
          </el-table-column>
          <el-table-column label="推送渠道" min-width="280">
            <template #default="{ row }">
              <el-checkbox-group v-model="row.channels" :disabled="!row.enabled || !activeScene(row.scene)">
                <el-checkbox v-for="ch in availableChannels" :key="ch.key" :label="ch.key"
                  :disabled="['聊天消息','排班审批'].includes(row.scene) && ch.key !== 'app'">
                  <el-icon><component :is="ch.icon" /></el-icon>
                  {{ ch.name }}
                </el-checkbox>
              </el-checkbox-group>
              <span v-if="!row.enabled" style="color: #ccc; font-size: 13px"> 已关闭推送 </span>
            </template>
          </el-table-column>
          <el-table-column label="延迟时间" width="140" align="center">
            <template #default="{ row }">
              <el-input-number
                v-model="row.delayMinutes"
                :min="0"
                :max="120"
                :disabled="!row.enabled || !activeScene(row.scene)"
                size="small"
                controls-position="right"
                style="width: 100px"
              />
              <span style="color: #999; font-size: 13px; margin-left: 4px">分钟</span>
            </template>
          </el-table-column>
          <el-table-column label="静音时段" width="100" align="center">
            <template #default="{ row }">
              <el-switch v-model="row.silentMode" :disabled="!row.enabled || !activeScene(row.scene)" />
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- ===== 4. 静音时段 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><Timer /></el-icon>静音时段</span
        >
        <span class="section-desc">启用静默的非紧急场景在延迟后检查时段，命中则顺延到结束时间。</span>
      </div>
      <div class="silent-section">
        <div v-for="(item, index) in silentPeriods" :key="index" class="silent-item">
          <div class="silent-time">
            <el-time-picker
              v-model="item.start"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="开始"
              size="small"
              style="width: 110px"
            />
            <span style="color: #999">至</span>
            <el-time-picker
              v-model="item.end"
              format="HH:mm"
              value-format="HH:mm"
              placeholder="结束"
              size="small"
              style="width: 110px"
            />
          </div>
          <div class="silent-label">
            <el-input
              v-model="item.label"
              placeholder="时段名称"
              size="small"
              style="width: 140px"
            />
          </div>
          <div class="silent-desc">
            <el-tag size="small" type="info"> {{ item.start }} - {{ item.end }} 静默 </el-tag>
          </div>
          <el-button type="danger" size="small" link @click="removeSilentPeriod(index)">
            <el-icon><Delete /></el-icon>
            删除
          </el-button>
        </div>
        <el-button type="primary" plain size="small" @click="addSilentPeriod">
          <el-icon><Plus /></el-icon>
          添加时段
        </el-button>
      </div>
    </div>

    <!-- ===== 5. 推送模板管理 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><Document /></el-icon>推送模板管理</span
        >
        <span class="section-desc">缺失变量显示“未提供”。外部渠道使用同一模板，请勿填写敏感信息。</span>
      </div>
      <div class="template-table-wrapper">
        <el-table :data="templateSettings" border style="width: 100%">
          <el-table-column prop="scene" label="场景" width="120" align="center">
            <template #default="{ row }">
              <el-tag :type="getSceneTagType(row.scene)" size="small">
                {{ row.scene }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="template" label="模板内容" min-width="300">
            <template #default="{ row }">
              <div class="template-preview">{{ row.template }}</div>
            </template>
          </el-table-column>
          <el-table-column label="变量" width="160" align="center">
            <template #default="{ row }">
              <span v-if="!activeScene(row.scene)">未接入</span>
              <el-popover v-else placement="top" title="支持的变量" :width="280" trigger="hover">
                <div class="variable-list">
                  <div v-for="v in variablesFor(row.scene)" :key="v.key" class="variable-item">
                    <code class="var-code">{{ v.key }}</code>
                    <span class="var-desc">{{ v.desc }}</span>
                  </div>
                </div>
                <template #reference>
                  <el-button size="small" type="info" plain>
                    <el-icon><InfoFilled /></el-icon>
                    查看变量
                  </el-button>
                </template>
              </el-popover>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160" align="center">
            <template #default="{ row }">
              <el-button size="small" type="warning" link :disabled="!activeScene(row.scene)" @click="editTemplate(row)">
                <el-icon><Edit /></el-icon>
                编辑
              </el-button>
              <el-button size="small" type="info" link :disabled="!activeScene(row.scene)" @click="resetTemplate(row)">
                <el-icon><Refresh /></el-icon>
                恢复默认
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- ===== 6. 接收人管理 ===== -->
    <div class="setting-section">
      <div class="section-header">
        <span class="section-title"
          ><el-icon><User /></el-icon>接收人管理</span
        >
        <span class="section-desc">仅作通讯录。业务收件人按账号绑定和授权确定，不通过姓名匹配。</span>
      </div>
      <div class="receiver-section">
        <div class="receiver-actions">
          <el-button type="primary" plain size="small" @click="addReceiver">新增联系人</el-button>
          <el-button size="small" @click="importInput?.click()">批量导入 JSON</el-button>
          <input type="file" ref="importInput" hidden accept=".json" @change="importReceivers"/>
          <el-button size="small" :disabled="!receiverList.length" @click="exportReceivers">导出联系人 JSON</el-button>
        </div>
        <el-table :data="receiverList" border style="width: 100%">
          <el-table-column prop="elderName" label="老人姓名" width="120" align="center" />
          <el-table-column label="社区主管" width="200" align="center">
            <template #default="{ row }">
              <div class="contact-cell">
                <span class="contact-name">{{ row.supervisorName || '未设置' }}</span>
                <span v-if="row.supervisorPhone" class="contact-phone">
                  {{ row.supervisorPhone }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="家属联系人" width="200" align="center">
            <template #default="{ row }">
              <div class="contact-cell">
                <span class="contact-name">{{ row.familyName || '未设置' }}</span>
                <span v-if="row.familyPhone" class="contact-phone">
                  {{ row.familyPhone }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="备用联系人" width="200" align="center">
            <template #default="{ row }">
              <div class="contact-cell">
                <span class="contact-name">{{ row.backupName || '未设置' }}</span>
                <span v-if="row.backupPhone" class="contact-phone">
                  {{ row.backupPhone }}
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160" align="center">
            <template #default="{ row }">
              <el-button link type="danger" @click="receiverList.splice(receiverList.indexOf(row),1)">移除</el-button>
              <el-button size="small" type="warning" link @click="editReceiver(row)">
                <el-icon><Edit /></el-icon>
                编辑
              </el-button>
              <el-button size="small" type="primary" link @click="testReceiver(row)">
                <el-icon><Message /></el-icon>
                测试
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- ===== 测试推送弹框 ===== -->
    <el-dialog
      v-model="testDialogVisible"
      title="测试推送"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-form label-width="100px">
        <el-alert title="仅测试当前登录账号，忽略场景和静默。已配置的外部网关可能实际发送至本人，未配置时仅模拟。" :closable="false"/>
        <el-form-item v-if="testForm.elder" label="联系人所属老人">{{testForm.elder}}</el-form-item>
        <el-form-item label="推送渠道">
          <el-select v-model="testForm.channel" placeholder="请选择渠道" style="width: 100%">
            <el-option
              v-for="item in availableChannels"
              :key="item.key"
              :label="item.name"
              :value="item.key"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="测试内容">
          <el-input
            v-model="testForm.content"
            type="textarea"
            :rows="4"
            placeholder="请输入测试内容..."
          />
        </el-form-item>
      </el-form>
      <div v-if="testResult" class="test-result" :class="testResult.simulated ? 'simulated' : testResult.success ? 'success' : 'failed'">
        <el-icon v-if="testResult.simulated"><InfoFilled /></el-icon>
        <el-icon v-else-if="testResult.success"><CircleCheck /></el-icon>
        <el-icon v-else><CircleClose /></el-icon>
        <span>{{ testResult.message }}</span>
        <span v-if="testResult.duration" class="test-duration"
          >耗时：{{ testResult.duration }}</span
        >
      </div>
      <template #footer>
        <el-button @click="testDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="sending" @click="sendTestPush">发送测试</el-button>
      </template>
    </el-dialog>

    <!-- ===== 编辑模板弹框 ===== -->
    <el-dialog
      v-model="templateDialogVisible"
      title="编辑推送模板"
      width="560px"
      :close-on-click-modal="false"
    >
      <el-form label-width="100px">
        <el-form-item label="场景">
          <el-tag :type="getSceneTagType(templateForm.scene)" size="small">
            {{ templateForm.scene }}
          </el-tag>
        </el-form-item>
        <el-form-item label="模板内容" required>
          <el-input
            v-model="templateForm.template"
            maxlength="1000" show-word-limit
            type="textarea"
            :rows="5"
            placeholder="请输入模板内容，支持变量替换..."
          />
        </el-form-item>
        <el-form-item label="变量说明">
          <div class="variable-hint">
            <span v-for="v in variablesFor(templateForm.scene)" :key="v.key" class="hint-tag">
              <code>{{ v.key }}</code> - {{ v.desc }}
            </span>
          </div>
        </el-form-item>
        <el-form-item label="预览效果">
          <div class="preview-box">
            {{ previewTemplate }}
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="templateDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveTemplate">保存模板</el-button>
      </template>
    </el-dialog>

    <!-- ===== 编辑接收人弹框 ===== -->
    <el-dialog
      v-model="receiverDialogVisible"
      title="编辑联系人"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-form label-width="110px">
        <el-form-item label="老人姓名">
          <el-input v-model.trim="receiverForm.elderName" placeholder="老人姓名"/>
        </el-form-item>
        <el-divider />
        <el-form-item label="社区主管姓名">
          <el-input v-model="receiverForm.supervisorName" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="社区主管电话">
          <el-input v-model="receiverForm.supervisorPhone" placeholder="请输入电话" />
        </el-form-item>
        <el-divider />
        <el-form-item label="家属姓名">
          <el-input v-model="receiverForm.familyName" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="家属电话">
          <el-input v-model="receiverForm.familyPhone" placeholder="请输入电话" />
        </el-form-item>
        <el-divider />
        <el-form-item label="备用联系人">
          <el-input v-model="receiverForm.backupName" placeholder="请输入姓名" />
        </el-form-item>
        <el-form-item label="备用电话">
          <el-input v-model="receiverForm.backupPhone" placeholder="请输入电话" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="receiverDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveReceiver">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Setting,
  Iphone,
  ChatDotSquare,
  Message,
  Phone,
  Monitor,
  Filter,
  List,
  Timer,
  Document,
  User,
  Refresh,
  Check,
  Delete,
  Plus,
  Edit,
  Upload,
  Download,
  InfoFilled,
  CircleCheck,
  CircleClose,
  Warning as WarningIcon,
} from '@element-plus/icons-vue'
import { testPush } from '@/api/preference'
import { usePreferenceConfig } from '@/composables/usePreferenceConfig'

// ===== 渠道配置 =====
const supportedChannel = (key:string)=>['app','wechat','sms','phone','email'].includes(key)
const availableChannels = computed(()=>channelSettings.value.filter(c=>c.enabled && supportedChannel(c.key)))

const {
  channelSettings,
  levelSettings,
  sceneSettings,
  silentPeriods,
  templateSettings,
  receiverList,
  loadConfig,
  saveAllSettings: persistSettings,
  resetToDefaults,
  defaultTemplates,
} = usePreferenceConfig()



const activeScene = (name:string)=>Object.hasOwn(defaultTemplates,name)
const variables = [
  { key: '{老人姓名}', desc: '老人姓名' },
  { key: '{时间}', desc: '告警发生时间' },
  { key: '{位置}', desc: '告警发生位置' },
  { key: '{告警类型}', desc: '告警类型名称' },
  { key: '{告警描述}', desc: '告警详细描述' },
  { key: '{建议措施}', desc: '系统推荐处理措施' },
  { key: '{内容}', desc: '业务通知内容' },
]

const variablesFor = (scene: string) => defaultTemplates[scene] === '{内容}' ? variables.slice(-1) : variables
const elderOptions = computed(() => {
  return receiverList.value.map((item) => ({
    label: item.elderName,
    value: item.elderName,
  }))
})

// ===== 测试推送 =====
const testDialogVisible = ref(false)
const testForm = reactive({
  elder: '',
  channel: 'app',
  content: '【朝夕护行】这是一条测试推送通知，用于验证通知配置是否正常。',
})
const testResult = ref(null)

// ===== 模板编辑 =====
const templateDialogVisible = ref(false)
const templateForm = reactive({
  scene: '',
  template: '',
  index: -1,
})

// ===== 接收人编辑 =====
const receiverDialogVisible = ref(false)
const receiverForm = reactive({
  elderName: '',
  supervisorName: '',
  supervisorPhone: '',
  familyName: '',
  familyPhone: '',
  backupName: '',
  backupPhone: '',
  index: -1,
})

// ===== 工具函数 =====
function getSceneTagType(scene) {
  const map = {
    跌倒检测: 'danger',
    SOS紧急呼叫: 'danger',
    心率异常: 'warning',
    血压异常: 'warning',
    设备离线: 'info',
    活动量异常: 'info',
    睡眠质量差: 'info',
    定期健康报告: 'success',
  }
  return map[scene] || 'info'
}

// ===== 静音时段操作 =====
function addSilentPeriod() {
  silentPeriods.value.push({ start: '08:00', end: '18:00', label: '新时段' })
}

function removeSilentPeriod(index) {
  silentPeriods.value.splice(index, 1)
}

// ===== 模板操作 =====
function editTemplate(row) {
  const index = templateSettings.value.findIndex((item) => item.scene === row.scene)
  templateForm.scene = row.scene
  templateForm.template = row.template
  templateForm.index = index
  templateDialogVisible.value = true
}

function resetTemplate(row) {
  ElMessageBox.confirm(`确定要恢复 "${row.scene}" 的默认模板吗？`, '恢复默认确认', {
    confirmButtonText: '确定恢复',
    cancelButtonText: '取消',
    type: 'info',
  })
    .then(() => {
      const index = templateSettings.value.findIndex((item) => item.scene === row.scene)
      if (index > -1) {
        templateSettings.value[index].template = defaultTemplates[row.scene] || ''
        ElMessage.success('已恢复默认模板，请保存所有设置')
      }
    })
    .catch(() => {})
}

function saveTemplate() {
  if (!templateForm.template.trim()) {
    ElMessage.warning('请输入模板内容')
    return
  }
  if (templateForm.index > -1) {
    templateSettings.value[templateForm.index].template = templateForm.template
    ElMessage.success('已更新模板，请保存所有设置')
    templateDialogVisible.value = false
  }
}

// ===== 预览模板 =====
const previewTemplate = computed(() => {
  if (!templateForm.template) return '请输入模板内容以预览'
  let preview = templateForm.template
  const demoData = {
    '{elderName}': '张桂花',
    '{location}': '3栋502室-卫生间',
    '{老人姓名}': '张桂花',
    '{时间}': '2024-07-15 14:30:25',
    '{位置}': '3栋502室-卫生间',
    '{告警类型}': templateForm.scene,
    '{告警描述}': '检测到老人在卫生间发生跌倒',
    '{建议措施}': '立即联系家属并安排人员上门查看',
    '{内容}': defaultTemplates[templateForm.scene] === '{内容}' ? '业务通知原文' : '收到新告警',
  }
  Object.entries(demoData).forEach(([key, value]) => {
    if (key === '{内容}' || defaultTemplates[templateForm.scene] !== '{内容}') preview = preview.replaceAll(key, value)
  })
  return preview.replace(/[{][^{}]+[}]/g,'未提供')
})

// ===== 接收人操作 =====
function addReceiver(){
  Object.assign(receiverForm,{index:-1,elderName:'',supervisorName:'',supervisorPhone:'',familyName:'',familyPhone:'',backupName:'',backupPhone:''})
  receiverDialogVisible.value=true
}
function editReceiver(row) {
  const index = receiverList.value.indexOf(row)
  Object.assign(receiverForm, row, { index })
  receiverDialogVisible.value = true
}

function saveReceiver() {
  if (!receiverForm.supervisorName) {
    ElMessage.warning('请输入社区主管姓名')
    return
  }
  if (!receiverForm.supervisorPhone) {
    ElMessage.warning('请输入社区主管电话')
    return
  }
  if (!receiverForm.familyName) {
    ElMessage.warning('请输入家属姓名')
    return
  }
  if (!receiverForm.familyPhone) {
    ElMessage.warning('请输入家属电话')
    return
  }

  if(!receiverForm.elderName)return ElMessage.warning('请填写老人姓名')
  {
    receiverList.value[receiverForm.index<0?receiverList.value.length:receiverForm.index] = {
      elderName: receiverForm.elderName,
      supervisorName: receiverForm.supervisorName,
      supervisorPhone: receiverForm.supervisorPhone,
      familyName: receiverForm.familyName,
      familyPhone: receiverForm.familyPhone,
      backupName: receiverForm.backupName || '',
      backupPhone: receiverForm.backupPhone || '',
    }
    ElMessage.success('已更新联系人，请保存所有设置')
    receiverDialogVisible.value = false
  }
}

function handleTestPush(){
  testForm.elder=''
  testForm.channel=availableChannels.value[0]?.key || ''
  testResult.value=null
  testDialogVisible.value=true
}
function testReceiver(row){
  handleTestPush()
  testForm.elder=row.elderName
}
const sending=ref(false)
async function sendTestPush(){
  if(!testForm.channel || !testForm.content.trim())return ElMessage.warning('请选择启用渠道并填写内容')
  if(sending.value)return
  sending.value=true
  try{
    const {data}=await testPush({elderName:testForm.elder,channel:testForm.channel,content:testForm.content})
    if(data.data==='SENT'){
      testResult.value={success:true,message:'已投递至本人站内信'}
      window.dispatchEvent(new Event('care-changed'))
    }else if(data.data==='SIMULATED')testResult.value={simulated:true,message:'仅模拟，未向外部渠道发送'}
    else if(data.data==='SUCCESS')testResult.value={success:true,message:'服务商已受理本人测试消息'}
    else if(data.data==='FAILED')testResult.value={success:false,message:'网关发送失败，请检查接收地址和服务商配置'}
    else throw new Error('无法确认发送结果')
  }catch(err){testResult.value={success:false,message:err.message || '投递失败'}}finally{sending.value=false}
}
const importInput=ref<HTMLInputElement>()
async function importReceivers(event){
 const file=event.target.files[0]; event.target.value=''
 if(!file)return
 try{
  if(file.size>1048576)throw new Error()
  const rows=JSON.parse(await file.text())
  const keys=['elderName','supervisorName','supervisorPhone','familyName','familyPhone','backupName','backupPhone']
  if(!Array.isArray(rows)||!rows.length||rows.some(row=>keys.some((k,i)=>typeof row[k]!=='string'||(i<5&&!row[k].trim()))))throw new Error()
  receiverList.value.push(...rows.map(row=>Object.fromEntries(keys.map(k=>[k,row[k]]))))
  ElMessage.info('已追加联系人，请核对并保存所有设置')
 }catch{ElMessage.error('请使用导出格式的 JSON 文件（最多 1MB）')}
}
function exportReceivers(){
 const a=document.createElement('a');a.href=URL.createObjectURL(new Blob([JSON.stringify(receiverList.value,null,2)],{type:'application/json'}))
 a.download='联系人-'+Date.now()+'.json';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),1000)
}

// ===== 恢复默认 =====
function handleResetDefault() {
  ElMessageBox.confirm(
    '确定要恢复所有设置为默认值吗？已配置的联系人会保留。',
    '恢复默认确认',
    {
      confirmButtonText: '确定恢复',
      cancelButtonText: '取消',
      type: 'warning',
    },
  )
    .then(async () => {
      await resetToDefaults()

      ElMessage.success('已恢复所有默认设置')
    })
    .catch(() => {})
}

// ===== 加载与保存偏好配置 =====
async function saveAllSettings() {
  try {
    await persistSettings()
    ElMessage.success('所有设置已保存')
  } catch {
    // 失败提示由拦截器统一处理
  }
}

// ===== 生命周期 =====
onMounted(() => {
  loadConfig()
})
</script>

<style scoped>
.test-result.simulated { background:#f1f5f9; color:#465975 }
.preference-page {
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
  gap: 8px;
  align-items: center;
}

/* ===== 设置区块 ===== */
.setting-section {
  background: #fff;
  border-radius: 12px;
  padding: 20px 24px;
  margin-bottom: 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.section-header {
  display: flex;
  align-items: center;
  gap: 16px;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 16px;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 600;
  color: #333;
}

.section-title .el-icon {
  font-size: 18px;
  color: #409eff;
}

.section-desc {
  font-size: 13px;
  color: #999;
}

/* ===== 推送渠道 ===== */
.channel-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 16px;
}

.channel-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  background: #f8f9fa;
  border-radius: 10px;
  border: 2px solid transparent;
  transition: all 0.3s;
}

.channel-item.active {
  border-color: #409eff;
  background: #e6f7ff;
}

.channel-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  color: #fff;
  flex-shrink: 0;
}

.channel-info {
  flex: 1;
}

.channel-name {
  font-size: 14px;
  font-weight: 600;
  color: #333;
}

.channel-desc {
  font-size: 12px;
  color: #999;
}

/* ===== 告警级别过滤 ===== */
.level-grid {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  gap: 16px;
}

.level-item {
  padding: 16px;
  background: #f8f9fa;
  border-radius: 10px;
}

.level-header {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.level-desc {
  font-size: 13px;
  color: #999;
}

.level-channels {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.level-hint {
  font-size: 12px;
  color: #e6a23c;
}

/* ===== 推送场景配置 ===== */
.scene-table-wrapper {
  overflow-x: auto;
}

:deep(.el-table) {
  border-radius: 8px;
}

:deep(.el-table th.el-table__cell) {
  background-color: #f5f7fa;
  color: #333;
  font-weight: 600;
}

:deep(.el-table .el-table__cell) {
  padding: 10px 0;
}

/* ===== 静音时段 ===== */
.silent-section {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.silent-item {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 16px;
  background: #f8f9fa;
  border-radius: 8px;
  flex-wrap: wrap;
}

.silent-time {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* ===== 模板管理 ===== */
.template-table-wrapper {
  overflow-x: auto;
}

.template-preview {
  font-size: 13px;
  color: #555;
  line-height: 1.6;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 4px;
  max-width: 400px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.variable-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.variable-item {
  display: flex;
  gap: 12px;
  font-size: 13px;
}

.var-code {
  background: #f0f0f0;
  padding: 2px 8px;
  border-radius: 4px;
  font-family: monospace;
  color: #409eff;
  font-size: 12px;
}

.var-desc {
  color: #666;
}

.variable-hint {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.hint-tag {
  font-size: 12px;
  color: #666;
  background: #f5f5f5;
  padding: 2px 10px;
  border-radius: 4px;
}

.preview-box {
  padding: 12px 16px;
  background: #f0f9eb;
  border-radius: 8px;
  border-left: 3px solid #67c23a;
  font-size: 14px;
  color: #333;
  line-height: 1.8;
}

/* ===== 接收人管理 ===== */
.receiver-actions {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}

.contact-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.5;
}

.contact-name {
  font-size: 14px;
  color: #333;
}

.contact-phone {
  font-size: 12px;
  color: #999;
}

/* ===== 测试推送 ===== */
.test-result {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 16px;
  border-radius: 8px;
  margin-top: 12px;
}

.test-result.success {
  background: #f0f9eb;
  color: #67c23a;
}

.test-result.failed {
  background: #fef0f0;
  color: #f56c6c;
}

.test-result .el-icon {
  font-size: 20px;
}

.test-duration {
  font-size: 12px;
  color: #999;
  margin-left: auto;
}

/* ===== 响应式 ===== */
@media (max-width: 1200px) {
  .channel-grid {
    grid-template-columns: repeat(3, 1fr);
  }
  .level-grid {
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }

  .channel-grid {
    grid-template-columns: 1fr 1fr;
  }

  .level-grid {
    grid-template-columns: 1fr;
  }

  .silent-item {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }

  .preference-page {
    padding: 12px;
  }

  .header-actions {
    flex-wrap: wrap;
  }

  .setting-section {
    padding: 16px;
  }
}

@media (max-width: 480px) {
  .page-title {
    font-size: 18px;
  }

  .channel-grid {
    grid-template-columns: 1fr;
  }

  .section-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 4px;
  }
}
</style>
