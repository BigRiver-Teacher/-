import * as THREE from 'three'
import { LineMaterial } from 'three/addons/lines/LineMaterial.js'
import { LineSegments2 } from 'three/addons/lines/LineSegments2.js'
import { LineSegmentsGeometry } from 'three/addons/lines/LineSegmentsGeometry.js'
import type { Coordinate, DemGrid, GeoCollection, GeoFeature } from '@/assets/geo'
import type { RegionStat } from '@/utils/screenRegions'
import {
  buildRegionShapes,
  collectBoundarySegments,
  createProjection,
  regionAnchor,
  shapeSegments,
  type MapBounds,
  type MapProjection,
  type RegionShape,
  type Segment,
  type XY,
} from '@/utils/screenGeo'
import {
  buildTerrainField,
  paintTerrain,
  regionIndexAt,
  terrainHeight,
  type TerrainField,
} from './terrain'

export type MapLevel = 'country' | 'province' | 'city'

/** 底座下沿高度；地表最低处为 0，侧壁从这里一直包到真实地形边缘 */
const BASE_Y = -0.1
/** 最高山体在场景中的抬升量；市级地图范围小，略加大以保留起伏 */
const RELIEF: Record<MapLevel, number> = { country: 0.13, province: 0.15, city: 0.17 }
/**
 * 悬停区域在自身地表之上的额外抬升量。
 * 单位是场景单位：整张图最长边固定为 2，所以 0.058 ≈ 图幅宽度的 3%。
 * 原值 0.022 在大屏上几乎看不出来，这里按约 2.6 倍加大；调幅度只改这张表即可。
 * 上限提示：不要超过同层 RELIEF 的一半，否则整块区域会像被拔起来而不是"浮起"。
 */
const HOVER_LIFT: Record<MapLevel, number> = { country: 0.062, province: 0.058, city: 0.055 }
/** 主图不画的南海诸岛纬度分界：海南岛主岛从 18.1° 起，西沙/南沙碎岛都在 17.5° 以下 */
const SOUTH_SEA_LAT = 17.5
const GRID_SEGMENTS = 360
const PICK_STEP = 4
const CAMERA_ELEVATION = 52
const WALL_STREAKS = 9
const FLIGHT_MS = 850

interface CameraView {
  center: Coordinate
  halfHeight: number
  elevation: number
  targetHeight: number
  longitudeScale: number
}

interface CameraFlight {
  start: number
  from: CameraView
  to: (aspect: number) => CameraView
  handoff: number
  build: (() => void) | null
  finish: () => void
}

function smoothStep(t: number) {
  const x = THREE.MathUtils.clamp(t, 0, 1)
  return x * x * (3 - 2 * x)
}

function fittedView(projection: MapProjection, relief: number, aspect: number): CameraView {
  const angle = THREE.MathUtils.degToRad(CAMERA_ELEVATION)
  const { width, height } = projection.bounds
  const projectedHeight = height * Math.sin(angle) + (relief - BASE_Y) * Math.cos(angle)
  const center = projection.unproject(0, 0)
  return {
    center,
    halfHeight: Math.max(projectedHeight, width / aspect) * 0.58 * projection.degreesPerUnit,
    elevation: CAMERA_ELEVATION,
    targetHeight: (BASE_Y + relief) * 0.5 * projection.degreesPerUnit,
    longitudeScale: 1 / Math.cos(THREE.MathUtils.degToRad(center[1])),
  }
}

export interface MapLabelAnchor {
  adcode: string
  name: string
  stat: RegionStat
  x: number
  y: number
}

interface RegionEntry {
  id: number
  adcode: string
  name: string
  shape: RegionShape
  anchor: XY
  stat: RegionStat
}

interface CachedTerrain {
  field: TerrainField
  colors: Uint8Array
}

interface Disposable {
  dispose(): void
}

// The four-entry DEM LRU owns grid lifetimes. Eviction also releases the baked arrays.
const terrainCache = new WeakMap<DemGrid, CachedTerrain>()

