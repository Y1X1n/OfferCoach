# OfferCoach 开发文档

> AI 模拟面试与简历诊断平台。本文是 `docs/` 的**唯一索引**：先按“你要做的事”找（§1），找不到再看全量地图（§2）。
> 状态：生效 ｜ 版本：v1.12 ｜ 更新：2026-12-15

**文档分工**：

- **做什么 / 不做什么** → [requirements.md](requirements.md)（需求索引，一条一行）+ [design/product-requirements.md](design/product-requirements.md)（业务规则与验收）
- **怎么设计** → [design/](design/)（架构、数据、接口、AI、难点、路线）
- **怎么干活** → [dev/](dev/)（规范、流程、前端、后端、UI、测试）
- **怎么上线与维护** → [ops/](ops/)（部署、CI/CD、可观测性）
- **做到哪了 / 还有什么没定** → [CHANGELOG.md](CHANGELOG.md) + 本文 §4
- **为什么这么选 / 借鉴了什么** → [reference.md](reference.md)

> 单一来源原则：同一结论只在一处维护，其他文档只留指针。发现两处冲突，以“权威文档”标注为准，并在同批修改中删掉重复结论。

## 1. 按你要做的事找

| 你要做的事 | 读这个 |
|---|---|
| 第一次了解项目（10 分钟） | [overview.md](overview.md)（定位 / 形态 / 架构 / 技术栈 / 非功能目标） |
| 确认本期做什么、不做什么 | [requirements.md](requirements.md)（需求编号、优先级、版本、状态） |
| 查业务规则、额度、状态机、验收口径 | [design/product-requirements.md](design/product-requirements.md) |
| 做语音作答 / 题目朗读 / 简历 OCR | [design/ai-tools-prd.md](design/ai-tools-prd.md)（ASR / TTS / OCR 口径与验收） |
| 做目标岗位联网获取（Search / Fetch） | [design/ai-jd-web-prd.md](design/ai-jd-web-prd.md)（面试出题用真实 JD） |
| 做套餐下单 / 支付（微信 / 支付宝） | [design/payment.md](design/payment.md)（oc-pay 服务、渠道、订单状态机与幂等发额度） |
| 看服务怎么拆、为什么这么拆、核心时序 | [design/architecture.md](design/architecture.md) |
| 建表 / 改表 / 写实体 / 查索引与类型 | [design/data-model.md](design/data-model.md)（含命名、类型、软删、建表自查） |
| 写 / 改 HTTP 或 SSE 接口 | [design/api.md](design/api.md) + [dev/workflow.md](dev/workflow.md)（契约冻结与变更；SSE 仅兼容） |
| 写后端（分层 / 事务 / 幂等 / 异步） | [dev/backend.md](dev/backend.md) + [dev/conventions.md](dev/conventions.md) |
| 写前端（目录 / 类型 / 状态 / 轮询 / SSE 兼容） | [dev/frontend.md](dev/frontend.md) |
| 改界面 / 组件 / 交互 / 设计 Token | [dev/ui-system.md](dev/ui-system.md) |
| 做 AI 解析 / RAG / 评分 / Prompt | [design/ai-and-prompts.md](design/ai-and-prompts.md) |
| 查首字 <1s、RAG 精度、Token 成本、防刷 | [design/key-challenges.md](design/key-challenges.md) |
| 写测试 / 跑 AI 评测 / 做验收 | [dev/testing.md](dev/testing.md) |
| 本地起服务 / 部署 / 回滚 | [ops/deployment.md](ops/deployment.md) |
| 改 CI/CD / 打 tag / 灰度发布 | [ops/ci-cd.md](ops/ci-cd.md) |
| 查监控指标 / 告警 / 故障处置 | [ops/observability.md](ops/observability.md) |
| 看排期、里程碑、任务依赖 | [dev/roadmap.md](dev/roadmap.md) |
| 看做到哪了、还剩什么 | [CHANGELOG.md](CHANGELOG.md) |
| 查借鉴来源与取舍依据 | [reference.md](reference.md) |
| 追溯某次复查 / 改造 | [reviews/](reviews/)（只作留档，结论已回写正文） |

