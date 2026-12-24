<template>
  <div class="sidebar-custom-page">
    <!-- ===== 页面标题 ===== -->
    <div class="page-header">
      <h2 class="page-title">
        <el-icon><Menu /></el-icon>
        侧边栏自定义
      </h2>
      <div class="header-actions">
        <el-button type="primary" @click="saveConfig">
          <el-icon><Check /></el-icon>
          保存配置
        </el-button>
        <el-button type="danger" plain @click="resetDefault">
          <el-icon><Refresh /></el-icon>
          恢复默认
        </el-button>
        <el-button type="primary" plain @click="refreshData">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
      </div>
    </div>

    <!-- ===== 统计卡片（使用 StatsCard 公共组件） ===== -->
    <div class="stats-grid">
      <StatsCard
        icon-component="Menu"
        :value="draggableMenuList.length"
        label="菜单总数"
        icon-bg-color="#e6f7ff"
        icon-color="#409eff"
      />
      <StatsCard
        icon-component="View"
        :value="visibleCount"
        label="已显示"
        icon-bg-color="#f0f9eb"
        icon-color="#67c23a"
      />
      <StatsCard
        icon-component="Hide"
        :value="draggableMenuList.length - visibleCount"
        label="已隐藏"
        icon-bg-color="#fdf6ec"
        icon-color="#e6a23c"
      />
      <StatsCard
        icon-component="Grid"
        :value="Object.keys(groups).length"
        label="分组数"
        icon-bg-color="#f0f9eb"
        icon-color="#67c23a"
      />
    </div>

    <!-- ===== 配置区域 ===== -->
    <div class="config-section">
      <!-- 分组管理 -->
      <div class="config-group">
        <div class="group-header">
          <span class="group-title">菜单分组管理</span>
          <span class="group-desc">将菜单项分组显示，便于管理</span>
          <el-button size="small" type="primary" plain @click="addGroup">
            <el-icon><Plus /></el-icon>
            添加分组
          </el-button>
        </div>
        <div class="group-list">
          <div v-for="(group, groupId) in groups" :key="groupId" class="group-item">
            <div class="group-info">
              <el-icon><Grid /></el-icon>
              <el-input
                v-model="group.name"
                maxlength="32"
                size="small"
                placeholder="分组名称"
                style="width: 150px"
              />
              <el-tag size="small" type="info"> {{ getGroupItemCount(groupId) }} 项 </el-tag>
            </div>
            <div class="group-actions">
              <el-button size="small" type="danger" link @click="deleteGroup(groupId)">
                <el-icon><Delete /></el-icon>
                删除
              </el-button>
            </div>
          </div>
        </div>
      </div>

      <!-- 菜单配置（vuedraggable 拖拽排序） -->
      <div class="config-group">
        <div class="group-header">
          <span class="group-title">菜单配置</span>
          <span class="group-desc">拖拽排序、勾选控制显示/隐藏、选择图标</span>
        </div>

        <!-- ★ vuedraggable 自定义表格（参考 15-2dashboard.vue 的实现） -->
        <div class="draggable-table">
          <!-- 表头 -->
          <div class="dt-header">
            <span class="dt-cell dt-sort">排序</span>
            <span class="dt-cell dt-icon-col">图标</span>
            <span class="dt-cell dt-name">菜单名称</span>
            <span class="dt-cell dt-group">所属分组</span>
            <span class="dt-cell dt-visible">显示</span>
            <span class="dt-cell dt-icon-select">图标选择</span>
          </div>
          <!-- 拖拽行容器 -->
          <draggable
            v-model="draggableMenuList"
            item-key="id"
            handle=".drag-handle"
            ghost-class="dt-ghost"
            :animation="200"
          >
            <template #item="{ element }">
              <div class="dt-row">
                <span class="dt-cell dt-sort">
                  <el-icon class="drag-handle"><Rank /></el-icon>
                </span>
                <span class="dt-cell dt-icon-col">
                  <el-icon :size="20"><component :is="element.icon" /></el-icon>
                </span>
                <span class="dt-cell dt-name">
                  <el-input
                    v-model="element.name"
                    maxlength="32"
                    size="small"
                    placeholder="请输入菜单名称"
                    style="width: 180px"
                  />
                </span>
                <span class="dt-cell dt-group">
                  <el-select
                    :model-value="element.parentId || ''"
                    size="small"
                    placeholder="选择分组"
                    style="width: 130px"
                    @change="(val) => updateItemGroup(element.id, val)"
                  >
                    <el-option label="无分组" value="" />
                    <el-option
                      v-for="(group, groupId) in groups"
                      :key="groupId"
                      :label="group.name"
                      :value="groupId"
                    />
                  </el-select>
                </span>
                <span class="dt-cell dt-visible">
                  <el-switch v-model="element.visible" size="small" />
                </span>
                <span class="dt-cell dt-icon-select">
                  <el-select
                    v-model="element.icon"
                    size="small"
                    placeholder="选择图标"
                    style="width: 110px"
                  >
                    <el-option
                      v-for="icon in iconOptions"
                      :key="icon.value"
                      :label="icon.label"
                      :value="icon.value"
                    >
                      <el-icon :size="16"><component :is="icon.value" /></el-icon>
                      {{ icon.label }}
                    </el-option>
                  </el-select>
                </span>
              </div>
            </template>
          </draggable>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { personalize } from '@/utils/adminSidebar'
