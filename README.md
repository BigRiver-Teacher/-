# 朝夕护行 · 居家与社区智慧照护平台

**已有库请先备份、停止写入，按 [智慧照护 V1 交付说明](docs/智慧照护V1交付.md) 执行增量迁移，再启动新版。** 已有库禁止重跑初始化和演示数据脚本。

面向居家与社区养老场景的照护协调平台：视频跌倒识别、老人语音求助及手动 SOS 联动陪护接单、核实、处置、家属知晓与回访，同时支持日常上门照护、服务照片授权、地址导航及前台位置共享。本项目为研究与演示系统，不用于医疗诊断或替代专业救援。

**协作者请优先阅读 [运行与演示指南](docs/运行与演示指南.md)**（干净克隆、001–014迁移、小夕模型下载、可信手机HTTPS、摄像头及 /mobile 投影演示）。

> ⚠️ **免责声明**：本项目提供的数据库演示数据均为虚构，仅用于功能测试。

| 模块 | 技术栈 | 端口 | 说明 |
| --- | --- | --- | --- |
| 前端 | Vue 3 + TypeScript + Vite + Element Plus + ECharts + Pinia | 5173（预览 4173） | 四类展示端（用户：老人本人+家属、陪护、专家、管理员），按后端角色权限分流 |
| 后端 | Spring Boot 3.3.4 + MyBatis-Plus + MySQL 8（Java 17） | 8080 | REST 接口、JWT 默认拒绝鉴权 + 服务端 RBAC、业务逻辑 |
| 算法 | FastAPI + YOLO11n-pose + BoT-SORT + LSTM v2（八特征、二分类） | 8001 | 视频跌倒检测，输出 12 字段事件 JSON 与标注视频（含可解释 HUD、动作异常快提示）；可选 API Key 鉴权 |
| 本地语音（可选） | FastAPI + sherpa-onnx 2.0.4 （CPU KWS / ASR） | 8002 | 小夕唤醒、识别，回环服务，模型独立下载 |

## 目录结构

```
zhaoxi-huxing/
├── frontend/                     Vue3 前端
│   ├── src/api/                  接口封装（按业务域拆分，33 个模块）
│   ├── src/views/                页面（按业务编号 1~15 组织）
│   ├── src/stores/               Pinia 状态
│   ├── src/router/               路由与菜单权限映射
│   ├── src/config/videoRegistry.json  视频引用记录（路径相对项目根目录）
│   ├── src/utils/request.ts      axios 实例（baseURL=/api）
│   ├── src/utils/amapLoader.ts   高德地图按需加载（仅地图选址/校验时加载）
│   ├── src/components/screen3d/  Three.js 自绘地图（全国/省/市三级 + 南海小插图）
│   ├── src/components/AddressInput.vue  地址输入 + 地图选址 + 合法性校验
│   ├── src/assets/geo/           自绘地图 GeoJSON 与江西地形高程数据
│   ├── public/videos/            监控演示视频（站点路径 /videos/xxx）
│   └── vite.config.ts            dev 代理 /api → localhost:8080
├── backend/                      Spring Boot 后端
│   ├── src/main/java/com/example/elderly/
│   │   ├── controller/           接口层
│   │   ├── service/              业务层
│   │   ├── mapper/               MyBatis-Plus 数据访问
│   │   ├── entity/ dto/ vo/      数据模型
│   │   ├── config/               安全、跨域、JWT 过滤器
│   │   └── util/                 工具类（JWT、响应封装等）
│   ├── src/main/resources/
│   │   ├── application.properties          主配置（支持环境变量覆盖）
│   │   ├── migrations/                    001～014 增量迁移（011移动端、012老人本人、013语音、014定位）
│   │   ├── init.sql                        建库建表（37 张表）
│   │   └── seed_data.sql                   演示数据（含四端账号、服务关系、聊天、健康指标）
│   └── pom.xml
├── algorithm/                    跌倒检测微服务（v2：八特征、二分类）
│   ├── main.py                   FastAPI 入口
│   ├── fall_detection_routes.py  路由
│   ├── fall_detection_service.py 推理封装与模型加载
│   ├── models/                   推理工程（代码内置，权重需按 algorithm/README.md 第三节放置）
│   │   ├── detect_falls.py               命令行入口
│   │   ├── src/pipeline.py               端到端推理管线（v2）
│   │   ├── src/feature_extraction_v2.py  v2 八特征（缺失感知）
│   │   ├── models/fall_detector.py       LSTM 分类器
│   │   ├── models/checkpoints/           LSTM 检查点（v2 last.pth / v1 best.pth，不入库）
│   │   ├── configs/botsort.yaml          跟踪器配置
│   │   ├── output/test_events.json       12 字段事件 JSON 示例
│   │   └── yolo11n-pose-fallen.pt        改进版姿态权重（不入库）
│   ├── model-v2-resources/       v2 微调/对比脚本与训练评测证据
│   ├── requirements.txt
│   └── .env.example
├── docs/                         架构说明、代码修改与使用说明、发布检查清单、技术路线图、流程图
├── scripts/                      Windows 一键初始化/启动/自检脚本
│   ├── start-all.ps1/.bat        一键启动（环境检查 → 后端 → 前端 → 算法，含健康探测）
│   └── 01~05、99-*.bat           建库、分模块启动、插入视频、自检
├── start-all.bat                 开发启动入口（支持热更新）
├── start-all-prod.bat            本地演示入口（构建后预览）
├── LICENSE
└── README.md
```