## 2. 全量文档地图

状态标记：`生效`（按此执行）/ `评审中`（可讨论、可改）/ `规划`（方向已定、未实施）/ `留档`（历史记录，不作执行依据）。

### 根级——入口与全景

| 文档 | 一句话 | 状态 |
|---|---|---|
| [overview.md](overview.md) | 产品定位、系统形态、架构、技术选型、非功能目标 | 生效 |
| [requirements.md](requirements.md) | 平台需求索引：一条需求一行，含编号、优先级、版本、来源 | 评审中 |
| [reference.md](reference.md) | 外部参考、借鉴来源、采纳/否决裁决 | 生效 |
| [CHANGELOG.md](CHANGELOG.md) | 里程碑总览、当前进度、已知待办 | 生效 |

### `design/`——产品与系统设计

| 文档 | 一句话 | 状态 |
|---|---|---|
| [product-requirements.md](design/product-requirements.md) | PRD：角色、旅程、业务规则、非功能指标、风险 | 评审中 |
| [ai-tools-prd.md](design/ai-tools-prd.md) | AI 工具 PRD：语音作答 ASR / 题目朗读 TTS / 简历 OCR（DeepSeek Tools API） | 评审中 |
| [ai-jd-web-prd.md](design/ai-jd-web-prd.md) | 目标岗位联网获取 PRD：Search / Fetch，面试出题用真实 JD | 评审中 |
| [payment.md](design/payment.md) | 支付（oc-pay）：订单与渠道边界、状态机、下单/回调/退款时序、幂等与对账、配置与安全 | 生效 |
| [architecture.md](design/architecture.md) | ADR（含历史废弃标记）、模块边界、逻辑架构、核心时序、数据与降级 | 生效 |
| [data-model.md](design/data-model.md) | PostgreSQL DDL（28 张表）、Redis Key、题库检索实现（无向量库）、本地存储、建表规范 | 生效 |
| [api.md](design/api.md) | REST 契约、错误码、幂等、内部接口、SSE 兼容协议、接口总览 | 生效 |
| [ai-and-prompts.md](design/ai-and-prompts.md) | 历史 AI 设计稿（Python/RAG/Milvus 方案已废弃；现行实现见 architecture.md ADR-014） | 留档 |
| [key-challenges.md](design/key-challenges.md) | 历史难点方案（SSE 首字等部分已变更；现行实现见 architecture.md / api.md） | 留档 |

### `dev/`——开发规范、流程与实现

| 文档 | 一句话 | 状态 |
|---|---|---|
| [conventions.md](dev/conventions.md) | 跨端开发规范：分支/提交/代码组织/接口/数据库摘要（细节走指针） | 生效 |
| [workflow.md](dev/workflow.md) | 开发流程与契约管理：骨架层/字段层、冻结与变更、自测、联调 | 生效 |
| [pr-workflow.md](dev/pr-workflow.md) | PR 提交流程与硬性限制：分支、尺寸、评审、CI、合并、例外 | 生效 |
| [frontend.md](dev/frontend.md) | Vue 3 目录、TypeScript 约束、状态、反馈轮询与 SSE 兼容封装、性能与安全 | 生效 |
| [ui-system.md](dev/ui-system.md) | Design Token、组件清单、核心组件规格、页面模板、交互铁律 | 生效 |
| [backend.md](dev/backend.md) | Spring Boot 分层、事务、幂等、额度、AI 客户端与异步（历史 MQ/LangChain4j 章节已标注废弃） | 生效 |
| [testing.md](dev/testing.md) | 当前 CI 实况、单测 / Testcontainers、冒烟脚本；E2E / 契约 / AI 评测 / 性能为规划 | 生效 |
| [roadmap.md](dev/roadmap.md) | 8 周里程碑、WBS、关键路径、DoD、风险登记 | 规划 |

### `ops/`——部署与运维

