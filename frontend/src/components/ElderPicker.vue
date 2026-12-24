<script setup lang="ts">
import { ref, watch } from 'vue'
import { getElderList, getElderById, type ElderVO } from '@/api/elder'

const id = defineModel<number>()
defineProps<{ disabled?: boolean }>()
const emit = defineEmits<{ selected: [elder: ElderVO] }>()
const selected = ref<ElderVO>()
const visible = ref(false)
const query = ref('')
const page = ref(1)
const total = ref(0)
const loading = ref(false)
const rows = ref<ElderVO[]>([])
let requestId = 0

watch(
  id,
  async (value) => {
    if (value === selected.value?.id) return
    selected.value = undefined
    if (!value) return
    try {
      const { data } = await getElderById(value)
      if (value === id.value && data.data.id === value) choose(data.data)
    } catch {
      /* 请求错误由拦截器提示 */
    }
  },
  { immediate: true },
)

function openPicker() {
  query.value = ''
  search()
}
async function search(next = 1) {
  const current = ++requestId
  page.value = next
  loading.value = true
  rows.value = []
  try {
    const { data } = await getElderList({ name: query.value.trim(), page: next, size: 8 })
    if (current !== requestId) return
    rows.value = data.data.list
    total.value = data.data.total
  } catch {
    if (current === requestId) total.value = 0
  } finally {
    if (current === requestId) loading.value = false
  }
}
function choose(elder: ElderVO) {
  selected.value = elder
  id.value = elder.id
  emit('selected', elder)
  visible.value = false
}
</script>
<template>
  <div>
    <span v-if="selected"
      >{{ selected.name }} · {{ selected.age == null ? '年龄未知' : selected.age + '岁' }} ·
      {{ selected.community || '社区未登记' }} · #{{ selected.id }}</span
    >
    <span v-else-if="id">档案 #{{ id }}</span>
    <el-button v-if="!disabled" type="primary" link @click="visible = true">{{
      id ? '重新选择' : '选择老人档案'
    }}</el-button>
    <el-dialog
      v-model="visible"
      append-to-body
      title="选择老人档案"
      width="min(94vw, 600px)"
      @open="openPicker"
    >
      <el-input
        v-model="query"
        placeholder="输入老人姓名搜索"
        clearable
        @keyup.enter.prevent="search()"
        @clear="search()"
      >
        <template #append><el-button @click="search()">搜索</el-button></template>
      </el-input>
      <el-table v-loading="loading" :data="rows" row-key="id" stripe>
        <el-table-column label="档案编号" prop="id" width="94" />
        <el-table-column label="姓名" prop="name" />
        <el-table-column label="年龄" prop="age" width="66" />
        <el-table-column label="社区" min-width="110"
          ><template #default="{ row }">{{ row.community || '未登记' }}</template></el-table-column
        >
        <el-table-column width="66" fixed="right"
          ><template #default="{ row }"
            ><el-button link type="primary" @click="choose(row)">选择</el-button></template
          ></el-table-column
        >
      </el-table>
      <el-pagination
        small
        layout="total, prev, pager, next"
        :page-size="8"
        :total="total"
        :current-page="page"
        @current-change="search"
      />
    </el-dialog>
  </div>
</template>
