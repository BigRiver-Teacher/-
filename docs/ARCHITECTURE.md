# 架构说明（ARCHITECTURE）

## 总体结构

浏览器访问 Vite 5173 或预览 4173。业务请求带登录身份，代理保留 /api 前缀。

| 路径 | 默认目标 | 用途 |
| --- | --- | --- |
| /api/fall-detection | FastAPI 8001 | 视频任务、异步结果和标注视频。按部署配置附加 X-API-Key |
| /api/algo-demo | Node 8091 | 实时测试鉴权、WebRTC 信令、统计事件中转 |
| 其他 /api | Spring Boot 8080 | 五角色业务、MySQL 8、私有附件鉴权 |
| /uploads | 旧公开资源 | 照护照片与检查附件独立存放，禁止使用此目录 |

## 四端与 5 类角色

四个前端端 + 5 类数据库角色（`user.role` 字段取值）：

| 端 | 角色码 | 演示账号数 | 职责范围 |
| --- | --- | --- | --- |
| 管理员端 | `admin` / `staff` | 1 + 4 | 全局管理：统计、老人档案、设备、咨询、陪护、告警、空间、干预、日程、对话监管、系统管理 |
| 专家端 | `expert` | 2 | 我的咨询、排班请假、只读健康档案、干预建议 |
| 陪护端 | `caregiver` | 2 | 负责老人、今日任务、告警处置、健康记录、空间巡检、联系家属 |
| 陪护主管 | `supervisor` | 2 | 排班管理、请假审批、全组视角 + 陪护端全部功能 |
| 老人端（家属代办） | `elder` | 2 | 健康概览、在线咨询与打分、联系护工、提醒、一键呼叫 |

> 合计 **13 个演示账号**（9 个业务演示 + 4 个 staff 内置账号），密码统一 `123456`，详见根目录 README。

## 模块职责

| 模块 | 技术栈 | 端口 | 职责 |
| --- | --- | --- | --- |
| frontend | Vue3 + TS + Vite + Element Plus + ECharts + Pinia | 5173（dev）/ 4173（preview） | 四端界面、大屏图表、业务交互 |
| backend | Spring Boot 3.3.4 + MyBatis-Plus + MySQL | 8080 | REST 接口、JWT 鉴权、RBAC、业务逻辑、数据访问 |
| algorithm | FastAPI + PyTorch + Ultralytics | 8001 | 视频跌倒检测，输出事件 JSON 与标注视频 |

## 认证与授权

1. **身份**：登录（手机号 + 明文密码，后端 BCrypt 比对）签发 JWT，`Authorization: Bearer <token>` 携带；
   生产环境 `JWT_SECRET` 无内置默认值，长度 < 32 位直接启动失败。本地开发由 `LocalEnvBootstrap` 在容器启动前
   自动补齐（读 `backend/.env.local`，缺失密钥时读/生成 `backend/.jwt-secret.local`），不覆盖已有环境变量。
2. **默认拒绝**：`JwtAuthenticationFilter` 对**所有**路径默认要求有效 Token，仅放行白名单
   （`/api/auth/**`、Knife4j 文档、`/uploads/**`、`/favicon.ico`、`/error`、`OPTIONS` 预检）；
   未携带或无效 Token 直接返回 401 JSON，不进入 Controller。
3. **RBAC**：`@RequireRole` 声明 + `RoleAuthInterceptor` 校验，**以数据库中的真实角色为准**，
   不信任 JWT 内的 `role` claim；越权返回 403。
4. **数据行级隔离**：按角色 + 服务关系（`elder_caregiver` / `elder_expert` / `elder_family`）过滤，
   一个账号只能访问本人服务对象的数据。
5. **前端**：路由 `meta.roles` 仅作展示层拦截，真实权限以后端 `/api/user/profile` 返回的角色为准。

## 数据流

1. Spring Boot 的 care 包复用现有登录、事务与 MySQL。care_resident 确定社区，care_active_relation 区分在职护工档案与账号，care_primary 只返回明确指定的有效主责。授权时重新校验关系。
2. WorkCenter 聚合原任务、审批、会话、通知和各 WorkItem.Source。业务表记录状态，按业务类型、编号、节点去重。站内消息以接收者和事件键去重，care_delivery 记录重试。
3. 算法输出检测结果。人工选定老人和事件后，业务端用任务编号和事件编号去重。SOS 和服务紧急上报也进入 AlarmFlow。时间轴、复核、跌倒记录、回访任务和业务状态在事务中维护。
4. VisitService 按预约处理打卡、项目、观察、异常与反馈。CarePhotos 和 InspectionFiles 在鉴权后调用 PrivateFiles。客户端离开照片页面后释放临时图像地址。
5. CareChanged 在事务提交后触发独立重评，RiskEvidence 提取依据，RiskRules 计算各维度，RiskService 保存有效快照和待复核事项。启动与每日凌晨复查。超时扫描单独按数据库期限处理。

详见 [升级、配置与验收](智慧照护V1交付.md)。

## 关键约定

- 后端统一响应 `{code, message, data, timestamp}`，业务成功 `code=200`，且 **HTTP 状态码与 body.code 一致**；
- 分页返回 `{total, list}`，入参接受 `page/size`（推荐）、`current/size`、`pageNum/pageSize` 三种写法，
  由 `PaginationAliasFilter` 归一化；非法分页值返回 400 友好提示；
- 异常统一由 `GlobalExceptionHandler` 处理：400 参数错误、401 未认证、403 越权、404 不存在、429 限流、500 脱敏；
- 前端 axios baseURL=`/api`，拦截器统一提示 401/403/404/500（800ms 内相同提示去重），
  并注册全局渲染错误兜底避免空白页；
- 算法服务响应结构同为 `{code, message, data, timestamp}`，错误信息不回显服务器绝对路径；
- 后端接口文档：Knife4j `/doc.html`，OpenAPI `/v3/api-docs`；算法接口文档：`/docs`。

## 运行顺序

数据库完成三份迁移后，依次启动后端 8080、前端 5173、算法 8001、实时中转 8091。
详见根目录 `README.md` 的“快速开始”，回归与发布检查见 `docs/RELEASE_CHECKLIST.md`。
