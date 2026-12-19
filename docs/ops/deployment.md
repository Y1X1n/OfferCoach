# 部署与环境

> 状态：生效 ｜ 版本：v1.8 ｜ 更新：2026-11-28
> 开发：Docker Compose ｜ 生产：Kubernetes + Helm
> 关联：[架构](../design/architecture.md)、[后端规范](../dev/backend.md)、[CI/CD](ci-cd.md)、[可观测性](observability.md)

## 1. 环境矩阵

| 环境 | 用途 | 数据 | 域名 | 部署方式 |
|---|---|---|---|---|
| local | 单人开发 | 种子数据 | `localhost` | Compose |
| dev | 联调 | 可重置 | `dev-api.offercoach.internal` | Compose / 单节点 K8s |
| staging | 预发、E2E、压测 | 脱敏副本 | `staging-api.offercoach.com` | Helm |
| prod | 生产 | 真实 | `api.offercoach.com` | Helm + 灰度 |

- 各环境独立数据库、Redis、MQ、MinIO 桶；禁止跨环境连库。
- 生产变更必须先过 staging，数据库迁移在 staging 演练。
- 开发环境允许模拟支付与固定验证码；生产强制关闭。

## 2. 本地一键启动

### 2.1 一键部署（Docker Compose）

根目录 `compose.yaml` 提供完整前后端容器化启动（PostgreSQL + Redis + oc-app + Nginx）：

```bash
cp .env.example .env
docker compose up -d --build   # 前端 http://localhost:8082
```

- 前后端镜像均为多阶段构建，无需宿主机 JDK / Maven / Node / pnpm。
- **前端容器以 `nginx` 用户（非 root）运行**，容器内监听 8080，由 compose 映射到宿主机 `${WEB_PORT:-8082}`。Docker 默认 `ip_unprivileged_port_start=0`，非 root 其实也能绑 80；固定 8080 是为了不依赖这个运行时默认值。`readOnlyRootFilesystem: true` 时需要给 `/etc/nginx/conf.d`（envsubst 输出）、`/var/cache/nginx`、`/run` 挂可写卷；**挂到 `/run` 上的卷必须对 nginx 用户可写**（k8s emptyDir 默认 0777 没问题；`docker run --tmpfs /run` 要显式 `mode=1777`，否则起不来：`open() "/run/nginx.pid" failed (13: Permission denied)`）。
- `oc-app` 数据落在 `appdata` 卷；`docker compose down -v` 会同时删除数据库与上传文件。
- AI 工具服务（8094–8098）与 oc-pay（8099）暂未纳入该 compose，按 §2.2 在宿主机启动；容器默认通过 `host.docker.internal` 访问。
- **前端端口默认只绑 `127.0.0.1`**：该 compose 用 local profile 与临时 JWT 密钥，仅供本机。
  要对局域网/公网暴露，必须显式改 `compose.yaml` 的端口绑定，并同时切到 `prod` profile
  配齐 JWT 密钥、`AUTH_PROXY_SECRET`、`CORS_ORIGINS` 与 `STORAGE_ROOT`；否则
  `ProductionSafetyValidator` 会拒绝启动。
- **固定验证码默认关闭**：`.env.example` 里 `DEV_VERIFY_CODE_ENABLED=true` 只为本机演示方便；
  非 local/test profile 打开它会被启动校验拦下。

### 2.2 服务清单

> **当前实际运行的服务**见 §2.1 的 `compose.yaml`（PostgreSQL + Redis + oc-app + Nginx）与下表标注为
> “已实现”的条目。标 **目标架构** 的条目在当前仓库中**没有对应代码或依赖**，保留的是拆分微服务后的
> 设计意图，不要照此部署。

