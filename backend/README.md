# OfferCoach 后端

Spring Boot 4.2.0 / Java 21 / Jackson 3 / MyBatis-Plus 3.5.18 的 Maven 多模块工程。

**当前状态**：账号、额度、简历、JD、题库、会话、评分、反馈、报告、管理端、AI 工具（ASR/TTS/OCR/Search/Fetch）与支付（微信支付 v3 / 支付宝扫码）均已实现。完整说明见根目录 [README.md](../README.md) 与 [docs/design/architecture.md](../docs/design/architecture.md)。

## 模块

| 模块 | 职责 |
|---|---|
| `oc-common` | 错误码、异常、Trace、Redis Key、摘要工具 |
| `oc-identity` | 账号、JWT / Refresh 轮换、额度与流水、邀请、注册风控、平台策略、下单入口 |
| `oc-ai-client` | OpenAI 兼容客户端、AES-GCM 密钥、AI 运行时配置 |
| `oc-ai` | AI 工具域（`oc-ai-core` + `oc-ai-asr/tts/ocr/search/fetch` 五个独立服务） |
| `oc-pay` | 支付域（`oc-pay-core` + `oc-pay-service`，微信支付 v3 / 支付宝扫码） |
| `oc-interview` | 简历 / JD / 题库检索 / 会话状态机 / 回答 / 反馈 / 报告 |
| `oc-admin` | 题库、用户、指标、AI 调用日志、Prompt、平台策略、审计 |
| `oc-report-worker` | 预留占位（当前报告生成在业务进程内异步执行 + 看门狗收敛） |
| `oc-gateway` | Spring Cloud Gateway 统一入口，拦截 `/internal/**` |
| `oc-app` | 聚合启动、唯一公网业务入口、Flyway 迁移 |

模块依赖：`oc-app → identity / interview / admin / report-worker / ai-client / oc-ai-core / oc-pay-core / common`；`oc-ai-*` 工具服务与 `oc-pay-service` 不得依赖业务模块（maven-enforcer 强制）；AI 域单向依赖由 ArchUnit 守护。

## 端口

| 服务 | 端口 |
|---|---|
| gateway（统一入口） | 8080 |
| app（唯一公网业务入口） | 8081 |
| ai-asr / ai-tts / ai-ocr / ai-search / ai-fetch | 8094–8098（默认仅回环 / 内网） |
| oc-pay-service | 8099（默认仅回环；渠道回调由 Nginx 反代 `/pay/notify/*`） |
| PostgreSQL 16 | 5432 |
| Redis 7 | 6379 |

前端 API 基址：`http://127.0.0.1:8080/api/v1`；前端 dev server 5174。

## 启动

前置：JDK 21、Maven 3.9+、PostgreSQL 与 Redis 可连接。

1. 准备基础设施：

```bash
cp .env.example .env          # 按需修改密码等
bash scripts/check-infra.sh   # 检查 5432 / 6379，缺失时打印 docker run 命令

# 使用 Compose 启动依赖（backend/compose.yaml：postgres / redis，以及可选的 ai-* / pay 容器）
docker compose up -d postgres redis
```

2. 启动应用（二选一）：

```bash
# 一键：按 .env 启动 app + gateway + 可选 AI 工具服务，日志在 backend/.local/，Ctrl+C 停止
bash scripts/run-dev.sh

# 或手动两个终端（首次先 mvn -q -DskipTests install，保证同级模块可用）
mvn -pl oc-app -am spring-boot:run       # app，8081
mvn -pl oc-gateway spring-boot:run       # 另开终端，gateway，8080
```

> `.env` 只被 Compose 与 `run-dev.sh` 自动读取；手动 Maven 启动前请自行 export 所需变量。
> `run-dev.sh` 使用环境变量 `JAVA_HOME` / `MVN_BIN`（缺省走 PATH 中的 `java` / `mvn`）。

健康检查：`http://127.0.0.1:8081/actuator/health`、`http://127.0.0.1:8080/actuator/health`。
本地接口文档：`http://127.0.0.1:8081/swagger-ui.html`（prod 关闭 springdoc）。

## 生产配置

生产使用 `prod` profile 启动，`oc-app/src/main/resources/application-prod.yml` 与 `ProductionSafetyValidator` 强校验安全相关项：

```bash
SPRING_PROFILES_ACTIVE=prod \
CORS_ORIGINS=https://app.example.com \
METRICS_TOKEN=<随机长 token> \
java -jar oc-app/target/oc-app-*.jar
```