## 环境要求

| 组件 | 版本要求 |
| --- | --- |
| JDK | 17 或 21（Spring Boot 3.3.4 支持上限约 JDK 23，勿用更高版本） |
| Maven | 3.6+ |
| MySQL | 8.0+ |
| Node.js | ^22.18.0 或 >=24.12.0 |
| Python | 3.10 或 3.13（已验证环境） |
| PyTorch / Ultralytics | 按 CPU 或 CUDA 选择，CPU 亦可运行 |

## 快速开始

启动顺序为 **数据库 → 可选本地语音(8002) → 后端(8080) → 前端(5173) → 算法服务(8001) → 实时中转(8091)**。

### 一键启动（推荐）

完成第 0 步、设置 backend/.env.local 及准备所需模型后启动。建议使用 [本地安全启动命令](docs/运行与演示指南.md)；小夕语音可选，启用时需先启动本机8002、设置 CARE_VOICE_PORT，再启动后端。

| 启动入口 | 前端地址 | 使用方式 |
| --- | --- | --- |
| `start-all.bat` | http://localhost:5173 | 日常开发，预构建常用依赖，保留热更新。 |
| `start-all-prod.bat` | http://localhost:4173 | 本地演示或答辩（/mobile 可演示真实移动布局），自动执行 `npm run build` 后由 Vite preview 提供静态文件，不加载开发热更新客户端。 |

两个入口共用后端、算法和中转服务，均支持下方端口及跳过参数。演示入口等价于给 PowerShell 脚本添加 `-Production`。已运行同模式前端时会直接复用。如需更新演示内容，先停止 4173 的前端进程再运行演示脚本。构建和预览日志分别在 `logs/frontend-build.log` 和 `logs/frontend-prod.log`。Vite preview 仅适合本地预览，公网部署请使用正式静态文件服务器。

同一浏览器标签内按 F5 后会按登录账号和角色恢复已打开的页面以及顺序，当前页以地址栏为准。只记录路由路径，不保存表单内容和详情参数。退出登录、登录失效或切换账号时清除标签记录。开发和演示端口的浏览器存储相互独立。

```
start-all.bat                  # 等价于 powershell -ExecutionPolicy Bypass -File scripts\start-all.ps1
scripts\start-all.bat -SkipAlgorithm   # 只起后端 + 前端
scripts\start-all.ps1 -BackendPort 8081 -FrontendPort 5174 -AlgorithmPort 8002
```

脚本会依次完成：JDK / Node / Python 环境检查 → MySQL 3306 与端口占用检查 → 缺 jar 时自动
`mvn package` → 起后端并等待 `/doc.html` 可访问 → 起前端（代理指向本次实际后端端口）→ 起算法
并检查 `/health` 的 `loaded`。任一步失败会打印原因、处理建议，并把已启动进程的 `taskkill` 命令列出来；
日志统一写入 `logs/`（`backend.log`、`frontend.log`、`algorithm.log` 及对应 `.error.log`）。

