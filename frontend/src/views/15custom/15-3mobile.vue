<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useRouter } from 'vue-router'
import draggable from 'vuedraggable'
import request from '@/utils/request'
import { useMenuStore } from '@/stores/menuStore'
import { useUserStore } from '@/stores/user'
import { layoutPaths, shortcuts, groupAdminSidebar } from '@/utils/adminSidebar'
import type { MobileTab } from '@/api/custom'
import type { BackendMenuItem } from '@/api/menu'
const router = useRouter()
const user = useUserStore(),
  menu = useMenuStore()
const canEdit = computed(() => user.userInfo?.role === 'admin')
const roles = {
  admin: '管理员',
  staff: '工作人员',
  expert: '专家',
  supervisor: '陪护主管',
  caregiver: '陪护人员',
  elder: '老人及家属',
}
const role = ref(user.userInfo?.role || 'admin')
const items = ref<MobileTab[]>([]),
  loading = ref(false),
  saving = ref(false)
const visible = computed(() => items.value.filter((item) => item.visible))
let revision = 0
async function refresh() {
  if (!menu.ready) return
  const current = ++revision,
    target = role.value
  loading.value = true
  items.value = []
  try {
    const [res, config] = await Promise.all([
      request.get(canEdit.value ? '/menus/role/' + target : '/menus'),
      request.get('/custom/mobile', { params: { role: target } }),
    ])
    if (revision !== current) return
    const pages: BackendMenuItem[] = res.data.data.flatMap((m: BackendMenuItem) =>
      m.children?.length ? m.children : [m],
    )
    const routes = layoutPaths(router, target)
    const nodes = pages.filter(
      (node) => routes.has(node.path) && (menu.careEnabled || !node.path.startsWith('/care/')),
    )
    items.value = shortcuts(
      ['admin', 'staff'].includes(target) ? groupAdminSidebar(nodes) : nodes,
      config.data.data?.tabList,
      target,
    )
  } finally {
    if (revision === current) loading.value = false
  }
}
watch([role, () => menu.ready], refresh, { immediate: true })
function move(i: number, delta: number) {
  const [item] = items.value.splice(i, 1)
  items.value.splice(i + delta, 0, item)
}
async function persist(reset = false) {
  if (
    reset &&
    !(await ElMessageBox.confirm('恢复该角色默认快捷入口？', '恢复默认').catch(() => false))
  )
    return
  if (!reset && items.value.some((t) => !t.name.trim())) return ElMessage.warning('请填写入口名称')
  const params = { role: role.value },
    payload = { tabList: items.value.map((t) => ({ ...t })) }
  saving.value = true
  try {
    if (reset) await request.post('/custom/mobile/reset', null, { params })
    else await request.put('/custom/mobile', payload, { params })
    if (params.role === user.userInfo?.role) menu.mobile = reset ? {} : payload
    ElMessage.success(reset ? '已恢复角色默认导航' : '已保存角色导航')
    await refresh()
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <section class="mobile-settings" v-loading="loading || saving">
    <div class="toolbar">
      <h2>移动端导航设置</h2>
      <el-select v-model="role" :disabled="!canEdit" style="width: 150px"
        ><el-option v-for="(name, id) in roles" :key="id" :label="name" :value="id"
      /></el-select>
      <el-button v-if="canEdit" type="primary" :disabled="!items.length" @click="persist()"
        >保存配置</el-button
      >
      <el-button v-if="canEdit" @click="persist(true)">恢复默认</el-button
      ><el-button @click="refresh">刷新</el-button>
    </div>
    <p>
      按角色共享 ·
      {{
        canEdit
          ? '拖动或点击箭头调整顺序，保存后应用至窄屏顶部导航。'
          : '当前角色仅可预览，公共导航由管理员设置。'
      }}
    </p>
    <div class="columns">
      <el-card shadow="never"
        ><template #header>快捷入口 · 已显示 {{ visible.length }} 项</template>
        <draggable v-model="items" item-key="path" handle=".grip" :disabled="!canEdit">
          <template #item="{ element, index }"
            ><div class="row">
              <el-icon class="grip"><Rank /></el-icon
              ><el-icon><component :is="element.icon" /></el-icon>
              <el-input v-model="element.name" maxlength="16" :disabled="!canEdit" />
              <el-switch v-model="element.visible" :disabled="!canEdit" />
              <el-button-group v-if="canEdit"
                ><el-button
                  aria-label="上移"
                  :disabled="!index"
                  icon="ArrowUp"
                  @click="move(index, -1)" /><el-button
                  aria-label="下移"
                  :disabled="index === items.length - 1"
                  icon="ArrowDown"
                  @click="move(index, 1)"
              /></el-button-group></div
          ></template>
        </draggable>
      </el-card>
      <el-card shadow="never" class="preview"
        ><template #header>移动端预览</template>
        <div class="buttons">
          <el-button v-for="item in visible" :key="item.path" :icon="item.icon" disabled>{{
            item.name
          }}</el-button>
          <el-button v-if="role === 'elder'" type="danger" icon="PhoneFilled" disabled
            >紧急呼叫</el-button
          >
        </div>
        <p v-if="role === 'elder'">紧急呼叫始终保留。</p>
      </el-card>
    </div>
  </section>
</template>
<style scoped>
.mobile-settings {
  padding: 20px;
  color: #263d57;
}
.toolbar,
.row {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}
.toolbar h2 {
  margin-right: auto;
}
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(320px, 0.65fr);
  gap: 20px;
  align-items: start;
}
.row {
  padding: 9px 0;
  border-bottom: 1px solid #e8eef5;
}
.row .el-input {
  flex: 1;
  min-width: 120px;
}
.grip {
  cursor: grab;
}
.buttons {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.buttons .el-button {
  margin: 0;
  white-space: normal;
  height: auto;
  min-height: 42px;
}
.preview {
  position: sticky;
  top: 0;
}
p {
  color: #546985;
  line-height: 1.7;
}
@media (max-width: 950px) {
  .columns {
    grid-template-columns: 1fr;
  }
  .preview {
    position: static;
  }
}
</style>
