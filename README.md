<p align="center">
  <img src="docs/assets/offercoach.webp" width="100%" alt="OfferCoach · AI 模拟面试与简历诊断">
</p>

<p align="center">
  <strong>用你的简历和目标岗位，练一场有追问的面试。</strong>
</p>

<p align="center">
  <a href="#快速开始">快速开始</a> · <a href="#架构">动态架构图</a> · <a href="#开发指南">开发指南</a> · <a href="docs/README.md">文档中心</a>
</p>

## 面试示例

你应聘**高级后端工程师**，简历里写着「订单接口的 P99 延迟从 800 ms 降至 180 ms」。如果面试官接着问数据一致性，你会怎么答？

> 你用 Kafka 异步扣减库存。如果同一条订单消息投递了两次，怎样保证库存只扣一次？

在 OfferCoach 里，你可以用文字或语音回答，再对照原文看逐题点评。下面这份报告里，候选人讲清了优化效果，下一轮可以重点练习如何解释**消息幂等性**。

<picture>
  <source media="(max-width: 540px) and (prefers-color-scheme: dark)" srcset="docs/assets/report-mobile-dark.webp">
  <source media="(max-width: 540px)" srcset="docs/assets/report-mobile-light.webp">
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/report-dark.webp">
  <img src="docs/assets/report-light.webp" width="100%" alt="面试报告示例。候选人能量化延迟优化效果，下一步需要讲清如何避免重复扣减库存。">
</picture>

<sub>报告页使用虚构数据 · <a href="docs/assets/report-light.webp">查看五维报告大图</a> · <a href="data/test-resumes/后端开发-测试简历-张三.md">后端简历</a> 和 <a href="data/test-resumes/高级后端工程师-JD-测试样例.md">岗位描述</a>。</sub>

<details>
<summary><strong>从简历诊断到专项练习，还可以做什么？</strong></summary>

- **对照岗位改简历**　上传或手动录入简历，对比岗位要求与经历，检查技能缺口。修改后可导出 Markdown、JSON 或 PDF。
- **按岗位练习**　技术岗优先从题库选题，非技术岗可检索岗位资料。支持题目朗读、语音转写、追问、暂停和继续作答。
- **针对弱项再练**　对照内容相关性、结构化表达、专业深度、岗位匹配和语言表达五项评分，从报告列表查看成绩趋势并发起专项练习。

</details>

## 快速开始

安装 Docker 和 Compose 后运行以下命令。首次启动会构建镜像，**无需模型密钥**即可试用。

```bash
git clone https://github.com/Y1X1n/OfferCoach.git
cd OfferCoach
cp .env.example .env
docker compose up -d --build
```

