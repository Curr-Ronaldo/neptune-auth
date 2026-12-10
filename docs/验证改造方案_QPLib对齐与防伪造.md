# Neptune 验证改造方案：QPLib → neptune-auth（含防伪造）

> 状态：**待审核**，未落任何代码。
> 编写时间：2026-12-10 22:2x。基线：`neptune-auth` 已构建运行（8081），`Neptune_src` 停在 git `d0dfe6a`。
> 备份：`backend\_dbdump\neptune_auth-20261210-222833.sql`（mysqldump，61 KB，24 表）。

---

## 0. 结论先行

现在有两套验证在并行：

- **客户端真正在跑的**：QPLib 私有协议 —— [`license.cpp`](../../外挂源码/Neptune_src/recovered/license/license.cpp) 通过内存加载 `QPModX64.dll`，连 `103.45.137.162:3316`，`commKey=-1922538241`，账号/卡密/心跳/解绑全走 DLL。
- **我们想换成的**：`neptune-auth` 的 `/api/v1/client/*` HTTP 接口 —— 已实现注册/登录/心跳/卡密校验/改密，但缺 4 个客户端必需能力，且**全裸明文、无签名，本地起个假服务器就能喂假到期时间**。

改造目标：**保持 `license::` 对外 8 个函数签名不变**（`login_d3d.cpp`、`local_main.cpp` 一行不改），把内核从 QPLib 换成自有 HTTP 验证，并补上"客户端能验服务端"的不对称签名。

---

## 1. 现状对照：QPLib 每一个能力，我们现在有什么

调用点只有两处（已 grep 全仓，不含 `recovered_original_backup`）：

| 文件 | 调用 |
|---|---|
| `recovered\login_d3d\login_d3d.cpp` L1792-1796 | `login` / `register_account` / `recharge` / `change_password` / `unbind`，L1844 `start_heartbeat` |
| `recovered\application_owner\local_main.cpp` | `set_runtime_directory`、`stop` |

| QPLib 能力 | `license.cpp` 位置 | 现有 HTTP 端点 | 判定 |
|---|---|---|---|
| `QPLibInit` + `QPInit(ip,port,soft,ver,commkey)` | L191-213 `initialize()` | 无 | ❌ 传输层待替换 |
| `QPUserLogin` | L247-269 | `POST /client/login` | ✅ 可用 |
| `QPUserRegister(user,pass,key,...)` | L271-298 | `POST /client/register` | ⚠️ 不收卡密 |
| `QPUserPay`（卡密充值进账号） | L300-312 | 无（只有 `/client/redeem`，且不写 `agent_card.user_id`） | ❌ **缺端点** |
| `QPUserSetPass(user,super_pass,new_pass)` | L314-329 | `POST /client/password`（校的是旧密码） | ⚠️ 语义不符 |
| `QPUnBind` + 解绑次数 | L331-373 | 无 | ❌ **缺端点 + 缺列** |
| `QPSendHearBeat` + `QPGetHearBeatConfig` | L149-187、375-382 | `POST /client/heartbeat` | ⚠️ 只 `touch()`，**不回写 `expire_at`** → 30 分钟硬死 |
| `QPGetBulletin` | 未接（可选） | 无 | ❌ 缺 |
| `QPGetVersion`（强更/停服） | 未接（可选） | 无 | ❌ 缺 |
| `QPGetMachineCode` | 无实现（要外部传 `hwid`） | 要求入参 `hwid` | ❌ 客户端无算法 |
| `QPGetLoginData(3)` 剩余秒 | L260-267 | `login` 返回 `ttl_minutes` | ✅ |
| 心跳失败 → 自动退出 | L174-183 | 无该语义 | ❌ 缺 |
| 断线/到期本地校验 | L401-411 | — | 由心跳承担 |

**已实测的坑（不是猜的）**：`heartbeat` 返回 `expire_at=22:55:33`，与 login 的 `22:55:32.948` 完全一致 → `ClientSecurityService.touch()`（L266-272）只写 `last_seen`，会话到 30 分钟必然失效，客户端会一直掉线重登。

---

## 2. 服务端缺口清单（按优先级）

| 级别 | 缺口 | 影响 |
|---|---|---|
| **P0** | `/client/recharge` 不存在 | 客户端"充值"功能无法上线，卡密卖出去也充不进账号 |
| **P0** | `/client/unbind` 不存在、无解绑配额列 | 换机器 = 用户永久锁死，只能找管理员改库 |
| **P0** | 心跳不续期 | 会话 30 分钟硬死 |
| **P1** | 账号级到期时间不存在 | 卡密都挂在"机器码"维度，账号维度无有效期，无法"多张卡叠加充天数" |
| **P1** | `/client/password` 用旧密码而非超级密码 | 与客户端 UI 语义不符（UI 那一栏填的是超级密码） |
| **P1** | `/client/version`、`/client/bulletin` 不存在 | 无法强更、无法停服、无法发公告 |
| **P1** | 请求/响应无签名 | 本地假服务器可伪造到期时间 |
| **P2** | 登录/注册无限流 | 可暴力撞库 |
| **P2** | 机器码无服务端归一化 | 大小写/分隔符差异就误判换机 |

---

## 3. 目标端点契约（新增/变更）

统一约定：

- 成功：`HTTP 200` + JSON，含 `"ok": true`
- 失败：`HTTP 400/401/403/429` + `{"error":"中文文案"}`（沿用 `GlobalExceptionHandler`），文案直接进客户端 UI（`login_d3d.cpp` L1801 原样显示 `result.message`）
- 所有时间字段 `yyyy-MM-dd'T'HH:mm:ss.SSSXXX`（`application.yml` L21 已配）
- `/client/*` 全部走签名过滤器（第 4 节，可开关）

### 3.1 `POST /client/register`（变更：支持注册即充值）

```json
// 请求
{ "username": "abc", "password": "xxx", "hwid": "ABC123", "card": "D30-..." }
// 响应
{ "ok": true, "user_id": 8, "username": "abc",
  "expire_at": "2027-01-09T00:44:49", "remain_days": 29 }
```
`card` 为空时行为与现在完全一致（只建号），不破坏老调用。

### 3.2 `POST /client/login`（变更：返回账号维度到期）

```json
{ "ok": true, "session_id": "...", "expire_at": "...", "ttl_seconds": 300,
  "account": { "expire_at": "2027-01-09T00:44:49", "remain_seconds": 2500000, "machine_code": "ABC123" },
  "cards": [ { "code": "...", "expire_time": "...", "remain_minutes": 41760 } ] }
```
`account.expire_at` = `max(client_user.expire_time, 该机器名下有效卡的最大 expire_time)`。

