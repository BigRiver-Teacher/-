// @vitest-environment happy-dom

import { createApp, defineComponent, onMounted, ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import request from '@/utils/request'
import { useMapElders } from './useMapElders'
import type { MapElder } from '@/utils/mapStatistics'

vi.mock('@/utils/request', () => ({ default: { get: vi.fn() } }))

const mockRequestGet = vi.mocked(request.get)

afterEach(() => {
  vi.resetAllMocks()
})

describe('useMapElders', () => {
  it('loads elders into the shared page ref used by map points and statistics', async () => {
    const elder = {
      id: 501,
      name: '验证老人',
      age: 81,
      gender: 'FEMALE',
      address: '江西省南昌市东湖区恒茂城市花园',
      residenceType: 'PERMANENT',
      remark: '',
      experts: [],
      caregivers: [],
    } satisfies MapElder
    mockRequestGet.mockResolvedValue({ data: { data: [elder] } } as any)
    const pageElders = ref<MapElder[]>([])
    let result!: ReturnType<typeof useMapElders>
    const app = createApp(
      defineComponent({
        setup() {
          result = useMapElders({
            elders: pageElders,
            loading: ref(false),
            isAmapLevel: ref(false),
            isMapReady: () => false,
            renderVisiblePoints: vi.fn(),
          })
          onMounted(result.load)
          return () => null
        },
      }),
    )
    app.mount(document.createElement('div'))
    await vi.waitFor(() => expect(pageElders.value).toEqual([elder]))

    expect(result.loaded.value).toBe(true)
    expect(mockRequestGet).toHaveBeenCalledWith('/map/elders')
    app.unmount()
  })
})
