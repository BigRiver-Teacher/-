# 阶段三关键接口契约

`phase3-api-contracts.json` 是登录、用户信息、地图、聊天、告警、社区审核、排班审批和通知偏好的接口目录。前后端共享以下约定。

- 所有 JSON 响应使用 `code`、`message`、`data`、`timestamp` 包装。成功业务码为 `200`。失败响应的 `data` 为 `null`，HTTP 状态码与业务码一致。
- `timestamp` 使用 `yyyy-MM-dd HH:mm:ss`。业务日期字段使用 ISO 可解析的日期时间字符串。
- 分页数据使用 `total` 和 `list`，列表始终为数组。
- 告警 `id` 以字符串返回，避免雪花 ID 在 JavaScript 中丢失精度。
- 可空业务字段保留在响应中并允许 `null`。字段删除、类型改变、必填字段变化和状态码变化需要同步更新目录并通过契约测试。

`frontend/scripts/contract-check.mjs` 提供无额外依赖的静态契约检查，运行 `cd frontend; npm run contract:check`。脚本检查接口方法与路径唯一性、统一响应字段、错误状态码、分页结构和请求字段规则。

关键接口的真实 HTTP 验证继续使用 `backend/src/test/resources/e2e/run-http-e2e.ps1` 和 `run-high-impact-e2e.ps1`。静态检查不会伪造服务端成功结果，也不会替代真实 HTTP E2E。
