import { onBeforeUnmount, onMounted, ref, type Ref } from 'vue'
import request from '@/utils/request'
import type { MapElder } from '@/utils/mapStatistics'

interface UseMapEldersOptions {
  elders: Ref<MapElder[]>
  loading: Ref<boolean>
  isAmapLevel: Ref<boolean>
  isMapReady: () => boolean
  renderVisiblePoints: () => Promise<void>
}

export function useMapElders(options: UseMapEldersOptions) {
  const loaded = ref(false)
  let syncTimer: ReturnType<typeof setTimeout> | null = null
  let syncing = false

  async function load() {
    try {
      const response = await request.get('/map/elders')
      options.elders.value = response.data?.data || []
    } catch {
      // Keep existing data when the backend is unavailable.
    } finally {
      loaded.value = true
    }
  }

  async function sync() {
    if (syncing || options.loading.value) return
    syncing = true
    try {
      const response = await request.get('/map/elders')
      const next: MapElder[] = response.data?.data || []
      if (JSON.stringify(next) === JSON.stringify(options.elders.value)) return
      options.elders.value = next
      loaded.value = true
      if (options.isAmapLevel.value && options.isMapReady()) {
        await options.renderVisiblePoints()
      }
    } catch {
      // Keep the current map visible if a refresh fails.
    } finally {
      syncing = false
    }
  }

  function scheduleSync() {
    if (syncTimer) clearTimeout(syncTimer)
    syncTimer = setTimeout(() => {
      syncTimer = null
      void sync()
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
    window.removeEventListener('focus', scheduleSync)
    document.removeEventListener('visibilitychange', onVisibilityChange)
    if (syncTimer) clearTimeout(syncTimer)
  })

  return { loaded, load }
}
