<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import ListManagePage from '@/components/ListManagePage.vue'
defineProps<{
  title: string
  icon: string
  tableTitle: string
  total: number
  page?: number
  pageSize?: number
  cardsOnly?: boolean
}>()
defineEmits<{ reset: []; 'update:page': [value: number] }>()
const narrow = window.matchMedia('(max-width: 768px)')
const mobile = ref(narrow.matches)
const update = () => {
  mobile.value = narrow.matches
}
narrow.addEventListener('change', update)
onBeforeUnmount(() => narrow.removeEventListener('change', update))
</script>
<template>
  <ListManagePage
    class="care-page"
    :class="{ 'care-cards': mobile || cardsOnly }"
    :icon="icon"
    :title="title"
    :table-title="tableTitle"
    :total="total"
    :show-filter="!!$slots.filters"
    :show-pagination="false"
  >
    <template #header-actions><slot name="actions" /></template>
    <template #overview><slot name="overview" /></template>
    <template #filter-title
      ><el-icon><Filter /></el-icon><span>筛选条件</span></template
    >
    <template #filter-actions
      ><el-button v-if="!cardsOnly" type="primary" plain @click="$emit('reset')"
        ><el-icon><Refresh /></el-icon>重置</el-button
      ></template
    >
    <template #filters
      ><el-form inline :label-width="mobile ? 72 : 80" class="care-filters" @submit.prevent
        ><slot name="filters" /></el-form
    ></template>
    <template #table>
      <template v-if="mobile || cardsOnly"
        ><slot name="cards" /><el-empty v-if="!total" description="暂无匹配记录"
      /></template>
      <slot v-else name="table" />
    </template>
    <template #pagination>
      <el-pagination
        v-if="pageSize && total > pageSize"
        background
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        :layout="mobile ? 'prev,pager,next' : 'total,prev,pager,next,jumper'"
        :pager-count="5"
        @update:current-page="$emit('update:page', $event)"
      />
    </template>
    <template #dialogs><slot name="dialogs" /></template>
  </ListManagePage>
</template>