| 服务 | 端口 | 状态 | 说明 |
|---|---|---|---|
| frontend | 5174 | 已实现 | Vite dev server（5173 常被其他本地进程占用）；容器内由 Nginx 提供 |
| gateway | 8080 | 已实现 | 统一入口（Spring Cloud Gateway） |
| identity / interview / admin | 8081–8083 | 已实现 | 业务服务（单体模式只起 oc-app） |
| ai-asr / ai-tts / ai-ocr | 8094 / 8095 / 8096 | 已实现 | AI 工具服务，仅内网可达，由 oc-app 调用；见 [ai-tools-prd.md](../design/ai-tools-prd.md) §4 |
| ai-search / ai-fetch | 8097 / 8098 | 已实现 | 联网检索 / 抓取服务，仅内网可达，用于目标岗位 JD 获取；见 [ai-jd-web-prd.md](../design/ai-jd-web-prd.md) §3 |
| pay | 8099 | 已实现 | 支付服务（`oc-pay-service`），仅内网可达；渠道回调 `/pay/notify/*` 经 Nginx 反代暴露；见 [payment.md](../design/payment.md) |
| postgres | 5432 | 已实现 | 主库 |
| redis | 6379 | 已实现 | 缓存/限流 |
| prometheus / grafana | 9090 / 3000 | 已实现 | 监控 |
| ai-orchestrator | 8000 | **目标架构** | FastAPI 服务，尚未实现；AI 调用当前由 `oc-ai` 五个工具服务承担 |
| rabbitmq | 5672 / 15672 | **目标架构** | 消息队列，尚未实现；当前用进程内调度与 Redis |
| milvus | 19530 | **目标架构** | 向量库，尚未实现；当前用 `pg_trgm` + 关键词打分 |
| etcd / minio-milvus | 2379 / 9001 | **目标架构** | Milvus 依赖，随 Milvus 一同延后 |
| minio | 9000 / 9001 | **目标架构** | 对象存储，尚未实现；当前用本地卷 `appdata` |
| tempo / loki | 3200 / 3100 | **目标架构** | 链路/日志，尚未实现 |

### 2.3 Compose 关键片段

> **注意**：以下片段描述的是**目标架构**（含 RabbitMQ / Milvus / MinIO / FastAPI `ai-orchestrator`），
> 当前仓库**没有**对应实现，照此执行会失败。真实可用的编排见根目录 `compose.yaml`（§2.1）。

```yaml
services:
  postgres:
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: offercoach
      POSTGRES_USER: oc
      POSTGRES_PASSWORD: ${PG_PASSWORD}
    volumes:
      - pgdata:/var/lib/postgresql/data
      - ./sql/init:/docker-entrypoint-initdb.d:ro
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U oc -d offercoach"]
      interval: 5s
      timeout: 3s
      retries: 20

  redis:
    image: redis:7.2-alpine
    command: ["redis-server", "--appendonly", "yes", "--maxmemory", "512mb", "--maxmemory-policy", "allkeys-lru"]
    volumes: [redisdata:/data]
    healthcheck:
      test: ["CMD", "redis-cli", "ping"]
      interval: 5s
      retries: 20

  rabbitmq:
    image: rabbitmq:3.13-management-alpine
    environment:
      RABBITMQ_DEFAULT_USER: oc
      RABBITMQ_DEFAULT_PASS: ${MQ_PASSWORD}
    healthcheck:
      test: ["CMD", "rabbitmq-diagnostics", "-q", "ping"]
      interval: 10s
      retries: 12

  milvus:
    image: milvusdb/milvus:v2.5.4
    command: ["milvus", "run", "standalone"]
    environment:
      ETCD_ENDPOINTS: etcd:2379
      MINIO_ADDRESS: minio:9000
    ports: ["19530:19530"]
    depends_on: [etcd, minio]
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:9091/healthz"]
      interval: 10s
      retries: 20

  ai-orchestrator:
    build: ./ai-orchestrator
    env_file: .env
    depends_on:
      postgres: {condition: service_healthy}
      redis: {condition: service_healthy}
      milvus: {condition: service_started}
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:8000/healthz"]
      interval: 10s
      retries: 12
    deploy:
      resources:
        limits: {cpus: "2.0", memory: 2g}

  gateway:
    build: ./backend
    command: ["java", "-jar", "oc-gateway.jar"]
    ports: ["8080:8080"]
    depends_on:
      ai-orchestrator: {condition: service_healthy}

volumes:
  pgdata:
  redisdata:
  miniodata:
```

- 所有服务使用 `.env`，仓库只提交 `.env.example`。
- Milvus 依赖 etcd 与 MinIO；本地 MinIO 同时承担对象存储与 Milvus 存储，生产分开。
- 首次启动执行 `make seed` 导入题库样例与演示账号。

## 3. 镜像规范

### 3.1 Java