| 文档 | 一句话 | 状态 |
|---|---|---|
| [deployment.md](ops/deployment.md) | 环境矩阵、真实 Compose 用法、镜像、本机备份、安全基线；K8s / Helm 标注未实现 | 生效 |
| [ci-cd.md](ops/ci-cd.md) | 当前 CI 实况；tag 构建 / 发布 / 灰度 / 自动回滚为规划 | 生效（仅“当前实现”落地） |
| [observability.md](ops/observability.md) | 真实指标、日志、诊断与 Runbook；规划指标 / 告警单独分隔 | 生效 |

### `reviews/`——复查与一次性记录

| 文档 | 一句话 | 状态 |
|---|---|---|
| [doc-consistency-review-2026-11-07.md](reviews/doc-consistency-review-2026-11-07.md) | 首版文档一致性问题、修复与遗留项 | 留档 |
| [frontend-review-2026-11-07.md](reviews/frontend-review-2026-11-07.md) | 前端逻辑/UI 复查、P1 修复与剩余 P2 | 留档 |
| [frontend-spec-audit-2026-11-07.md](reviews/frontend-spec-audit-2026-11-07.md) | 阿里前端规范对照、采纳取舍、工具链落地与验证 | 留档 |
| [backend-spec-fusion-2026-11-07.md](reviews/backend-spec-fusion-2026-11-07.md) | 后端规范对照、验收、M0 重构与验证记录 | 留档 |
| [full-stack-audit-2026-11-07.md](reviews/full-stack-audit-2026-11-07.md) | 前端/后端/数据库/中间件/契约五路审查、第一批修复与剩余优先级 | 留档 |
| [architecture-backend-review-2026-11-08.md](reviews/architecture-backend-review-2026-11-08.md) | 后端架构、边界与幂等复查 | 留档 |
| [data-infra-review-2026-11-08.md](reviews/data-infra-review-2026-11-08.md) | 数据模型、索引、Redis、备份与基础设施复查 | 留档 |
| [frontend-ux-review-2026-11-08.md](reviews/frontend-ux-review-2026-11-08.md) | 前端体验、可访问性与交互复查 | 留档 |
| [red-team-review-2026-11-08.md](reviews/red-team-review-2026-11-08.md) | 红队攻击面、可利用路径与优先级 | 留档 |
| [remediation-2026-11-08.md](reviews/remediation-2026-11-08.md) | 额度续发、看门狗、线程池隔离与报告等待评分 | 留档 |
| [load-test-2026-11-08.md](reviews/load-test-2026-11-08.md) | 本地并发压测、两轮修复与复测数据 | 留档 |
| [code-audit-2026-11-08.md](reviews/code-audit-2026-11-08.md) | 四路只读审计、第二批修复与未修优先级 | 留档 |

## 3. 维护规则

1. **单一来源**：同一结论只写一处。PRD 写业务规则，API 写契约，data-model 写表结构，ai-and-prompts 写 Prompt；其他文档只留指针，不复制正文。
2. **改动即更新**：涉及架构、契约、表结构、部署方式、额度规则的变更，必须在同一批提交中更新对应文档；接口变更同时更新 OpenAPI 与前端类型。
3. **结论归位**：决策确定后把结论写进对应主题正文，并从 §4 待决清单删除；不另建长期“决策台账”。历史原因走 git 记录，不在正文堆叠。
4. **待决显式**：未定事项用 `> 待决：` 引用块标注，并登记到 §4；确定后删除条目。
5. **新增文档**：放入对应目录（`design/` 设计、`dev/` 规范流程、`ops/` 运维、`reviews/` 留档），并在本索引登记；文件名使用小写英文单词 + 中划线（如 `data-access.md`）。根级只放入口与全景（README / overview / requirements / reference / CHANGELOG）。
6. **复查归位**：`reviews/` 只记录某次复查或一次性改造；结论必须回写到 `design/` 或 `dev/` 正文，不能让复查报告成为长期执行依据。
7. **状态先行**：每份文档标题下写状态与更新日期；状态变化时先改状态，再改内容。
8. **不写敏感信息**：文档不出现密钥、真实用户简历、供应商账号、未脱敏手机号/邮箱；成本单价用“配置项 + 示例”表达。

