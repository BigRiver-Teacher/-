# 朝夕护行 · 摔倒检测服务（algorithm）

管理端“算法测试”现使用 Python 摄像头连续采集 + WebRTC 单轨播放，默认 1.2 秒显示缓冲、12fps 独立分析；文件上传检测继续使用原入口。安装新依赖并重启服务后使用，设备配置、实测结果与剩余验收见 [连续实时检测实施记录](../docs/摄像头连续实时检测实施记录.md)。

基于 **YOLO11n-pose 姿态估计 + 跨帧跟踪 + LSTM 时序分类** 的老年人摔倒检测微服务（FastAPI）。
输入一段视频，输出结构化跌倒事件（12 字段）与叠加了骨架、人体框、事件标签和 HUD 的标注视频。
HUD 用可读卡片展示“模型当前看到什么、正在判断什么、为什么还没有形成正式事件”，但**不参与任何判断**。
另有一个独立的动作异常快提示：在 LSTM 窗口未满或确认门尚未通过时，用黄色提示短时间内的快速下降 + 躯干变化；
它不创建事件、不写告警，也不作为模型结论。

本目录的推理工程对应 **v2 版本：八特征、二分类（normal / fallen）**，并保留对 v1
（五特征、三分类 normal / falling / fallen）检查点的兼容，切换只需改一项环境变量。

---

## 一、推理链与版本

    视频 → YOLO11n-pose(17 关键点) → BoT-SORT 跨帧跟踪 → 逻辑人合并(原始 track ID → 逻辑人 ID)
         → v2 八特征序列(窗口 30 帧) → LSTM 二分类 → 跌倒状态机 → 事件(12 字段) + 标注视频
         → HUD 展示层(off / compact / detail，仅绘制，不写回判断)

- **姿态权重默认 `yolo11n-pose.pt`**（官方基础姿态权重，坐姿/站姿/遮挡场景都能出人）。
  `yolo11n-pose-fallen.pt` 是在 Simuletic_Person「躺地人体」合成集上冻结主干微调的版本（COCO 17
  关键点布局不变），**只认躺姿**：对坐姿/站姿真人实测 conf 从 0.5 降到 0.05 仍为 0 检出，
  因此仅建议离线跑躺地素材时通过 `FALL_YOLO_MODEL` 显式切换，不要用于实时摄像头演示。
  权重缺失时会自动回退到另一个版本，实际生效值可在 `/api/fall-detection/health` 的
  `yolo_active_name` 查看。
- **分类器 v2（默认）**：`models/checkpoints/v2_hard_samples_20260903/last.pth`，
  输入 8 维特征、输出 2 类（`normal` / `fallen`）。
- **分类器 v1（可选）**：`models/checkpoints/best.pth`，输入 5 维特征、输出 3 类
  （`normal` / `falling` / `fallen`）。两者由 `src/model_config.py` 按检查点内的
  `feature_version` / `input_size` / `class_names` 元数据自动适配，无需改代码。

v2 八特征（`src/feature_extraction_v2.py`，按 LSTM 输入顺序）：

| # | 特征 | 含义 |
| --- | --- | --- |
| 1 | `torso_angle` | 躯干与竖直方向夹角，归一化 0～1（HUD 显示时 ×180） |
| 2 | `cog_height` | 重心高度（按画面高度归一化） |
| 3 | `vertical_velocity` | 相邻观测的归一化重心位移（非 m/s 物理速度） |
| 4 | `bbox_aspect_ratio` | 人体框宽高比 |
| 5 | `keypoint_confidence` | 关键点平均置信度 |
| 6 | `leg_angle` | 腿部夹角，归一化 0～1（HUD 显示时 ×180） |
| 7 | `torso_visible` | 躯干关键点有效性标记（0/1，不是可见百分比） |
| 8 | `legs_visible` | 腿部关键点有效性标记（0/1，不是可见百分比） |

> 后三项为“缺失感知”特征：头部或腿部被遮挡时不再被误当成直立姿态，这是 v2 相对 v1 的主要改动。

---