> 脚本只检查 3306 是否监听、不负责建库建表。首次拉代码请先做下面的「第 0 步」。

### 第 0 步　准备数据库

管理员端升级请参阅[第二至第六阶段验收记录](docs/管理员端修复第二至第六阶段验收记录.md)和[第七阶段验收记录](docs/管理员端修复第七阶段验收记录.md)。本版依赖 001～014 增量迁移。升级前请同时备份数据库和私有附件目录。APP 为站内信，未安装服务商适配器时外部通知仅模拟。中文 PDF 需要可用的中文 TTF 字体，自动备份需要 MySQL 客户端及隔离验证库权限。

在项目根目录运行 PowerShell 命令。默认连接本机 MySQL 8 的 3306 端口，库名应与后端 DB_URL 一致。未提供环境变量时脚本会提示输入密码。

- 已有库先运行第一条只读预检。核对目标、停止写入并完成备份之后，再运行带 -Apply 的第二条命令。
- 全新本地演示库只需运行 `scripts\01-init-db.bat`，会新建 elderly_care、导入虚构数据并执行 001～014 增量迁移。已有同名库时退出。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care -Apply
```

### 第 1 步：启动后端

> **仓库内不再内置任何默认密钥**。`JWT_SECRET` 未配置或长度不足 32 位时，后端启动即失败
> （`JwtUtil` 抛 `IllegalStateException`），这是刻意的安全设计，避免用公开默认密钥签发可被伪造的 Token。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DB_USERNAME` | `root` | 数据库账号 |
| `DB_PASSWORD` | 空 | 数据库密码，**必需**（填实际本地 MySQL 密码） |
| `JWT_SECRET` | 空 | JWT 签名密钥，**必需**，长度至少 32 位，否则启动失败 |
| `APP_AUTH_REGISTRATION_ENABLED` | `true` | 注册/找回密码开关；开启时仍需图形外的邮箱验证码（演示验证码写在后端日志） |

**本地开发仍需配置数据库密码；签名密钥可自动生成**：启动引导 `LocalEnvBootstrap` 会在 `java -jar` / `mvn spring-boot:run` 前自动补齐——
读取 `backend/.env.local`（模板见 `backend/.env.local.example`）填入未设置的变量，并在缺少 `JWT_SECRET` 时
读取或生成 `backend/.jwt-secret.local`（与 `scripts\02-start-backend.bat` 共用同一文件）。已设置的环境变量优先级最高，不会被覆盖。

推荐用脚本启动：

```bash
scripts\02-start-backend.bat        # 生成 backend\.jwt-secret.local（已 gitignore），后续启动自动复用
```

也可直接在 IDE 终端启动（VSCode / IDEA，三种方式任选）：

```powershell
# 方式一　在 backend 目录构建并运行新版 JAR
cd backend
mvn -DskipTests package
java -jar target\javapratice-0.0.2-SNAPSHOT.jar

# 方式二：Maven 插件运行
cd backend
mvn spring-boot:run

# 方式三：手工指定变量（注意 PowerShell 用 $env:，bash 用 export）
# PowerShell:
$env:DB_PASSWORD="<你的本地MySQL密码>"
$env:JWT_SECRET="请填写至少32位的随机字符串"
java -jar target\javapratice-0.0.2-SNAPSHOT.jar
```

> ⚠️ **PowerShell 里不要用 bash 写法** `JWT_SECRET=xxx java -jar ...`，会报
> `无法将“xxx”项识别为 cmdlet`；PowerShell 必须先 `$env:JWT_SECRET="..."` 再执行命令。
> 首次启动若看到 `[本地引导] 未设置 JWT_SECRET，已生成随机密钥并保存到 ...`，属正常行为。

验证：未登录访问 `http://127.0.0.1:8080/api/stats/overview` 返回 **401（属正常，接口默认拒绝匿名访问）**；
接口文档 `http://127.0.0.1:8080/doc.html` 可匿名打开。登录后携带 `Authorization: Bearer <token>` 再访问业务接口。

### 第 2 步：启动前端

```bash
cd frontend
npm install        # 或 pnpm install
npm run dev
```

访问 `http://localhost:5173`（Vite 默认绑定 IPv6，用 localhost 而非 127.0.0.1）。
`/api` 由 `vite.config.ts` 代理到 `http://localhost:8080`，后端改端口时需同步修改代理目标。