**打开 [localhost:8082](http://localhost:8082)，试一场模拟面试。**

1. **准备简历**　注册后上传[示例 PDF](data/test-resumes/后端开发-测试简历-张三.pdf)，核对解析出的项目和技能。
2. **选择岗位**　粘贴[示例岗位描述](data/test-resumes/高级后端工程师-JD-测试样例.txt)，查看匹配结果，创建面试。
3. **作答与复盘**　先用文字回答，查看逐题点评。结束面试后打开报告，可打印或存为 PDF。

查看服务状态用 `docker compose ps`。停止服务用 `docker compose down`，数据卷会保留。

> [!NOTE]
> 复制示例配置后，本机演示的固定验证码为 `123456`。跳过复制时，根目录 Compose 默认关闭固定验证码。若页面显示算术题，按题面作答。默认服务仅绑定本机，公开部署前请阅读[部署指南](docs/ops/deployment.md)。

<details>
<summary><strong>如何启用模型、语音、扫描件识别和岗位搜索？</strong></summary>

未配置模型时，系统使用题库、模板和规则评分。完整题库需自行导入。联网工具和支付服务独立运行，根目录的 Compose 默认只启动 Web、主应用、PostgreSQL 和 Redis。

| 需要的能力 | 启用方式 |
| --- | --- |
| 模型出题与点评 | 参照[配置示例](.env.example)，在 `.env` 中设置 `AI_ENABLED=true`、`AI_BASE_URL`、`AI_API_KEY`、`AI_MODEL` 和 `AI_SMALL_MODEL`，再运行 `docker compose up -d` |
| 语音作答、朗读、OCR | 单独启动对应的 [AI 工具服务](docs/design/ai-tools-prd.md)，与主应用配置相同的 `OC_AI_INTERNAL_TOKEN` |
| 招聘链接与岗位搜索 | 启动 [Fetch 和 Search](docs/design/ai-jd-web-prd.md)。也可直接粘贴岗位文本 |
| 套餐与额度 | 参考[支付设计](docs/design/payment.md)配置 `oc-pay-service`，与主应用共用 `OC_PAY_INTERNAL_TOKEN` |

[后端 Compose](backend/compose.yaml) 提供 `ai` 和 `pay` 两组可选服务。端口见[后端说明](backend/README.md)。用 Maven 在本地启动单个服务的命令见[开发指南](#开发指南)。

</details>

## 架构

Vue 3 前端通过 Nginx 访问 Spring Boot 主应用 `oc-app`。账号、面试和管理模块在同一进程内运行，语音、文档识别、网页检索和支付服务按需调用。

<picture>
  <source media="(prefers-reduced-motion: reduce)" srcset="docs/assets/architecture-still.svg">
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/architecture-dark.svg">
  <img src="docs/assets/architecture-light.svg" width="100%" alt="Nginx 将请求转给 oc-app，后者读写 PostgreSQL 和 Redis，按需调用模型、AI 工具和支付服务。">
</picture>

<p align="center">
  <a href="docs/assets/architecture-still.svg">查看静态大图</a> · <a href="docs/design/architecture.md">架构决策</a> · <a href="https://github.com/tt-a1i/archify">Archify</a>
</p>

**提交回答后，点评如何生成？** 主应用在同一事务里保存回答和评分任务。后台线程从 PostgreSQL 领取任务，前端轮询评分状态，收到 `READY` 后再读取完整点评。

<details>
<summary><strong>查看技术栈、模块边界与端口</strong></summary>

| 入口 | 实现与职责 |
| --- | --- |
| [Web 前端](frontend/) | Vue 3、TypeScript、Vite、Pinia、Tailwind CSS。开发端口 5174，根目录 Compose 映射到 8082 |
| [主应用](backend/oc-app/) | Java 21、Spring Boot、Spring Security、MyBatis-Plus。端口 8081，聚合账号、面试和管理模块 |
| [面试](backend/oc-interview/) | 简历解析、岗位匹配、选题和追问、异步评分、报告与重试 |
| [账号](backend/oc-identity/) · [管理](backend/oc-admin/) | 登录认证、额度、邀请、题库维护、提示词版本、调用日志与审计 |
| [对话模型](backend/oc-ai-client/) · [AI 工具](backend/oc-ai/) | OpenAI 兼容对话接口。独立工具端口 8094–8098，依次提供转写、朗读、OCR、搜索、抓取 |
| [支付](backend/oc-pay/) | 端口 8099，处理微信支付与支付宝订单。支付成功后通知主应用核对订单并发放额度 |
| [数据层](docs/design/data-model.md) | PostgreSQL 16 存储业务数据与任务，Flyway 管理迁移，Redis 7.2 保存验证码和令牌状态 |

</details>

## 开发指南

<details>
<summary><strong>在本机分别启动后端和前端</strong></summary>

准备 JDK 21、Maven 3.9+、Node.js 22、pnpm 和 Docker。以下两个终端都从仓库根目录开始。若已通过根目录 Compose 启动整套服务，请先停止，避免端口冲突。

**终端一 · 后端**

```bash
cd backend
cp .env.example .env
docker compose up -d postgres redis
set -a
. ./.env
set +a
mvn -q -DskipTests install
mvn -pl oc-app spring-boot:run
```

**终端二 · 前端**

```bash
cd frontend
pnpm install --frozen-lockfile
VITE_PROXY_TARGET=http://127.0.0.1:8081 pnpm dev
```

访问 [localhost:5174](http://localhost:5174)。上述命令将 API 请求直接转发给主应用，健康检查地址为 [localhost:8081/actuator/health](http://localhost:8081/actuator/health)。

如需单独运行 AI 工具或支付服务，在 `backend/` 下加载相同的环境变量后，按需选一条命令在新终端执行。

```bash
mvn -pl oc-ai/oc-ai-asr spring-boot:run      # 语音转写
mvn -pl oc-ai/oc-ai-tts spring-boot:run      # 题目朗读
mvn -pl oc-ai/oc-ai-ocr spring-boot:run      # 文档识别
mvn -pl oc-ai/oc-ai-search spring-boot:run   # 岗位搜索
mvn -pl oc-ai/oc-ai-fetch spring-boot:run    # 网页抓取
mvn -pl oc-pay/oc-pay-service spring-boot:run
```

</details>

<details>
<summary><strong>准备题库与运行测试</strong></summary>

仓库包含[审计报告](data/question-bank/audit-report.md)和[来源许可](data/question-bank/LICENSES.md)，不含全量 JSONL。准备好上游仓库后，在项目根目录依次运行以下脚本。导入路径由 `OC_QBANK_IMPORT_PATH` 指定。

```bash
node scripts/qbank/build-question-bank.mjs
node scripts/qbank/filter-permissive.mjs
node scripts/qbank/clean-and-evaluate.mjs
```

在根目录分别运行前后端检查，前端需先安装依赖。

```bash
(cd backend && mvn verify)
(cd frontend && pnpm check)
```

[CI](.github/workflows/ci.yml) 根据变更路径选择构建和测试步骤。每个 PR 都扫描前端依赖锁文件，已接受的风险及到期时间记录在 [osv-scanner.toml](osv-scanner.toml)。

</details>

| 主题 | 相关资料 |
| --- | --- |
| 产品 | [产品概览](docs/overview.md) · [需求与验收](docs/requirements.md) · [AI 与提示词](docs/design/ai-and-prompts.md) |
| 实现 | [API 契约](docs/design/api.md) · [前端](frontend/README.md) · [后端](backend/README.md) |
| 贡献 | [开发规范](docs/dev/conventions.md) · [测试指南](docs/dev/testing.md) · [PR 流程](docs/dev/pr-workflow.md) |
| 运维 | [部署](docs/ops/deployment.md) · [CI/CD](docs/ops/ci-cd.md) · [可观测性](docs/ops/observability.md) · [安全反馈](SECURITY.md) |

## 使用边界与许可

- **数据保留**　简历原件和语音文件没有自动过期清理。试用时建议使用[虚构样例](data/test-resumes/)，接入第三方模型前请确认数据处理要求。
- **已知限制**　历史报告保留生成时的评分快照。支付宝上线前需用沙箱验证查询和退款。更多限制见[已知待办](docs/CHANGELOG.md#已知待办)。
- **使用许可**　项目代码仅用于学习与面试练习。题库遵循[各来源许可](data/question-bank/LICENSES.md)，[Inter](frontend/public/fonts/Inter-OFL.txt) 和 [Noto Sans SC](frontend/public/fonts/NotoSansSC-OFL.txt) 使用 OFL 许可。

<p align="center">
  <a href="#快速开始">开始练习</a> · <a href="docs/README.md">全部文档</a> · <a href="docs/CHANGELOG.md">更新日志</a>
</p>