const TERRAIN_VERTEX = /* glsl */ `
  uniform sampler2D regionMap;
  uniform float hoverId;
  uniform float hoverMix;
  uniform float hoverLift;
  /** 编号图单个 texel 的 uv 尺寸，用来判断顶点是否紧贴区域边界 */
  uniform vec2 regionTexel;
  varying vec2 vUv;

  float hoverMask(vec2 uv) {
    float id = floor(texture2D(regionMap, uv).r * 255.0 + 0.5);
    return 1.0 - step(0.5, abs(id - hoverId));
  }

  void main() {
    vUv = uv;
    vec3 pos = position;
    if (hoverId > 0.5 && hoverMix > 0.01) {
      // 边界上的顶点保持原高（倒角），这样烘焙好的分界线不会被抬起的顶面埋掉，
      // 抬升从区域内部一格开始，看上去像一块被轻轻抬起的浅台面。
      if (hoverMask(uv) > 0.5) {
        vec2 texel = regionTexel * 2.0;
        float bevel = min(
          min(hoverMask(uv + vec2(texel.x, 0.0)), hoverMask(uv - vec2(texel.x, 0.0))),
          min(hoverMask(uv + vec2(0.0, texel.y)), hoverMask(uv - vec2(0.0, texel.y)))
        );
        pos.y += bevel * hoverMix * hoverLift;
      }
    }
    gl_Position = projectionMatrix * modelViewMatrix * vec4(pos, 1.0);
  }
`

/** 区域编号图逐像素裁出省/市轮廓，并按编号给悬停、选中区域提亮 */
const TERRAIN_FRAGMENT = /* glsl */ `
  uniform sampler2D colorMap;
  uniform sampler2D regionMap;
  uniform float hoverId;
  uniform float hoverMix;
  uniform float selectId;
  uniform float pulse;
  /** 1 = 该层没有高程数据，只做纯视觉明暗补偿，不伪造地形 */
  uniform float flatShade;
  varying vec2 vUv;

  void main() {
    float id = floor(texture2D(regionMap, vUv).r * 255.0 + 0.5);
    if (id < 0.5) discard;

    vec3 color = texture2D(colorMap, vUv).rgb;
    if (flatShade > 0.5) {
      // 高程加载失败，仅做视觉明暗补偿：中心极轻微提亮、四周压暗形成内阴影，
      // 让平板看起来有体积感（数值很轻，避免变成"聚光灯"）。
      vec2 offset = (vUv - vec2(0.5)) * vec2(0.86, 1.0);
      float radial = smoothstep(0.02, 1.0, clamp(length(offset) * 1.9, 0.0, 1.0));
      color *= 1.08 - 0.16 * radial;
    }

    float selected = 1.0 - step(0.5, abs(id - selectId));
    float hovered = (1.0 - step(0.5, abs(id - hoverId))) * hoverMix * (1.0 - selected);
    color *= 1.0 + hovered * 0.14 + selected * (0.2 + pulse * 0.05);
    color += vec3(0.0, 0.018, 0.024) * (hovered + selected * 1.3);

    gl_FragColor = vec4(color, 1.0);
    #include <colorspace_fragment>
  }
`

function emptyStat(adcode: string, name: string): RegionStat {
  return {
    adcode,
    name,
    approved: 0,
    pending: 0,
    warnings: 0,
    pendingCreate: 0,
    pendingDispose: 0,
  }
}

type RawRing = XY[]

/** 环的最高纬度：用来把南海诸岛的碎岛环摘出去 */
function ringMaxLat(ring: RawRing): number {
  let max = -90
  for (const point of ring) if (point[1] > max) max = point[1]
  return max
}

/**
 * 主图剔除南海诸岛：一是 adcode 为 100000_JD 的"南海九段线"，
 * 二是海南省内纬度低于 17.5° 的西沙/南沙碎岛环（原始数据里海南是 133 个多边形，
 * 其中 129 个是这些碎岛，画出来就是一长串发光圆点）。
 * 不改动 GeoJSON 源文件，只在这里产出过滤后的副本：主图只保留大陆、海南岛主岛与台湾岛。
 * 过滤放在投影之前，顺带收紧投影边界——否则南沙会把整张图按纬度拉长，大陆只剩中间一小条。
 * 南海诸岛改由右下角的 Canvas 2D 插图（SouthSeaInset.vue）单独呈现。
 */
function withoutSouthSea(geo: GeoCollection): GeoCollection {
  const features: GeoFeature[] = []
  for (const feature of geo.features) {
    if (!feature.properties.name || String(feature.properties.adcode).includes('_JD')) continue
    const geometry = feature.geometry as { type?: string; coordinates?: unknown } | null
    if (geometry?.type !== 'MultiPolygon') {
      features.push(feature)
      continue
    }
    const polygons = (geometry.coordinates as RawRing[][]).filter(
      (polygon) => ringMaxLat(polygon[0]) >= SOUTH_SEA_LAT,
    )
    if (!polygons.length) continue
    features.push({ ...feature, geometry: { type: 'MultiPolygon', coordinates: polygons } })
  }
  return { type: 'FeatureCollection', features }
}

