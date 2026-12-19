import AMapLoader from '@amap/amap-jsapi-loader'

/** 地址选址/校验共用的高德加载器：按需加载，不进入首屏 */
let loaderPromise: Promise<any> | null = null

export function loadAMap(plugins: string[] = ['AMap.Geocoder', 'AMap.PlaceSearch']): Promise<any> {
  const env = import.meta.env as unknown as Record<string, string | undefined>
  const key = env.VITE_AMAP_KEY || ''
  if (!key) return Promise.reject(new Error('未配置高德地图 Key'))

  ;(window as any)._AMapSecurityConfig = {
    securityJsCode: env.VITE_AMAP_SECURITY_CODE || '',
  }

  // 地图预览页可能已经加载过高德脚本，直接复用并补齐所需插件
  const existing = (window as any).AMap
  if (existing) {
    return new Promise((resolve) => {
      existing.plugin(plugins, () => resolve(existing))
    })
  }

  if (!loaderPromise) {
    loaderPromise = AMapLoader.load({ key, version: '2.0', plugins }).catch((err) => {
      loaderPromise = null
      throw err
    })
  }
  return loaderPromise
}