## 4. 待决事项清单

只登记仍会改变实现方向的未决项；已关闭项结论在对应正文，不在此列表。

| 编号 | 事项 | 当前口径 / 关闭时机 | 关联 |
|---|---|---|---|
| D-01 | 生产 LLM 模型 / 单价基线与降级策略 | 运行时可配 Base URL / Key / 模型；单价用 `AI_PRICE_*` 估算；上线前按可用性、价格、数据合规定基线 | [architecture.md](design/architecture.md) §11、[observability.md](ops/observability.md) |
| D-02 | 语音音频保留期与 ASR 上游合规 | 当前默认 7 天（`VOICE_RETENTION_DAYS`），走 DeepSeek 工具接口；合规要求确认后调整 | [deployment.md](ops/deployment.md) §2.5 |
| D-03 | 真实支付渠道启用与套餐定价 | 微信支付 v3 / 支付宝 / MOCK 已实现；生产真实商户配置与定价待上线前确认 | [payment.md](design/payment.md) |
| D-04 | 服务端 PDF 导出方案 | 当前仅浏览器打印 / 另存 PDF；服务端导出未实现（候选 Playwright / 其他） | [api.md](design/api.md) §8.2 |
| D-05 | 文件存储与异地备份形态 | 当前本地存储卷（`STORAGE_ROOT`）且仅本机 `pg_dump`；是否演进对象存储 / 异地备份 / PITR 待定 | [deployment.md](ops/deployment.md) §5 |
| D-06 | 生产部署是否演进 K8s / 多实例 | 当前单 ECS Compose；K8s / Helm / 灰度 / HPA 均未实现（规划） | [deployment.md](ops/deployment.md) §4 |
| D-07 | 题库持续审核与许可合规 | 已导入 22,409 条 MIT 来源并排除非宽松许可；维度噪声与长题需继续人工抽检 | [README.md](../README.md) 题库 |
| D-08 | 评分人工标注集与评测门禁 | 规划：黄金集、双人标注、AI 评测 harness 与发布门禁（当前无） | [ai-and-prompts.md](design/ai-and-prompts.md) §12 |
| D-09 | 数据保留期法务确认 | 当前默认：`ai_call_log` 90 天 / `admin_audit_log` 1095 天 / `payment_notify_log` 180 天 / 语音 7 天；会话报告无自动清理 | [data-model.md](design/data-model.md) §11 |
| D-10 | 邮件 / 短信验证码供应商 | 当前使用算术验证码 + 可选邀请码 / 本地固定码；生产前选型 | [deployment.md](ops/deployment.md) §2.5 |
| D-11 | 是否引入 PgBouncer | 连接池压测后决定；当前应用侧 Hikari 上限 20（`DB_POOL_SIZE`） | [observability.md](ops/observability.md) §6.5 |
| D-12 | 题库检索优化（启用 pg_trgm / 评测 / 向量） | 当前岗位族 + 关键词 + Java 字符 bigram；`pg_trgm` 索引已备未用；是否启用及评测方案待定 | [data-model.md](design/data-model.md) §9 |

## 5. 文档命名与版本

- 新增文档：`lowercase-english-with-hyphens.md`；目录名用完整英文单词，不缩写（`design` / `dev` / `ops` / `reviews`）。
- 存量编号文档已迁移为英文 slug，标题仍保留中文；交叉引用统一使用相对路径。
- 版本写在每份文档顶部：`状态：生效/评审中/规划 ｜ 版本：vX.Y ｜ 更新：YYYY-MM-DD`。
- 破坏性文档变更（删除章节、改变结论）需在 [CHANGELOG.md](CHANGELOG.md) 留一行说明。

## 6. 建议阅读顺序

- **产品 / 面试官**：overview → requirements → product-requirements → key-challenges → roadmap
- **前端**：overview → api → ui-system → frontend → conventions
- **后端**：architecture → data-model → api → backend → conventions → workflow
- **AI 工程**：ai-and-prompts → key-challenges → testing
- **运维**：architecture → deployment → ci-cd → observability