/** 侧壁竖向渐变：顶边是一道很淡的青蓝，向下沉入深墨蓝，并带少量竖向流光 */
function createSideTexture() {
  const canvas = document.createElement('canvas')
  canvas.width = 64
  canvas.height = 256
  const context = canvas.getContext('2d')
  if (!context) throw new Error('当前浏览器不支持 Canvas 2D，无法生成地图侧壁纹理')

  const gradient = context.createLinearGradient(0, 0, 0, 256)
  // 挤出侧面用比顶面更深一档的同色系：弱化"描边 + 面"的对比，避免霓虹感；
  // 顶面提亮后侧壁也同步抬亮一档，深色背景下才有体积层次
  gradient.addColorStop(0, '#93bccb')
  gradient.addColorStop(0.1, '#5c93a8')
  gradient.addColorStop(0.34, '#356577')
  gradient.addColorStop(0.7, '#1c3d4b')
  gradient.addColorStop(1, '#0c2029')
  context.fillStyle = gradient
  context.fillRect(0, 0, 64, 256)

  for (let index = 0; index < 18; index += 1) {
    const x = (index * 37) % 64
    context.fillStyle = `rgba(150, 190, 205, ${0.02 + (index % 3) * 0.008})`
    context.fillRect(x, 0, 1 + (index % 2), 256)
  }

  const texture = new THREE.CanvasTexture(canvas)
  texture.colorSpace = THREE.SRGBColorSpace
  texture.wrapS = THREE.RepeatWrapping
  texture.wrapT = THREE.ClampToEdgeWrapping
  return texture
}

function createShadowTexture() {
  const canvas = document.createElement('canvas')
  canvas.width = 256
  canvas.height = 256
  const context = canvas.getContext('2d')
  if (!context) throw new Error('当前浏览器不支持 Canvas 2D，无法生成地图投影')

  const gradient = context.createRadialGradient(128, 128, 12, 128, 128, 124)
  // 舞台透明后透出的是大屏深色底，落影改回深蓝黑，保证地图主体有"托起"的感觉
  gradient.addColorStop(0, 'rgba(1, 6, 14, 0.62)')
  gradient.addColorStop(0.55, 'rgba(2, 10, 22, 0.3)')
  gradient.addColorStop(1, 'rgba(2, 10, 22, 0)')
  context.fillStyle = gradient
  context.fillRect(0, 0, 256, 256)

  const texture = new THREE.CanvasTexture(canvas)
  texture.colorSpace = THREE.SRGBColorSpace
  return texture
}

function loadTerrain(
  shapes: RegionShape[],
  projection: MapProjection,
  dem: DemGrid | null,
): CachedTerrain {
  const cached = dem && terrainCache.get(dem)
  if (cached) return cached
  const field = buildTerrainField(shapes, projection, dem)
  const terrain = { field, colors: paintTerrain(field) }
  if (dem) terrainCache.set(dem, terrain)
  return terrain
}

export class ScreenMapScene {
  private readonly renderer: THREE.WebGLRenderer
  private readonly scene = new THREE.Scene()
  private readonly camera = new THREE.OrthographicCamera(-1, 1, 1, -1, 0.1, 40)
  private readonly contentGroup = new THREE.Group()
  private readonly selectionGroup = new THREE.Group()
  private readonly entries = new Map<string, RegionEntry>()
  private readonly entryById: RegionEntry[] = []
  private readonly stats = new Map<string, RegionStat>()
  private readonly sideTexture: THREE.Texture
  private readonly wallMaterial: THREE.MeshBasicMaterial
  private readonly raycaster = new THREE.Raycaster()
  private readonly pointer = new THREE.Vector2()
  private readonly clock = new THREE.Clock()
  private readonly lineMaterials: LineMaterial[] = []
  private readonly contentResources: Disposable[] = []
  private readonly selectionResources: Disposable[] = []

  private field: TerrainField | null = null
  private relief = RELIEF.province
  private hoverLift = HOVER_LIFT.province
  /** 该层是否只有纯视觉明暗补偿（没有高程数据） */
  private flatShade = 0
  private gridCell = 0.01
  private terrainMaterial: THREE.ShaderMaterial | null = null
  private pickMesh: THREE.Mesh | null = null
  private selectionGlow: LineMaterial | null = null
  private selectedCode: string | null = null
  private hoverCode: string | null = null
  private hoverMix = 0
  private width = 1
  private height = 1
  private frame = 0
  private disposed = false
  private projection: MapProjection | null = null
  private cameraView: CameraView | null = null
  private flight: CameraFlight | null = null