import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useMenuStore } from '@/stores/menuStore'
import { getSidebarConfig, saveSidebarConfig, resetSidebarConfig } from '@/api/custom'
import draggable from 'vuedraggable'
import StatsCard from '@/components/StatsCard.vue'
import {
  Menu,
  Check,
  Refresh,
  View,
  Hide,
  Grid,
  Rank,
  Plus,
  Delete,
  HomeFilled,
  Warning,
  User,
  DataAnalysis,
  Monitor,
  Connection,
  Headset,
  UserFilled,
  Avatar,
  Bell,
  House,
  Tools,
  Calendar,
  Setting,
} from '@element-plus/icons-vue'

const menuStore = useMenuStore()
const draggableMenuList = ref<ReturnType<typeof personalize>['rows']>([])
const groups = ref<ReturnType<typeof personalize>['groups']>({})
const visibleCount = computed(() => draggableMenuList.value.filter((x) => x.visible).length)
function populate() {
  const draft = personalize(menuStore.defaults, menuStore.saved)
  draggableMenuList.value = draft.rows
  groups.value = draft.groups
  updateGroupCounter()
}
const iconOptions = [
  { label: '首页', value: 'HomeFilled' },
  { label: '菜单', value: 'Menu' },
  { label: '网格', value: 'Grid' },
  { label: '视频', value: 'VideoCamera' },
  { label: '相机', value: 'Camera' },
  { label: '警告', value: 'Warning' },
  { label: '用户', value: 'User' },
  { label: '分析', value: 'DataAnalysis' },
  { label: '监控', value: 'Monitor' },
  { label: '连接', value: 'Connection' },
  { label: '耳机', value: 'Headset' },
  { label: '人员', value: 'UserFilled' },
  { label: '头像', value: 'Avatar' },
  { label: '铃铛', value: 'Bell' },
  { label: '房屋', value: 'House' },
  { label: '工具', value: 'Tools' },
  { label: '日历', value: 'Calendar' },
  { label: '设置', value: 'Setting' },
  { label: '文件', value: 'Files' },
  { label: '列表', value: 'List' },
  { label: '编辑', value: 'Edit' },
  { label: '分享', value: 'Share' },
  { label: '操作', value: 'Operation' },
  { label: '文档', value: 'Document' },
  { label: '笔记本', value: 'Notebook' },
  { label: '趋势', value: 'TrendCharts' },
  { label: '直方图', value: 'Histogram' },
  { label: '定位', value: 'Location' },
]

// ===== 获取分组下菜单项数量 =====
function getGroupItemCount(groupId: string): number {
  return draggableMenuList.value.filter((item) => item.parentId === groupId).length
}

// ===== 更新菜单项所属分组 =====
function updateItemGroup(itemId: string, groupId: string): void {
  const item = draggableMenuList.value.find((m) => m.id === itemId)
  if (item) {
    item.parentId = groupId || null
  }
}

const groupIdCounter = ref(1)

// ===== 添加分组 =====
function addGroup(): void {
  const newId = `group-${groupIdCounter.value}`
  groups.value[newId] = {
    name: `新分组 ${groupIdCounter.value}`,
    icon: 'Grid',
  }
  groupIdCounter.value++

  ElMessage.success('分组已添加')
}

// ===== 删除分组 =====
function deleteGroup(groupId: string): void {
  if (Object.keys(groups.value).length <= 1) {
    ElMessage.warning('至少保留一个分组')
    return
  }
  ElMessageBox.confirm(`确定要删除分组 "${groups.value[groupId].name}" 吗？`, '删除确认', {
    confirmButtonText: '确定删除',
    cancelButtonText: '取消',
    type: 'warning',
  })
    .then(() => {
      // 将属于该分组的菜单移到第一个分组
      const firstGroupId = Object.keys(groups.value).find((id) => id !== groupId) || null
      draggableMenuList.value.forEach((item) => {
        if (item.parentId === groupId) {
          item.parentId = firstGroupId
        }
      })
      delete groups.value[groupId]

      ElMessage.success('分组已删除')
    })
    .catch(() => {})
}

// ===== 更新分组计数器（保证新增分组 id 不冲突） =====
function updateGroupCounter(): void {
  const nums = Object.keys(groups.value)
    .map((id) => parseInt(id.replace(/^group-/, ''), 10))
    .filter((n) => !Number.isNaN(n))
  groupIdCounter.value =
    (nums.length > 0 ? Math.max(...nums) : Object.keys(groups.value).length) + 1
}

