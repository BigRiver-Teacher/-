# 朝夕护行 · 快速开始（新人版）

完整的逐步配置、真实手机访问和语音模型下载见 [运行与演示指南](运行与演示指南.md)。本页面是一页快速入口；旧库禁止重新初始化。

1. 安装 JDK 17/21、Maven 3.6+、MySQL 8、Node 22.18+ 或 24.12+、Python 3.10/3.13；将命令加入 PATH。
2. 克隆目标分支，进入实际仓库目录（通常 zhaoxi-huxing）。

~~~powershell
git clone -b feat/fall-detect-upload <仓库地址>
cd zhaoxi-huxing
~~~

3. 干净克隆首次运行 scripts/setup-local.bat，准备 Python 虚拟环境及视觉算法权重。仓库已含 algorithm/weights/fall-detection-weights.zip，解压目标是 algorithm/models/（包内包含 4 个文件）。默认通用姿态权重为 yolo11n-pose.pt。新老人语音模型需额外从官方源下载并依照 [语音模型步骤](运行与演示指南.md) 安装；不安装仍可使用手动求助和其他功能。
4. 准备隔离 MySQL 演示库。确认新库不存在，再执行：

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/new-demo.ps1 -Database elderly_care_demo
~~~

   该脚本创建新库、导入虚构数据、应用 001–014 迁移。已有库先备份、停写、只读预检后使用 upgrade-care.ps1 -Apply，**不得**运行 init.sql 或 seed_data.sql，详见 [运行与演示指南](运行与演示指南.md)。

5. 将 backend/.env.local.example 复制成 backend/.env.local，填写真实本地 MySQL 密码和 DB_URL（指向上一步新库），无需把私密值提交 Git。JWT 缺失时由本地引导生成。在独立终端启动可选语音服务，并在启动后端之前设置 CARE_VOICE_PORT=8002。然后启动：

~~~powershell
$env:SERVER_ADDRESS='127.0.0.1'
$env:FALL_HOST='127.0.0.1'
$env:APP_AUTH_REGISTRATION_ENABLED='false'
$env:FALL_API_KEY=[guid]::NewGuid().ToString('N')+[guid]::NewGuid().ToString('N')
# 启用小夕且8002已就绪才设置：
# $env:CARE_VOICE_PORT='8002'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/start-all.ps1 -Production
~~~

6. 浏览器打开 http://localhost:4173/login；算法健康接口 http://127.0.0.1:8001/api/fall-detection/health 应返回 loaded=true。http://localhost:4173/mobile 是电脑移动端演示，普通与无痕窗口可同时使用不同角色。开发模式去掉 -Production（默认 5173）。
7. 新建库的演示账号密码均为 123456，仅供隔离演示。管理员 13800000000、专家 13800001001、陪护 13800002101、陪护主管 13800002201、家属 13800003001；老人本人账号需管理员在账号权限中新增，绑定其虚构档案编号，不是家属账号。不要暴露默认账号到公网。
8. 管理员跌倒预警上传视频 → 人工确认生成告警；或老人端“小夕小夕”→ 求助（或手动 SOS）→ 陪护接单 → 通知家属。真实手机与电脑应共用同一个服务端和数据库。手机麦克风、相机、定位需可信 HTTPS 与实际设备权限；请阅读 [HTTPS步骤](运行与演示指南.md)。不要跳过证书校验或对公网开放演示服务。

进一步：[本地技术配置](LOCAL_SETUP.md)、[算法模型与参数](../algorithm/README.md)、[照护迁移说明](智慧照护V1交付.md)。
