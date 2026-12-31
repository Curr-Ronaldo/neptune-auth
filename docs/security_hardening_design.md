# RankPUBG / Neptune 安全硬化设计稿（初版 · 待审核）

> 状态：**设计稿（草稿）** — 先把骨架和基础能力做出来供审核，再按拍板结果落细。
> 生成时间：2026-12-31
> 适用范围：`neptune-auth`（认证、代理/管理端、客户端 API）与同机反向代理层。

---

## 0. 必做前提：真实 IP 只有一条可信链路

现状（已核实代码）：

- `ClientIpUtils.ipv4()` 只信任 `127.0.0.1` 与本机配置的 proxy IP，**从右向左遍历 XFF**，
  取最后可信跳之后的地址；`X-Real-IP` 仅作兜底。这个顺序本身没错，但**没有栈内校验**：
  若请求能直达后端端口（`127.0.0.1:8081` 之外还有 `8082`），攻击者可直接伪造 XFF 首跳。
- `ClientAuthController` 的 `ip(request)` 已统一走 `ClientIpUtils`，请求体里的 `client_ip`
  只作兼容字段不参与判定（**已修正，无需再改**）。
- 但所有写日志/封禁的入口分散在多个 Controller，且对“代理 IP 的信任范围”依赖
  `neptune.auth.trusted-proxy-ips` 这个 JVM 属性，默认只信 loopback；CDN 回源时
  后端看到的是 CDN 的 IP 而不是客户端 IP。

### 目标链路

```
客户端 → CDN → Nginx(real_ip 还原) → 后端(只信 loopback/CIDR 代理) → 业务日志/封禁
```

1. **Nginx**：`set_real_ip_from <CDN 回源网段>; real_ip_header X-Forwarded-For; real_ip_recursive on;`
   还原后统一 `proxy_set_header X-Real-IP $remote_addr;`（Nginx 已这么做，缺 real_ip 模块配置与源站防火墙）。
2. **后端**：`ClientIpUtils` 只接受 `X-Real-IP`（由可信代理设置）与 `remoteAddr`，
   并**校验 `remoteAddr` 属于可信代理集合**（新增 `neptune.auth.trusted-proxy-ips` 默认包含
   `127.0.0.1` + 部署时配置的 CDN 段）；拿不到可信值就退回 `remoteAddr`。
   IPv6 统一按 `/64` 归一化后再做计数/封禁键。
3. **防火墙**：8081/8082 对外关闭，只放行本机 Nginx 与 CDN 回源 IP。
4. **白名单**：内网地址、CDN 回源 IP、健康检查 IP 不进封禁与限流计数。

> 结论：IP 封禁的**有效性完全依赖这一层**。未配 CDN 回源段之前，封禁与限流只对
> 直连源站的攻击者生效；上线前必须补齐（见 §7 第 9 条）。

---

## 1. 防护面（现有入口清单）

| 入口 | 路径 | 现状 |
|---|---|---|
| 管理后台登录（agent） | `POST /api/v1/agent/login` | 已有 `AgentLoginGuardService`（失败 5 次冻结，永久） |
| 超管登录 | `POST /api/v1/admin/auth/login` | 无失败计数、无 2FA |
| 开发者登录/注册 | — | **本项目无 developer 角色/入口，暂不适用** |
| 客户端登录/注册/改密 | `POST /api/v1/client/login` 等 | 有 `ClientRateLimiter`（内存滑动窗口） |
| 卡密兑换/查询 | `POST /api/v1/client/redeem`、`GET /api/v1/client/status` | 有配额，无按 IP 失败封禁 |
| 对外查询 API | `/api/v1/rank*` 等 | 有 per-token RPM，无 per-IP 兜底 |

> 注：设计稿中的“开发者登录/注册”“rank* 对外 API”在本仓库不存在，
> 按现有 Controller 清单收敛到上表；后续接入新入口时复用同一套 guard。

---

## 2. 防爆破 / 撞库规则（默认值，均可在后台调）

| 规则 | 触发 | 动作 |
|---|---|---|
| 单 IP 密码错误 | 10 分钟 ≥ 5 次（所有登录入口合并，含不存在用户） | 封 IP 1 小时；24h 内再犯 6 小时；第三次 24 小时 |
| 同 IP 撞库 | 10 分钟对 ≥ 8 个不同用户名失败 | 封 IP 1 小时 |
| 单账号密码错误 | 15 分钟 ≥ 10 次（跨 IP） | 账号锁 15 分钟（管理账号 30 分钟） |
| 2FA 码错误 | 单 challenge ≥ 5 次 或同账号 10 分钟 ≥ 10 次 | 作废 challenge + 计入 IP/账号失败 |
| 登录频率 | 同 IP > 10 次/分钟（Nginx）、> 20 次/分钟（应用兜底） | 429 |
| 2FA 接口频率 | 同 IP > 5 次/分钟 | 429 |
| 卡密兑换/查询 | 同 IP > 20 次/分钟；失败 ≥ 10 次/10 分钟 | 429 / 封 IP |
| 查询 API per-IP | 同 IP > 300 次/分钟（burst 60） | 429 |

