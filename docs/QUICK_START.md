# 朝夕护行 · 快速开始（新人版）

**已有库请先备份、停止写入，按 [智慧照护 V1 交付说明](智慧照护V1交付.md) 执行增量迁移，再启动新版。** 已有库禁止重跑初始化和演示数据脚本。

这份文档给**第一次接触本项目**的同学用。按顺序做，大约 30 分钟就能在自己的电脑上跑起来，并用浏览器完成一次跌倒检测。

> 算法是**本地服务**：推理跑在你自己的电脑上，不需要联网调用线上接口，也不需要懂算法原理。每人都需要在自己机器上装一遍环境。

---

## 一、下载并安装软件

按下表下载安装，全部选默认选项即可。**已安装的可以跳过**。

| 软件 | 版本 | 下载地址 | 安装要点 |
| --- | --- | --- | --- |
| Python | 3.10 或 3.13 | https://www.python.org/downloads/ | 安装时**勾选 "Add Python to PATH"** |
| Node.js | 22 LTS | https://nodejs.org/ | 默认安装，自带 npm |
| JDK | 21 | https://adoptium.net/ | 选 Temurin 21，MSI 安装包 |
| MySQL | 8.0 | https://dev.mysql.com/downloads/mysql/ | 记住 root 密码，后面要用 |
| Git | 任意新版 | https://git-scm.com/downloads/ | 默认安装 |

安装 [Maven](https://maven.apache.org/download.cgi) 3.6+，用于构建当前后端源码。

---

## 二、拿到代码和权重

```bash
git clone <仓库地址>
cd zhaoxi
```

**权重包已经在仓库里**：`algorithm/weights/fall-detection-weights.zip`（14 MB，含 4 个模型文件）。不需要另外找人要，一键脚本会自动解压到正确位置。

---

## 三、一键准备 Python 环境

双击运行：

```
scripts\setup-local.bat
```

这个脚本会自动完成：

1. 在 `algorithm\.venv` 创建 Python 虚拟环境
2. 安装 PyTorch（CPU 版）和其余 Python 依赖
3. 把权重包解压到 `algorithm\models\`
4. 从 `.env.example` 生成 `.env`

看到末尾打印「环境准备完成！」和两行 `True` 就成功了。

> 有 NVIDIA 显卡想用 GPU：跳过这个脚本，手动建虚拟环境后，去 https://pytorch.org/get-started/locally/ 选对应 CUDA 版本安装 torch，再执行第 2~4 步（`pip install -r algorithm\requirements.txt`、解压权重、生成 `.env`）。

---

## 四、准备数据库

在项目根目录运行 PowerShell 命令。默认连接本机 MySQL 8 的 3306 端口，库名应与后端 DB_URL 一致。未提供环境变量时脚本会提示输入密码。

- 已有库先运行第一条只读预检。核对目标、停止写入并完成备份之后，再运行带 -Apply 的第二条命令。
- 全新本地演示库只需运行 `scripts\01-init-db.bat`，会新建 elderly_care、导入虚构数据并执行三份增量迁移。已有同名库时退出。

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/upgrade-care.ps1 -Database elderly_care -Apply
```

完成后双击根目录 start-all.bat，可同时启动前后端、算法和中转服务。下方是分开调试前三项的方式。

## 五、启动三个服务

**开三个独立的命令行窗口**，分别执行：

### 窗口 1：后端（8080）

```bash
cd backend
set DB_PASSWORD=<你的MySQL密码>
mvn -DskipTests package
java -jar target\javapratice-0.0.2-SNAPSHOT.jar --server.port=8080
```

### 窗口 2：前端（5173）

```bash
cd frontend
npm ci
npm run dev
```

### 窗口 3：算法（8001）

```bash
cd algorithm
.venv\Scripts\python.exe -m uvicorn main:app --host 0.0.0.0 --port 8001
```

> 如果环境里有 `SERVER__PORT` 变量，后端端口会被它覆盖，先在窗口 1 执行 `set SERVER__PORT=` 清空。

---

## 六、验证是否跑通

在浏览器打开：

| 地址 | 期望 |
| --- | --- |
| http://localhost:5173 | 看到登录页 |
| http://127.0.0.1:8001/api/fall-detection/health | 返回 `"loaded":true` |
| http://127.0.0.1:8001/docs | 看到算法接口文档 |

`loaded:true` 表示权重加载成功，可以做检测了。

---

## 七、登录并检测

演示账号（密码都是 `123456`）：

| 手机号 | 角色 |
| --- | --- |
| `13800000000` | 系统管理员 |
| `13800001111` | 工作人员 |
| `13800001001` | 专家 |
| `13800002101` | 护理员 |
| `13800003001` | 老人 |

登录后进入「跌倒检测」页面，上传一段视频，勾选「生成标注视频」，等待处理完成即可下载带骨架和事件标签的结果。

> 速度参考：CPU 约 8~10 帧/秒，12 秒的视频大约要 48 秒，属正常。

---

## 八、遇到问题先看这里

| 现象 | 处理 |
| --- | --- |
| 登录报「系统繁忙」、后端日志有 `Access denied for user 'root'` | 数据库密码不对，检查窗口 1 的 `DB_PASSWORD` |
| 后端端口变成奇怪的数字（如 55749） | 环境变量 `SERVER__PORT` 覆盖了端口，执行 `set SERVER__PORT=` 后重启 |
| `/health` 返回 `loaded:false` | 权重没解压成功，重新运行 `setup-local.bat` 或手动解压 `fall-detection-weights.zip` 到 `algorithm\models\` |
| 前端启动报 `SAFE_DELETE_BULK_CONFIRM_REQUIRED` | 先执行 `set CODEBUDDY_SAFE_DELETE_BULK_THRESHOLD=100000` 再 `npm run dev` |
| 前端提示「检测服务未启动（8001 无响应）」 | 窗口 3 的算法服务没起，或 `FALL_API_KEY` 与 `.env` 不一致 |
| `pip install` 很慢或失败 | 换国内镜像：`pip install -r requirements.txt -i https://pypi.tuna.tsinghua.edu.cn/simple` |

更完整的排障和技术细节见 `docs/LOCAL_SETUP.md`。