## 二、目录结构

    algorithm/
    ├── main.py                          # FastAPI 入口（启动时预加载模型）
    ├── fall_detection_service.py        # 服务类：单例、模型加载/回退、同步/异步检测
    ├── fall_detection_routes.py         # API 路由
    ├── requirements.txt                 # 依赖（兼容区间，覆盖两套实测环境，含 lap）
    ├── .env.example                     # 环境变量模板（复制为 .env）
    ├── models/                          # 完整推理工程（服务通过 sys.path 导入 src.pipeline）
    │   ├── detect_falls.py              # 命令行入口（单视频 → 标注视频 + 事件 JSON）
    │   ├── src/
    │   │   ├── pipeline.py              # v2 流水线（FallDetectionPipeline）
    │   │   ├── detector.py              # YOLO 姿态检测 + BoT-SORT 跟踪
    │   │   ├── feature_extraction.py    # v1 五特征
    │   │   ├── feature_extraction_v2.py # v2 八特征（缺失感知）
    │   │   ├── track_manager.py         # 30 帧滑窗、序列归一化、窗口进度
    │   │   ├── fall_state.py            # 连续帧确认门（含只读确认计数）
    │   │   ├── hud.py                   # 标注视频 HUD（展示层，不参与判断）
    │   │   ├── quick_hint.py            # 动作异常快提示（逐帧、时间窗、无事件副作用）
    │   │   ├── time_utils.py            # 轻量时间格式化（不依赖 cv2）
    │   │   ├── person_identity.py       # 原始 track ID → 逻辑人 ID
    │   │   ├── incident_manager.py      # 事件生命周期与 12 字段序列化
    │   │   ├── model_config.py          # 检查点 ↔ 特征版本/类别语义适配
    │   │   ├── video_io.py              # 读写视频（H.264 输出）
    │   │   ├── utils.py
    │   │   └── dataset/train/evaluate/label_parser/dataset_processor/simple_tracker.py
    │   ├── models/
    │   │   ├── fall_detector.py         # LSTM 分类器定义
    │   │   └── checkpoints/             # 权重目录（权重不入库，见第三节）
    │   ├── configs/botsort.yaml         # 跟踪器配置
    │   ├── output/test_events.json      # 12 字段事件 JSON 示例
    │   └── yolo11n-pose-fallen.pt       # 姿态权重（不入库）
    ├── model-v2-resources/              # v2 姿态权重副本、微调脚本、训练与评测证据
    ├── weights/                         # 权重压缩包（setup-local 自动解压）
    ├── tests/                           # HUD / 确认门 / 窗口进度单元测试
    ├── uploads/                         # 上传视频临时目录（运行自动创建，已忽略）
    └── outputs/                         # 标注视频输出目录（运行自动创建，已忽略）

---

## 三、权重文件（以压缩包形式随仓库分发）

仓库不含裸 `.pt` / `.pth`（gitignore 排除），但提供压缩包 `algorithm/weights/fall-detection-weights.zip`（约 14 MB）。clone 后运行 `scripts\setup-local.bat` 会自动解压到下表位置；不解压则 `/health` 返回 `loaded=false`。

| 文件 | 放置路径（相对 `algorithm/`） | 必需性 | 说明 |
| --- | --- | --- | --- |
| `yolo11n-pose.pt`（v1） | `models/yolo11n-pose.pt` | 默认姿态权重 | 官方基础姿态权重，通用人形检测 |
| `last.pth`（v2） | `models/models/checkpoints/v2_hard_samples_20260903/last.pth` | 默认分类器 | 8 特征 2 分类，约 2.4 MB |
| `best.pth`（v1） | `models/models/checkpoints/best.pth` | 可选 | 5 特征 3 分类，约 792 KB，用于回退对照 |
| `yolo11n-pose-fallen.pt` | `models/yolo11n-pose-fallen.pt` | 可选 | 躺地人体微调权重，约 5.9 MB，**仅适用躺姿素材**，对坐站姿 0 检出 |

获取方式：

1. **仓库自带**：`algorithm/weights/fall-detection-weights.zip`（含上表 4 个文件），由 `scripts\setup-local.bat` 自动解压到 `algorithm/models/`；
2. 手动解压：把该 zip 内容解压到 `algorithm/models/`（包内根目录为两个姿态权重，另含 models/checkpoints/... 相对路径）。

> `algorithm/model-v2-resources/weights/` 并非权重存放位置，该目录在仓库中不存在。

新人从零开始请先看 `docs/QUICK_START.md`；完整运行、可选小夕语音、手机HTTPS及虚拟摄像头见 [运行与演示指南](../docs/运行与演示指南.md)。语音模型不属于视觉权重包。

放置后自检：

    cd algorithm
    python -c "from pathlib import Path; p=Path('models'); print((p/'yolo11n-pose.pt').exists(), (p/'models/checkpoints/v2_hard_samples_20260903/last.pth').exists())"

---

## 四、环境准备