公共约定：

- 封禁默认对 `/api/**` 生效，管理后台留解封入口。
- 封禁中的 IP 直接 429，**不进入 BCrypt**（省 CPU、抗 CC）。
- 统一返回 `429 + Retry-After + {"error":"尝试次数过多，请稍后再试","retry_after":3600}`；
  密码错误统一「账号或密码错误」，不暴露账号是否存在。
- 计数用 Redis Lua 原子完成（集群共享）；Redis 不可用时退化为单机内存并记错误日志。
  **现状：本仓库无 Redis 依赖**（`pom.xml` 无 spring-data-redis，仓库只有内存限流），
  二期需要新增依赖与配置，或先以单机内存版上线（单实例部署够用）。
- 新增 `security_login_log` 表（账号类型、用户名、IP、成功/失败、原因、UA、时间，90 天清理）。

---

## 3. 二次认证（TOTP，微软 Authenticator）

参数与流程按设计稿执行，落地要点：

- RFC 6238 TOTP：HMAC-SHA1、6 位、30 秒、±1 周期；secret 20 字节 Base32。
- 覆盖：管理后台（agent）**强制**、超管（admin）**强制**、开发者可选（本项目无）、
  客户端玩家不做。
- 绑定：密码通过且未绑定 → 返回 `need_2fa_setup` + 5 分钟 `setup_token`（只能访问 2FA 接口）；
  `2fa/setup` 生成 secret（Redis 10 分钟）→ 扫码 → `2fa/enable` 校验后写库，
  secret 用 **AES-256-GCM** 加密，生成 10 个一次性恢复码（只显示一次，库里存 SHA-256）。
- 登录两步：`login` 通过密码后已绑定时返回 `{need_2fa, challenge_id, expires_in}`，
  不只发 JWT；`login/2fa` 校验 TOTP 或恢复码，成功才签发 JWT。
- challenge 存 Redis（或 DB/内存），5 分钟、一次性、最多 5 次尝试；失败计入 IP/账号计数；
  `last_used_step` 记录防重放。
- 关闭/重置：关闭需当前密码 + 当前 TOTP；管理员可重置他人 2FA（需平台管理员权限 + 审计）。

---

## 4. CC 防护分层

| 层 | 动作 |
|---|---|
| CDN | `/api/v1/` 单 IP 300 次/分、登录类 20 次/分，超限 429；`/api/` 不缓存 |
| Nginx | `limit_req`（登录 10r/m、API 300r/m）、`limit_conn`、429 JSON、收紧 `client_body_timeout` / `client_header_timeout` |
| 应用 | 最前 `SecurityGuardFilter`：IP 封禁检查 + per-IP 限流；查询 API 保留 per-token RPM/日额度/并发，per-IP 兜底 |

---

## 5. 改动范围（初版骨架）

### 已在本轮落地（骨架 + 基础能力）

| 文件 | 说明 |
|---|---|
| `common/PasswordPolicy.java` | 密码强度规则：长度 ≥ 12；必须同时含大写、小写、数字、符号；禁止常见弱口令/连续重复/与用户名相同；**管理员账号强制**（超管与代理管理员），客户端玩家沿用旧规则 |
| `common/ClientIpUtils.java` | 只信 `X-Real-IP`（不再读 XFF）；新增 `normalize()`：IPv4 原样、IPv6 按 /64 聚合（统一去前导零） |
| `service/LoginAttemptGuard.java` | 统一登录失败计数/封禁（内存滑动窗口版，接口与 Redis 版兼容，二期换实现不动调用方）：IP 5 次→1h/6h/24h、撞库 8 用户→封、账号 10 次→锁 15 分钟 |
| `service/TotpService.java` | TOTP 生成/校验（RFC 6238，已用 RFC 向量验证）/恢复码、secret AES-256-GCM 加解密 |
| `service/TwoFactorService.java` | 2FA 绑定 / challenge / 恢复码 / 防重放（内存版，接口与 DB 版兼容） |
| `config/SecurityGuardFilter.java` | 最高优先级 Filter：IP 封禁 → 429 + `Retry-After`，per-IP 限流（API 300/分、登录 20/分） |
| `sql/migrations/20261231_security_core.sql` | 新增 `account_2fa`、`security_login_log`、`ip_block` 三张表 |
| `deploy/nginx_security.conf` | Nginx `realip` + `limit_req` + 429 JSON + 慢连接防护片段 |
| `frontend/src/utils/passwordPolicy.ts` | 前端密码强度校验（与后端对齐），已接入管理员/代理改密、创建代理、重置密码、首次登录改密 |

