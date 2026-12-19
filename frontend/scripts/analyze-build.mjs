import { readFile, stat } from 'node:fs/promises'
import { join, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = dirname(fileURLToPath(import.meta.url))
const dist = join(root, '..', 'dist')
const manifestPath = join(dist, '.vite', 'manifest.json')

const manifest = JSON.parse(await readFile(manifestPath, 'utf8'))
const routeEntries = (await Promise.all(Object.entries(manifest)
  .filter(([key, value]) => value.isDynamicEntry && key.startsWith('src/views/'))
  .map(async ([key, value]) => ({
    routeSource: key.replace(/^src\/views\//, ''),
    file: value.file,
    bytes: (await stat(join(dist, value.file))).size,
    imports: value.imports ?? [],
    css: value.css ?? [],
  }))))
  .sort((a, b) => b.bytes - a.bytes)

const important = Object.entries(manifest)
  .filter(([key, value]) => /echarts|geo-|ScreenMap|city-360100|index-.*\.js|router-.*\.js/.test(value.file))
  .map(async ([key, value]) => ({
    key,
    file: value.file,
    bytes: (await stat(join(dist, value.file))).size,
    isDynamicEntry: Boolean(value.isDynamicEntry),
  }))

console.log(JSON.stringify({ routeEntries, important: await Promise.all(important) }, null, 2))