  constructor(container: HTMLElement) {
    this.width = Math.max(1, container.clientWidth)
    this.height = Math.max(1, container.clientHeight)

    this.renderer = new THREE.WebGLRenderer({
      antialias: true,
      alpha: true,
      powerPreference: 'high-performance',
    })
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    this.renderer.setSize(this.width, this.height, false)
    // 透明清屏：背景交给底层 CSS 渐变，渲染器不画任何背景色
    this.renderer.setClearColor(0x000000, 0)
    this.renderer.outputColorSpace = THREE.SRGBColorSpace
    container.appendChild(this.renderer.domElement)

    this.scene.add(this.contentGroup, this.selectionGroup)
    this.sideTexture = createSideTexture()
    this.wallMaterial = new THREE.MeshBasicMaterial({
      map: this.sideTexture,
      side: THREE.DoubleSide,
      toneMapped: false,
    })

    this.frame = requestAnimationFrame(this.animate)
  }

  setData(geo: GeoCollection, level: MapLevel, dem: DemGrid | null): Promise<void> {
    this.flight?.finish()
    this.flight = null
    this.setHover(null)

    // 剔除南海诸岛后再计算主图视野，角标单独显示完整岛屿。
    const trimmed = level === 'country' ? withoutSouthSea(geo) : geo
    const projection = createProjection(trimmed)
    // 起飞前准备编号图和边界，镜头飞行中只切换绘制所需的网格。
    const shapes = buildRegionShapes(trimmed.features, projection).filter(
      (shape) => shape.polygons.length > 0,
    )
    const terrain = loadTerrain(shapes, projection, dem)
    const boundaries = collectBoundarySegments(shapes)
    const build = () => this.buildContent(projection, shapes, terrain, boundaries, level, !!dem)
    const to = (aspect: number) => fittedView(projection, RELIEF[level], aspect)
    const target = to(this.width / this.height)
    const from = this.cameraView
    if (
      !from ||
      (from.center[0] === target.center[0] &&
        from.center[1] === target.center[1] &&
        from.halfHeight === target.halfHeight) ||
      window.matchMedia('(prefers-reduced-motion: reduce)').matches
    ) {
      build()
      this.applyCamera(target)
      this.renderer.render(this.scene, this.camera)
      return Promise.resolve()
    }

    // 在两张地形上用同一个经纬度和地理尺度取景，先靠近子区再切换细节。
    return new Promise((finish) => {
      this.flight = {
        start: performance.now(),
        from,
        to,
        handoff: from.halfHeight > target.halfHeight ? 0.8 : 0.2,
        build,
        finish,
      }
    })
  }

  private buildContent(
    projection: MapProjection,
    shapes: RegionShape[],
    terrain: CachedTerrain,
    { all, outer }: ReturnType<typeof collectBoundarySegments>,
    level: MapLevel,
    hasElevation: boolean,
  ) {
    this.clearContent()

    this.projection = projection
    this.field = terrain.field
    this.relief = RELIEF[level]
    this.hoverLift = HOVER_LIFT[level]
    this.flatShade = hasElevation ? 0 : 1
    this.gridCell = Math.max(projection.bounds.width, projection.bounds.height) / GRID_SEGMENTS

    shapes.forEach((shape, index) => {
      const adcode = String(shape.feature.properties.adcode)
      const name = shape.feature.properties.name
      const entry: RegionEntry = {
        id: index + 1,
        adcode,
        name,
        shape,
        anchor: regionAnchor(shape, projection),
        stat: this.stats.get(adcode) ?? emptyStat(adcode, name),
      }
      this.entries.set(adcode, entry)
      this.entryById.push(entry)
    })

    this.buildTerrainMesh(terrain)
    this.buildWalls(outer)
    this.buildBoundaryLines(all, outer)
    this.buildShadow(projection.bounds)
    this.setSelected(this.selectedCode)
  }

  setStats(stats: RegionStat[]) {
    this.stats.clear()
    for (const stat of stats) this.stats.set(stat.adcode, stat)
    for (const entry of this.entries.values()) {
      entry.stat = this.stats.get(entry.adcode) ?? emptyStat(entry.adcode, entry.name)
    }
  }