**本轮已接入调用点**：`AdminAuthService.changePassword`、`AgentAuthService.changePassword`、
`AdminAgentService.create / resetPassword` 均走 `PasswordPolicy.validate`；
`ClientIpUtils.ipv4` 改为只信 `X-Real-IP`；`SecurityGuardFilter` 已随 Spring Boot 自动注册。
已新增 30 个单测（`PasswordPolicyTest`、`TotpServiceTest`、`ClientIpUtilsTest`、
`LoginAttemptGuardTest`、`TwoFactorServiceTest`），全部通过。

### 第二轮（2026-12-31，已确认决定后落地）

- **封禁策略改为账号锁定**（不封 IP）：新增 `config/SecurityGuardFilter` 仅保留 per-IP 限流；
  `service/AgentLoginLockService` 落库统计失败次数，达阈值锁定账号（`account_login_attempt` /
  `account_login_lock` 表，24h 内 1x → 6x → 24x）。
- **管理端「账号安全」配置**：`SecuritySettings` 读 `system_setting`（5 秒缓存，保存即失效），
  `AdminConfig.vue` 新增「账号安全」tab：强制代理/超管 2FA、登录失败阈值、窗口、锁定时长。
- **登录两步 / 2FA 强制**：`AgentAuthService`、`AdminAuthService` 登录改为两步；
  新增 `/api/v1/agent/login/2fa`、`/api/v1/admin/auth/login/2fa`；
  `TwoFactorService` 改为落库 `account_2fa`（secret AES-GCM 加密、恢复码 SHA-256、防重放）。
- **绑定端点**：`/api/v1/agent/2fa/setup|enable|disable`、`/api/v1/admin/auth/2fa/setup|enable|disable`、
  `/api/v1/security/2fa/verify`（setup_token 用）。
- **登录前端**：`Login.vue` / `AdminLogin.vue` 第 3 步 2FA（6 位码 + 恢复码）。
- 建表与种子配置写入 `ClientAccessSchemaInitializer`（随启动自动执行）。

**仍待做**：受限 `setup_token` 拦截器（当前 setup_token 为一次性凭证，未做全局拦截）、
`SecurityCenter.vue`（封禁列表/解封/登录失败记录/重置 2FA）、`qrcode` 依赖、
`security_login_log` 写入与 90 天清理、账号锁管理端解封接口。

### 实施顺序

1. **Phase 1 防爆破**：真实 IP + 防火墙 + 计数/封禁 + 登录日志 + 管理端解封 + 密码策略。
2. **Phase 2 2FA**：建表 + TOTP + 登录两步 + 绑定页 + 安全设置（先给 admin 绑定，再开强制）。
3. **Phase 3 CC**：CDN 限流 + Nginx 限流 + per-IP 兜底。

---

## 6. 面向本仓库的落地修正（与原始设计稿的差异）

| 设计稿条目 | 本仓库现状 | 处理 |
|---|---|---|
| 开发者登录/注册 | 无此角色 | 不适用，后续如需再加 |
| `/api/v1/rank*`、`/players` 等对外 API | 本仓库无 | 不适用 |
| Redis Lua 计数 | 无 Redis 依赖，现有限流全是内存 | 初版用内存版 `LoginAttemptGuard`，二期换 Redis |
| Nginx（设计稿） | 生产是 Nginx 反代 + Caddy 配置在仓库 | 方案落在 Nginx，`deploy/Caddyfile` 只作本机开发/旧部署 |
| 8082 源站暴露 | 线上确有 8081/8082 监听 | 需在防火墙上只放行 CDN 回源与本机 |
| `client_ip` 请求体覆盖 | 已修（`ClientAuthController.ip()` 统一走可信来源） | 无需再改 |

---

## 7. 需要你拍板的 9 个点（附我的默认建议）

