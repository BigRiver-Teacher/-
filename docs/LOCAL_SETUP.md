# 朝夕护行 · 本地运行指南（clone 后照着做）

**已有库请先备份、停止写入，按 [智慧照护 V1 交付说明](智慧照护V1交付.md) 执行增量迁移，再启动新版。** 已有库禁止重跑初始化和演示数据脚本。

**当前分支请以 [运行与演示指南](运行与演示指南.md) 中的语音、001–014迁移、老人本人账号、/mobile与HTTPS步骤为准。** 以下为通用技术配置。

适用对象：拿到仓库但没有运行过本项目的同学。目标是在本机跑起完整链路（前端 → 后端 → MySQL → 算法），并用浏览器做跌倒检测。

> 重要前提：算法是本地 Python 服务（FastAPI，8001），不是线上服务。别人访问不到你的 8001，你也不能访问别人的。每个人都要在自己机器上跑一遍下面的步骤。对方不需要懂算法，但要按清单把环境装好。

---

## 0. 你需要准备什么

| 组件 | 版本要求 | 用途 |
| --- | --- | --- |
| JDK | 17 或 21 | 后端 Spring Boot |
| Maven | 3.6+ | 构建新版后端 JAR |
| Node.js | 22+ | 前端 Vite |
| MySQL | 8.0 | 业务数据库 |
| Python | 3.10 或 3.13（推荐 3.13） | 算法服务 |

仓库不含裸权重（.gitignore 排除 *.pt / *.pth），但自带压缩包 algorithm/weights/fall-detection-weights.zip（14 MB）；运行 scripts\setup-local.bat 可一键解压，见第 2 步。

> 新人从零开始建议先看 docs/QUICK_START.md（含软件下载链接与一键脚本）。

---

## 1. clone 仓库

```bash
git clone <仓库地址>
cd zhaoxi
```

---

## 2. 放入权重文件（关键，缺了算法只能降级）

仓库自带 algorithm/weights/fall-detection-weights.zip（约 14 MB，含 4 个文件）。运行 scripts\setup-local.bat 会自动解压；或手动把该 zip 解压到 algorithm/models/ 目录，解压后目录结构应为：

```
algorithm/models/
├── yolo11n-pose-fallen.pt                          # 躺地素材特化权重（可选）
├── yolo11n-pose.pt                                 # 官方通用姿态权重（默认）
└── models/checkpoints/
    ├── v2_hard_samples_20260903/last.pth           # v2 分类器（默认）
    └── best.pth                                    # v1 分类器（可选）
```

自检：

```bash
cd algorithm
python -c "from pathlib import Path; p=Path('models'); print((p/'yolo11n-pose.pt').exists(), (p/'models/checkpoints/v2_hard_samples_20260903/last.pth').exists())"
```

输出两个 True 才算就位。只缺其中某个也能降级运行，但检测效果会变化。

---

## 3. 配置算法服务

```bash
cd algorithm
copy .env.example .env        # Windows
# cp .env.example .env        # Linux / macOS
```

.env 里按需调整：

- FALL_DEVICE=：留空自动选择；写 cpu 强制 CPU（没有显卡就用 CPU）
- FALL_API_KEY=：留空则不鉴权，方便本地演示；设置后 Vite 开发/预览代理从 algorithm/.env 读取并注入请求头
- FALL_MODEL_DIR=models：保持默认即可

> CPU 实测约 8~10 帧/秒，12 秒 1080p 视频约需 48 秒，属于正常速度，不是卡死。

---

## 4. 安装算法 Python 依赖

建议在独立虚拟环境或 conda 环境中安装，避免污染系统 Python。

```bash
cd algorithm
python -m venv .venv
.venv\Scripts\activate           # Windows
# source .venv/bin/activate      # Linux / macOS

# 先按本机情况装 PyTorch（CPU 版示例；需落在 torch>=2.12,<2.16）
pip install torch==2.12.0 torchvision==0.27.0
# 有 NVIDIA 显卡可改用 CUDA 版，见 PyTorch 官网

# 再装其余依赖
pip install -r requirements.txt
```

> 实测可用组合：Python 3.10.20 + torch 2.12.0（CPU）；Python 3.13.12 + torch 2.15.0 也已验证。

验证：

```bash
python -c "import fastapi, uvicorn, torch, ultralytics, cv2, lap; print('deps OK')"
```

---

## 5. 准备数据库