  setSelected(code: string | null) {
    this.selectedCode = code
    this.clearSelection()

    const entry = code ? this.entries.get(code) : undefined
    if (this.terrainMaterial) this.terrainMaterial.uniforms.selectId.value = entry?.id ?? 0
    if (!entry) return

    const segments = shapeSegments(entry.shape)
    const glow = this.createLineMaterial(this.selectionResources, {
      color: 0x3fe8ff,
      linewidth: 7,
      opacity: 0.12,
      blending: THREE.AdditiveBlending,
    })
    const core = this.createLineMaterial(this.selectionResources, {
      color: 0x9cf6ff,
      linewidth: 1.8,
      opacity: 0.9,
      blending: THREE.AdditiveBlending,
    })
    this.selectionGlow = glow
    this.addLines(segments, glow, this.selectionGroup, this.selectionResources, 5, this.draped(0.008))
    this.addLines(segments, core, this.selectionGroup, this.selectionResources, 6, this.draped(0.01))
  }

  setHover(code: string | null) {
    if (this.hoverCode === code) return
    this.hoverCode = code
    this.hoverMix = 0
    this.applyHover()
  }

  resize(width: number, height: number) {
    if (width <= 0 || height <= 0) return
    this.width = width
    this.height = height
    this.renderer.setSize(width, height, false)
    for (const material of this.lineMaterials) material.resolution.set(width, height)
    if (this.flight && this.cameraView) this.applyCamera(this.cameraView)
    else if (this.projection) {
      this.applyCamera(fittedView(this.projection, this.relief, width / height))
    }
    this.renderer.render(this.scene, this.camera)
  }

  getLabels(): MapLabelAnchor[] {
    this.camera.updateMatrixWorld()
    const vector = new THREE.Vector3()
    return this.entryById.map((entry) => {
      vector
        .set(entry.anchor[0], this.heightAt(entry.anchor) + 0.015, -entry.anchor[1])
        .project(this.camera)
      return {
        adcode: entry.adcode,
        name: entry.name,
        stat: entry.stat,
        x: (vector.x * 0.5 + 0.5) * this.width,
        y: (-vector.y * 0.5 + 0.5) * this.height,
      }
    })
  }

  /** 正交相机下屏幕横向每像素对应的实地千米数；地图数据尚未就绪时为 null */
  kmPerPixel(): number | null {
    if (!this.field) return null
    return (((this.camera.right - this.camera.left) / this.width) * this.field.metersPerUnit) / 1000
  }

  pick(clientX: number, clientY: number): RegionStat | null {
    if (this.flight) return null
    const rect = this.renderer.domElement.getBoundingClientRect()
    if (!this.pickMesh || !this.field || !rect.width || !rect.height) return null

    this.pointer.set(
      ((clientX - rect.left) / rect.width) * 2 - 1,
      -((clientY - rect.top) / rect.height) * 2 + 1,
    )
    this.camera.updateMatrixWorld()
    this.raycaster.setFromCamera(this.pointer, this.camera)
    const hit = this.raycaster.intersectObject(this.pickMesh, false)[0]
    if (!hit) return null
    const id = regionIndexAt(this.field, hit.point.x, -hit.point.z)
    return id ? this.entryById[id - 1].stat : null
  }

  dispose() {
    this.disposed = true
    this.flight?.finish()
    this.flight = null
    cancelAnimationFrame(this.frame)
    this.clearContent()
    this.wallMaterial.dispose()
    this.sideTexture.dispose()
    this.renderer.dispose()
    this.renderer.forceContextLoss()
    this.renderer.domElement.remove()
  }

  private animate = () => {
    if (this.disposed) return
    const delta = Math.min(this.clock.getDelta(), 0.05)
    const elapsed = this.clock.elapsedTime
    const pulse = (Math.sin(elapsed * 2.4) + 1) / 2

    if (this.flight) this.advanceFlight(this.flight)

    // 悬停抬升的缓动：指数逼近 1，抬升幅度 2.6 倍后仍有约 0.25s 的柔和过渡，不会瞬跳
    this.hoverMix += (1 - this.hoverMix) * Math.min(1, delta * 8)
    if (this.terrainMaterial) {
      this.terrainMaterial.uniforms.hoverMix.value = this.hoverMix
      this.terrainMaterial.uniforms.pulse.value = pulse
    }
    if (this.selectionGlow) this.selectionGlow.opacity = 0.08 + pulse * 0.08

    this.renderer.render(this.scene, this.camera)
    this.frame = requestAnimationFrame(this.animate)
  }

