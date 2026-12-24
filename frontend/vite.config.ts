import { fileURLToPath, URL } from 'node:url'
import { existsSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'

import { defineConfig, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'
import vueDevTools from 'vite-plugin-vue-devtools'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

const REGISTRY_FILE = fileURLToPath(new URL('./src/config/videoRegistry.json', import.meta.url))
// 项目根目录（仓库根），用于解析 videoRegistry.json 中"相对项目根"的路径
const PROJECT_ROOT = fileURLToPath(new URL('..', import.meta.url))

/**
 * 跌倒检测算法服务的 API Key。
 * 优先读进程环境变量，其次读 algorithm/.env，由代理在服务端注入 X-API-Key，
 * 避免把密钥打进前端产物（构建后任何人都能看到）。
 */
function resolveFallApiKeyHeaders(): Record<string, string> {
  const fromEnv = process.env.FALL_API_KEY?.trim()
  if (fromEnv) return { 'X-API-Key': fromEnv }
  try {
    const envPath = fileURLToPath(new URL('../algorithm/.env', import.meta.url))
    if (!existsSync(envPath)) return {}
    const matched = readFileSync(envPath, 'utf-8').match(/^FALL_API_KEY=(.*)$/m)
    const key = matched?.[1]?.trim()
    return key ? { 'X-API-Key': key } : {}
  } catch {
    return {}
  }
}
const ABSOLUTE_PATH_RE = /^([a-zA-Z]:[\\/]|\\\\|\/)/

/**
 * 代理目标地址。
 * 默认沿用 8080（后端）/ 8001（算法），可用 BACKEND_ORIGIN / ALGORITHM_ORIGIN 覆盖，
 * 便于改端口部署时不用改代码（scripts/start-all 会按实际端口注入这两个变量）。
 */
const BACKEND_ORIGIN = process.env.BACKEND_ORIGIN?.trim() || 'http://localhost:8080'
const ALGORITHM_ORIGIN = process.env.ALGORITHM_ORIGIN?.trim() || 'http://localhost:8001'
const ALGO_DEMO_ORIGIN = 'http://127.0.0.1:' + (process.env.ALGO_DEMO_PORT || '8091')

function createProxy() {
  return {
    '/api/fall-detection': {
      target: ALGORITHM_ORIGIN,
      changeOrigin: true,
      headers: resolveFallApiKeyHeaders(),
    },
    '/api/algo-demo': {
      target: ALGO_DEMO_ORIGIN,
      changeOrigin: true,
    },
    '/api': {
      target: BACKEND_ORIGIN,
      changeOrigin: true,
    },
    '/uploads': {
      target: BACKEND_ORIGIN,
      changeOrigin: true,
    },
  }
}

/**
 * 视频引用校验：启动开发服务器或构建时检查 videoRegistry.json 中登记的路径。
 * 只警告不中断，避免因缺少可选演示视频而阻塞开发。
 */
function videoRegistryGuard(): Plugin {
  return {
    name: 'video-registry-guard',
    buildStart() {
      let registry: { publicDir?: string; slots?: Record<string, { path?: string }> }

      try {
        registry = JSON.parse(readFileSync(REGISTRY_FILE, 'utf-8'))
      } catch (error) {
        this.warn(
          `[video] 无法读取视频引用记录 ${REGISTRY_FILE}：${(error as Error).message}`,
        )
        return
      }

      const publicPrefix = `${registry.publicDir ?? 'frontend/public'}/`

      for (const [slotId, slot] of Object.entries(registry.slots ?? {})) {
        const configured = (slot?.path ?? '').trim()
        if (!configured) continue

        if (ABSOLUTE_PATH_RE.test(configured)) {
          this.warn(`[video] 槽位 ${slotId} 使用了绝对路径，必须改为相对项目根目录：${configured}`)
          continue
        }

        const normalized = configured.replace(/\\/g, '/').replace(/^\.\//, '')
        if (!normalized.startsWith(publicPrefix)) {
          this.warn(`[video] 槽位 ${slotId} 的视频不在 ${publicPrefix} 下：${configured}`)
          continue
        }

        const absolute = resolve(PROJECT_ROOT, normalized)
        if (!existsSync(absolute)) {
          this.warn(
            `[video] 槽位 ${slotId} 的视频文件不存在：${configured}\n` +
              `        期望位置：${absolute}\n` +
              `        处理：放入该文件，或执行 node scripts/05-insert-video.mjs --file <路径> --slot ${slotId}`,
          )
        }
      }
    },
  }
}

// https://vite.dev/config/
export default defineConfig({
  plugins: [
    vue(),
    ...(process.env.ZX_VUE_DEVTOOLS === '1' ? [vueDevTools()] : []),
    videoRegistryGuard(),
    // main.ts 已全量引入 Element Plus 样式，避免懒加载每个组件时再生成样式依赖。
    AutoImport({
      resolvers: [ElementPlusResolver({ importStyle: false })],
    }),
    Components({
      resolvers: [ElementPlusResolver({ importStyle: false })],
    }),
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  optimizeDeps: {
    // 自动导入和懒加载的模块在首次扫描时不一定可见，提前与入口依赖一起优化。
    include: [
      'vue', 'vue-router', 'pinia', 'axios', 'vuedraggable',
      'element-plus', 'element-plus/es', 'element-plus/dist/locale/zh-cn.mjs',
      '@element-plus/icons-vue', 'echarts', '@amap/amap-jsapi-loader', 'three',
      'three/addons/lines/LineMaterial.js',
      'three/addons/lines/LineSegments2.js',
      'three/addons/lines/LineSegmentsGeometry.js',
    ],
  },
  server: {
    // HMR 配置：延长超时，避免打开多个页面后 WebSocket 断开导致页面刷新
    hmr: {
      timeout: 60000,
    },
    // 文件监听：排除 node_modules、.git、视频大文件与编辑临时目录，减少监听文件数量并避免 Windows 文件锁崩溃
    watch: {
      ignored: ['**/node_modules/**', '**/.git/**', '**/src/video/**', '**/*.tmpdir/**'],
    },
    // 代理配置：解决跨域问题
    proxy: createProxy(),
  },
  preview: {
    port: 4173,
    proxy: createProxy(),
  },
  build: {
    // 阶段一资源分析需要稳定的入口、动态入口及其依赖关系清单。
    // manifest 不参与运行时逻辑，仅作为构建产物审计数据。
    manifest: true,
  },
})