```dockerfile
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN ./mvnw -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN groupadd -r app && useradd -r -g app app
WORKDIR /app
COPY --from=build /src/oc-app/target/oc-app.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+UseG1GC", \
            "-XX:+ExitOnOutOfMemoryError", "-Duser.timezone=UTC", "-jar", "app.jar"]
```

### 3.2 Python

```dockerfile
FROM python:3.12-slim AS build
WORKDIR /src
COPY pyproject.toml uv.lock ./
RUN pip install uv && uv sync --frozen --no-dev

FROM python:3.12-slim
RUN useradd -r -u 1001 app
WORKDIR /app
COPY --from=build /src/.venv /app/.venv
COPY app ./app
COPY prompts ./prompts
ENV PATH="/app/.venv/bin:$PATH"
USER 1001
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "2", "--timeout-keep-alive", "75"]
```

- 统一非 root、UTC 时区、只读根文件系统（K8s `readOnlyRootFilesystem: true` + 临时目录挂载）。
- 镜像标签：`git sha` + 语义版本；禁用 `latest` 部署。
- 构建启用缓存挂载；镜像扫描 High/Critical 阻断发布。

## 4. Kubernetes 部署

### 4.1 工作负载

| Deployment | 副本（prod） | CPU 请求/限制 | 内存请求/限制 | HPA |
|---|---|---|---|---|
| gateway | 3 | 500m / 1 | 512Mi / 1Gi | 3–10，CPU 65% |
| identity | 3 | 500m / 1 | 512Mi / 1Gi | 3–8 |
| interview | 3 | 750m / 1.5 | 768Mi / 1.5Gi | 3–12，CPU 70% |
| admin | 2 | 300m / 500m | 384Mi / 768Mi | 2–4 |
| ai-orchestrator | 4 | 1 / 2 | 2Gi / 4Gi | 4–20，CPU 65% + 活跃 SSE（目标架构） |
| frontend | 2 | 100m / 300m | 128Mi / 256Mi | 2–4 |

- `ai-orchestrator` 的 HPA 同时参考 `oc_sse_active_connections`（Prometheus Adapter）；仅 CPU 会低估长连接负载。
- 所有服务设置 `PodDisruptionBudget minAvailable: 1`。
- 反亲和：同一 Deployment 的 Pod 尽量分散到不同节点。

### 4.2 探针与优雅退出

```yaml
startupProbe:
  httpGet: {path: /healthz, port: 8000}
  failureThreshold: 30
  periodSeconds: 2
livenessProbe:
  httpGet: {path: /healthz, port: 8000}
  periodSeconds: 10
  timeoutSeconds: 3
readinessProbe:
  httpGet: {path: /readyz, port: 8000}
  periodSeconds: 5
  timeoutSeconds: 3
lifecycle:
  preStop:
    exec: {command: ["sh", "-c", "sleep 10"]}
terminationGracePeriodSeconds: 60
```

- `readyz` 检查 PG/Redis/Milvus 依赖；依赖不可用时摘流，但健康进程不重启（避免雪崩）。
- SSE 服务退出前：停止接受新连接 → 等待进行中的流完成或超时 → 关闭。`preStop` 10s 让 Ingress 先摘除。
- Java 服务设置 `server.shutdown=graceful`、`spring.lifecycle.timeout-per-shutdown-phase=30s`。

### 4.3 Ingress（SSE 关键）

```yaml
metadata:
  annotations:
    nginx.ingress.kubernetes.io/proxy-buffering: "off"
    nginx.ingress.kubernetes.io/proxy-request-buffering: "off"
    nginx.ingress.kubernetes.io/proxy-read-timeout: "300"
    nginx.ingress.kubernetes.io/proxy-send-timeout: "300"
    nginx.ingress.kubernetes.io/proxy-http-version: "1.1"
    nginx.ingress.kubernetes.io/enable-cors: "true"
    nginx.ingress.kubernetes.io/cors-allow-origin: "https://app.offercoach.com"
spec:
  rules:
    - host: api.offercoach.com
      http:
        paths:
          - path: /api/v1/ai
            pathType: Prefix
            backend: {service: {name: ai-orchestrator, port: {number: 8000}}}
          - path: /api
            pathType: Prefix
            backend: {service: {name: gateway, port: {number: 8080}}}
```