> **2026-12-31 已确认（本次执行）：**
> 1. 阈值 10 分钟 5 次 → 1h → 6h → 24h ✅
> 2. 封禁范围：**改为封禁账号（不封 IP）**，达到阈值锁定该代理账号；留解封入口 ✅
> 3. 2FA 范围：管理后台 + 超管强制，客户端玩家不做 ✅
> 4. 管理权限：解封 / 重置 2FA 只给白名单账号（默认 admin） ✅
> 5. 信任设备 30 天：默认不做 ✅
> 6. 滑块验证码：默认不做 ✅
> 7. 账号锁 15 分钟：保留短锁；管理账号锁 30 分钟 ✅
> 8. 改密/开关 2FA 后旧 JWT 立即失效：二期加 token version ✅
> 9. 8082 只放行 CDN 回源 IP：待你提供 CDN 回源 IP 段 ✅
>
> 追加需求：管理端「配置」新增「账号安全」tab，可调强制 2FA 开关、失败阈值/窗口/锁定时长。

1. **阈值**：10 分钟 5 次 → 封 1h → 6h → 24h。**建议照此执行**，可加一个“手动解封即清零”。
2. **封禁范围**：封 IP 后默认拦全部 `/api/**`（共享 NAT 会被连带）。**建议照此执行**，提供解封入口。
3. **2FA 范围**：管理后台 + 超管强制，客户端玩家不做。**建议照此执行**；开发者不存在。
4. **管理权限**：解封/重置 2FA 只给白名单账号（默认 `admin`）。**建议白名单**。
5. **信任设备 30 天**：默认不做，每次登录都输 6 位码。**建议照此执行**。
6. **滑块验证码**：默认不做。**建议照此执行**（IP 封禁 + 2FA + 限流已够）。
7. **账号锁 15 分钟**：接受恶意锁管理员的风险，保留短锁。**建议保留**，管理员账号锁 30 分钟。
8. **改密/开关 2FA 后旧 JWT 立即失效**：二期加 `token_version`。**建议二期**。
9. **8082 只放行 CDN 回源 IP**：**必须**，否则 IP 封禁与限流可被直连绕过。
   需要你提供 CDN 回源 IP 段（例如 Cloudflare 官方段），我写进 `deploy/nginx_security.conf`
   与 `ClientIpUtils` 的 `trusted-proxy-ips`，再由你确认防火墙规则。

---

## 8. 密码策略（本轮已实现，管理员强制）

- 最小长度 12
- 必须包含：大写字母 `A-Z`、小写字母 `a-z`、数字 `0-9`、符号
- 禁止常见弱口令（`Password1!` 等字典条目）与连续/重复字符
- 禁止与用户名相同或包含用户名
- 适用：管理员（`Admin`）创建/改密；代理账号创建/改密；客户端玩家沿用现有规则（≥6 位）
- 强度不足时报错并返回缺失项提示（如“还需包含大写字母”）

---

## 9. 待你确认后执行的顺序

1. 你审本稿 + 拍板 §7 的 9 点。
2. 我按 Phase 1 接入认证流程（agent / admin / client），跑通单测与本地构建。
3. 你给 CDN 回源 IP 段 → 配 Nginx `real_ip` + 防火墙。
4. 部署 Phase 1，观察 429/封禁是否误伤。
5. Phase 2 上 2FA：先给你/主管理员绑定，确认可用后再开 `required_agent/admin`。


---

## 10. 第三轮（2026-12-31 晚，已落地）

按用户确认，三项一起做并上线：

### 10.1 强制 2FA 绑定引导（登录页）
- 代理登录 
eed_2fa_setup 时返回 setup_token + secret + otpauth_uri（admin 同）
- 前端 Login.vue / AdminLogin.vue 新增「绑定二次验证」步骤：显示手动密钥与 otpauth 链接 →
  输入 6 位码 → 调 POST /api/v1/security/2fa/enable → 展示 10 个一次性恢复码 →
  「我已保存，继续登录」自动重新登录进入 2FA 验证
- 未装 qrcode 依赖，先用手动密钥 + otpauth 链接文本方式展示

### 10.2 管理端「解除锁定」+ 登录失败记录
- 新接口（白名单：superadmin 或 admin 账号）：
  - GET  /api/v1/admin/security/locks（当前锁定账号 + 剩余分钟 + 累计次数）
  - POST /api/v1/admin/security/locks/unlock（解除锁定并清零失败计数）
  - GET  /api/v1/admin/security/login-attempts?limit=50（最近失败记录）
- AdminConfig「账号安全」tab 下方新增「当前锁定账号」（含解除锁定按钮）与「最近登录失败记录」

### 10.3 代理 / 管理员阈值拆分
- 新增配置键：
  - security_admin_login_max_fail（默认 5）
  - security_admin_login_window_seconds（默认 600）
  - security_admin_login_lock_minutes（默认 30）
- SecuritySettings 新增 dminMaxFail()/adminWindowSeconds()/adminLockMinutes()
- AdminAuthService 改用管理员阈值；AgentAuthService 继续用代理阈值
- AdminConfig「账号安全」tab 代理/管理员各一组阈值、窗口、锁定时长
