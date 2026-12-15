# 管理端 API 与页面契约

> 状态：生效 ｜ 版本：v1.2 ｜ 更新：2026-12-15
> 前缀：`/api/v1/admin` ｜ 鉴权：安全链允许 `ADMIN` / `SUPPORT`，但当前全部管理端 Controller 均标注 `@PreAuthorize("hasRole('ADMIN')")`，**实际仅 ADMIN 可访问**；`ADMIN_ALLOWED_IPS` 非空时另受 IP 白名单限制
> 关联：[api.md](./api.md)、[data-model.md](./data-model.md)、[ui-system.md](../dev/ui-system.md)

## 0. 约定

- 所有响应沿用 [api.md](./api.md) §1 的 `camelCase`、字符串 ID、ISO-8601 UTC、显式 null、`ApiError`。
- 列表统一 `items/total/page/size`。
- 写操作写 `admin_audit_log`（`admin_user_id/action/target_type/target_id/before_json/after_json/ip/request_id/created_at`）；审计表由触发器保护不可改写。

## 1. 指标

`GET /metrics/overview?range=7d`（`range` 仅支持 `1d|7d|30d`，只影响 AI 调用与新增统计窗口）

```json
{
  "totalUsers": 120,
  "newUsers": 8,
  "sessions": 45,
  "completedSessions": 40,
  "reports": 40,
  "averageScore": 74.2,
  "aiCalls": 860,
  "aiFailures": 12,
  "aiTokensIn": 420000,
  "aiTokensOut": 68000,
  "aiCostMicros": 6580000,
  "aiLatencyP95Ms": 840,
  "activeUsersToday": 12,
  "range": "7d"
}
```

> 成本 `aiCostMicros` 是按 `AI_PRICE_*` 配置估算的微元；`aiLatencyP95Ms` 取 `ai_call_log.latency_ms` 的 P95（不是首 token）。

## 2. 题库

`GET /questions?page=1&size=20&status=&dimension=&difficulty=&jobFamily=&keyword=`

```json
{
  "items": [{
    "id": "30001", "title": "缓存一致性", "stem": "……",
    "jobFamily": "后端", "dimension": "DEPTH", "difficulty": "MEDIUM",
    "tags": ["Redis", "缓存"], "status": "PUBLISHED",
    "source": "IMPORT", "sourceRepo": "didilili/mianstack",
    "company": null, "createdAt": "..."
  }],
  "total": 22409, "page": 1, "size": 20
}
```

- `GET /questions/{id}` 与 `POST /questions/{id}/reindex` **未实现**（无详情端点、无向量索引）。
- `POST /questions` 新建，`PATCH /questions/{id}` 更新，`POST /questions/{id}/publish` 发布，`POST /questions/{id}/archive` 归档（仅改状态）。
- `POST /questions/import`（JSON 同步批量导入，**不是** multipart 文件上传）：`{"sourceRepo":"...","items":[...]}`，返回 `{"id":"1","sourceRepo":"...","totalCount":100,"successCount":98,"failedCount":1,"skippedCount":1,"status":"DONE","errorReport":[...],"createdBy":"...","createdAt":"...","finishedAt":"..."}`。
- `GET /questions/batches?page=1&size=20` 分页查询导入批次（同结构；**不存在** `GET /questions/import/{batchId}`）。

新建请求：

```json
{
  "title": "缓存与数据库一致性",
  "jobFamily": "后端",
  "dimension": "DEPTH",
  "difficulty": "MEDIUM",
  "tags": ["Redis", "缓存"],
  "stem": "在高并发场景下如何保证缓存与数据库一致性？",
  "referenceAnswer": "……",
  "scoringPoints": [{"point": "延迟双删", "weight": 0.3}],
  "company": "示例公司",
  "sourceUrl": "https://...",
  "sourceLicense": "MIT",
  "language": "zh-CN"
}
```

## 3. 用户与额度

`GET /users?keyword=&status=&page=1&size=20`

```json
{
  "items": [{
    "id": "1", "email": "user@example.com", "nickname": "示例用户",
    "role": "USER", "status": "ACTIVE", "planCode": "PRO",
    "interviewCredits": 29, "resumeCredits": 9998,
    "createdAt": "...", "lastLoginAt": "..."
  }],
  "total": 2, "page": 1, "size": 20
}
```