验证生产构建时可用 preview（端口 **4173**，同样配置了 `/api` 代理；后端 CORS 白名单已包含 4173）：

```bash
npm run build
npm run preview      # http://localhost:4173
```

> 后端 `app.cors.allowed-origins` 默认允许 `5173` 与 `4173`（localhost 与 127.0.0.1 各一份），
> 换端口部署需用环境变量 `APP_CORS_ALLOWED_ORIGINS` 覆盖，否则浏览器会被 CORS 拦截。

### 第 3 步：启动算法服务（可选）

```bash
cd algorithm
python -m venv .venv && .venv\Scripts\activate     # Linux/macOS: source .venv/bin/activate
pip install torch==2.15.0 torchvision==0.29.2      # GPU 环境按 CUDA 版本换 wheel
pip install -r requirements.txt
cp .env.example .env                               # Windows: copy .env.example .env
python main.py
```

验证：`http://127.0.0.1:8001/api/fall-detection/health`，模型加载成功时返回 `loaded: true`。
接口文档：`http://127.0.0.1:8001/docs`。

> 算法接口默认不鉴权（`FALL_API_KEY` 为空）。本地也建议设置随机 Key 并仅监听回环，之后除 health/文档外
> 均需带 `X-API-Key` 请求头；上传限制由 `FALL_MAX_UPLOAD_MB`（默认 500MB）控制。

> **视觉模型权重**：仓库已有 algorithm/weights/fall-detection-weights.zip（4个文件），裸权重不入库。干净克隆可运行 scripts/setup-local.bat；或手工解压到 algorithm/models/。默认通用姿态权重 yolo11n-pose.pt，LSTM v2 使用 models/checkpoints/v2_hard_samples_20260903/last.pth。详见 [算法说明](algorithm/README.md)。

> **本地语音可选**：官方 ASR/KWS 模型不随仓库分发，按 [语音及手机演示指南](docs/运行与演示指南.md) 下载、安装、启动 127.0.0.1:8002，再设置 CARE_VOICE_PORT 启动后端。手机麦克风、相机、定位需要可信 HTTPS 与用户权限。

### 第 4 步：自检

```bash
scripts\99-verify.bat
```

发布前请按 `docs/RELEASE_CHECKLIST.md` 逐项勾选：角色权限矩阵、账号冒烟、契约与异常、已知遗留。
完整的架构与鉴权说明见 `docs/ARCHITECTURE.md`；
**本次代码改了什么、别人 clone 后怎么跑通各端口**，见 `docs/代码修改与使用说明.md`。

## 多端登录账号（演示）

项目为同一套前端 + 后端，按登录**手机号**自动识别角色并进入对应端（后端按 `phone` 查库定位账号）。
以下全新虚构演示库种子账号密码统一为 `123456`，仅限隔离演示，禁止用于实际业务或向公网开放。老人本人是新角色，需要管理员绑定本人档案。

> **密码传输与存储**：登录请求体传的是**明文密码**（HTTP body，生产环境请置于 HTTPS 之后），
> 后端以 BCrypt 哈希比对，库内不存明文；旧 MD5 数据首次登录成功后会自动升级为 BCrypt。

| 端 | 角色 | 账号（手机号） | 姓名 | 职称/职位 | 负责对象 / 备注 |
| --- | --- | --- | --- | --- | --- |
| 管理员端 | admin | 13800000000 | 系统管理员 | — | 全局管理 |
| 专家端 | expert | 13800001001 | 陈伟明 | 主任医师 | 老年心血管疾病（市一医院） |
| 专家端 | expert | 13800001002 | 林美丽 | 副主任医师 | 老年神经系统疾病（市二医院） |
| 陪护端 | caregiver | 13800002101 | 周丽华 | 高级护工（朝阳社区） | 负责：张建国、赵玉兰、钱淑珍 |
| 陪护端 | caregiver | 13800002102 | 吴晓芳 | 护工（海淀社区） | 负责：李秀英、刘德胜 |
| 陪护主管 | supervisor | 13800002201 | 郑国栋 | 护理主管（朝阳社区） | 负责：王德发、陈阿妹 |
| 陪护主管 | supervisor | 13800002202 | 陈志强 | 护理主管（海淀社区） | 全组管理 |
| 用户端（家属） | elder | 13800003001 | 张小明 | 家属 | 张建国的儿子（紧急联系人） |
| 用户端（家属） | elder | 13800003002 | 李大明 | 家属 | 李秀英的儿子（紧急联系人） |
| 用户端（老人本人） | resident | 新建，不固定 | — | — | 管理员在账号权限新增，绑定本人唯一档案 |