- `/api/v1/ai/**` 直达 AI 服务，减少一跳；该路由只接受带 `streamToken` 的请求，AI 服务自行校验。
- `/internal/**` 在 Ingress 层直接拒绝（返回 404），内部调用走 ClusterIP。
- 若使用云 LB，需关闭其响应缓冲/压缩，或改用 NLB + 直通。

### 4.4 资源配置注意

- Python 容器设置 `MALLOC_ARENA_MAX=2`，降低内存碎片。
- 模型供应商调用为 I/O 密集，`uvicorn workers` 不宜过多；按 2–4 起步，用 HPA 扩副本。
- 向量检索与重排若本地部署，单独节点池（GPU/高内存），不与 API 混部。

## 5. 备份与容灾

**当前实现的组件**（与 `compose.yaml` 一致）：

| 组件 | 策略 | RPO | RTO |
|---|---|---|---|
| PostgreSQL | `scripts/backup.sh` 每日全量（`pg_dump -Fc`）+ 校验归档可读；异地复制与更长保留期由运维策略决定 | 24h | 1h |
| 上传文件（`appdata` 卷：简历原件、语音音频） | 同一脚本打包（从运行中的 oc-app 容器 `docker cp` 或 `STORAGE_ROOT` 目录） | 24h | 1h |
| Redis | 仅缓存/限流/登录态，**不单独备份**；丢失即强制重新登录 | 可丢 | 即时 |

```bash
# 数据库 + 上传文件，输出到 ./backups/<UTC 时间戳>/
BACKUP_DIR=/var/backups/offercoach ./scripts/backup.sh
# 只备份其一：--db-only / --files-only
```

- 脚本自带：`pg_restore --list` 归档校验（**坏备份比没有备份更危险**，会让人误以为可恢复）、
  `SHA256SUMS`、按份数清理旧备份（`BACKUP_RETENTION` 必须是正整数，默认 7）。
- 清理只针对带有效 `SHA256SUMS`、归档齐全的脚本备份目录，完整 / 仅数据库 / 仅文件三类各自计数；
  只删除脚本生成的 dump、tar.gz 与 `SHA256SUMS`，目录中若有其他文件则保留目录并提示。
- 宿主没装 `pg_dump` 时自动走容器（`DB_CONTAINER`，默认探测 `offercoach-postgres-1`）；
  文件优先从运行中的 `oc-app` 容器 `docker cp`（默认识别 `offercoach-oc-app-1`、`offercoach-app-1`、`oc-app`，
  同时存在多个匹配容器时报错并提示改用 `STORAGE_ROOT`），不依赖额外镜像。
- 每季度做一次恢复演练：`pg_restore -d <临时库>` + `tar xzf` 到临时目录，跑通登录 → 面试 → 报告。
- Redis 丢失会导致登录态失效与限流重置，需在事件中说明并强制重新登录。

> 早期版本的本表列了 MinIO / RabbitMQ / Milvus 的备份策略——这三者尚未实现（见 §2.2 状态列）。
> 真正没有备份的是**上传文件**，现在由上面的脚本覆盖。

## 6. 安全基线

- 网络：默认拒绝；仅 Ingress 入站；服务间 NetworkPolicy 白名单；`/internal/**` 不对公网开放。
- 密钥：K8s Secret/外部 KMS；禁止写入镜像、Git、日志；每 90 天轮换。
- 镜像：非 root、只读根文件系统、禁用特权、最小基础镜像。
- 依赖：每周扫描；High/Critical 7 天内修复。
- 数据库：最小权限账号（应用无 DDL 权限）；审计登录；生产禁公网。
- 备份加密；恢复演练使用脱敏数据。
- 管理端：IP 白名单 + MFA（V1.1）+ 操作审计。
- 迁移索引：`V202611260001` 对 `ai_call_log` 用普通 `CREATE INDEX`（Flyway 事务内、持 SHARE 锁）。
  日志表超过百万行时，先在维护窗口手工执行 `CREATE INDEX CONCURRENTLY`（索引名保持一致），
  再让 Flyway 跳过该迁移或改用 `-- flyway:executeInTransaction=false` 的独立迁移，避免阻塞写入。

## 7. 成本控制