  private advanceFlight(flight: CameraFlight) {
    const now = performance.now()
    const progress = Math.min(1, (now - flight.start) / FLIGHT_MS)
    if (flight.build && progress >= flight.handoff) {
      flight.build()
      flight.build = null
      flight.start += performance.now() - now
    }
    const target = flight.to(this.width / this.height)
    const zoom = smoothStep(progress)
    const pan =
      flight.handoff > 0.5
        ? smoothStep(progress / 0.82)
        : smoothStep((progress - 0.18) / 0.82)
    this.applyCamera({
      center: [
        THREE.MathUtils.lerp(flight.from.center[0], target.center[0], pan),
        THREE.MathUtils.lerp(flight.from.center[1], target.center[1], pan),
      ],
      halfHeight: flight.from.halfHeight * (target.halfHeight / flight.from.halfHeight) ** zoom,
      elevation:
        THREE.MathUtils.lerp(flight.from.elevation, target.elevation, zoom) +
        16 * Math.sin(Math.PI * zoom) ** 2,
      targetHeight: THREE.MathUtils.lerp(flight.from.targetHeight, target.targetHeight, zoom),
      longitudeScale: THREE.MathUtils.lerp(flight.from.longitudeScale, target.longitudeScale, zoom),
    })
    if (progress >= 1) {
      this.flight = null
      flight.finish()
    }
  }

  private heightAt(point: XY) {
    if (!this.field) return 0
    return this.relief * terrainHeight(this.field, point[0], point[1])
  }

  private hoverLiftAt(point: XY) {
    if (!this.field || !this.hoverCode || this.hoverMix < 0.01) return 0
    const entry = this.entries.get(this.hoverCode)
    if (!entry) return 0
    const id = regionIndexAt(this.field, point[0], point[1])
    return id === entry.id ? this.hoverMix * this.hoverLift : 0
  }

  private draped(lift: number) {
    return (point: XY) => this.heightAt(point) + lift + this.hoverLiftAt(point)
  }

  private applyHover() {
    const entry = this.hoverCode ? this.entries.get(this.hoverCode) : undefined
    if (this.terrainMaterial) this.terrainMaterial.uniforms.hoverId.value = entry?.id ?? 0
    this.renderer.domElement.style.cursor = entry ? 'pointer' : 'default'
  }

  private applyCamera(view: CameraView) {
    if (!this.projection) return
    this.cameraView = view
    const aspect = this.width / this.height
    const [x, y] = this.projection.project(...view.center)
    const unit = this.projection.degreesPerUnit
    const target = new THREE.Vector3(x, view.targetHeight / unit, -y)
    const elevation = THREE.MathUtils.degToRad(view.elevation)
    const direction = new THREE.Vector3(0, Math.sin(elevation), Math.cos(elevation))
    this.camera.position.copy(target).addScaledVector(direction, 12)
    this.camera.up.set(0, 1, 0)
    this.camera.lookAt(target)
    this.camera.updateMatrixWorld()

    const [, latitude] = this.projection.unproject(0, 0)
    const visibleHalfHeight = view.halfHeight / unit
    const visibleHalfWidth =
      visibleHalfHeight * aspect * view.longitudeScale * Math.cos(THREE.MathUtils.degToRad(latitude))
    this.camera.left = -visibleHalfWidth
    this.camera.right = visibleHalfWidth
    this.camera.top = visibleHalfHeight
    this.camera.bottom = -visibleHalfHeight
    this.camera.updateProjectionMatrix()
  }

  /** 规则网格按真实高程抬升；只保留覆盖区域的格子，轮廓由片元着色器按编号图精确裁切 */
  private createGridGeometry(cols: number, rows: number) {
    const field = this.field as TerrainField
    const { minX, minY, width, height } = field.bounds
    const vertexCount = (cols + 1) * (rows + 1)
    const positions = new Float32Array(vertexCount * 3)
    const uvs = new Float32Array(vertexCount * 2)
    const inside = new Uint8Array(vertexCount)

    for (let row = 0; row <= rows; row += 1) {
      for (let col = 0; col <= cols; col += 1) {
        const index = row * (cols + 1) + col
        const point: XY = [minX + (col / cols) * width, minY + (row / rows) * height]
        positions[index * 3] = point[0]
        positions[index * 3 + 1] = this.heightAt(point)
        positions[index * 3 + 2] = -point[1]
        uvs[index * 2] = col / cols
        uvs[index * 2 + 1] = row / rows
        inside[index] = regionIndexAt(field, point[0], point[1]) ? 1 : 0
      }
    }

    const indices: number[] = []
    for (let row = 0; row < rows; row += 1) {
      for (let col = 0; col < cols; col += 1) {
        const a = row * (cols + 1) + col
        const b = a + 1
        const c = a + cols + 1
        const d = c + 1
        const centerInside = regionIndexAt(
          field,
          minX + ((col + 0.5) / cols) * width,
          minY + ((row + 0.5) / rows) * height,
        )
        if (!inside[a] && !inside[b] && !inside[c] && !inside[d] && !centerInside) continue
        indices.push(a, b, c, b, d, c)
      }
    }

    const geometry = new THREE.BufferGeometry()
    geometry.setAttribute('position', new THREE.BufferAttribute(positions, 3))
    geometry.setAttribute('uv', new THREE.BufferAttribute(uvs, 2))
    geometry.setIndex(indices)
    geometry.computeBoundingSphere()
    return geometry
  }

