<script setup lang="ts">
import {ref} from 'vue'
import { useRouter } from 'vue-router'
import {get, useRefresh, type Summary} from './api'
import { useNotificationStore } from '@/stores/notificationStore'
const props=defineProps<{compact?:boolean}>()
const info=ref<Summary>(), router=useRouter(), notices=useNotificationStore()
const {failed}=useRefresh(async()=>{info.value=await get<Summary>('/work-center/summary');void notices.fetchUnreadCount()})
</script>
<template><aside class="work-summary">
<div v-if="info" class="care-kpis">
<div class="late"><b>{{info.urgent}}</b>紧急待办</div><div><b>{{info.overdue}}</b>已超时</div><div class="soon"><b>{{info.soon}}</b>即将超时</div><div><b>{{info.today}}</b>今日任务</div><div><b>{{info.done}}</b>已处理</div>
</div>
<span v-if="failed">待办数据暂不可用</span>
<el-button v-if="!props.compact" type="primary" @click="router.push('/care/work')">全部待办 {{info?.total??''}} →</el-button>
</aside></template>