### 3.3 `POST /client/heartbeat`（变更：滚动续期 + 强制退出语义）

```json
// 请求
{ "session_id": "...", "hwid": "ABC123" }
// 响应（正常）
{ "ok": true, "session_expire_at": "...", "account_expire_at": "...",
  "remain_seconds": 2500000, "heartbeat_interval_ms": 30000, "force_exit": false }
// 响应（到期/被封/被踢）→ HTTP 401，客户端收到 force_exit 即 std::_Exit(0)
{ "error": "账号已到期", "force_exit": true, "reason": "expired" }
```
服务端逻辑：
```
expireAt = max(session.expireAt, now) + ttl        // 滚动
if (accountExpire < now)  → 踢会话 + force_exit=expired
if (kicked==1)            → force_exit=kicked
```
`force_exit` 用 `BusinessException` 装不下 → 走一个新的 `ClientExitException`（携带 `reason`/`force_exit`），由 `GlobalExceptionHandler` 多一条 handler 输出。

### 3.4 `POST /client/recharge`（**新增，P0**）

```json
// 请求（任选一种身份证明：session_id 或 username+password）
{ "username": "abc", "password": "xxx", "code": "D30-...", "machine_code": "ABC123", "session_id": "" }
// 响应
{ "ok": true, "card_code": "D30-...", "add_days": 30,
  "account_expire_before": "2026-12-10T22:00:00", "account_expire_after": "2027-01-09T22:00:00",
  "remain_days": 30, "card_first_activation": true }
```
规则（对齐 `QPUserPay` 语义）：

1. `code` 归一化（trim + upper），查 `agent_card`
2. `disabled`/`expired`/`deleted` → 拒绝，文案沿用 `RedeemService` 现有措辞
3. **卡只作一次性凭证**：`unused` → 首次激活（写 `activated_time`、`machine_code`、`user_id`）；`activated` 且 `machine_code` 与账号机器码一致 → 允许继续充（老用户续费）；`activated` 且机器码不一致 → 拒绝"该卡密已绑定其他机器"
4. `agent_card.user_id = account.id`（**这条是现在缺的**，让卡能按账号查出来）
5. `client_user.expire_time = max(now, expire_time) + duration_days`
6. 写 `agent_redeem_order`（`result=ok`，`message="充值入账号 userId=N"`）+ `client_card_log`
7. **不动 `card.status` 的枚举**（不新增 `consumed`），避免连锁改管理端 UI（`AdminCardsAll.vue` / `Cards.vue` 的状态映射）

### 3.5 `POST /client/unbind`（**新增，P0**）

```json
// 请求
{ "username": "abc", "password": "xxx" }
// 响应
{ "ok": true, "unbind_left": 0, "cooldown_hours": 24 }
// 拒绝（账号在线）
{ "error": "账号还在线：请先关闭程序，等心跳超时后再试解绑" }   // HTTP 409
```
规则：

1. 校验密码（`BCrypt`）
2. **在线检查**：该账号存在 `kicked=0 且 expire_at > now` 的会话 → 409 拒绝（对应 QPLib 的 code=8 体验，但由我们自己控制）
3. 配额：`client_user.unbind_count` 剩余次数（配置默认 1 次/月，`neptune.auth.unbind.quota`），`last_unbind_time` 到现在的间隔 < `cooldown_hours` → 拒绝
4. 解绑动作：
   - `client_user.machine_code = ''`
   - `agent_card where user_id = uid` → `machine_code = ''`（否则新机器 redeem 报"已绑定其他机器"）
   - 踢掉该用户全部会话
   - `unbind_count += 1`，`last_unbind_time = now`
   - 写新表 `client_unbind_log`

### 3.6 `POST /client/password`（变更：支持超级密码）

```json
{ "username": "abc", "super_password": "旧密码", "old_password": "", "new_password": "new123" }
```
校验顺序：`super_password` 非空 → 比 `client_user.super_password`（新列，注册时默认等于 `password`）；否则退回比 `old_password`。成功后踢全部会话。

### 3.7 `GET /client/version?soft=Neptune&v=1.0.0`（**新增**）

```json
{ "ok": true, "latest": "1.0.3", "force_update": true, "soft_stop": false,
  "download_url": "https://...", "changelog": "...", "heartbeat_interval_ms": 30000,
  "server_time": "2026-12-10T22:30:00.000+08:00" }
```
数据存 `system_setting`（k/v 表，已有 20 条，不新建表）：键 `client.latest_version` / `client.force_update` / `client.soft_stop` / `client.download_url` / `client.changelog` / `client.heartbeat_interval_ms`。

### 3.8 `GET /client/bulletin`（**新增**）

```json
{ "ok": true, "title": "维护公告", "content": "...", "update_time": "2026-12-10T21:00:00" }
```
键：`client.bulletin_title` / `client.bulletin_content`。

---

## 4. 签名与反伪造设计

### 4.1 两层，别混

| 层 | 算法 | 密钥在哪 | 能防什么 | 不能防什么 |
|---|---|---|---|---|
| 请求签名 | HMAC-SHA256 | 客户端内嵌（**可被逆出**） | 抓包改参数、脚本刷接口、重放 | 决心逆二进制的人 |
| 响应签名 | **RSA-2048/SHA-256（私钥只在服务器）** | 客户端只内嵌公钥 | **本地假服务器伪造到期时间** ← 这是核心目的 | 直接 patch 客户端跳过验签 |
| 传输层 | TLS（Caddy/Nginx 反代 443） | — | 中间人、明文抓包 | 客户端证书固定没做时仍可代理 |

说明白：客户端二进制里的 HMAC 密钥迟早被扒出来，所以请求签名只是提高门槛；**真正挡"自建假服务器"的是响应 RSA 验签**。要再往上加就是客户端完整性自校验，那属于另一档工作，本方案不做。

### 4.2 请求签名（服务端校验）

```
Header:
  X-Np-Ts:    1796912692          # Unix 秒
  X-Np-Nonce: 3f2a...（32 hex）    # 每次请求新随机
  X-Np-Sign:  hex(HMAC_SHA256(secret, canonical))

canonical = METHOD + "\n" + PATH + "\n" + TS + "\n" + NONCE + "\n" + hex(SHA256(body))
```
服务端规则：

