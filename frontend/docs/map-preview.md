# 地图预览的资源与验证

入口为 /echart/map。沿用 /api/map/elders 和历史地址字段。没有新增数据库字段或调整档案选址组件。以下命令从 frontend 目录运行。

## 部署和覆盖

执行 npm run build，部署完整的 dist 目录。地图静态资源位于 [public/geo](../public/geo)，构建时随 Vite 原样复制。资源共约 252.5 MiB，部署时建议对 JSON 开启 gzip 或 Brotli，并同时更新索引、边界、PNG 和编码参数。文件名固定为行政区代码，避免将旧版本以永久缓存策略跨版本复用。浏览器只在地图页请求本地资源。高德底图和地址解析需要联网并配置 VITE_AMAP_KEY、VITE_AMAP_SECURITY_CODE。

本次使用 2026-12-21 获取的 DataV 快照。该日期是下载日期，不能作为行政区划生效日期。数据源可用边界数量见 [覆盖清单](../public/geo/coverage.json)。

| 层级 | 区域数量 | 行为 |
| --- | ---: | --- |
| 全国 | 1 | 展示 34 个省级行政区，南海诸岛单独绘制附图 |
| 省级 | 34 | 33 个有下级边界，直辖市、港澳可直接选择区级行政区 |
| 地级 | 333 | 329 个有下级边界 |
| 县级 | 2,870 | 含从 DataV 的 city 归类校正的 30 个省直辖县级单位。选中后按完整边界进入高德 |
| 江西省 | 11 市、100 县级 | 其中南昌市 9 个区县 |

台湾省、东莞市、中山市、儋州市、嘉峪关市只提供本级轮廓，进入三维图后可从提示条进入高德。省或市级区域列表包含被标签避让隐藏的全部行政区。边界请求失败时保留上一次成功的区域。高程异常时显示立体轮廓并可重试。三维场景按区域复用最近 4 份解码网格，离开或切换场景会释放纹理、材质和几何对象。

## 离线资源复建

日常开发及生产构建直接使用已有资源。需要更新地理数据时，使用 Python 3.10 或以上版本。

~~~powershell
python -m pip install -r scripts/requirements-geo.txt
python scripts/build_geo.py
python scripts/build_terrain.py
python scripts/verify_geo.py
~~~

- build_geo.py 从全国开始按层级获取 DataV 的下级集合。只有接口明确返回 404 且上级未声明子区域时，才复用本级轮廓。正常下级接口异常会中止构建。可用 --refresh 重新获取源文件。
- build_terrain.py 根据范围选择 Terrarium 层级。全国 Z6，省级 Z8–Z9，市级 Z9–Z11。下载缓存放在 .build-check/geo，不进入产品。此次共用 10,264 张不同的源瓦片。--jobs 可设置下载线程数，--download-only 只下载。--refresh 强制更新瓦片。失败项写入 .build-check/geo/failures.json，正常重跑即可续传。按区域比较脚本、输入、PNG 和元数据的摘要，跳过完整且未变化的结果。单区重建示例为 python scripts/build_terrain.py 360100 540100。单区更新后重新运行 verify_geo.py。
- verify_geo.py 离线遍历全部行政区，检查缺失或多余资源、父子关系、几何范围、中心范围、图片解码、尺寸、编码、海拔和江西覆盖，并生成 coverage.json。行政区撤并时请按核验报告确认变动和过期文件。生产构建完成后可运行 python scripts/verify_geo.py --root dist/geo。

### 高程与坐标

Terrarium 的米制海拔由 R × 256 + G + B / 256 − 32768 解码。按 DataV 与高德采用 GCJ-02 的假设，将经纬度网格像素中心近似反算到 WGS84，在 Web Mercator 瓦片上双线性采样，北侧为首行。保留原江西 Z9 高程中的有效像素，省界掩膜、截断和差异过大的位置采用原始瓦片。网格覆盖行政区包围框，显示时由多边形和内环裁剪。每张 PNG 最长边不超过 2048，灰度值 v 按 minElevation + (v / 255)² × (maxElevation − minElevation) 还原。清单中最小、最大海拔是网格编码范围，包含边界外的像素，不能作为行政区的实际极值。图面起伏和色阶为便于阅读做了夸张和归一化处理。