- 资源：requests 按 P50 设置，limits 按 P95；HPA 避免长期高位。
- 存储：简历 180 天、音频 30 天、报告 90 天生命周期；日志分层（热 7 天，冷 30 天）。
- AI：三级预算熔断（单场/用户日/全站小时）；夜间评测使用小模型；embedding 与摘要缓存。
- 闲置：开发环境夜间缩容到 0；staging 非工作时间 1 副本。
- 每月成本复盘：单位经济模型（单场成本、单用户成本、毛利率）。

## 8. 当前 ECS 实例（2026-11-08）

| 项 | 值 |
|---|---|
| 实例 | `<ECS_INSTANCE_ID>`（cn-beijing，Ubuntu 22.04） |
| 公网 IP | `<ECS_PUBLIC_IP>` |
| 域名 | `https://<PUBLIC_DOMAIN>`（阿里云 DNS A 记录） |
| TLS | Let's Encrypt，`<PUBLIC_DOMAIN>`，有效期至 2027-02-05，Certbot 自动续期 |
| 入口 | 宿主 Nginx 80/443 → `/` `127.0.0.1:8082`（web 容器）、`/api/` `127.0.0.1:8081`（app 容器）、`/pay/notify/` `127.0.0.1:8099`（pay 容器，验签即鉴权） |
| 容器 | `offercoach-app:0.8.11`、`offercoach-web:0.7.7`、`offercoach-postgres:16-alpine`、`offercoach-redis:7.2-alpine`；均为 `restart=unless-stopped` |
| 数据 | 命名卷 `offercoach_pgdata`、`offercoach_redisdata`；宿主目录 `/opt/offercoach/data` 挂载为 `/data`（UID 10001）；仅绑定 `127.0.0.1` 的 5432/6379；Redis `maxmemory-policy=volatile-lru` |
| 配置 | `/opt/offercoach`（Compose、`offercoach.env`、JWT 密钥，目录 700 / 文件 600）；`DEVICE_SALT` 用于设备指纹散列，首次部署时随机生成 |
| 题库 | `/opt/offercoach/data/qbank/questions.jsonl`（22,409 条，仅 MIT 来源：mianstack / agent-interview / ai-agent-interview-240）；非宽松许可来源已在 V9 迁移与导入器中排除 |
| 演示账号 | 生产演示账号由种子脚本/服务器环境维护，凭据不写入文档；本地开发默认演示账号见 `oc.demo.*` |
| 注册 | `REGISTER_INVITE_ENABLED=false`；注册开关、算术验证码、单 IP/单设备日限与邀请奖励由 `platform_settings` 控制，管理端「平台策略」在线调节 |
| AI | 当前 `AI_ENABLED=false`，简历/JD/出题/评分/报告使用确定性启发式降级；管理端「AI 配置」可在线切换 URL/Key/模型（保存即时失效缓存、约 30s 生效）；Key 以 AES-GCM 密文存库，根密钥 `OC_AI_SECRET` 存服务器 600 文件；管理端已发布 Prompt 版本会被运行时读取（60s 缓存）；SSE 默认关闭，前端轮询反馈。推理模型（reasoning 计入输出预算）需把 `OC_AI_MAX_TOKENS` 调到 8192、`AI_TIMEOUT` 调到 120s（前端同步等待为 AI_TIMEOUT+30s），否则结构化 JSON 被截断、评分静默降级；探活接口已改为正文非空校验，且使用不参与熔断的诊断名额 |
| 管理端 | `https://<PUBLIC_DOMAIN>/admin`；管理员账号由 `OC_ADMIN_*` 引导创建，凭据保存在服务器 600 权限文件；支持角色调整、解锁、重置密码、额度调整 |
| 备份 | `backup-before-invite-20261108.dump` 等；`/opt/offercoach/backups` 每日 03:15 全库 dump，保留 7 天；Qbank 与简历原文件在 `/opt/offercoach/data` |
| 证书巡检 | `/opt/offercoach/cert-check.sh` 每周一 09:00 检查 30 天到期，写 `/var/log/offercoach-cert.log` 与 syslog |
| 管理员 | `OC_ADMIN_ENABLED=true` 时按 `OC_ADMIN_EMAIL/OC_ADMIN_PASSWORD` 创建或提升 ADMIN；凭据保存在服务器 600 权限文件，不入仓 |
| 已清理 | `9router`、`newapi`（2026-11-08 删除容器、卷、镜像与 `/root/9r-backup` 备份） |
| 保留 | `<OTHER_SERVICES>` |

