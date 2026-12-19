<script setup lang="ts">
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
const { refresh, failed } = useRefresh(async () => {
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
  <main class="care-page">
    <header class="care-head">
      <div>
        <h2>主责护工</h2>
        <p>每位老人同一时间仅可指定一位在职主责护工</p>
      </div>
      <el-button @click="refresh">刷新</el-button>
    </header>
    <div class="care-tools">
      <el-input v-model="keyword" clearable placeholder="姓名、社区或护工" /><span
        >待指定 {{ rows.filter((r) => !r.primaryName).length }} 人</span
      >
    </div>
    <el-alert v-if="failed" title="读取失败，请刷新" type="error" />
    <article v-for="r in list" :key="r.id" class="care-tile">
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
    <el-empty v-if="!list.length" description="暂无匹配老人" />
    <el-dialog v-model="visible" title="指定主责护工" width="480px"
      ><p>{{ selected?.name }} · {{ selected?.community || '待核对社区' }}</p>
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
  </main>
</template>