已实测两套环境：Windows 11 / Python 3.13.12（torch 2.15）与 Python 3.10.20（torch 2.12，CPU 推理）。
`requirements.txt` 使用兼容区间覆盖两者；PyTorch 请按本机 Python 与 CPU/CUDA 情况选择版本。

    python -m venv .venv
    .venv\Scripts\activate            # Windows
    # source .venv/bin/activate       # Linux / macOS

    # 1) 先按本机情况安装 PyTorch（CPU 或对应 CUDA 版本，需落在 torch>=2.12,<2.16）
    pip install torch==2.12.0 torchvision==0.27.0
    # 另一套已验证组合：pip install torch==2.15.0 torchvision==0.29.2
    # GPU 示例：pip install torch==2.12.0 torchvision==0.27.0 --index-url https://download.pytorch.org/whl/cu121

    # 2) 再安装其余依赖（含 BoT-SORT 必需的 lap）
    cd algorithm
    pip install -r requirements.txt

> `lap` 必须预装。若缺失，ultralytics 会在首次推理时尝试联网自动安装，离线环境将直接失败。

---

## 五、配置（.env）

运行时统一由 settings.py 读取，优先级为进程环境变量、algorithm/.env、代码默认值。HTTP 服务与命令行共用模型路径、推理阈值、设备和 HUD 设置。相对模型及输出目录以 algorithm/ 为基准，因此从仓库根目录、algorithm/ 或 algorithm/models/ 启动时使用相同资产路径。服务启动时会检查权重、跟踪器配置和上传/输出目录写权限，日志只报告 API Key 是否已设置，不打印密钥或绝对路径。

复制模板后按需修改：

    copy .env.example .env           # Windows
    # cp .env.example .env           # Linux / macOS

| 配置项 | 默认值 | 说明 |
| --- | --- | --- |
| `FALL_MODEL_DIR` | `models` | 模型工程根目录，相对 `algorithm/`（也可写绝对路径），启动时 `resolve()` 为绝对路径 |
| `FALL_STREAM_NATIVE_CAMERA_INDEXES` | 空 | 逗号分隔的原生协商格式索引；Windows虚拟摄像头若确认索引1，填1后重启算法服务 |
| `FALL_YOLO_MODEL` | `yolo11n-pose.pt` | 姿态权重文件名；缺失自动回退另一个版本。`yolo11n-pose-fallen.pt` 只认躺地人体，勿用于坐站姿场景 |
| `FALL_LSTM_CHECKPOINT` | `models/checkpoints/v2_hard_samples_20260903/last.pth` | 默认 v2 八特征二分类（v2 缺失时自动回退 `models/checkpoints/best.pth`）；显式改为 v1 即三分类 |
| `FALL_TRACKER_CONFIG` | `configs/botsort.yaml` | BoT-SORT 跟踪器配置 |
| `FALL_DEVICE` | 空 | `cuda` / `cpu` / 留空自动选择 |
| `FALL_CONFIDENCE_THRESHOLD` | `0.40` | 服务级跌倒置信度阈值（请求可覆盖） |
| `FALL_COOLDOWN_FRAMES` | `90` | 服务级告警冷却帧数（请求可覆盖） |
| `FALL_HUD_MODE` | `compact` | 标注视频 HUD：`off` / `compact` / `detail`；非法值回退 `compact`，不参与判断 |
| `FALL_FAST_HINT_ENABLED` | `true` | 动作异常快提示开关；非法布尔值回退为关闭 |
| `FALL_FAST_HINT_LOOKBACK_SECONDS` | `0.45` | 快提示观察窗口（秒），按真实时间而非帧数 |
| `FALL_FAST_HINT_DESCENT_THRESHOLD` | `0.20` | 强下降阈值（归一化画面高度，不是 m/s） |
| `FALL_FAST_HINT_TORSO_DEG` | `35` | 强躯干变化阈值（度） |
| `FALL_FAST_HINT_DISPLAY_SECONDS` | `1.2` | 单次提示最长展示时间（秒） |
| `FALL_FAST_HINT_RELEASE_SECONDS` | `0.4` | 线索消退后解除提示的时间（秒） |
| `FALL_FAST_HINT_COOLDOWN_SECONDS` | `1.2` | 重复触发冷却（秒） |
| `FALL_MAX_WORKERS` | `1` | 异步任务线程数（计算密集型，串行） |
| `FALL_UPLOAD_DIR` | `uploads` | 上传视频临时目录 |
| `FALL_OUTPUT_DIR` | `outputs` | 标注视频输出目录 |
| `FALL_OUTPUT_RETENTION_DAYS` | `3` | 标注视频保留天数，超过自动清理（`<=0` 关闭清理） |
| `FALL_TASK_TTL_SECONDS` | `3600` | 已结束异步任务保留秒数，超时从任务表清理（`<=0` 不清理） |
| `FALL_TASK_TIMEOUT_SECONDS` | `600` | 单个异步任务允许的最长运行时间，超时后状态变为 `timed_out`，工作线程结束后清理产物 |
| `FALL_API_KEY` | 空 | 接口鉴权 Key。**留空不启用鉴权**；设置后除 `/health`、`/docs`、`/redoc`、`/openapi.json` 外均需 `X-API-Key` 头，缺失或错误返回 401 |
| `FALL_HOST` / `FALL_PORT` / `FALL_RELOAD` | `0.0.0.0` / `8001` / `false` | 服务绑定地址、端口和热重载开关 |
| `FALL_CORS_ALLOWED_ORIGINS` | localhost 的 5173/4173 开发与预览地址 | 浏览器直接访问算法服务时的 CORS 来源白名单，逗号分隔 |
| `FALL_MAX_UPLOAD_MB` | `500` | 上传视频大小上限（MB），超限返回 413 |