- 前端已接真实后端：认证/额度/简历/JD/面试/SSE 反馈/报告/套餐均走 `/api/v1`，不再依赖 mock；简历编辑支持 Markdown/JSON/打印 PDF 导出。
- 生产验证（0.8.0）：邀请注册冒烟 21 项通过——策略下发、算术验证码一次性、邀请双方奖励、无效邀请码拒绝、注册开关 30 秒内生效、管理端策略保存/恢复、报告逐题回答与证据；浏览器验证注册页验证码与邀请码可选、设置页邀请卡、管理端平台策略面板。
- 生产验证（0.8.2）：演示/管理员登录、刷新宽限补发、登出吊销旧/新 Token、额度与公共端点全部通过；Flyway 无新迁移；发版前已生成数据库 dump `/opt/offercoach/backups/offercoach-20261108-223558.dump`。
- 生产验证（0.7.1）：工作台 1366px 视口页头与概览卡间距恢复 24px，右上「上传简历 / 开始模拟面试」不再压住卡片；`index-BD-OHtiX.js` 已上线。
- 生产验证（0.8.3 / 0.7.2）：`GET /dashboard` 返回额度、就绪状态、最近报告与平均分；工作台刷新只请求 `refresh / me / quota / dashboard`，四个分页列表请求已移除；`index-C42T_-IH.js` 已上线。
- 生产验证（0.8.5）：评分规则升级为 `rules-v3`，空答/跑题/短答上限、要点覆盖与关键词堆砌校准由 7 个评分测试覆盖；登录、工作台聚合与登出冒烟通过。
- 生产验证（0.8.9 / 0.7.6）：报告生成租约、Access Token 版本、隐私开关（关闭时跳过模型解析）、索引迁移与 Redis `volatile-lru` 已上线；计时器刷新/暂停修正；登录、工作台聚合与登出冒烟通过；`index-DticHyIO.js` 已上线。
- 生产验证（0.8.11 / 0.7.7）：Spring Boot 3.5.16、可信代理密钥、审计 append-only 与 `V202611090002` 已上线；无 `X-Proxy-Secret` 时伪造 `X-Real-IP` 被忽略，携带正确密钥才采信；生产 profile 缺失代理密钥将启动失败；审计日志 UPDATE 被数据库拒绝；登录、工作台、登出冒烟通过；`index-BBFFZso-.js` 已上线。
- 可选加固环境变量：`AUTH_PROXY_SECRET`（Nginx 同步发送 `X-Proxy-Secret`，**生产必填**）、`ADMIN_ALLOWED_IPS`（逗号分隔）、`METRICS_TOKEN`（Prometheus Bearer）、`RETENTION_AI_CALL_DAYS`（默认 90）、`RETENTION_AUDIT_DAYS`（默认 1095）、`RETENTION_PAYMENT_NOTIFY_DAYS`（默认 180）、`SCHEDULING_POOL_SIZE`（默认 4）。
- 订阅与额度到期结算：`SubscriptionExpiryJob` 每天 03:10（北京时间，`oc.identity.subscription-expiry-cron`）把过期 ACTIVE 订阅置 `EXPIRED` 并结算到期额度周期。业务时区固定为 `Asia/Shanghai`（`com.offercoach.common.time.BusinessDate`），与容器 `TZ` 无关——日额度、每日上限、周期边界都按北京时间滚动。
- 代理头采信规则：只有「直连地址为回环/私网」且「`X-Proxy-Secret` 匹配」时才读 `X-Real-IP`；未配置密钥时忽略全部代理头、按直连地址识别并每分钟告警一次。Nginx 需 `proxy_set_header X-Real-IP $remote_addr;` 与 `proxy_set_header X-Proxy-Secret $AUTH_PROXY_SECRET;`。
- 本地排障端点：`/actuator/metrics`、`/actuator/loggers` 只在 `local` profile 暴露，且要求 `ADMIN` 角色（`loggers` 支持 POST 改写，不能对匿名开放）。
- 已知：单实例、无异地备份/监控告警；每日 dump 只在本机；AI 未配置密钥时走启发式；题库已剔除 NC/ND/GPL/UNLICENSED 来源。
- 事故记录：20:59 因资源/IO 卡顿导致 Cloud Assistant 掉线，经实例重启恢复；随后按用户要求停掉 9router/newapi，释放内存。
