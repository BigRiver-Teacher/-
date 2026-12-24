import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import request from '@/utils/request'
import type { MapElder } from '@/utils/mapStatistics'

interface UseMapEldersOptions {
  elders: Ref<MapElder[]>
  loading: Ref<boolean>
}

export function useMapElders(options: UseMapEldersOptions) {
  const loaded = ref(false)
  let syncTimer: ReturnType<typeof setTimeout> | null = null
  const loadFailed = ref(false)
  let revision = 0

  async function load() {
    const current = ++revision
    try {
      const response = await request.get('/map/elders')
      if (current !== revision) return
      const next: MapElder[] = response.data?.data || []
      if (JSON.stringify(next) !== JSON.stringify(options.elders.value)) options.elders.value = next
      loadFailed.value = false
      loaded.value = true
    } catch {
      if (current === revision) loadFailed.value = true
    }
  }

  function scheduleSync() {
    if (syncTimer) clearTimeout(syncTimer)
    syncTimer = setTimeout(() => {
      syncTimer = null
      if (!options.loading.value) void load()
    }, 300)
  }

  function onVisibilityChange() {
    if (document.visibilityState === 'visible') scheduleSync()
  }

  onMounted(() => {
    window.addEventListener('focus', scheduleSync)
    document.addEventListener('visibilitychange', onVisibilityChange)
  })

  onBeforeUnmount(() => {
    revision++
    window.removeEventListener('focus', scheduleSync)
    document.removeEventListener('visibilitychange', onVisibilityChange)
    if (syncTimer) clearTimeout(syncTimer)
  })

  return { loaded, loadFailed, load }
}