1. `|now - ts| > 60s` → 401 `"请求时间戳超出窗口"`
2. nonce 在 120s 内重复 → 401 `"请求被重放"`
3. 签名比较用 `MessageDigest.isEqual`（常量时间，别用 `String.equals`）
4. 开关 `neptune.auth.sign.enabled`（**默认 false**，第一批上线先不拦，跑顺了再开）

### 4.3 响应签名（客户端验签）

```
Response Header:  X-Np-Sig: base64(RSA_SHA256(sign(privateKey, rawBodyBytes)))
```
- 服务端：`java.security.Signature("SHA256withRSA")`，JDK 内置，**不加 pom 依赖**
- 客户端：Windows CNG（`bcrypt.lib`），`BCRYPT_RSA_ALGORITHM` + `BCryptVerifySignature`，公钥以 `BCRYPT_RSAPUBLIC_BLOB` 拼装（模数+指数两段 hex 内嵌）
- 验签失败的处理：`Outcome::rejected`，文案 `"授权响应校验失败（可能被劫持）"`，**不退出进程**（避免误伤真断网）

### 4.4 密钥生成/落盘

```powershell
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out server-sign.pem
openssl rsa -in server-sign.pem -pubout -out server-sign.pub.pem
```
- 私钥路径进 `application.yml`：`neptune.auth.sign.server-key-path: ./keys/server-sign.pem`
- 公钥用一次性 Java 小工具转成 `modulus_hex` / `exponent_hex` 贴进客户端 `license_keys.hpp`
- `.pem` 不进版本库（`neptune-auth` 不是 git 仓，加进 `.gitignore` 意义不大，但**别放在 `frontend\` 静态目录下**）

---

## 5. 数据库迁移

文件：`sql\migrations\20261210_verify_rework.sql`（新建目录）

```sql
-- 幂等：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，用存储过程守卫
DELIMITER $$
DROP PROCEDURE IF EXISTS np_add_col$$
CREATE PROCEDURE np_add_col(IN tbl VARCHAR(64), IN col VARCHAR(64), IN ddl VARCHAR(512))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col) THEN
    SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD COLUMN ', ddl);
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$

DELIMITER ;

CALL np_add_col('client_user','expire_time',
  "`expire_time` datetime DEFAULT NULL COMMENT '账号有效期（充值累加，心跳按它判定）'");
CALL np_add_col('client_user','super_password',
  "`super_password` varchar(128) DEFAULT NULL COMMENT '超级密码 BCrypt（改密用）'");
CALL np_add_col('client_user','unbind_count',
  "`unbind_count` int NOT NULL DEFAULT 0 COMMENT '已解绑次数'");
CALL np_add_col('client_user','last_unbind_time',
  "`last_unbind_time` datetime DEFAULT NULL COMMENT '最后一次解绑时间（冷却判定）'");

DROP PROCEDURE IF EXISTS np_add_col;

