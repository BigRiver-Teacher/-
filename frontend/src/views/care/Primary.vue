<script setup lang="ts">
import CareList from './CareList.vue'
import StatsCard from '@/components/StatsCard.vue'
import type { PrimaryChoice } from './requests'
import { ref, computed, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { get, put, changed, residents, type Resident, type Candidate, useRefresh } from './api'
const route = useRoute(),
  rows = ref<Resident[]>([]),
  keyword = ref(''),
  selected = ref<Resident>(),
  candidates = ref<Candidate[]>([]),
  pick = ref<number>(),
  visible = ref(false),
  saving = ref(false)
const list = computed(() =>
  rows.value.filter((r) =>
    [r.name, r.community, r.primaryName].join(' ').includes(keyword.value.trim()),
  ),
)
const unassigned = computed(() => rows.value.filter((r) => !r.primaryName).length)
const page = ref(1)
const pageRows = computed(() => list.value.slice((page.value - 1) * 20, page.value * 20))
watch(keyword, () => (page.value = 1))
watch(
  list,
  (items) => (page.value = Math.min(page.value, Math.max(1, Math.ceil(items.length / 20)))),
)
const { refresh, failed, busy } = useRefresh(async () => {
  rows.value = await residents()
  if (route.path === '/care/primary' && route.query.id && !selected.value) {
    const target = rows.value.find((r) => r.id === Number(route.query.id))
    if (target) await open(target)
  }
})
watch(
  () => route.query.id,
  () => {
    selected.value = undefined
    void refresh()
  },
)
async function open(row: Resident) {
  const data = await get<{ candidates: Candidate[] }>('/elder/' + row.id + '/primary-caregiver')
  selected.value = row
  pick.value = row.caregiverId
  candidates.value = data.candidates
  visible.value = true
}
async function submit() {
  const c = candidates.value.find((x) => x.id === pick.value),
    e = selected.value
  if (!c || !e || saving.value) return
  const bind = !c.relationId,
    move = c.community !== e.community
  const ok = await ElMessageBox.confirm(
    [
      move ? '将老人社区明确设为' + c.community : '',
      bind ? '建立新的服务关系' : '使用已有服务关系',
      '指定' + c.name + '负责' + e.name + '。历史服务记录保留原执行人，未完成事项请单独处理。',
    ]
      .filter(Boolean)
      .join('。'),
    '核对主责关系',
    { confirmButtonText: '确认指定' },
  ).catch(() => false)
  if (!ok) return
  saving.value = true
  try {
    await put('/elder/' + e.id + '/primary-caregiver', {
      caregiverId: c.id,
      confirmBinding: bind,
      confirmCommunity: move,
    } satisfies PrimaryChoice)
    visible.value = false
    ElMessage.success('主责关系已更新')
    changed()
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <CareList
    title="主责护工"
    icon="User"
    table-title="主责护工列表"
    :total="list.length"
    :page-size="20"
    v-model:page="page"
    @reset="keyword = ''"
  >
    <template #actions
      ><el-button type="primary" plain :loading="busy" @click="refresh"
        ><el-icon><Refresh /></el-icon>刷新</el-button
      ></template
    >
    <template #overview>
      <div class="care-kpis">
        <StatsCard
          icon-component="User"
          label="老人总数"
          :value="rows.length"
          icon-bg-color="#e6f7ff"
          icon-color="#409eff"
        />
        <StatsCard
          icon-component="CircleCheck"
          label="已指定主责"
          :value="rows.length - unassigned"
          icon-bg-color="#f0f9eb"
          icon-color="#67c23a"
        />
        <StatsCard
          icon-component="Clock"
          label="待指定主责"
          :value="unassigned"
          icon-bg-color="#fdf6ec"
          icon-color="#e6a23c"
        />
      </div>
      <el-alert v-if="failed" title="读取失败，请刷新" type="error" />
    </template>
    <template #filters
      ><el-form-item label="关键词"
        ><el-input
          v-model="keyword"
          clearable
          prefix-icon="Search"
          placeholder="姓名、社区或护工" /></el-form-item
    ></template>
    <template #table>
      <el-table :data="pageRows" row-key="id" stripe border empty-text="暂无匹配老人">
        <el-table-column prop="id" label="老人编号" min-width="100" />
        <el-table-column prop="name" label="老人姓名" min-width="120" />
        <el-table-column label="所属社区" min-width="140"
          ><template #default="{ row }">{{
            row.community || '待核对社区'
          }}</template></el-table-column
        >
        <el-table-column label="主责护工" min-width="110"
          ><template #default="{ row }">{{ row.primaryName || '—' }}</template></el-table-column
        >
        <el-table-column label="指定状态" min-width="100"
          ><template #default="{ row }"
            ><el-tag :type="row.primaryName ? 'success' : 'warning'">{{
              row.primaryName ? '已指定' : '未指定'
            }}</el-tag></template
          ></el-table-column
        >
        <el-table-column label="操作" fixed="right" width="110"
          ><template #default="{ row }"
            ><el-button link type="primary" @click="open(row)">{{
              row.primaryName ? '调整主责' : '指定主责'
            }}</el-button></template
          ></el-table-column
        >
      </el-table>
    </template>
    <template #cards>
      <article v-for="r in pageRows" :key="r.id" class="care-tile">
        <div>
          <h3>
            {{ r.name }} <small>#{{ r.id }}</small>
          </h3>
          <small>{{ r.community || '待核对社区' }}</small>
        </div>
        <strong :class="{ soon: !r.primaryName }">{{ r.primaryName || '未指定' }}</strong
        ><el-button type="primary" @click="open(r)">{{
          r.primaryName ? '调整主责' : '指定主责'
        }}</el-button>
      </article>
    </template>
    <template #dialogs>
      <el-dialog class="care-overlay" v-model="visible" title="指定主责护工" width="480px"
        ><el-alert
          type="info"
          show-icon
          :closable="false"
          title="每位老人同一时间仅可指定一位在职主责护工"
        />
        <p>{{ selected?.name }} · {{ selected?.community || '待核对社区' }}</p>
        <el-select style="margin-top: 18px" v-model="pick" filterable placeholder="选择有效护工"
          ><el-option
            v-for="c in candidates"
            :key="c.id"
            :value="c.id"
            :label="c.name + ' · ' + c.community + (c.relationId ? ' · 已关联' : ' · 需绑定')"
        /></el-select>
        <template #footer
          ><el-button @click="visible = false">取消</el-button>
          <el-button type="primary" :loading="saving" :disabled="!pick" @click="submit"
            >核对并保存</el-button
          ></template
        ></el-dialog
      >
    </template></CareList
  >
</template>
<style scoped>
@media (max-width: 480px) {
  .care-kpis {
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 8px;
  }
  .care-kpis :deep(.stat-card) {
    padding-inline: 4px;
  }
}
</style>