  private buildTerrainMesh(terrain: CachedTerrain) {
    const { field } = terrain
    const colorMap = new THREE.DataTexture(terrain.colors, field.cols, field.rows)
    colorMap.colorSpace = THREE.SRGBColorSpace
    colorMap.magFilter = THREE.LinearFilter
    colorMap.minFilter = THREE.LinearMipmapLinearFilter
    colorMap.generateMipmaps = true
    colorMap.anisotropy = this.renderer.capabilities.getMaxAnisotropy()
    colorMap.needsUpdate = true

    const regionMap = new THREE.DataTexture(
      field.regions,
      field.cols,
      field.rows,
      THREE.RedFormat,
      THREE.UnsignedByteType,
    )
    regionMap.unpackAlignment = 1
    regionMap.needsUpdate = true

    this.terrainMaterial = new THREE.ShaderMaterial({
      uniforms: {
        colorMap: { value: colorMap },
        regionMap: { value: regionMap },
        hoverId: { value: 0 },
        hoverMix: { value: 0 },
        hoverLift: { value: this.hoverLift },
        regionTexel: { value: new THREE.Vector2(1 / field.cols, 1 / field.rows) },
        selectId: { value: 0 },
        pulse: { value: 0 },
        flatShade: { value: this.flatShade },
      },
      vertexShader: TERRAIN_VERTEX,
      fragmentShader: TERRAIN_FRAGMENT,
    })

    const longest = Math.max(field.bounds.width, field.bounds.height)
    const cols = Math.max(8, Math.round((GRID_SEGMENTS * field.bounds.width) / longest))
    const rows = Math.max(8, Math.round((GRID_SEGMENTS * field.bounds.height) / longest))
    const surface = this.createGridGeometry(cols, rows)
    const mesh = new THREE.Mesh(surface, this.terrainMaterial)
    mesh.renderOrder = 1
    this.contentGroup.add(mesh)

    const pickGeometry = this.createGridGeometry(
      Math.ceil(cols / PICK_STEP),
      Math.ceil(rows / PICK_STEP),
    )
    this.pickMesh = new THREE.Mesh(pickGeometry, this.wallMaterial)
    this.pickMesh.visible = false
    this.contentGroup.add(this.pickMesh)

    this.contentResources.push(colorMap, regionMap, this.terrainMaterial, surface, pickGeometry)
  }

  /** 外轮廓逐段立起侧壁，顶边贴着真实山体高度，底边统一落在底座 */
  private buildWalls(outer: Segment[]) {
    const positions: number[] = []
    const uvs: number[] = []
    let along = 0

    for (const [a, b] of outer) {
      const topA = this.heightAt(a) + 0.002
      const topB = this.heightAt(b) + 0.002
      const length = Math.hypot(b[0] - a[0], b[1] - a[1])
      const u0 = along * WALL_STREAKS
      const u1 = (along + length) * WALL_STREAKS
      along += length

      positions.push(
        a[0], BASE_Y, -a[1], b[0], BASE_Y, -b[1], b[0], topB, -b[1],
        a[0], BASE_Y, -a[1], b[0], topB, -b[1], a[0], topA, -a[1],
      )
      uvs.push(u0, 0, u1, 0, u1, 1, u0, 0, u1, 1, u0, 1)
    }

    const geometry = new THREE.BufferGeometry()
    geometry.setAttribute('position', new THREE.Float32BufferAttribute(positions, 3))
    geometry.setAttribute('uv', new THREE.Float32BufferAttribute(uvs, 2))
    const walls = new THREE.Mesh(geometry, this.wallMaterial)
    this.contentGroup.add(walls)
    this.contentResources.push(geometry)
  }