> 登录后进入：管理员→管理主页、专家→专家工作台、陪护/主管→陪护工作台、家属→健康概览；老人本人→/resident。/mobile 为最大680px真实移动版网页演示。

> 另有 4 个内置员工演示账号（staff 角色）：`zhangsan`(13800001111 张三)、`lisi`(13800002222 李四)、`wangwu`(13800003333 王五)、`zhaoliu`(13800004444 赵六)，密码同为 `123456`，仅用于管理员端「账号权限」列表与操作日志署名，可进入管理端，不能发布通知、归档告警或修改角色公共导航，只能管理专家、陪护主管、陪护人员及老人家属账号；非四端业务演示账号，请勿用于日常演示登录。原未文档化的隐藏管理员账号 `sunqi` 已移除。

> 说明：老人本人 resident 与家属 elder 为不同登录角色；老人本人必须绑定本人档案。手动求助与语音分类创建业务记录，未安装的硬件与体征指标仍为模拟。各端共享同一部署的 MySQL 库，按角色及服务关系授权；照片、定位需明确授权。

### 各端功能模块概览

- **管理员端**：管理主页、跌倒预警、老人详情（基础档案/步态/跌倒/健康备注）、传感设备管理、专家康养咨询、陪护人员管理、个人主页、告警信息中心、居家空间档案、干预方案管理、日常康养日程、**对话监管（查看专家↔家属/老人全部对话）**、系统管理、组件与功能、**地图预览大屏**（全国→江西→南昌→区县逐级下钻，区县层接入高德卫星图与老人光点，右侧实时统计老人/专家/陪护数量、小区占比、专家职称占比、陪护职称占比及人均负责指标）。
- **地图预览与地址选址**：大屏页点击老人光点可查看档案并跳转至基础档案页，跳转后自动打开对应老人详情；后台页面右下角提供「返回大屏模块」悬浮按钮（切换左侧导航后自动消失，返回地图大屏时恢复跳转前的层级与视野）。老人/陪护/专家新增老人表单中的地址输入框支持高德“地图选址”（点选/搜索定位并自动回填详细地址）与手动输入地址合法性校验（地理编码校验，异常时提示但仍可提交）。
- **数据互通**：地图大屏每次切换区域、页面重新聚焦或标签页恢复可见时都会重新拉取 `/api/map/elders`，前端在管理页面新增/修改的老人、专家、陪护及关联关系会同步反映到地图光点、右侧统计与环形图。
- **专家端**：工作台、我的咨询（聊天+图片+家属评分）、排班请假（管理员审批）、老人健康档案（只读）、干预方案建议、个人中心。
- **陪护端**：工作台、我负责的老人、今日任务、联系家属（聊天）、告警处置、健康记录、空间巡检、个人中心。
- **陪护主管**：排班管理（课程表）、请假审批、全组视角 + 陪护端全部功能。
- **家属端**：首页健康概览（5 指标 7 天趋势）、在线咨询（新建咨询+满意度打分）、联系陪护、我的护工与家人、用药与日程提醒、个人档案、一键呼叫。
- **老人本人端**：/resident 适老化首页、手动紧急求助、小夕前台唤醒/语音反馈、请求分类派单、今日照护、求助及陪护位置进度（授权）。不支持后台持续监听或自动医疗诊断。

## 配置说明

### 后端

`backend/src/main/resources/application.properties` 中的敏感项均支持环境变量覆盖：

| 配置项 | 环境变量 | 默认值 |
| --- | --- | --- |
| `spring.datasource.url` | `DB_URL` | `jdbc:mysql://localhost:3306/elderly_care?...` |
| `spring.datasource.username` | `DB_USERNAME` | `root` |
| `spring.datasource.password` | `DB_PASSWORD` | **空（必须提供）** |
| `jwt.secret` | `JWT_SECRET` | **空（必须提供，≥32 位）** |
| `app.cors.allowed-origins` | `APP_CORS_ALLOWED_ORIGINS` | `5173`/`4173` 的 localhost 与 127.0.0.1 |
| `app.auth.registration-enabled` | `APP_AUTH_REGISTRATION_ENABLED` | `true`（注册仍需邮箱验证码） |

