# 2026-12-24 决赛展示界面（可选）

本补丁包含当晚通过实机浏览器验收的 phase10 展示界面 26 个源码文件；普通业务版本默认不启用。大屏、工作台、告警、健康趋势、风险及服务的部分统计和案例是明确标识的虚构展示数据，不用于实际告警、派单、健康或风险判断。真实新告警优先显示。

在已拉取本分支且无未提交修改的工作树执行：

```bash
git apply --check docs/contest-demo/contest-ui.patch
git apply docs/contest-demo/contest-ui.patch
cd frontend
npm ci
npm run build
```

按现有运行与演示指南连接独立演示数据库、算法和语音服务。地图虚拟老人、设备和人员档案需另按隔离演示环境初始化；本补丁不含数据库、私钥、证书、模型或本机运行目录。实际业务环境请使用未应用补丁的默认源码。

如需还原界面，在无其他修改时从仓库根目录执行 `git apply -R docs/contest-demo/contest-ui.patch`。