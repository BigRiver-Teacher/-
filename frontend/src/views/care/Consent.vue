<script setup lang="ts">
import CareList from './CareList.vue'
import type { ConsentChange } from './requests'
import { ref, computed, watch, onActivated } from 'vue'
import { get, post, residents, type Resident, stamp } from './api'
import { items } from './visit'
import { ElMessage } from 'element-plus'
const locationItem = 'DISPATCH_LOCATION'
const labels: Record<string, string> = { ...items, [locationItem]: '告警期间查看陪护位置' }
interface Entry {
  id: number
  familyUserId: number
  item: string
  granted: number
  evidence: string
  created: string
  actor: string
}
const rows = ref<Resident[]>([]),
  elderId = ref<number>(),
  family = ref(0),
  families = ref<{ id: number; name: string }[]>([]),
  history = ref<Entry[]>([]),
  item = ref('MEAL'),
  note = ref(''),
  saving = ref(false)
const page = ref(1)
const pageRows = computed(() => history.value.slice((page.value - 1) * 20, page.value * 20))
const scopeName = (id: number) =>
  id ? (families.value.find((f) => f.id === id)?.name || '家属') + ' · #' + id : '现场拍摄'
const grant = computed(
  () =>
    !!history.value.find((r) => r.item === item.value && r.familyUserId === family.value)?.granted,
)
async function load() {
  const id = elderId.value
  if (!id) return
  const data = await get<{ family: typeof families.value; history: Entry[] }>('/care/consents', {
    elderId: id,
  })
  if (id === elderId.value) {
    families.value = data.family
    history.value = data.history
  }
}
onActivated(() => {
  if (elderId.value) void load()
})
watch(elderId, () => {
  page.value = 1
  history.value = []
  families.value = []
  family.value = 0
  note.value = ''
  void load()
})
watch([family, item], () => (note.value = ''))
watch(family, (id) => { if (!id && item.value === locationItem) item.value = 'MEAL' })
void residents().then((list) => {
  rows.value = list
  elderId.value = list[0]?.id
})
async function change() {
  saving.value = true
  try {
    await post('/care/consents', {
      elderId: elderId.value,
      familyUserId: family.value,
      item: item.value,
      granted: !grant.value,
      evidence: note.value,
    } satisfies ConsentChange)
    note.value = ''
    page.value = 1
    await load()
    ElMessage.success('已更新授权记录')
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <CareList
    title="服务照片授权"
    icon="Camera"
    table-title="授权记录"
    :total="history.length"
    :page-size="20"
    v-model:page="page"
  >
    <template #actions
      ><el-button type="primary" plain @click="load"
        ><el-icon><Refresh /></el-icon>刷新</el-button
      ></template
    >
    <template #overview>
      <section class="care-panel">
        <h3>授权登记</h3>
        <el-alert
          show-icon
          :closable="false"
          type="info"
          title="先核实老人或监护人同意。拍摄、家属查看照片与告警位置分别登记，默认关闭。"
        />
        <el-form label-position="top"
          ><div class="consent-fields">
            <el-form-item label="服务对象"
              ><el-select v-model="elderId" filterable
                ><el-option
                  v-for="e in rows"
                  :key="e.id"
                  :label="e.name + ' · #' + e.id"
                  :value="e.id" /></el-select
            ></el-form-item>
            <el-form-item label="授权范围"
              ><el-select v-model="family"
                ><el-option label="现场拍摄同意" :value="0" /><el-option
                  v-for="f in families"
                  :key="f.id"
                  :value="f.id"
                  :label="'允许家属查看 · ' + f.name + ' #' + f.id" /></el-select
            ></el-form-item>
            <el-form-item label="服务项目"
              ><el-select v-model="item"
                ><el-option
                  v-for="(label, k) in items"
                  :key="k"
                  :label="label"
                  :value="k" />
                <el-option v-if="family" :label="labels[locationItem]" :value="locationItem" />
              </el-select
            ></el-form-item>
          </div>
          <el-form-item
            :label="grant ? '当前已同意，填写撤回原因' : '当前未授权，填写同意人、日期及核验依据'"
            ><el-input v-model="note" type="textarea" maxlength="500"
          /></el-form-item>
          <el-button
            :type="grant ? 'danger' : 'primary'"
            :loading="saving"
            :disabled="!note.trim() || !elderId"
            @click="change"
            >{{ grant ? '撤回授权' : '已核验，登记同意' }}</el-button
          ></el-form
        >
      </section>
    </template>
    <template #table>
      <el-table :data="pageRows" row-key="id" stripe border empty-text="尚未登记授权">
        <el-table-column label="登记时间" min-width="168"
          ><template #default="{ row }">{{ stamp(row.created) }}</template></el-table-column
        >
        <el-table-column label="授权范围" min-width="146"
          ><template #default="{ row }">{{
            scopeName(row.familyUserId)
          }}</template></el-table-column
        >
        <el-table-column label="服务项目" min-width="106"
          ><template #default="{ row }">{{ labels[row.item] }}</template></el-table-column
        >
        <el-table-column label="登记结果" width="94"
          ><template #default="{ row }"
            ><el-tag :type="row.granted ? 'success' : 'danger'">{{
              row.granted ? '同意' : '撤回'
            }}</el-tag></template
          ></el-table-column
        >
        <el-table-column prop="evidence" align="left" label="核验依据或撤回原因" min-width="180" />
        <el-table-column prop="actor" label="登记人" min-width="96" />
      </el-table>
    </template>
    <template #cards>
      <section v-for="r in pageRows" :key="r.id" class="care-panel">
        <div class="care-line">
          <h3>{{ labels[r.item] }} · {{ scopeName(r.familyUserId) }}</h3>
          <el-tag :type="r.granted ? 'success' : 'danger'">{{
            r.granted ? '同意' : '撤回'
          }}</el-tag>
        </div>
        <p>{{ r.evidence }}</p>
        <small>{{ r.actor }} · {{ stamp(r.created) }}</small>
      </section>
    </template>
  </CareList>
</template>
<style scoped>
.consent-fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(230px, 100%), 1fr));
  column-gap: 20px;
}
</style>