在项目根目录运行 PowerShell 命令。默认连接本机 MySQL 8 的 3306 端口，库名应与后端 DB_URL 一致。未提供环境变量时脚本会提示输入密码。

- 已有库先运行第一条只读预检。核对目标、停止写入并完成备份之后，再运行带 -Apply 的第二条命令。
- 全新本地演示库只需运行 `scripts\01-init-db.bat`，会新建 elderly_care、导入虚构数据并执行 001–014 增量迁移。已有同名库时退出。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care -Apply
```

后端默认连 3306。如果你的库在 3307，启动后端时要显式设置：

```bash
export DB_URL="jdbc:mysql://127.0.0.1:3307/elderly_care?useSSL=false&serverTimezone=Asia/Shanghai&characterEncoding=utf-8&allowPublicKeyRetrieval=true"
```

---

## 6. 启动三个服务

按顺序启动，每个服务一个终端窗口。

### 6.1 后端（8080）

```bash
cd backend
# 若环境里有 SERVER__PORT 之类的变量，会被 Spring Boot 当成 server.port，先清掉
unset SERVER__PORT
export DB_PASSWORD=<你的 MySQL root 密码>
export JWT_SECRET=<一串随机字符串>     # 也可留空，首次启动自动生成到 .jwt-secret.local
mvn -DskipTests package
java -Dserver.port=8080 -jar target/javapratice-0.0.2-SNAPSHOT.jar
```

> JAR 为本地构建产物。使用实时测试时可直接从项目根目录运行 start-all.bat，一并启动 8091 中转。

### 6.2 前端（5173）

```bash
cd frontend
npm ci                    # 首次，或 node_modules 缺失/残缺时
export CODEBUDDY_SAFE_DELETE_BULK_THRESHOLD=100000   # WorkBuddy 环境需要，避免 Vite 清理缓存触发保护
npm run dev
```

### 6.3 算法（8001）

```bash
cd algorithm
python -m uvicorn main:app --host 127.0.0.1 --port 8001
```

---

## 7. 验证

| 检查项 | 地址 / 命令 | 期望 |
| --- | --- | --- |
| 前端 | http://localhost:5173 | 打开登录页 |
| 后端 | http://127.0.0.1:8080/api/stats/overview | 401（未登录属正常） |
| 算法 | http://127.0.0.1:8001/api/fall-detection/health | code:200，loaded:true |
| 算法文档 | http://127.0.0.1:8001/docs | Swagger 页面 |

> 本机若开了 HTTP 代理，curl localhost 可能返回 502，加 --noproxy '*' 绕过。

演示账号（密码均 123456）：

| 手机号 | 角色 |
| --- | --- |
| 13800000000 | 系统管理员 |
| 13800001111 | 工作人员（张三） |
| 13800001001 | 专家 |
| 13800002101 | 护理员 |
| 13800003001 | 家属 |

登录后在「跌倒检测」页面上传视频即可检测；勾选「生成标注视频」可下载带骨架和事件标签的结果。

---

## 8. 常见坑速查

| 现象 | 原因 / 处理 |
| --- | --- |
| 登录报「系统繁忙」、后端日志 Access denied for user root | 后端连错 MySQL（连到了 3306 而不是项目库）。确认 DB_URL 和 DB_PASSWORD |
| 后端起在奇怪端口（如 55749） | 环境变量 SERVER__PORT 被 Spring Boot 当成 server.port，unset SERVER__PORT 并显式 -Dserver.port=8080 |
| 算法 health 返回 loaded:false | 权重没放对位置，回到第 2 步自检 |
| 上传 .webm/.flv/.m4v 报不支持 | 确认 fall_detection_routes.py 的 ALLOWED_EXTENSIONS 与 video_io.py 的 SUPPORTED_EXTENSIONS 一致（本版本已对齐） |
| 前端启动报 SAFE_DELETE_BULK_CONFIRM_REQUIRED | 设置 CODEBUDDY_SAFE_DELETE_BULK_THRESHOLD=100000 后重启 |
| 检测很慢 | CPU 推理约 8~10 FPS，属正常；有显卡可设 FALL_DEVICE=cuda 并装 CUDA 版 torch |
| 前端报「检测服务未启动（8001 无响应）」 | 算法服务没起，或 Vite 代理未读取 algorithm/.env 中的 FALL_API_KEY，或代理 Key 与算法服务配置不一致 |