- `PATCH /users/{id}/status`：`{"status":"ACTIVE|DISABLED"}`。
- `POST /users/{id}/quota`：`{"type":"INTERVIEW|RESUME","delta":3,"reason":"客服补偿","idempotencyKey":"admin_..."}`
  - `delta>0` 增加，`delta<0` 扣减；写 `quota_ledger`，幂等键 `admin-quota:{key}`。

## 4. Prompt 模板

- `GET /prompts`：`{id,code,name,scene,description,activeVersion,createdAt,updatedAt}`
- `POST /prompts`：`{code,name,scene,description}`
- `GET /prompts/{code}/versions`：版本列表（含 status/content/contentHash/createdBy/publishedAt/createdAt）
- `POST /prompts/{code}/versions`：`{version,content,variablesSchema,modelConfig}` → DRAFT
- `POST /prompts/{code}/versions/{version}/publish`：归档旧 PUBLISHED，发布新版本（当前不校验评测报告）
- `GET /prompts/{code}/active`：读取当前发布版本（`PromptProvider` 运行时按 scene 查 PUBLISHED 并缓存 60s，未发布回退内置提示词）
- **未实现**：`POST /prompts/{code}/rollback`、`POST /prompts/{code}/versions/{version}/evaluate`（离线评测）；需要回滚时重新发布历史版本。

运行时 `PromptProvider` 按 `scene` 读取 PUBLISHED 内容；缺失时回退内置 Prompt：
`resume_parse`、`jd_analyze`、`question_gen`、`feedback`、`report` 等场景（以 `AiScene` 与内置调用点为准）。

## 5. AI 调用日志

`GET /ai-calls?page=1&size=20&scene=&status=&userId=&sessionId=&model=&requestId=`（筛选参数以 Controller 为准）

```json
{
  "items": [{
    "id": "1", "userId": "1", "sessionId": "9001", "scene": "FEEDBACK",
    "provider": "openai-compatible", "model": "deepseek-chat",
    "status": "SUCCESS", "tokensIn": 820, "tokensOut": 240,
    "firstTokenMs": null, "latencyMs": 2100, "errorCode": null,
    "requestId": "req_...", "traceId": "...", "createdAt": "..."
  }],
  "total": 1, "page": 1, "size": 20
}
```

## 5.1 其他已实现管理端点（摘要）

- `GET/PUT /ai-config`、`POST /ai-config/test`：AI 运行时配置与连通性测试（Key 掩码返回 / AES-GCM 存库）。
- `GET /settings/quota`、`PUT /settings/quota`：平台策略（注册开关、每日上限、邀请奖励、风控阈值、AI 工具上限）。
- `GET /metrics/overview?range=1d|7d|30d`：指标概览（见 §1）。
- `GET /diagnostics/reports?limit=20`、`GET /diagnostics/sessions/{sessionId}?aiCallLimit=20`：报告积压与单场时间线。
- `GET /experiments`、`POST /experiments`、`POST /experiments/{id}/status`：实验 CRUD（未接运行时）。
- `/evals/**`：**未实现**；Prompt 离线评测 / 回滚未实现；实验分组指标未实现。

## 6. 审计日志

`GET /audit-logs?page=1&size=20&action=&actorId=`

```json
{
  "items": [{
    "id": "1", "actorId": "3", "actorEmail": "ops@example.com",
    "action": "QUESTION_PUBLISH", "targetType": "QUESTION", "targetId": "30001",
    "before": {"status": "DRAFT"}, "after": {"status": "PUBLISHED"},
    "requestId": "req_...", "createdAt": "..."
  }],
  "total": 1, "page": 1, "size": 20
}
```

## 7. 前端页面

- 路由 `/admin`，需要 `ADMIN`（安全链允许 `SUPPORT`，后端当前管理端 Controller 仅放行 ADMIN）；`USER` 访问跳工作台并提示无权限。
- 侧边栏与用户菜单仅在 `role=ADMIN|SUPPORT` 时显示“管理后台”（实际接口可能返回 403，以后端 `@PreAuthorize` 为准）。
- 当前页签：概览、题库、用户、AI 日志、运行诊断、Prompt、AI 配置、平台策略、审计日志；沿用 `PageHeader/Card/Button/Badge/Dialog/EmptyState`。
- 写操作按角色与权限禁用；当前所有管理端 Controller 均为 `@PreAuthorize("hasRole('ADMIN')")`。