CREATE TABLE IF NOT EXISTS `client_unbind_log` (
  `id`        bigint NOT NULL AUTO_INCREMENT,
  `user_id`   bigint NOT NULL,
  `username`  varchar(64) DEFAULT NULL,
  `hwid`      varchar(128) DEFAULT NULL,
  `ip`        varchar(64)  DEFAULT NULL,
  `result`    varchar(16)  NOT NULL COMMENT 'ok/fail',
  `message`   varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_unbind_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='客户端解绑审计';

-- 版本/公告默认值（有则跳过）
INSERT INTO system_setting (`k`,`v`,`label`) VALUES
 ('client.latest_version','1.0.0','客户端最新版本'),
 ('client.force_update','0','强制更新 1/0'),
 ('client.soft_stop','0','停服开关 1/0'),
 ('client.download_url','','更新下载地址'),
 ('client.changelog','','更新说明'),
 ('client.heartbeat_interval_ms','30000','心跳间隔(ms)'),
 ('client.bulletin_title','','公告标题'),
 ('client.bulletin_content','','公告内容')
ON DUPLICATE KEY UPDATE `k` = `k`;
```

回滚：`backend\_dbdump\neptune_auth-20261210-222833.sql` 全量还原，或
```sql
ALTER TABLE client_user DROP COLUMN expire_time, DROP COLUMN super_password,
  DROP COLUMN unbind_count, DROP COLUMN last_unbind_time;
DROP TABLE client_unbind_log;
DELETE FROM system_setting WHERE k LIKE 'client.%';
```

---

## 6. 服务端文件级 diff

### 6.1 新增文件（8 个）

| 文件 | 行数估计 | 职责 |
|---|---|---|
| `service/ClientRechargeService.java` | ~150 | 3.4 全部规则 + 事务 + 订单/日志 |
| `service/ClientUnbindService.java` | ~110 | 3.5 全部规则 + 配额 + 冷却 |
| `service/ClientMetaService.java` | ~80 | `system_setting` 读版本/公告，带 60s 本地缓存 |
| `service/ApiSignService.java` | ~120 | HMAC 校验、nonce 缓存（`ConcurrentHashMap`+定时清理）、RSA 签名 |
| `config/ClientSignFilter.java` | ~90 | `OncePerRequestFilter`：缓存请求体 → 验签 → 响应体缓存 → 加 `X-Np-Sig` 头 |
| `config/CachedBodyRequestWrapper.java` | ~50 | 标准 `HttpServletRequestWrapper`（复用可读流） |
| `common/ClientExitException.java` | ~25 | `force_exit` 语义载体 |
| `domain/entity/ClientUnbindLog.java` + `mapper/ClientUnbindLogMapper.java` | ~60 | 审计表映射 |

### 6.2 修改文件（5 个，逐个给锚点）

#### a) `service/ClientAuthService.java`（现 298 行）

| 锚点 | 现状 | 改法 |
|---|---|---|
| L31 | `private static final int SESSION_TTL_MINUTES = 30;` | 删常量，构造器注入 `@Value("${neptune.auth.client-session-ttl-seconds:300}") long ttlSeconds` |
| L39-47 构造器 | 4 个依赖 | 加 `ClientRechargeService`? 不加（避免循环依赖）→ 只加 `@Value` 参数 |
| L52-87 `register` | 不收卡密 | 签名加 `String card`；建号后若 `card` 非空 → 调 `ClientRechargeService.recharge(userId, code, hwid, ip)`，响应带 `expire_at/remain_days` |
| L92-160 `login` | 返回 `ttl_minutes` | L148-158：加 `ttl_seconds`、`account{expire_at,remain_seconds,machine_code}`；L146-150 保留 `session_id` 兼容 |
| L164-196 `heartbeat` | 只 `touch` | 重写为：滚动续期 `renew()`、账号到期判定、`force_exit`、`heartbeat_interval_ms` |
| L201-221 `requireSession` | 已够用 | 不动 |
| L243-258 `changePassword` | 只旧密码 | 加 `superPassword` 参数；`super_password` 列优先 |
| L276-297 `listActiveCards` | 按 machine_code 查 | 加一条：`agent_card.user_id = uid` 也纳入（充值进来的卡） |

#### b) `service/ClientSecurityService.java`（现 369 行）

| 锚点 | 改法 |
|---|---|
| L247-263 `createSession` | `ttlMinutes` 改 `ttlSeconds`（签名变，仅 1 处调用方） |
| L266-272 之后 | 新增 `renew(Long sessionId, long ttlSeconds)`：`expireAt = max(expireAt, now) + ttl` |
| L281-288 `validate` | 不动 |
| 文件末尾 | 新增 `hasOnlineSession(Long userId)`（给 unbind 的在线检查用） |

#### c) `controller/ClientAuthController.java`（现 129 行）

| 锚点 | 改法 |
|---|---|
| L37-40 构造器 | 注入 `ClientRechargeService`、`ClientUnbindService`、`ClientMetaService` |
| L59-68 `register` | 传 `card` 字段 |
| L92-97 `changePassword` | 传 `super_password` |
| L108-123 `redeem` 之后 | 新增 4 个映射：`/recharge`、`/unbind`、`/version`、`/bulletin` |

#### d) `config/InterceptorConfig.java`（现 38 行）

L28-37 之后加：
```java
// 客户端签名过滤器走的是 Servlet Filter（要读 body），这里不注册拦截器；见 ClientSignFilter
```
→ 实际改的是新建 `ClientSignFilter` 并注册为 `@Component`（`OncePerRequestFilter` 自动生效），此文件**不改**。若走 `FilterRegistrationBean` 精确控制顺序，则在此文件加一个 `@Bean`。

#### e) `application.yml`（现 63 行）

L56 `max-machines-per-card: 1` 之后追加：
```yaml
    # 客户端会话 TTL（秒）：心跳按此滚动续期
    client-session-ttl-seconds: 300
    # 心跳间隔下发（毫秒）
    client-heartbeat-interval-ms: 30000
    # 解绑配额与冷却
    unbind:
      quota: 1
      cooldown-hours: 24
    # 登录/注册限流：window 秒内同一 key 最多 max 次
    rate-limit:
      window-seconds: 300
      login-per-ip: 10
      login-per-user: 8
    # 签名（第一批上线保持 false）
    sign:
      enabled: false
      client-secret: neptune-sign-CHANGE-ME-6d1f3a9b2c8e4f70a1b2c3d4e5f60718
      server-key-path: ./keys/server-sign.pem
      skew-seconds: 60
      nonce-ttl-seconds: 120
```

#### f) `common/GlobalExceptionHandler.java`（现 51 行）

L29-32 之后加：
```java
@ExceptionHandler(ClientExitException.class)
public ResponseEntity<Map<String,Object>> handleExit(ClientExitException ex) {
    Map<String,Object> m = new LinkedHashMap<>();
    m.put("error", ex.getMessage());
    m.put("force_exit", true);
    m.put("reason", ex.getReason());
    return ResponseEntity.status(ex.getStatus()).body(m);
}
```

#### g) `service/ClientRateLimiter.java`（新增，或并入 `ClientSecurityService`）

`ConcurrentHashMap<String, Deque<Long>>` + 定期清理，`login:{ip}` / `login:{user}` 双键。超限抛 `BusinessException("请求过于频繁", 429)`。**单实例内存**，多实例部署要换 Redis —— 现在没这需求，写进注释。

---

## 7. 客户端文件级 diff

### 7.1 `license.hpp`（现 54 行）：只改注释 + 1 个函数

```diff
-bool initialize(const std::string &runtime_directory);
+// base_url：授权服务器地址，留空则用 license_keys.hpp 里的默认值（https://...）
+bool initialize(const std::string &runtime_directory);
+// 覆盖服务器地址（读 auth.ini，换服务器不用重编）
+void set_endpoint(const std::string &base_url);
```
`Outcome` / `Result` 结构不动 → `login_d3d.cpp` L1789-1802 零改动。

### 7.2 新增 `recovered\license\license_http.hpp/.cpp`（~380 行）

- `WinHttpOpen/Connect/SendRequest/ReceiveResponse/ReadData`（`winhttp.lib`）
- `post(path, json) -> {status, body}`，登录/充值/解绑/改密/心跳复用同一个函数
- HMAC-SHA256：CNG `BCRYPT_SHA256_ALGORITHM` + `BCryptCreateHash` + `BCryptHashData(secret)` 两段式（先 key 后 data）
- 超时：连接 5s / 收发 10s；失败归 `Outcome::network`，文案 `"连接授权服务器失败"`（沿用 `from_error` 的分类习惯）

### 7.3 新增 `recovered\license\license_rsa.hpp/.cpp`（~120 行）+ `license_keys.hpp`

```cpp
// license_keys.hpp（由服务端公钥生成，勿手改）
constexpr const char *kNpModulusHex = "c7a1...";   // 256 字节 hex
constexpr const char *kNpExponentHex = "010001";   // 65537
```
CNG 拼 `BCRYPT_RSAPUBLIC_BLOB`：`{ magic='RSA1', bitlen, pubexp, modulus[bitlen/8] }` → `BCryptImportKeyPair` → `BCryptVerifySignature`。验签对象 = **原始响应 body 字节**，签名走 `X-Np-Sig`（base64）。

### 7.4 新增 `recovered\license\license_machine.cpp`（~70 行）

机器码 = `SHA256(MachineGuid + 卷序列号 + CPU 标识)` 取前 32 hex 大写：
- `HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid`（重装系统会变，够用）
- `GetVolumeInformationW(L"C:\\")` 的 `dwVolumeSerialNumber`
- `__cpuid` 的 vendor string

服务端侧同步加归一化（`hwid = trim().toUpperCase()` 后比较，`machine_code` 列已是 `varchar(128)`）。

### 7.5 `license.cpp`（现 428 行）：整体替换实现，对外 API 不变

| 现有函数 | 行 | 替换后 |
|---|---|---|
| 常量块 `kServerHost/kServerPort/kSoftName/kCommKey` | L26-33 | 改为 `kBaseUrl` + `kHmacSecret`（从 `license_keys.hpp`） |
| `load_module` / `read_file` / `g_module` | L42-68 | 删除（不再加载 DLL） |
| `acp_to_utf8` / `take` / `last_error` | L72-107 | 删除（QPLib ANSI → 我们直接 UTF-8 JSON） |
| `from_error` | L127-138 | 改为按 `HTTP status + body.error` 分类：`0/超时→network`，`401/403→rejected(force_exit 视情况)`，其余 `rejected` |
| `initialize` | L191-213 | 只存 `base_url`，`GET /client/version` 探活（失败 → `false`，语义与 QPLibInit 一致） |
| `ensure_loaded` | L223-240 | 改为 `ensure_endpoint()`（探活重试，不加载 DLL） |
| `login` | L247-269 | `POST /client/login` → `session_id` 存 `g_session`，`message = "登录成功，剩余 " + remain_days + " 天"` |
| `register_account` | L271-298 | `POST /client/register`（带 `card`） |
| `recharge` | L300-312 | `POST /client/recharge` |
| `change_password` | L314-329 | `POST /client/password`（`super_password` 位） |
| `unbind` | L331-373 | `POST /client/unbind`；409 → `"账号还在线：请先关闭程序，等心跳超时后再试解绑"`（复用 L357-358 的措辞） |
| `heartbeat_loop` | L149-187 | 间隔取 `/client/version` 的 `heartbeat_interval_ms`；`force_exit=true` → `std::_Exit(0)`（保留 L177-183 的"干净退出"意图，不再需要 SEH 包 `QPLeaveLogin`） |
| `leave_login_guarded` / `local_exp_verify_guarded` | L389-411 | 删除（QPLib 专属，`stop()` 改调 `POST /client/logout`） |
| `stop` | L414-426 | `POST /client/logout`（会话踢掉），幂等 |

### 7.6 `license_qplib.hpp` + `QPModX64.dll`

**不删文件、不删引用配置**：`license.cpp` 不再 `#include`，`kModuleName` 加载路径整段移除。运行目录不再需要 `QPModX64.dll`，但保留旧文件可随时回滚（git `d0dfe6a` 一键还原）。

### 7.7 `Neptune.vcxproj`

- 加 3 个新文件的 `ClCompile`/`ClInclude` 条目
- 链接 `winhttp.lib`、`bcrypt.lib`（`AdditionalDependencies`）

---

## 8. 实施顺序（4 批，每批可独立回滚）

### 批 0（已完成）
备份 DB（✅ `_dbdump\neptune_auth-20261210-222833.sql`）、`mvn package` 跑通、8081/5174 双服务起来、10 条端到端用例全绿。
**另：改动前先把 `backend\src` 整目录复制到 `backend\_src_backup_20261210`（`neptune-auth` 不是 git 仓）。**

### 批 1：服务端补宽度（签名开关 off，客户端不动）
范围：第 5 节 DDL + 3.1~3.8 + 会话续期 + 限流 + `ClientExitException`。

验证（新建 `tools\auth_smoke.ps1`，12 条）：
1. `register` 带卡密 → `expire_at` 非空
2. `recharge` 同一张卡重复充 → 天数正确叠加
3. `recharge` 已绑其他机器的卡 → 拒绝
4. `login` → `account.remain_seconds > 0`
5. `heartbeat` 连续 20 次（间隔 1s，用 `Start-Sleep` 压测）→ `session_expire_at` 单调递增（**这条是会话硬死的回归测试**）
6. `heartbeat` 账号到期（临时把 `expire_time` 改成昨天）→ HTTP 401 + `force_exit=true`
7. `unbind` 有在线会话 → 409
8. `unbind` 成功后旧机器 `login` 不再报"已绑定其他设备"
9. `unbind` 配额耗尽 → 拒绝
10. `change_password` 用超级密码成功 / 用旧密码在 `super_password` 已设时失败
11. `version`/`bulletin` 返回 `system_setting` 值
12. 限流：同 IP 连撞 11 次错密码 → 第 11 次 429，且 `client_login_log` 有 11 条

通过标准：12/12 全绿 + 已有老接口（`/agent/login`、`/admin/auth/login`、`/client/status`）行为不变。

### 批 2：签名（服务端 on + 客户端只加验签，不改调用）
范围：第 4 节。服务端 `sign.enabled=true`；客户端先只做"响应验签"接在现有 `license_http` 上（此时客户端还没换，所以本批的验签代码先用一个独立 probe `tools\qplib_probe\AuthProbe.exe` 验证）。
验证：`openssl` 伪造签名 → 客户端 probe 打印"授权响应校验失败"；正常签名 → 通过。

### 批 3：客户端换内核（QPLib → HTTP）
范围：7.1~7.7。
验证：本机起 8081，`Neptune.exe` 走完 登录/注册+卡密/充值/改密/解绑 五条路径，UI 文案与 QPLib 时期一致；心跳 10 分钟不掉线；拔网线 → 显示"连接授权服务器失败"而不是闪退；`stop()` 后 60 秒内服务器会话 `kicked=1`。

### 批 4（可选）：管理端可见性
账号到期时间、解绑日志、公告/版本编辑页（`frontend\src\views\admin\AdminConfig.vue` 已有配置页骨架可挂）。

---

## 9. 回滚

| 对象 | 手段 |
|---|---|
| DB | `mysql < backend\_dbdump\neptune_auth-20261210-222833.sql` 或第 5 节回滚 DDL |
| 服务端 | `backend\_src_backup_20261210` 覆盖回去 → `mvn package` → 重启 jar |
| 客户端 | `git checkout -- recovered/license`（回到 `d0dfe6a`，QPLib 协议原样） |
| 配置 | `application.yml` 的 `sign.enabled` / `client-session-ttl-seconds` 一键回退 |

---

## 10. 明确不做 / 遗留风险

1. **不做客户端完整性自校验**（不查自身签名、不反调试）—— 属于另一档工作，做了也只是加成本。
2. **不做自动更新落地**（`QPGetVersion` 的 `update_address` 下载替换部分不搬），只下发 `download_url` 让人手动更。
3. **不新增卡密状态枚举**（避开 `AdminCardsAll.vue`/`Cards.vue` 状态映射连锁改），"卡充进账号"只用 `agent_card.user_id` 表达。
4. **nonce 缓存与限流是单实例内存**，多实例部署必须换 Redis。
5. **HMAC 请求密钥可被逆出**（已在 4.1 写清边界），安全性主要依赖响应 RSA 私钥不落客户端。
6. **机器码依赖 `MachineGuid`**，重装系统会变 → 用户会消耗一次解绑配额。可换成本更低的稳定标识（主板 UUID 走 WMI，但要引 `wbemuuid`，本方案用注册表版）。
7. **`system_setting` 没有管理端编辑入口前**，公告/版本用 SQL 维护。

---

## 11. 批 1 落地记录（2026-12-10 23:02，37/37 自测全绿）

范围：服务端把自写验证补完整，客户端**未动**、前端**未动**、签名**未开**。

### 11.1 实际改动清单

新增 8 个文件：

| 文件 | 行数 | 说明 |
|---|---|---|
| `common/ClientExitException.java` | 37 | `force_exit` 语义载体 |
| `common/NpOrderNo.java` | 41 | 充值单号（不动 `RedeemService` 的私有实现） |
| `domain/entity/ClientUnbindLog.java` | 45 | 解绑审计实体 |
| `mapper/ClientUnbindLogMapper.java` | 12 | 解绑审计 mapper |
| `service/ClientRateLimiter.java` | 96 | 进程内滑动窗口限流 |
| `service/ClientMetaService.java` | 140 | 版本/公告/心跳间隔（`system_setting`，60s 缓存） |
| `service/ClientRechargeService.java` | 189 | 卡密充进账号 |
| `service/ClientUnbindService.java` | 205 | 解绑设备 + 配额 + 冷却 + 审计 |

修改 6 个文件：`ClientAuthService`（重写，298→420 行）、`ClientSecurityService`（`createSession` 改秒、新增 `renew`/`hasOnlineSession`）、`ClientAuthController`（重写，129→236 行）、`ClientUser`（加 4 个字段）、`GlobalExceptionHandler`（加 `ClientExitException` handler）、`application.yml`（加 5 组配置）。

新增非代码文件：`sql/migrations/20261210_verify_rework.sql`、`tools/auth_smoke.ps1`。

### 11.2 与方案原文的偏差（都是有理由的，逐条说明）

| 方案原文 | 实际实现 | 理由 |
|---|---|---|
| 充值：`activated` 且机器码一致 → 允许继续充 | **只允许 `unused` 卡**，其余一律拒绝 | 允许同一张卡反复充 = 用一张卡刷出无限天数，这是白送 |
| 解绑：先判冷却再判配额 | **先判配额**，再判冷却 | 次数已为 0 时提示"还需等 24 小时"是误导，用户会白等一天 |
| 改密：`super_password` 与登录密码一起更新 | **`super_password` 不变**，只改登录密码 | 对齐 QPLib 的 `QPUserSetPass(user, super_pass, new_pass)`：超级密码是授权凭据，不是被改对象 |
| 限流 `login-per-ip: 10` | 调成 **30**，`login-per-user` 保持 8 | 10/5min 在同一 NAT 出口（网吧/宿舍）会误伤正常用户；按账号的 8 次才是挡爆破的主力 |
| — | 新增 `ClientAuthService.authenticate()` | "账号+卡密充值"不该顺手把用户登上线（`login` 会建会话） |
| — | `heartbeat` 对到期/被封/被踢抛 `ClientExitException` | 原来的 `BusinessException` 表达不了"客户端该退出进程" |

### 11.3 自测覆盖（37 条，全绿）

元信息 3 · 注册 3 · 登录 3 · 充值 6 · 心跳续期 2 · 到期语义 1 · 解绑 7 · 改密 6 · 限流 2 · 老接口回归 4。

其中三条是这次的核心回归项：

1. **心跳单调递增**：连打 3 次心跳，`session_expire_at` 必须递增 → 证明"30 分钟硬死"已修掉
2. **到期语义**：把 `expire_time` 改成昨天 → 心跳返回 `401 + force_exit=true + reason=expired`
3. **充值不覆盖**：`account_expire_after - account_expire_before == 7 天`（第二张 7 天卡叠加在 30 天之后）

脚本跑法（后端要在跑；限流计数在内存里，连跑两次先重启后端）：

```powershell
powershell -File tools\auth_smoke.ps1
```

脚本必须带 UTF-8 BOM：Windows PowerShell 5.1 按 GBK 解析无 BOM 的 UTF-8 文件，
中文注释会吃掉行尾引号，报一堆 "Missing closing '}'"。

### 11.4 数据库现状

`client_user` +4 列、`client_unbind_log` 新表、`system_setting` +8 条（`client.*`）。
自测留下 5 个 `smoke*` 账号（A/B/C 三套、跨两轮）、若干 `SMOKE-*` 卡、2 条解绑审计。
清理：

```sql
DELETE FROM client_session WHERE user_id IN (SELECT id FROM client_user WHERE username LIKE 'smoke%');
DELETE FROM agent_card WHERE code LIKE 'SMOKE-%';
DELETE FROM agent_redeem_order WHERE card_code LIKE 'SMOKE-%';
DELETE FROM client_unbind_log;
DELETE FROM client_card_log WHERE username LIKE 'smoke%';
DELETE FROM client_login_log WHERE username LIKE 'smoke%';
DELETE FROM agent_log WHERE message LIKE '%smoke%';
DELETE FROM client_user WHERE username LIKE 'smoke%';
```

### 11.5 还没做的

1. **批 2 签名**（请求 HMAC + 响应 RSA 验签）：`neptune.auth.sign.*` 配置项尚未加入，`sign` 开关不存在
2. **管理端页面**：解绑日志、充值记录、公告/版本编辑（数据已落库，`/api/v1/admin/*` 无对应查询接口）
3. **客户端** `license.cpp` 仍是 QPLib，与新接口尚未对接

---

## 12. 批 A 落地：代理端 / 作者端共用页面（2026-12-10 23:40）

### 12.1 为什么不用"删掉作者端再复制代理端"

动手前量过：作者端那 5 个页面本来就是代理端的复制品（差异 7~13 行，全是 api 包装），
且**一个字段都没适配** —— 作者端接口返回 `create_time/expire_time/activated_time/agent_name`，
代理端模板要 `created_at/expire_at/activated_at`，所以作者端那几个页面的"剩余天数/激活时间/创建时间"
列**一直是空的**。再复制一遍只会把这个问题复制第三次。

作者端还是**超集**：7 个代理端没有的页面（终端用户、代理列表、代理等级、定价、结算、配置、API 文档）
+ 4 个真分叉文件（`AdminLedger` 2131 行 vs `Ledger` 1177 行、`AdminDashboard`、`AdminCardLogs`、`AdminLayout`）。

### 12.2 实际改动

| 文件 | 动作 |
|---|---|
| `api/scope.ts` | **新增**（~310 行）：`useScope()` 返回 `{ scope, isAdmin, api, link }`；`createScopeClient` 按作用域选前缀 + 令牌；4 个 `normalize*` 拉平字段 |
| `views/Cards.vue` | 改成共享组件：scope 客户端、字段归一化、作者端多一列「所属代理/UID」 |
| `views/CardTypes.vue` | 同上，作者端多一列「创建者」 |
| `views/RedeemOrders.vue` | 同上，作者端多一列「所属代理」，`success` 布尔归一到 `result` |
| `views/Batches.vue` | 同上；作者端走 `/batches`（批次表）而非 `/generate-batches`（聚合视图），无状态分布数据时隐藏该列 |
| `views/Generate.vue` | 同上；作者端把「代代理生成」下拉折进同一组件（`v-if="isAdmin"`），生成请求带 `agent_id` |
| `router/index.ts` | 5 条作者端路由指向共享组件，`meta.scope='admin'`；代理端路由补 `scope: 'agent'` |
| `views/admin/Admin*.vue` ×5 | **删除**（7043 行） |

净结果：前端 `src` 33962 行 → 27319 行（**净减 6643 行**），只多了 `api/scope.ts` 一个文件。

### 12.3 验证

1. `npx vite build` 通过（`npm run build` 会先跑 `vue-tsc -b`，但**本工程没有 tsconfig.json**，那条命令一直是坏的，见下）
2. 5 个共享组件 + `scope.ts` 经 vite dev 管道逐个编译，全部 200，无 SFC 编译错误
3. 5 个文件里 `/api/v1/agent` 硬编码残留 **0 处**（原来 14 处）
4. 用运行中的作者端接口实测归一化：`/admin/cards` 的行经 `normalizeCard` 后
   `remain_days=30 / activated_at / created_at / agent_name / user_id` 全部有值 —— 之前这几列是空白的

### 12.4 遗留

1. **没有 `frontend/tsconfig.json`**：`npm run build` 的 `vue-tsc -b` 一直会失败，平时只能 `npx vite build`。
   补 tsconfig 会一次性暴露全工程历史类型问题，属于单独一批活。
2. 代理端**独占**页面（`Dashboard/Ledger/Logs/Recharge/Login`）里还有 ~7 处 `/api/v1/agent` 硬编码。
   原因是 `api/index.ts` 的 `BASE=''`，路径必须写全；这些页面没有作者端对应组件，不影响共享，未动。
3. 作者端 `/admin/batches` 不返回状态分布，批次页对作者端隐藏了「状态分布」列，也没有 `summary` 汇总。
   要让作者端也有，得给 `/admin/batches` 加聚合字段（后端活，未做）

---

## 13. 侧边栏统一：抽 `SideNav` 组件（2026-12-10 23:50）

### 13.1 差异来源

同一套设计令牌（`admin-ui.css` 里的 `--a-*` 全部是 `tokens.css` 的别名，值完全一样），
但两边侧栏是各写一遍的，漂在四处：

| 差异点 | 代理端 | 作者端 |
|---|---|---|
| 选中态 | 白底药丸 + 左边缘竖线 | 只有左侧竖条 |
| 分组之间 | `padding-bottom/margin-bottom: 12px` + `border-bottom: var(--border)` | 靠 `.nav-group + .nav-group` 的间距 |
| 侧栏底色 | `--bg-layout`（浅灰） | `--a-surface` = `--bg-container`（**纯白**） |
| 内边距 / 折叠宽度 | `16px 14px 14px` / 72px | `12px 8px 8px` / 52px |
| 图标来源 | `ICON_PATHS` + 内联 `NavIcon` | `ICONS` 表 + 模板里手写 svg |
| 底部卡片 | `margin-top: auto` + 标准描边 | `margin-top: 10px` + 弱描边 |

### 13.2 改动

| 文件 | 动作 |
|---|---|
| `components/nav-icons.ts` | **新增**：两边图标表取并集，30 个键 |
| `components/SideNav.vue` | **新增**（287 行）：品牌区 + 分组 + 条目 + `#footer` 插槽；统一选中态（白色圆角药丸）、分组分隔线、计数徽标、折叠箭头、折叠态居中 |
| `layouts/AppLayout.vue` | 侧栏内容换成 `<SideNav badge="代理门户" :groups="groups" :collapsed="collapsed">`；删掉 `ICON_PATHS`、内联 `NavIcon`、`collapsedGroups`、`toggleGroup`；侧栏内边距 → `12px 8px 8px`，折叠宽度 72 → 64px |
| `layouts/AdminLayout.vue` | 同上（`visibleGroups`）；删掉 `ICONS`、`collapsedGroups`、`toggleGroup`；侧栏底色 `--a-surface` → `--bg-layout`，折叠宽度 52 → 64px（主区 margin 同步 64），底部卡片改成吸底 + 标准描边 |

分工原则：**外壳留在各自 Layout**（代理端是 flex 布局里的普通 aside，作者端是 `position: fixed`，定位契约不同），
`SideNav` 只管内容与视觉。底部卡片仍由各 Layout 提供（保留各自的外观面板 / 用户菜单逻辑）。

### 13.3 验证

1. `SideNav.vue` / `nav-icons.ts` / 两个 Layout / 5 个共享页面 经 vite dev 管道编译全部 200
2. 30 个图标键覆盖两边菜单全部引用（脚本比对了 9 + 15 个引用名，无缺失、无回退到默认图标）
3. `npx vite build` 通过
4. 行数：`AppLayout` 1310 → 1201、`AdminLayout` 1081 → 1000，新增 287 + 91 = 378
   —— 总量略增，但侧栏逻辑从两份变一份

### 13.4 踩到的坑（记录下来防止重犯）

按行区间删"没用了的函数"时，用「第一个 `}`」当结束标记会切在函数内部第一个块结尾，
留下孤立的 `}` —— 这次把 `AppLayout` 主题/菜单逻辑误删了 127 行，靠 `_src_backup_20261210` 还原重做。
**正确做法：先数出精确行数（`toggleGroup` 是 8 行不是 7 行）或做括号配对，删完必须跑一次 SFC 编译检查。**

### 13.5 遗留

1. 两个 Layout 里原来的 `.nav-item / .nav-group / .brand` 等侧栏 CSS 已无对应元素（scoped，不冲突），
   属于死样式，未清理，约占 150 行/文件。
2. 底部用户卡片（头像/昵称/余额/角色）仍是各写一份，样式已对齐但代码未合并 —— 要合并得把
   "余额 vs 角色"这种差异参数化，收益低于风险，暂不做。

---

## 14. 侧栏底部卡片对齐（2026-12-10 23:45）

### 14.1 差异的真实原因

不是字号写错，而是**结构不同**：

| | 代理端 | 作者端（改前） |
|---|---|---|
| 主题（显示器）按钮 | `.sidebar-footer` 内、卡片**外**的兄弟节点 | 塞在卡片**内部** |
| 卡片宽度 | `max-width: calc(100% - 30px)`（给主题按钮留 30px） | `max-width: 100%`（按钮在卡内，不占外边距） |
| 结果 | 卡片按内容收窄，chevron 贴住文字，主题图标靠右边缘 | 卡片撑满，chevron 被主题按钮挤到中间 |

叠加的次要差异：`gap 9px vs 8px`、圆角 `9px vs var(--radius-small)`、hover `--a-bg-subtle vs --fill-hover`、
`foot-icon 24px vs 26px`、账号名 `13.5px/500 vs 13px/600`、副标题 `12.5px vs 11px`、面板下距 `12px vs 10px`。

### 14.2 改动（`layouts/AdminLayout.vue`）

**结构**：把主题锚点整块移到卡片外、成为 `.sidebar-footer` 的第二子节点；类名 `theme-anchor` → `menu-anchor`（与代理端同名同规则）；
chevron 的 `class` 补上 `foot-icon`（尺寸交给统一样式）；卡片补 `@keydown.space.prevent`（键位可访问性与代理端一致）。

**样式**：卡片 `gap 8px` / `max-width: calc(100% - 30px)` / `border-radius: var(--radius-small)` / hover `--fill-hover`；
`foot-icon 26px`；账号名 `13px/600`；副标题 `11px`、去掉 `line-height: 1.4`；面板下距 `10px`、去掉多余描边改用 `var(--shadow-pop-lg)`；
用户菜单宽 `190px`；补 `:focus-visible` 描边。

### 14.3 验证

- 结构对照：两边现在都是 `sidebar-footer > 卡片（avatar/meta/chevron/menu-anchor） + 主题锚点`
- CSS 逐项对照：卡片 12 条属性与代理端一致；账号名/副标题字号一致
- `AdminLayout.vue` 走 vite dev 编译 200，`npx vite build` 通过

### 14.4 又一个坑：PowerShell 5.1 读文件必须显式 `-Encoding UTF8`

排查时用 `Get-Content` 看文件，中文全变成 `鈥?`/`鏄`/`涓`，一度以为文件被二次编码污染。
实际是 **PS 5.1 的 `Get-Content` 默认按 ANSI(GBK) 解码无 BOM 的 UTF-8 文件** —— 只是显示乱码，文件本身完好
（按 UTF-8 读出来 0 处乱码特征词）。之后所有脚本化改写统一走
`[System.IO.File]::ReadAllText($p,[Text.Encoding]::UTF8)` + `WriteAllText(..., UTF8Encoding($false))`，避免 BOM 与编码漂移。

---

## 15. 按钮与分页控件统一（2026-12-11 00:05）

### 15.1 按钮

三套定义并存：代理端全局 `.btn/.btn-primary/.btn-sm`（28px/0 10/12.5px）、作者端每页各写一份 `.btn-dark`（32px/0 12/13px/带边框）、
`.plus-circle` 在 **6 个文件**各写一遍且 15px / 16px 两种。

处理：
- `components.css` 新增唯一 `.plus-circle`（15px 圆 + 1.5px 描边）与 `.btn-dark`（对齐 `.btn.btn-primary.btn-sm` 度量）
- 删除 6 份 `.plus-circle`、5 份 `.btn-dark` 的 scoped 副本
- 「新增代理」「新增档位」裸 `+` → `btn btn-primary btn-sm` + 圆形加号；「生成卡密」「调整单价」`btn-dark` → 同名主按钮；首页空态补圆形加号

结果：`btn btn-primary btn-sm` 13 处、`btn-dark` 11 处（模态框确认），两类现在**同一套度量**。

### 15.2 分页

代理端（图2）规格：箭头/页码 **30px、无边框、透明底**，当前页 `--surface-sunken` 浅灰 chip + 深字，
每页条数 `34px / 0 12 / 13px / 1px --border` + 文案 `N / page`。

作者端有 **3 套**实现、值各不相同：`.tf-*`（AdminCardLogs/AdminUsers，30/28px、有边框、当前页 `--a-primary` **黑底反白**）、
`.pager-*`（AdminAgents）、`.pg-*`（AdminLedger/AdminRechargeCodes，`--lb-*` 私有色板）。

逐页对齐 5 个作者端页面（`.tf-num` / `.tf-btn` / `.tf-page-size` / `.pager-btn` / `.pager-current` / `.pg-btn` / `.pg-current` / `.pg-size` / `.page-size-btn`）：

| 页面 | 当前页 chip | 箭头 | 条数选择 |
|---|---|---|---|
| AdminCardLogs | 浅灰 ✔ | 无边框 ✔ | 34px/13px ✔（文案改 `N / page`） |
| AdminUsers | 浅灰 ✔ | 无边框 ✔ | 无该控件 |
| AdminAgents | 浅灰 ✔ | 无边框 ✔ | 34px/13px ✔ |
| AdminLedger | 浅灰 ✔ | 无边框 ✔ | 34px/13px ✔ |
| AdminRechargeCodes | 浅灰 ✔ | 无边框 ✔ | 34px/13px ✔ |

### 15.3 坑：这些 .vue 是 **LF 换行**

`AdminCardLogs.vue` / `AdminUsers.vue` 是 LF（576 个 `\n`、0 个 `\r\n`），我按 CRLF 拼的匹配串全部失配（匹配 0 次）。
脚本改文件前先探一次换行风格，或者直接用**行号定位 + `WriteAllLines`**。
另有一次按索引批量删除把 `min-width` 写重复了，靠「重新定位 selector 再整块重建」修回来 —— 改 CSS 块时优先整块重建，不要逐行改索引。


。


