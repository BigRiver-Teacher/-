<script setup lang="ts">
import type { ConsentChange } from './requests'
import { ref, computed, watch, onActivated } from 'vue'
import { get, post, residents, type Resident, stamp } from './api'
import { items } from './visit'
import { ElMessage } from 'element-plus'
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
  history.value = []
  families.value = []
  family.value = 0
  note.value = ''
  void load()
})
watch([family, item], () => (note.value = ''))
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
    await load()
    ElMessage.success('已更新授权记录')
  } finally {
    saving.value = false
  }
}
</script>
<template>
  <main class="care-page">
    <header class="care-head">
      <div>
        <h2>服务照片授权</h2>
        <p>先核实老人或监护人同意。拍摄与家属查看分别登记，默认关闭。</p>
      </div>
    </header>
    <div class="care-grid">
      <section class="care-panel">
        <el-form label-position="top">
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
                :value="k" /></el-select
          ></el-form-item>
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
      <section class="care-panel">
        <h3>授权记录</h3>
        <div v-for="r in history" :key="r.id" style="margin-top: 16px">
          <b
            >{{ items[r.item] }} · {{ r.familyUserId ? '家属 #' + r.familyUserId : '现场拍摄' }} ·
            {{ r.granted ? '同意' : '撤回' }}</b
          >
          <p>{{ r.evidence }}</p>
          <small>{{ r.actor }} · {{ stamp(r.created) }}</small>
        </div>
        <el-empty v-if="!history.length" description="尚未登记授权" />
      </section>
    </div>
  </main>
</template>