通过江西旧栅格有效样点对照与沿海区域抽样检查了坐标方向。源数据年代、岸线简化、狭小岛屿、垂直精度及近似坐标转换均可能造成局部偏差。该可视化不应用于测绘、权属或救援导航。

### 统计口径

- 按行政区索引从地址开头依次识别。允许省市简称后跟明确的下级，及唯一确定的区县名。同名、缺失、冲突和非标准片区保留在能确定的共同上级，提示下级归属待确认。只统计可确认的祖先路径，各级合计可能大于下级合计。
- 右侧统计、占比和人均指标使用同一批老人，专家和陪护各自按 ID 去重。未填写职称显示为未填写。明确信息不足以定位的老人仍计入人数，并在高德地图单列未定位数。
- 仅为选中地区的小区地址请求高德解析，检查结果行政区代码、坐标范围及多边形内外关系。地理编码超时和区县级模糊结果不落点。不将老人姓名或人员 ID 传入地理编码。区县边界决定初始视野，拖动、缩放、选中老人和刷新点位均不触发重新定位。档案返回通过会话保存的行政区代码、底图、缩放和中心恢复。

## 回归测试

~~~powershell
npm test
./node_modules/.bin/tsc.cmd --noEmit
npm run build
~~~

真实浏览器测试使用项目的独立 elderly_care_e2e 后端、已有东湖区测试老人和管理员测试账号，避免指向业务环境。默认后端地址为 http://127.0.0.1:8081。确保测试库已有夹具，启动后端后，在单独的终端运行以下命令。

~~~powershell
$env:BACKEND_ORIGIN='http://127.0.0.1:8081'
npm run preview -- --host 127.0.0.1 --port 4174 --strictPort
~~~

在另一终端运行。Python 脚本需要 websocket-client，Node 脚本使用项目已有的 Playwright 和本机 Edge。可用 E2E_FRONTEND_ORIGIN、E2E_BACKEND_ORIGIN、E2E_PASSWORD 覆盖默认值。

~~~powershell
python src/test/e2e/map-real-backend.py
node src/test/e2e/map-national.mjs
node src/test/e2e/map-national.mjs --all
~~~

常规浏览器回归验证普通页和全国首屏的资源请求、南昌所有区县、跨省和跨层级、三维降级重试、档案往返、底图、快速切换。最后一组统计用例只在测试浏览器拦截老人列表响应，验证同名区域、未定位和去重，不修改夹具。--all 另遍历全国三维地图与江西全部区县，会联网请求高德地图。截图在 .build-check/geo/screens，仅供本地测试使用。

## 数据来源与公开发布

- [阿里云 DataV.GeoAtlas](https://datav.aliyun.com/portal/school/atlas/area_selector) 和 [全国边界入口](https://geo.datav.aliyun.com/areas_v3/bound/100000_full.json)。接口可访问不能证明已取得复制、改编、商用和再分发许可。正式发布前需确认授权、数据时效、行政区名称、国界线与南海诸岛附图规范，按实际用途核验地图审核和审图号要求。
- Terrain Tiles was accessed on 2026-12-21 from https://registry.opendata.aws/terrain-tiles/ . Mapzen, a Linux Foundation project. [上游来源](https://github.com/tilezen/joerd/blob/master/docs/data-sources.md) 和 [署名说明](https://github.com/tilezen/joerd/blob/master/docs/attribution.md)。Global ETOPO1 terrain data U.S. National Oceanic and Atmospheric Administration. Global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey.
- [高德地图 JS API](https://lbs.amap.com/api/javascript-api-v2/summary) 在区县页使用。保留原有高德标识与版权文字，公开发布前核验 Key 域名、服务配额、授权和地址数据处理要求。本次仅完成工程内预览与验证，未完成正式发布审批。