也可使用 profile 方式：复制 `application-local.properties.example` 为 `application-local.properties`，
以 `--spring.profiles.active=local` 启动。

### 算法服务

由 `algorithm/.env` 或 `FALL_*` 环境变量控制（环境变量优先）：

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `FALL_MODEL_DIR` | `models` | 模型工程根目录，**相对路径即可**（相对启动时的当前目录，即 `algorithm/`）；也可写绝对路径。服务启动时会 `resolve()` 成绝对路径 |
| `FALL_YOLO_MODEL` | `yolo11n-pose.pt` | 通用姿态权重；躺地微调权重仅适合相应素材，不用于坐站姿实时演示 |
| `FALL_LSTM_CHECKPOINT` | `models/checkpoints/v2_hard_samples_20260903/last.pth` | 默认 v2 八特征二分类；改 `models/checkpoints/best.pth` 即回退 v1 三分类 |
| `FALL_TRACKER_CONFIG` | `configs/botsort.yaml` | BoT-SORT 跟踪器配置 |
| `FALL_DEVICE` | 空 | `cuda` / `cpu` / 留空自动 |
| `FALL_CONFIDENCE_THRESHOLD` | `0.40` | 服务级跌倒置信度阈值（请求可用 `confidence` 覆盖） |
| `FALL_COOLDOWN_FRAMES` | `90` | 服务级告警冷却帧数（请求可用 `cooldown` 覆盖） |
| `FALL_HUD_MODE` | `compact` | 标注视频 HUD：`off` / `compact` / `detail`；仅展示，不参与判断 |
| `FALL_FAST_HINT_ENABLED` | `true` | 动作异常快提示开关；仅展示，不创建事件/告警 |
| `FALL_API_KEY` | 空 | 接口鉴权 Key。**留空则不启用鉴权**；设置后除 `/health` 与文档外，所有接口需带 `X-API-Key` 头 |
| `FALL_MAX_UPLOAD_MB` | `500` | 上传视频大小上限（MB），超限返回 413 |
| `FALL_PORT` | `8001` | 服务端口 |
| `FALL_STREAM_NATIVE_CAMERA_INDEXES` | 空 | Windows虚拟摄像头原生格式索引，例如确认是1时填1，避免强制分辨率/FPS造成黑帧 |

> 启用鉴权后，`curl` 调用需加 `-H "X-API-Key: <你的key>"`，否则返回 401；`/health` 始终匿名可访问以便探活。

完整清单与说明见 `algorithm/.env.example` 与 `algorithm/README.md`。

### 前端

- 接口统一前缀 `/api`，代理目标见 `frontend/vite.config.ts`。
- 监控页（`/echart/monitor`）的「监控1 / 监控2」视频由 `src/config/videoRegistry.json` 统一登记。
- 高德地图相关配置（`frontend/.env.local`，可从 `.env.example` 复制）：
  `VITE_AMAP_KEY`（高德 JS API Key）与 `VITE_AMAP_SECURITY_CODE`（安全密钥）。
  用于地图预览大屏区县层的卫星/标准底图，以及地址输入框的“地图选址”和地址合法性校验；
  未配置时地图页提示加载失败，地址输入框退化为手动输入。

## 监控视频的插入与路径约定

**目标文件夹**：`frontend/public/videos/`（Vite 静态资源根，对外路径为 `/videos/<文件名>`）。

**引用记录**：`frontend/src/config/videoRegistry.json` 的 `slots` 字段，`path` 一律填写
**相对项目根目录**的路径，例如 `frontend/public/videos/monitor-1.mp4`，不使用绝对路径。

### 方式一：命令行插入（推荐）

```bash
# 插入到监控1
node scripts/05-insert-video.mjs --file D:/demo/fall.mp4 --slot monitor-1

# 目标目录已有同名文件时自动编号（fall-2.mp4）
node scripts/05-insert-video.mjs --file D:/demo/fall.mp4 --slot monitor-2 --rename

# 覆盖同名文件 / 查看现状 / 移除引用
node scripts/05-insert-video.mjs --file D:/demo/fall.mp4 --slot monitor-1 --overwrite
node scripts/05-insert-video.mjs --list
node scripts/05-insert-video.mjs --remove monitor-2 --delete-file
```