> 请求级 `confidence` / `cooldown` 表单字段会**覆盖本次推理**的服务级阈值与冷却，推理结束自动恢复默认值
> （覆盖发生在推理锁内，并发请求之间互不影响）。范围：`confidence` ∈ (0, 1]，`cooldown` ∈ [0, 100000]，越界返回 400。

---

## 六、启动

    cd algorithm
    python main.py
    # 等价：uvicorn main:app --host 127.0.0.1 --port 8001

启动日志出现 `模型预加载成功 ... loaded: True` 即为完整模式；若模型缺失，服务仍可启动，
`/health` 返回 `loaded=false` 并在 `yolo_requested` / `lstm_checkpoint` 中给出相对 `FALL_MODEL_DIR`
的缺失路径（降级模式）。`/health` 匿名可访问，不回显服务器绝对路径；完整绝对路径见带鉴权的
`/models/status`。

---

## 七、接口

Swagger UI：http://localhost:8001/docs

> **鉴权**：设置 `FALL_API_KEY` 后，除 `/health` 与文档页外所有接口都要求请求头 `X-API-Key: <key>`，
> 缺失或错误统一返回 `401 {"code":401,"message":"无效的 API Key",...}`。未设置则保持匿名可调用（本地演示默认）。

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/api/fall-detection/health` | GET | 健康检查，返回模型加载状态与生效权重（**始终匿名**，供探活） |
| `/api/fall-detection/models/status` | GET | 模型路径、是否存在、是否回退 |
| `/api/fall-detection/detect` | POST | 同步检测（上传视频，等待结果）；可带 `confidence` / `cooldown` 覆盖本次推理参数 |
| `/api/fall-detection/detect/file` | POST | 按服务器本地路径检测，**仅允许 `uploads/`、`outputs/` 目录内的视频**，其他路径 400 |
| `/api/fall-detection/output/{file_name}` | GET | 下载标注视频（`video/mp4`） |
| `/api/fall-detection/detect/async` | POST | 异步检测（返回 `task_id`，用下一行的任务接口轮询） |
| `/api/fall-detection/detect/task/{task_id}` | GET | 查询异步任务状态 |

**上传校验**：先校验扩展名（`.mp4/.avi/.mov/.mkv/.webm/.flv`），再校验文件头魔数
（MP4 `ftyp`、AVI/MOV `RIFF`、MKV/WebM `EBML`、FLV `FLV`），最后校验大小（`FALL_MAX_UPLOAD_MB`）。
非视频内容伪装扩展名返回 400「文件内容不是可识别的视频格式」，超限返回 413。
异步接口在流水线中只在主线程注册 `signal`，线程池调用不再触发
`signal only works in main thread`，可正常返回 `task_id`。

同步检测并返回标注视频：

    curl -X POST http://localhost:8001/api/fall-detection/detect \
      -H "X-API-Key: <你的key>" \
      -F "file=@sample.mp4" -F "with_output=true" -F "confidence=0.55"

`with_output` 默认 `false`，设为 `true` 才会生成标注视频，响应中通过 `output_url` 下载。
HUD 只在生成标注视频时绘制；`with_output=false` 时不会为了 HUD 额外做绘制或推理。

返回结构（节选，字段含义见第九节）：

    {
      "code": 200,
      "message": "检测完成",
      "data": {
        "metadata": { "video_fps": 24.16, "video_duration": "00:01:04.766", "total_frames": 1565 },
        "events": [
          { "type": "fall", "event_id": 1, "track_id": 1, "logical_person_id": 1,
            "raw_track_ids": [1], "candidate_person_ids": [3], "target_status": "target_lost",
            "start_frame": 85, "end_frame": 708,
            "timestamp_start": "00:00:03.518", "timestamp_end": "00:00:29.300",
            "confidence": 1.0 }
        ],
        "summary": { "total_falls": 1, "persons_tracked": 4,
                     "processing_time_seconds": 129.6, "interrupted": false },
        "output_file": "xxx_annotated.mp4",
        "output_url": "/api/fall-detection/output/xxx_annotated.mp4"
      }
    }

---

## 八、命令行（不启动服务）

CLI 与 HTTP 服务共用 algorithm/.env 和 settings.py 配置。CLI 参数显式传入时覆盖配置文件；未传入的模型、阈值、设备、HUD 和时序参数均使用同一运行时配置。

    cd algorithm/models
    python detect_falls.py -i sample.mp4 -o out_annotated.mp4 -j events.json
    python detect_falls.py -i sample.mp4 -o out_detail.mp4 --hud detail
    python detect_falls.py -i sample.mp4 -o out_no_hint.mp4 --fast-hint off

未指定 CLI 参数时使用 `.env`/环境变量中的模型配置，代码默认是通用姿态权重
`yolo11n-pose.pt` 和 `models/checkpoints/v2_hard_samples_20260903/last.pth`。
回退 v1：`--model models/checkpoints/best.pth`。
HUD 默认 `--hud compact`；`--hud off` 恢复原有骨架/标签样式，并关闭快提示；`--hud detail` 显示重心位移、
框宽高比、关键点均值、腿角与事件阈值，适合录制技术展示视频。
快提示默认跟随 `FALL_FAST_HINT_ENABLED`（模板默认 `true`）；`--fast-hint on/off` 可覆盖本次运行的开关，
用于做“开/关快提示”的对照回归。

---

## 八·五、标注视频 HUD（展示层）

HUD 的目标不是“让画面看起来告警了”，而是让评审能看懂三件事：

1. 模型当前看到了谁、取到了哪些姿态特征；
2. LSTM 当前预测什么、分数多少；
3. 为什么尚未形成正式跌倒事件（窗口未满 / 确认门未通过 / 分数未达事件阈值）。

### 8.5.1 开关与模式

| 模式 | 配置 | 行为 |
| --- | --- | --- |
| `off` | `FALL_HUD_MODE=off` 或 `--hud off` | 不绘制 HUD，恢复原有骨架、人体框、`P:n NORMAL` 标签样式，用于对照 |
| `compact` | 默认 | 简洁卡片：人员、LSTM 类别+分数、躯干角、特征有效性、窗口/确认进度 |
| `detail` | `FALL_HUD_MODE=detail` 或 `--hud detail` | 额外显示重心高度、归一化位移、框宽高比、关键点均值、腿角、事件阈值 |

- 服务端配置：`FALL_HUD_MODE`（`.env` 或环境变量），非法值回退 `compact`；
- 命令行：`--hud off|compact|detail`；
- 仅当生成标注视频时绘制（`with_output=true` 或 CLI 指定 `-o`）；`with_output=false` 不绘制；
- 注：HUD 文本用英文短标签，因为 OpenCV 默认 Hershey 字体无法绘制中文，且不额外引入字体文件。

### 8.5.2 显示字段与口径

| HUD 标签 | 数据来源 | 显示规则 |
| --- | --- | --- |
| `PERSON n` | 逻辑人员 ID（`logical_person_id`） | 与事件 JSON 的 `logical_person_id` 一致；不是原始 track ID |
| `LSTM` | 原始预测类别 + **该预测类别自己的分数** | `NORMAL 96%` / `FALLEN 87%`；窗口未满时显示 `--`。正常类的分数不会被标成跌倒概率 |
| `TORSO`（v2） | `torso_angle` | 归一化值 × 180 显示角度；特征无效显示 `N/A`，不显示 0 度 |
| `BODY`（v1） | `body_angle` | 归一化值 × 180 显示角度；v1 没有有效性标记，因此不与 v2 的 `TORSO` 混用 |
| `FEATURES`（v2） | `torso_visible` / `legs_visible` | 这两个字段是**有效/无效标记**，不是可见百分比；显示 `OK/N/A` 或 `VALID/UNAVAILABLE` |
| `FEATURES`（v1） | — | 显示 `V1 (NO VALIDITY)`；v2 独有的躯干/腿部有效性字段不伪造 |
| `WINDOW` | `TrackManager` 实际缓存长度 / `window_size` | 例如 `18 / 30`；窗口未满时不能分类，HUD 不给出分数 |
| `GATE` | `FallStateGate` 只读确认计数 / 确认帧数 | 例如 `2 / 3`；计数规则完全由确认门提供，HUD 不复制计数 |
| `COG dNorm` | `cog_height` + `vertical_velocity` | 位移是相邻观测的归一化重心差；`DOWN` 表示向下，`UP` 表示向上，`FLAT` 表示接近 0；**不是 m/s 或物理速度** |
| `BBOX` | `bbox_aspect_ratio` | 人体框宽高比，仅 detail 模式 |
| `KP` | `keypoint_confidence` | 关键点平均置信度百分比，仅 detail 模式 |
| `LEG`（v2） | `leg_angle` | 归一化值 × 180；无效显示 `N/A`，仅 detail 模式 |
| `EVENT >=` | `confidence_threshold` | 事件置信度阈值，仅 detail 模式 |

### 8.5.3 状态语义（避免“看起来已经告警”）

| 实际状态 | HUD 表达 | 颜色/行为 |
| --- | --- | --- |
| 人员关联不确定 | `TARGET UNCERTAIN` | 中性/橙色；不挂其他人的特征或分数（关联不确定时不生成 HUD 卡片） |
| 时序窗口未满 | `WARMING UP` + `WINDOW 18/30` | 蓝色；只展示积累进度，`LSTM --` |
| 模型预测正常 | `MONITORING` + `LSTM NORMAL xx%` | 绿色；展示正常类自己的分数 |
| 连续跌倒预测但确认门未通过 | `CHECKING` + `GATE 2/3` | 黄色；属于算法确认过程，**不等于已形成事件** |
| 确认门通过但分数低于事件阈值 | `BELOW EVENT THRESHOLD` | 中性灰；明确尚未达到事件条件，`GATE` 仍显示真实计数 |
| 当前目标对应正式跌倒事件 | `FALL EVENT` | 红/橙；配合原有顶部告警横幅，事件条件仍由原流程决定 |
| 已有事件的目标丢失 | 原有 `TARGET LOST` 告警 | 保留原事件丢失提示；停止更新该人的特征卡，不把旧数据当当前观测 |

> `GATE 2/3` 表示确认门连续收到 2 帧“跌倒类”原始预测，**不是**“连续两帧超过最终事件阈值”。
> 三帧确认门与最终事件置信度阈值是两个独立条件，HUD 分别用 `GATE` 与 `BELOW EVENT THRESHOLD` / `EVENT >=` 表达。
>
> 确认成功后确认门内部计数仍可能继续增长；HUD 的 `GATE` 只读显示会封顶为 `3 / 3`，但不会修改确认门的正式计数。

### 8.5.4 布局与兼容

- 卡片优先放在人体框右侧，空间不足时依次尝试左侧、上方、下方、四角；
- 卡片始终限制在视频边界内，并为顶部告警横幅、底部状态栏预留区域；
- 多人按固定顺序（事件 → 确认中 → 低于阈值 → 积累中 → 正常，再按人员 ID）排布，尽量避让其他人物框和已放置卡片；
- 同一人员的卡片优先沿用上一帧位置，减少逐帧跳动；
- 人数超过 3 或画面小于 640×480 时，`detail` 自动退化为简洁卡片；超过 6 人时只绘制优先级最高的 6 张卡；
- 字体缩放限制在约 0.85～1.6 倍基准，避免 1080p/4K 上文字过大、低分辨率上不可读；
- v1 检查点回退时只显示 v1 实际字段（`BODY`、`COG`、`BBOX`、`KP`），v2 独有的 `TORSO/LEG` 有效性显示为不支持。

### 8.5.5 展示与判断分离（硬约束）

- 模型输入仍是原来的特征序列；角度换算只在 `hud.py` 的展示数据里做，不写回 `FeatureVector`；
- 原始分类结果、确认门结果、最终事件状态分别保存；HUD 不修改确认计数、阈值或事件关联；
- HUD 不重复执行 LSTM，不额外跑推理；
- `off` 模式保留原有标注，便于做“开/关 HUD 事件结果不变”的回归对照。

### 8.5.6 验证

```bash
cd algorithm
python -m unittest discover -s tests -v
```

测试覆盖：字段单位与缺失值、正常类分数不被误标、窗口/确认进度封顶、v1/v2 兼容、卡片避让与边界；
另有事件归属回归（A 丢失后 B 独立跌倒）和带模拟检测器/分类器的完整流水线回归（HUD off/compact 事件结果一致）。
真实视频回放需要先补齐 `algorithm/models/` 下的 `.pt` / `.pth` 权重；没有权重时只能验证展示数据与布局逻辑，
不能把合成截图当成真实检测效果。建议分别用 720p、1080p 和网页内缩小播放检查可读性，并覆盖台阶、推车、
洗衣等真实场景。

---

## 八·六、动作异常快提示（快通道）

快提示是**展示层**，不是第二个检测器，也不是 LSTM 的替代品：

- 它使用已提取的逐帧 v2 特征，不需要等 30 帧 LSTM 窗口积满；
- 它只输出黄色 `MOTION WARNING`（动作异常，尚未确认），不创建跌倒事件、不写告警；
- 它不修改 `_classify`、`FallStateGate.update`、事件创建条件或送入 LSTM 的序列；
- 人员身份不确定时不更新；人员丢失或切换时旧提示不继承。

### 8.6.1 触发依据与单位

第一版只对 **v2 特征**启用，因为 v1 没有躯干/腿部有效性标记：

| 线索 | 来源 | 口径 |
| --- | --- | --- |
| 快速下降 | `cog_height` 的短时间变化 | 归一化画面高度的位移；正值为向下，不是 m/s |
| 躯干突变 | `torso_angle` 的短时间变化 | v2 存储 0～1，展示/比较时 ×180 成角度 |
| 特征可用性 | `torso_visible` | 无效帧不能当 0 度参与触发 |

触发要求**下降和躯干变化同时成立**：强下降 + 支持性躯干变化，或强躯干变化 + 支持性下降。
单独的低姿势、身体水平、进入静止不会触发；向上恢复、轻微抖动、慢速坐下/弯腰也不会触发。
阈值和时间窗均可配置，默认值只是保守占位值，尚未完成真实素材校准。

### 8.6.2 状态与 HUD 表现

| 实际状态 | HUD | 行为 |
| --- | --- | --- |
| 正常监测 | 原有 `MONITORING` / `WARMING UP` | 快提示不显示 |
| 动作疑似异常 | 黄色 `MOTION WARNING` + `REASON FAST DROP + TORSO CHANGE` | LSTM 窗口未满时显示 `WINDOW n/30`、`LSTM --`；窗口已满时显示真实 LSTM 类别和分数，正常仍是 `NORMAL xx%`，不改写成跌倒 |
| 模型确认中 | 原有 `CHECKING` + `GATE n/3` | LSTM 跌倒预测优先于快提示，快提示不冒充模型结论 |
| 正式事件 | 原有 `FALL EVENT` | 正式状态优先，并清除该人员快提示 |
| 提示解除 | 回到监测 | 线索消退或达到最长展示时间后解除；消失不等于“确认安全” |

默认每人最长展示 `1.2s`，线索消退 `0.4s`，重复触发冷却 `1.2s`。同一持续动作不会每帧产生新提示；
若要再次提示，需要线索先消退并经过冷却。计时使用秒而非帧数，不同视频帧率下持续时间不随帧率成比例变化。

### 8.6.3 配置与开关

- 服务端：`FALL_FAST_HINT_ENABLED=true/false`，以及 `FALL_FAST_HINT_*` 阈值（见 `algorithm/.env.example`）；
- 命令行：`--fast-hint on|off`；
- `--hud off` 会关闭 HUD 并跳过快提示，保留原有标注作为对照；
- 非法布尔值关闭快提示；非法数值回退默认值并写日志。

### 8.6.4 适用边界

- 只适合提示“快速下降或姿态突变”；**无法单独识别已经静止躺倒的人**，也不能保证每次跌倒都更早提示；
- 摄像头实时告警、前端提示、后端告警接口不属于第一版范围；提示只出现在上传/指定路径视频的输出标注画面中；
- 坐下、弯腰、快速躺下可能造成误提示，必须用独立视频复核；
- 阈值调优用的跌倒视频只能用于观察和调参，不能当作泛化效果证明。

### 8.6.5 验证

```bash
cd algorithm
python -m unittest tests.test_quick_hint -v
python -m unittest discover -s tests -v
```

`test_quick_hint.py` 覆盖下降/躯干/组合、无效特征、抖动、坐下弯腰、向上恢复、超时、连续触发抑制、
人员切换、视频重置和不同 fps 的持续时间；`test_pipeline_hud_regression.py` 覆盖快提示早于 LSTM 窗口、
快提示开关前后事件一致、正式事件优先和 `--hud off` 对照。

真实视频验收仍需在权重与 OpenCV 就位后，用台阶跌倒、推车、洗衣服作为正例，坐下、弯腰、快速躺下作为负例，
记录从动作起点到提示的延迟、每分钟误提示次数、提示是否早于首个 LSTM 分类，以及 720p/1080p/网页缩放下的可读性。

---

## 九、事件 JSON 字段（12 字段）

示例文件：`models/output/test_events.json`

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `type` | string | 事件类型，固定 `fall` |
| `event_id` | int | 事件序号，同一视频内从 1 递增 |
| `track_id` | int | 逻辑人 ID（与 `logical_person_id` 同值，保留兼容） |
| `logical_person_id` | int | 逻辑人 ID，跨轨迹片段保持稳定 |
| `raw_track_ids` | int[] | 归属该逻辑人的原始跟踪 ID 列表 |
| `candidate_person_ids` | int[] | 事件期间出现过的候选人体 ID |
| `target_status` | string | 事件收尾状态，`target_lost`（目标离开画面）或 `target_observed` |
| `start_frame` | int | 事件开始帧 |
| `end_frame` | int | 事件结束帧 |
| `timestamp_start` | string | 开始时间（视频内相对时间，`HH:MM:SS.mmm`） |
| `timestamp_end` | string | 结束时间（同上） |
| `confidence` | float | 事件置信度（0–1，保留 3 位） |

> 事件起止由目标关联状态决定：`end_frame` 对应“目标丢失/仍可见”的时刻，不是跌倒动作的起止，
> 因此事件时长会明显长于跌倒动作本身。若需要精确跌倒时刻，应另取首次触发告警的帧。

> **事件归属规则**：没有外观/ReID 证据时，一个新人员跌倒不会被自动接到已有的 `target_lost` 事件上，
> 而是创建独立事件。只有显式提供达到阈值的 `appearance_similarity`（或未来接入的真实 ReID 证据）才允许重连；
> 这样 A 丢失后 B 跌倒不会继承 A 的 `start_frame` 和原始 track ID。

---

## 十、已知限制

1. **请求级参数的作用域**：`confidence` / `cooldown` 只覆盖**本次请求**的推理，在推理锁内生效并
   结束后恢复；并发请求不会互相污染，但也不会改变服务级 `FALL_*` 配置（重启后仍以 `.env` 为准）。
2. **推理分辨率**：检测器未显式设置 `imgsz`，默认 640，而姿态权重按 1024 微调，远处小目标召回会受影响。
3. **速度**：CPU 约 12–15 帧/秒，60 秒 1080p 视频约 2 分钟，长视频请直接调用接口并放宽超时。
4. **v2 分类器为小样本训练**（813 条、train-only，无独立验证集），指标不宜作为泛化性能对外承诺；
   推车、遮挡等场景仍可能漏检。
5. `metadata.model_version` 是流水线内置标识（当前 `1.0`），不代表权重版本；实际权重以
   `/models/status` 的 `lstm_checkpoint` / `yolo_active_name` 为准。
6. **HUD 是展示层**：不改变检测/分类/确认/事件结果；`off/compact/detail` 的对照只应影响标注画面，
   不应影响 `events` 内容、数量或触发帧。真实视频效果需要在权重就位后验证。

---

## 十一、常见问题

- **`/health` 返回 `loaded=false`**：按第三节核对四个权重文件是否就位，注意 `FALL_LSTM_CHECKPOINT`
  是相对 `FALL_MODEL_DIR` 的路径（因此正确写法是 `models/checkpoints/...`）；`/health` 只显示相对路径，
  需要完整路径请查 `/models/status`。
- **`FallModelNotFoundError`**：错误信息里会给出期望的绝对路径，按路径补齐即可。
- **`No module named lap`**：执行 `pip install "lap>=0.5.13,<0.6"`。
- **`No module named uvicorn` / 依赖找不到**：确认已激活虚拟环境，且 `pip install -r requirements.txt`
  是在该环境中执行。
- **标注视频打不开**：输出为 H.264（`avc1`），可用 PotPlayer / VLC / Chrome 直接播放。

---

## 十二、与朝夕护行业务端的对接（可选）

服务与前端的对接不在本仓库范围内。业务侧接入有两种方式：

1. 管理端上传视频后调用 `/detect`，取 `events` 与 `output_url` 展示、回放；
2. 后端在 `events` 非空时调用现有 `/api/alert` 写入告警，进入人工处置流程。

生产部署建议：

1. 设置随机 `FALL_API_KEY` 开启鉴权（`/health` 保持匿名供监控探活）；
2. 设置 `FALL_CORS_ALLOWED_ORIGINS` 为实际前端域名白名单；
3. `detect/file` 仅接受 `uploads/`、`outputs/` 内路径，若需接入外部存储请挂载到这两个目录之下。
