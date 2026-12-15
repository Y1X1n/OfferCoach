# Security Policy

## Reporting a vulnerability

Please report security issues privately via GitHub Security Advisories for this repository. Do not open a public issue for an undisclosed vulnerability.

## Scope

- Authentication, session, quota or subscription bypass（含 JWT / Refresh 重放、邀请与额度滥用）
- Prompt injection or data exfiltration through AI features（含简历 / JD 作为不可信输入）
- Unauthorized access to resumes, reports, orders or admin endpoints（含越权与 IDOR）
- Payment callback signature bypass, amount tampering or duplicate entitlement（`oc-pay` / `/internal/v1/payments/notify`）
- Internal service token bypass or exposure of loopback-only AI tool / pay internal endpoints（`X-OC-Internal-Token`、`/internal/**`）
- File upload / path traversal / SSRF via AI Base URL or JD fetch / search（`FetchUrlRules`）
- Production security misconfiguration（`ProductionSafetyValidator`：固定验证码、默认演示账号、CORS、代理密钥、`METRICS_TOKEN`、Swagger 暴露）

## Notes on current posture

- 认证使用 RS256 JWT（Access 15 分钟）+ HttpOnly Refresh Cookie（家族轮换、重放吊销）；生产必须显式配置 JWT PEM、`AUTH_PROXY_SECRET`、`CORS_ORIGINS`、`METRICS_TOKEN`。
- 管理端支持可选 IP 白名单（`ADMIN_ALLOWED_IPS`），**MFA 尚未实现**；Prompt 注入专项防护与人工评测仍在加强中。
- AI 工具服务与 `oc-pay-service` 仅内网 / 回环可达，内部接口用共享密钥 `X-OC-Internal-Token`（未配置时 fail-closed）；请勿在公开 issue 中粘贴真实令牌、密钥或用户数据。
- 已知限制与未实现的安全项见 [README.md](README.md)「已知限制」与 [docs/ops/deployment.md](docs/ops/deployment.md) §6。

We will acknowledge reports and coordinate a fix before public disclosure.