// ===== 组装后端保存所需的数据结构 =====
function buildSidebarPayload() {
  return {
    groups: Object.entries(groups.value).map(([id, group]) => ({
      id,
      name: group.name,
    })),
    items: draggableMenuList.value.map((item) => ({
      id: item.id,
      name: item.name,
      icon: item.icon,
      group: item.parentId || null,
      visible: item.visible,
    })),
  }
}

async function saveConfig() {
  if (!menuStore.ready || !draggableMenuList.value.length)
    return ElMessage.warning('请等待授权菜单加载')
  const payload = buildSidebarPayload()
  if (payload.items.some((x) => !x.name.trim()) || payload.groups.some((x) => !x.name.trim()))
    return ElMessage.warning('名称不能为空')
  await saveSidebarConfig(payload)
  menuStore.saved = structuredClone(payload)
  ElMessage.success('侧边栏配置已保存')
}
async function resetDefault() {
  if (!(await ElMessageBox.confirm('恢复默认分组、名称和顺序？', '恢复默认').catch(() => false)))
    return
  await resetSidebarConfig()
  menuStore.saved = {}
  populate()
  ElMessage.success('已恢复默认菜单')
}
async function refreshData() {
  menuStore.saved = (await getSidebarConfig()).data.data || {}
  populate()
}
watch(
  () => menuStore.ready,
  (ready) => {
    if (ready) populate()
  },
  { immediate: true },
)
</script>

<style scoped>
.sidebar-custom-page {
  padding: 20px;
  background-color: #f0f2f5;
  min-height: 100%;
}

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

/* ===== 统计卡片容器（使用 StatsCard 后保持原布局） ===== */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
  margin-bottom: 20px;
}

/* ===== 配置区域 ===== */
.config-section {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.config-group {
  background: #fff;
  border-radius: 12px;
  padding: 16px 20px;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.group-header {
  display: flex;
  align-items: center;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.group-title {
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.group-desc {
  font-size: 13px;
  color: #999;
  flex: 1;
}

.group-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.group-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 8px;
}

.group-info {
  display: flex;
  align-items: center;
  gap: 12px;
}

.drag-icon {
  cursor: grab;
  color: #999;
  font-size: 18px;
}

.drag-icon:hover {
  color: #409eff;
}

.group-actions {
  display: flex;
  gap: 4px;
}

/* ===== vuedraggable 自定义表格（参考 15-2dashboard.vue） ===== */
.draggable-table {
  border: 1px solid #ebeef5;
  border-radius: 8px;
  overflow: hidden;
}

.dt-header {
  display: flex;
  align-items: center;
  background: #f5f7fa;
  border-bottom: 1px solid #ebeef5;
  padding: 10px 0;
  font-size: 14px;
  font-weight: 600;
  color: #333;
}

.dt-row {
  display: flex;
  align-items: center;
  background: #fff;
  border-bottom: 1px solid #ebeef5;
  padding: 8px 0;
  transition: background 0.2s;
}

.dt-row:last-child {
  border-bottom: none;
}

.dt-row:hover {
  background: #f5f7fa;
}

.dt-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.dt-sort {
  width: 60px;
}

.dt-icon-col {
  width: 80px;
}

.dt-name {
  min-width: 140px;
  flex: 1;
  justify-content: flex-start;
  padding: 0 4px;
}

.dt-group {
  width: 160px;
}

.dt-visible {
  width: 100px;
}

.dt-icon-select {
  width: 140px;
}

/* 拖拽手柄 */
.drag-handle {
  cursor: grab;
  color: #999;
  font-size: 18px;
  transition: color 0.2s;
}

.drag-handle:hover {
  color: #409eff;
}

.drag-handle:active {
  cursor: grabbing;
}

/* vuedraggable 拖拽占位/幽灵样式 */
.dt-ghost {
  opacity: 0.35;
  background: #e6f7ff !important;
  border-left: 3px solid #409eff;
}

/* ===== 响应式 ===== */
@media (max-width: 1200px) {
  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
  }
}

@media (max-width: 768px) {
  .page-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }

  .stats-grid {
    grid-template-columns: 1fr;
  }

  .group-header {
    flex-direction: column;
    align-items: flex-start;
  }

  .group-item {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }

  .sidebar-custom-page {
    padding: 12px;
  }

  .header-actions {
    flex-wrap: wrap;
  }

  /* 小屏幕下表格横向滚动 */
  .draggable-table {
    overflow-x: auto;
  }

  .dt-header,
  .dt-row {
    min-width: 680px;
  }
}

@media (max-width: 480px) {
  .page-title {
    font-size: 18px;
  }

  .stat-card {
    padding: 16px;
  }
}
</style>