  /**
   * 分界线分四档，全部改为低饱和青蓝（#5f9fbf 同色系）：
   * 内部界线走正常混合、几乎不发光；外轮廓只保留一层很淡的辉光；
   * 线宽与不透明度都比原先（#9dfff0 / 0xc8fdff 高亮青色）明显收敛。
   */
  private buildBoundaryLines(all: Segment[], outer: Segment[]) {
    const resources = this.contentResources
    const group = this.contentGroup
    const base = () => BASE_Y + 0.002

    const border = this.createLineMaterial(resources, {
      color: 0x5a93ad,
      linewidth: 0.9,
      opacity: 0.5,
      blending: THREE.NormalBlending,
    })
    this.addLines(all, border, group, resources, 2, this.draped(0.004))

    const glowWide = this.createLineMaterial(resources, {
      color: 0x5f9fbf,
      linewidth: 8,
      opacity: 0.07,
      blending: THREE.AdditiveBlending,
    })
    this.addLines(outer, glowWide, group, resources, 2, this.draped(0.004))

    const glow = this.createLineMaterial(resources, {
      color: 0x6fb2cf,
      linewidth: 3.4,
      opacity: 0.12,
      blending: THREE.AdditiveBlending,
    })
    this.addLines(outer, glow, group, resources, 3, this.draped(0.005))

    const core = this.createLineMaterial(resources, {
      color: 0x9dc4d4,
      linewidth: 1,
      opacity: 0.62,
      blending: THREE.AdditiveBlending,
    })
    this.addLines(outer, core, group, resources, 4, this.draped(0.006))

    const baseGlow = this.createLineMaterial(resources, {
      color: 0x35647d,
      linewidth: 10,
      opacity: 0.08,
      blending: THREE.AdditiveBlending,
    })
    this.addLines(outer, baseGlow, group, resources, 1, base)

    const baseCore = this.createLineMaterial(resources, {
      color: 0x4b8aa6,
      linewidth: 1.1,
      opacity: 0.38,
      blending: THREE.AdditiveBlending,
    })
    this.addLines(outer, baseCore, group, resources, 1, base)
  }

  /** 线段按地形网格间距细分后再贴地，避免长边穿进山体 */
  private addLines(
    segments: Segment[],
    material: LineMaterial,
    group: THREE.Group,
    resources: Disposable[],
    renderOrder: number,
    heightOf: (point: XY) => number,
  ) {
    if (!segments.length) return
    const positions: number[] = []
    for (const [a, b] of segments) {
      const pieces = Math.max(1, Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / this.gridCell))
      let previous: XY = a
      for (let step = 1; step <= pieces; step += 1) {
        const t = step / pieces
        const next: XY = [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t]
        positions.push(
          previous[0], heightOf(previous), -previous[1],
          next[0], heightOf(next), -next[1],
        )
        previous = next
      }
    }

    const geometry = new LineSegmentsGeometry()
    geometry.setPositions(positions)
    resources.push(geometry)

    const line = new LineSegments2(geometry, material)
    line.renderOrder = renderOrder
    group.add(line)
  }

  private createLineMaterial(
    resources: Disposable[],
    parameters: ConstructorParameters<typeof LineMaterial>[0],
  ) {
    const material = new LineMaterial({
      transparent: true,
      depthWrite: false,
      depthTest: true,
      ...parameters,
    })
    material.resolution.set(this.width, this.height)
    this.lineMaterials.push(material)
    resources.push(material)
    return material
  }

  private buildShadow(bounds: MapBounds) {
    const texture = createShadowTexture()
    const geometry = new THREE.PlaneGeometry(bounds.width * 1.55, bounds.height * 1.4)
    const material = new THREE.MeshBasicMaterial({
      map: texture,
      transparent: true,
      opacity: 0.5,
      depthWrite: false,
      toneMapped: false,
    })
    const shadow = new THREE.Mesh(geometry, material)
    shadow.rotation.x = -Math.PI / 2
    shadow.position.set(
      (bounds.minX + bounds.maxX) / 2,
      BASE_Y - 0.03,
      -(bounds.minY + bounds.maxY) / 2,
    )
    shadow.renderOrder = -1
    this.contentGroup.add(shadow)
    this.contentResources.push(texture, geometry, material)
  }

  private releaseResources(resources: Disposable[]) {
    for (const resource of resources) {
      resource.dispose()
      if (!(resource instanceof LineMaterial)) continue
      const index = this.lineMaterials.indexOf(resource)
      if (index >= 0) this.lineMaterials.splice(index, 1)
    }
    resources.length = 0
  }

  private clearSelection() {
    this.selectionGlow = null
    this.releaseResources(this.selectionResources)
    this.selectionGroup.clear()
  }

  private clearContent() {
    this.clearSelection()
    this.releaseResources(this.contentResources)
    this.contentGroup.clear()
    this.entries.clear()
    this.entryById.length = 0
    this.terrainMaterial = null
    this.pickMesh = null
    this.field = null
  }
}