- Refresh Cookie 强制 `Secure`（`oc.auth.cookie.secure=true`），生产必须走 HTTPS。
- 固定验证码关闭（`application.yml` 默认即关闭，仅 local profile / `.env` 显式开启）。
- 演示账号关闭（`oc.demo.enabled=false`）；`/swagger-ui/**`、`/v3/api-docs/**` 关闭。
- `CORS_ORIGINS` 无默认值，必须显式配置，缺失时启动失败。
- `/actuator/prometheus` 在 prod 强制要求 `METRICS_TOKEN`（请求带对应令牌头）；本地未配置时不做校验。
- 数据库口令不得为空或 `change_me_local` / `oc_dev_password`；数据库、Redis、JWT 等真实凭据通过环境变量注入，仓库不保存密钥。
- 健康端点仅返回状态（`management.endpoint.health.show-details=never`）；日志由 `logback-spring.xml` 在非 local profile 下输出 JSON。
- 完整环境变量列表见 `.env.example`、根 `compose.yaml` 与 [docs/ops/deployment.md](../docs/ops/deployment.md)。

## 演示数据

- 账号：由 `oc.demo.email` 与 `oc.demo.password` 配置（仅 local 种子；不要在文档或仓库记录真实口令）。
- 注册验证码：`DEV_VERIFY_CODE_ENABLED=true` 时固定为 `123456`（仅本地体验；application.yml 默认关闭，local profile 默认开启）。

## 接口

完整契约、鉴权与错误码见 [docs/design/api.md](../docs/design/api.md) 与 [docs/design/admin-api.md](../docs/design/admin-api.md)。核心入口：

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/api/v1/auth/register` | 公开 | 注册，返回 accessToken 并下发 Refresh Cookie |
| POST | `/api/v1/auth/login` | 公开 | 登录，响应同注册 |
| POST | `/api/v1/auth/refresh` | Cookie | 轮换 Refresh，返回新 accessToken |
| POST | `/api/v1/auth/logout` | USER | 吊销当前 Access 与 Refresh，204 |
| GET / PATCH | `/api/v1/users/me` | USER | 当前用户资料 / 修改昵称、头像、时区 |
| POST | `/api/v1/users/me/delete` | USER | 密码确认后注销并清理数据 |
| GET | `/api/v1/quota` | USER | 额度余额与每日用量 |
| GET | `/api/v1/plans` | 公开 | 套餐列表 |
| POST | `/api/v1/orders` | USER | 下单并生成支付二维码（Idempotency-Key） |

Refresh Token 走 HttpOnly Cookie（`oc_rt`，Path `/api/v1/auth`）；业务接口用 `Authorization: Bearer <accessToken>`。

## 测试

```bash
mvn verify                  # 编译 + Spotless/Checkstyle + 单元测试 + ArchUnit（+ 报告，无覆盖率阈值门禁）
mvn -pl oc-gateway test     # 网关 /internal/** 403 拦截单元测试
node scripts/smoke.mjs      # 冒烟：注册 → me → quota → refresh → logout → 失效校验（需已启动服务）
```

集成测试使用 Testcontainers（无 Docker 时自动跳过）；冒烟脚本依赖运行中的 app/gateway 与已迁移数据库。

## 已知边界

- `/internal/**` 为服务间接口，网关不配置其路由；`InternalPathBlockFilter`（WebFilter）在路由前直接返回 `403 FORBIDDEN`。AI 工具与支付服务以共享密钥 `X-OC-Internal-Token` 校验调用方。
- JWT 未配置密钥文件时使用开发临时密钥，重启即失效，仅限 local；生产必须提供密钥。
- 验证码固定为 `123456` 仅用于 local 体验，无邮件 / 短信通道。
- 备份目前仅本机 `pg_dump`（含数据目录与上传文件），无异地备份 / PITR；Redis 单实例，驱逐策略 `volatile-lru`。
- 镜像未固定 digest、无 SCA/SBOM、CI 无部署 job。

## 目录

```text
backend/
├── compose.yaml        # 本地依赖（postgres / redis + 可选 ai-* / pay 容器）
├── .env.example        # 环境变量示例，复制为 .env
├── scripts/
│   ├── run-dev.sh        # 一键启动 app + gateway（+ AI 工具服务）
│   ├── check-infra.sh    # 检查 5432/6379
│   ├── check-release.sh  # RELEASE=true 时阻断 SNAPSHOT 版本
│   ├── smoke.mjs         # HTTP 冒烟脚本
│   └── *.mjs / *.py      # 压测、额度、题库与邀请冒烟脚本
└── oc-*/               # Maven 模块
```