Windows 下也可双击运行 `scripts\05-insert-video.bat`（参数同上）。

### 方式二：手工放置

1. 复制视频到 `frontend/public/videos/`；
2. 在 `videoRegistry.json` 对应槽位把 `path` 写为 `frontend/public/videos/<文件名>`。

### 异常处理

| 情况 | 处理方式 |
| --- | --- |
| 目标文件夹不存在 | 插入脚本自动创建并提示；手工放置时需自行建目录；仓库已带 `public/videos/README.md` 占位 |
| 文件名重复 | 默认拒绝并给出三种解决方式；`--rename` 自动编号 `-2/-3`；`--overwrite` 覆盖 |
| 路径写成了绝对路径 | 脚本拒绝写入且校验失败；前端渲染「视频引用失败」并提示改为相对路径 |
| 路径不在 `frontend/public` 下 | 同上，构建时会给出定位到槽位的警告 |
| 文件缺失 / 格式不支持 / 加载失败 | `<video>` 触发 `error` 事件，页面显示「视频引用失败」占位块并在控制台输出槽位与地址；启动/构建时 `video-registry-guard` 插件提前告警 |
| 槽位未配置 | 页面显示「未配置视频」占位，不影响页面其他功能 |
| 引用记录 JSON 损坏 | 脚本中止且不做任何写入，避免破坏配置 |

> 临时演示也可不改仓库配置：把 `frontend/.env.example` 复制为 `.env.local`，设置
> `VITE_MONITOR_VIDEO_URL` 作为槽位为空时的兜底地址。

## 模块关系

1. 前端通过 `/api` 经 Vite 代理访问后端 8080；
2. 后端独占访问 MySQL `elderly_care`，前端不直连数据库；
3. 算法服务为独立微服务，通过自身 HTTP 接口（8001）提供视频跌倒检测，与后端暂无强制依赖，可单独启动；
4. 语音识别服务只监听本机回环，经后端鉴权接口产生任务或告警；定位由后端控制权限与有效期。
5. 告警业务数据（跌倒记录、处置台账）由后端提供，管理员在视频检测结果中选定老人和事件后可以转为业务告警。算法测试不会自动派单。

## 常见问题

- **会话列表为空** 请核对家属关联、服务账号和会话双方的 ID。修正已有资料前先备份，勿清空会话或重新导入演示数据。
- **8080 被占用**：`netstat -ano | findstr 8080` 结束进程，或改 `server.port` 并同步前端代理。
- **JDK 版本过高**：改用 JDK 17 或 21。
- **npm install 慢**：切换镜像源，或使用仓库内的 `pnpm-lock.yaml`。
- **算法服务 `loaded: false`**：权重未放置。按 `algorithm/README.md` 第三节核对
  `algorithm/models/yolo11n-pose.pt` 与
  `algorithm/models/models/checkpoints/v2_hard_samples_20260903/last.pth` 是否在位，
  或改用 `FALL_LSTM_CHECKPOINT=models/checkpoints/best.pth` 搭配 v1 权重。
- **5173 打不开**：用 `http://localhost:5173`，不要用 `127.0.0.1`。

## 权重、音频与本地配置的分发

- 视觉权重压缩包 algorithm/weights/fall-detection-weights.zip 已被仓库跟踪；裸 .pt/.pth 权重不另行提交。按算法 README 的实际解压路径准备。
- 新增小夕语音官方模型另行下载，精确版本、文件兼容别名和启动命令见 [运行与演示指南](docs/运行与演示指南.md)。前端既有三段语音提示音随构建分发，不包含个人麦克风录音。
- .env、JWT 密钥、数据库、私有服务照片、语音下载模型、证书与私钥及其他本机运行数据禁止提交 Git。可信 HTTPS 仅在获授权设备上安装本机专用 CA 公钥，不共享私钥。

## 许可

本项目基于 [MIT License](LICENSE) 开源。数据库与算法权重如涉及第三方数据，请遵循其原始许可。
