# P0-1 逐文件 Diff（待审核，尚未落代码）

> 目标：服务端把"请求签名 + 一次性 challenge + seq 单调 + 设备指纹 + 错误码 + 405 修复"做完，
> 客户端一行不改；先 `sign.enabled=false` 跑通，再开开关。
> 前置：[P0 落地方案](P0_传输与授权加固_落地方案.md)。本文件只覆盖 **P0-1**（后端 6 新增 + 5 修改 + 1 DDL + 测试）。

---

## 0. 契约先行（先定接口，实现才有意义）

### 0.1 请求头

| 头 | 必填 | 值 |
|---|---|---|
| `X-Np-Ts` | 签名开启时 | Unix 秒 |
| `X-Np-Seq` | 签名开启时 | 会话内单调递增整数（首次可为 0） |
| `X-Np-Nonce` | 仅 §0.3 列的 4 个端点 | challenge 返回的 `nonce_id` |
| `X-Np-Sig` | 签名开启时 | `hex(HMAC_SHA256(k_req, canonical))` 小写 |

### 0.2 canonical（唯一权威定义）

```
canonical = METHOD + "\n" + PATH + "\n" + TS + "\n" + SEQ + "\n" + CHALLENGE + "\n" + sha256hex(rawBody)
```
- `PATH`：不含查询串（`/api/v1/client/login`）
- `CHALLENGE`：无 nonce 的端点填空串
- `rawBody`：POST 的原始字节；GET 为空串的 SHA-256
- 比较用 `MessageDigest.isEqual`（常量时间）

### 0.3 需要 challenge 的端点（其余只需 Ts/Seq/Sig）

```
POST /api/v1/client/login
POST /api/v1/client/recharge
POST /api/v1/client/unbind
POST /api/v1/client/password
```

### 0.4 challenge 端点

```
GET /api/v1/client/challenge?hwid=ABC123&seq=17
→ 200 { "challenge":"<64hex>", "nonce_id":"<32hex>", "exp":1796913060, "key_id":"v1" }
```
- `exp` = 服务端 `now + 60s`
- `nonce_id` 一次性：校验通过即从内存删除；过期由定时清理
- 同一 `hwid` 60 秒内最多申请 6 次（复用现有 `ClientRateLimiter` 加一个 scope）

### 0.5 响应签名头

```
X-Np-Ts:   <unix 秒>
X-Np-Sign: base64(RSA_SHA256(priv, TS + "\n" + ECHO_NONCE + "\n" + sha256hex(responseBody)))
```
`ECHO_NONCE` = 该请求的 `X-Np-Nonce`（没有则空串）。客户端校验：签名 + ts 窗口 + echo nonce 等于自己发出的值。

### 0.6 错误码（`code` 字段，新增）

| code | HTTP | 触发 | 客户端动作 |
|---|---|---|---|
| `sig_missing` | 401 | 缺 Ts/Seq/Sig | 提示版本过旧需更新 |
| `sig_bad` | 401 | HMAC 不匹配 | 拒绝（疑似改包） |
| `ts_skew` | 401 | \|now-ts\| > 60s | 提示校准时间 |
| `seq_regress` | 401 | seq ≤ 该会话上次值 | 重新登录 |
| `nonce_required` | 401 | 该端点缺 nonce | 先取 challenge |
| `nonce_unknown` | 401 | nonce 不存在/已过期 | 重新取 challenge，重试一次 |
| `nonce_used` | 401 | nonce 已被消费 | 同上 |
| `device_mismatch` | 403 | 指纹与账号绑定不符 | 走解绑流程 |
| `cert_unpinned` | 426 | soft fallback 下打敏感端点 | 提示更新客户端 |

### 0.7 设备字段（**新增契约，需你确认**）

客户端请求体新增一个可选对象，兼容老客户端（不带就是空）：

```json
{
  "username": "abc", "password": "...", "hwid": "A1B2…64hex",
  "device_components": {
    "machine_guid": "…", "volume_serial": "1A2B3C4D",
    "smbios_uuid": "…", "baseboard_serial": "…", "cpu_sig": "06-9A-03:GeniuneIntel"
  }
}
```

- `hwid` 从此**就是 64 位十六进制指纹**（不再接受随便传字符串；服务端 `normalizeHwid` 保留兼容旧值）
- `device_components` 只用于**模糊匹配**与审计，缺省时退化为"只按 `hwid` 精确匹配"
- 服务端不自己算指纹：SMBIOS/UUID 的采集实现放在客户端（CNG/注册表 API 在 C++ 侧最自然），服务端只做归一化与比对

### 0.8 开关矩阵（任何一层可单独关）

| 开关 | 关掉后的行为 |
|---|---|
| `neptune.auth.sign.enabled=false` | 全部签名校验跳过（**P0-1 首跑用这个**） |
| `neptune.auth.sign.response-enabled=false` | 只验请求，不加响应签名头 |
| `neptune.auth.device.enforce=false` | 只记录指纹，不做 mismatch 拦截 |
| `neptune.auth.challenge.enabled=false` | 4 个端点降级为只要 Ts/Seq/Sig |

---

## 1. 新增文件（6 个）

### 1.1 `common/ApiCodes.java`（约 40 行）

```java
package com.neptune.auth.common;

/** 客户端错误码：与前端文档 §0.6 一一对应，客户端据此分支而不是猜文案。 */
public final class ApiCodes {
    public static final String SIG_MISSING   = "sig_missing";
    public static final String SIG_BAD       = "sig_bad";
    public static final String TS_SKEW       = "ts_skew";
    public static final String SEQ_REGRESS   = "seq_regress";
    public static final String NONCE_REQUIRED= "nonce_required";
    public static final String NONCE_UNKNOWN = "nonce_unknown";
    public static final String NONCE_USED    = "nonce_used";
    public static final String DEVICE_MISMATCH = "device_mismatch";
    public static final String CERT_UNPINNED = "cert_unpinned";

    private ApiCodes() {}
}
```

### 1.2 `common/ApiCodeException.java`（约 30 行）

```java
package com.neptune.auth.common;

/** 带 code 的业务异常。BusinessException 保持不动，避免影响现有 20+ 处调用。 */
public class ApiCodeException extends BusinessException {
    private final String code;
    public ApiCodeException(String code, String message, int status) { super(message, status); this.code = code; }
    public String getCode() { return code; }
}
```

### 1.3 `config/CachedBodyRequestWrapper.java`（约 55 行）

```java
package com.neptune.auth.config;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.*;

/** 让过滤器读完 body 之后，Controller 还能再读一次。 */
public class CachedBodyRequestWrapper extends HttpServletRequestWrapper {
    private final byte[] body;
    public CachedBodyRequestWrapper(HttpServletRequest request) throws IOException {
        super(request);
        this.body = request.getInputStream().readAllBytes();
    }
    public byte[] getBody() { return body; }
    @Override public ServletInputStream getInputStream() {
        ByteArrayInputStream in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            public int read() { return in.read(); }
            public boolean isFinished() { return in.available() == 0; }
            public boolean isReady() { return true; }
            public void setReadListener(ReadListener l) { }
        };
    }
    @Override public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream()));
    }
}
```

### 1.4 `service/ApiSignService.java`（约 170 行）

```java
package com.neptune.auth.service;

import com.neptune.auth.common.ApiCodes;
import com.neptune.auth.common.ApiCodeException;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger; import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.*; import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant; import java.util.*;

@Service
public class ApiSignService {

    private static final Logger log = LoggerFactory.getLogger(ApiSignService.class);
    private static final Set<String> NONCE_PATHS = Set.of(
            "/api/v1/client/login", "/api/v1/client/recharge",
            "/api/v1/client/unbind", "/api/v1/client/password");

    private final boolean enabled, responseEnabled, challengeEnabled;
    private final long skewSeconds;
    private final byte[] hmacKey;
    private final Path keyPath;
    private PrivateKey privateKey;

    public ApiSignService(@Value("${neptune.auth.sign.enabled:false}") boolean enabled,
                          @Value("${neptune.auth.sign.response-enabled:false}") boolean responseEnabled,
                          @Value("${neptune.auth.sign.challenge-enabled:true}") boolean challengeEnabled,
                          @Value("${neptune.auth.sign.client-secret}") String secret,
                          @Value("${neptune.auth.sign.skew-seconds:60}") long skewSeconds,
                          @Value("${neptune.auth.sign.server-key-path:./keys/server-sign.pem}") String keyPath) { ... }

    @PostConstruct void init() throws Exception {
        if (!responseEnabled) return;
        // 文件不存在 → 生成 2048 位 RSA 并写盘，日志打印 modulus/exponent 十六进制（给客户端生成 license_keys.hpp）
    }

    public boolean needsNonce(String path) { return challengeEnabled && NONCE_PATHS.contains(path); }

    /** 请求验签；返回 null 表示签名为空（未开启时直接放行） */
    public void verify(String method, String path, String ts, String seq, String nonce,
                       byte[] body) { ... throw ApiCodeException(SIG_BAD/SIG_MISSING/TS_SKEW ...) }

    public String canonical(...) { ... }              // §0.2 唯一实现，测试里复用
    public String sha256Hex(byte[] b) { ... }
    public String hmacHex(String canonical) { ... }    // 常量时间比较由调用方做

    /** 响应签名：ts \n echoNonce \n sha256(body) */
    public String signResponse(long ts, String echoNonce, byte[] body) { ... }
    public String publicKeyHex() { ... }
}
```

### 1.5 `service/ClientChallengeService.java`（约 110 行）

```java
@Service
public class ClientChallengeService {

    private record Entry(String challenge, String hwid, long expMillis) {}

    private final Map<String, Entry> store = new ConcurrentHashMap<>();
    private final SecureRandom rnd = new SecureRandom();
    private final long ttlSeconds;
    private final ClientRateLimiter limiter;

    /** 发放：同一 hwid 60s 内最多 6 次 */
    public Map<String, Object> issue(String hwid, String ip) { ... }

    /** 消费：不存在→nonce_unknown；已用→nonce_used；hwid 不符→device_mismatch；命中即删 */
    public void consume(String nonceId, String hwid) { ... }

    @Scheduled(fixedDelay = 30_000) public void sweep() { ... }
}
```
> 用 `@Scheduled` 需要 `@EnableScheduling`。现有启动类没有 → 在 `NeptuneAuthApplication` 加一行注解（这是第 3 个修改点，见 §2.6）。

### 1.6 `service/ClientDeviceService.java`（约 190 行）

```java
@Service
public class ClientDeviceService {

    /** 5 项命中 ≥ threshold 视为同机 */
    public MatchResult match(Long userId, String fingerprint, Map<String,String> components) { ... }

    public void touch(Long userId, String fingerprint, Map<String,String> components, String ip) { ... }
    public void revokeAll(Long userId) { ... }                  // 供 unbind 调用
    public Map<String, Object> reportPin(Long userId, String pinSetHash, String spki, String result, String ip) { ... }
}

/** 结果：same / fuzzy(启用软放行) / new / revoked */
public record MatchResult(String verdict, int hits) {}
```
逻辑：
```
1 查 client_device(user_id, fingerprint) → 命中：same
2 查该 user 下 status='active' 的记录，逐个比 components 命中的项数
3 最大命中数 ≥ threshold → fuzzy（更新 fingerprint 为新值，保留 components）
4 否则 → new
5 若该 user 已有 waiting_rebind / revoked 记录且 enforce=true → revoked
```

---

## 2. 修改文件（6 个）

### 2.1 `application.yml`（现 76 行）

**改动 A：`server:` 块（L1-2）**
```diff
 server:
   port: 8081
+  # 只监听回环：公网入口只有反代（TLS 才有意义）。局域网直连 8081 会失效
+  address: 127.0.0.1
```

**改动 B：`neptune.auth` 块末尾追加（现 L69 `rate-limit` 之后、L71 `logging:` 之前）**
```yaml
    # ── P0-1：签名与挑战 ──────────────────────────────
    sign:
      enabled: false            # 首跑保持 false，P0-1 验收后再开
      response-enabled: false
      challenge-enabled: true
      client-secret: "neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c"
      server-key-path: ./keys/server-sign.pem
      skew-seconds: 60
      nonce-ttl-seconds: 60
    device:
      match-threshold: 3        # 5 项命中几项算同机
      enforce: false            # 首跑只记录不拦截
    trust:
      min-score: 60
      degrade-steps: [90, 180]
```

### 2.2 `common/GlobalExceptionHandler.java`（现 62 行）

**改 A：`body()` 增加 code 重载（L23 附近）**
```diff
 private static Map<String, Object> body(String message) {
     Map<String, Object> m = new LinkedHashMap<>();
     m.put("error", message);
     return m;
 }
+
+private static Map<String, Object> body(String message, String code) {
+    Map<String, Object> m = body(message);
+    if (code != null && !code.isBlank()) m.put("code", code);
+    return m;
+}
```

**改 B：`BusinessException` handler（L29-33）带上 code**
```diff
 @ExceptionHandler(BusinessException.class)
 public ResponseEntity<Map<String, Object>> handleBusiness(BusinessException ex) {
-    return ResponseEntity.status(ex.getStatus()).body(body(ex.getMessage()));
+    String code = ex instanceof ApiCodeException ac ? ac.getCode() : null;
+    return ResponseEntity.status(ex.getStatus()).body(body(ex.getMessage(), code));
 }
```

**改 C：新增 405 handler（修掉 `POST /client/version` 变 500 的老问题）**
```java
@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
public ResponseEntity<Map<String, Object>> handleMethod(HttpRequestMethodNotSupportedException ex) {
    return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
            .body(body("该接口不支持 " + ex.getMethod() + " 方法"));
}
```
> 需要 import `org.springframework.web.HttpRequestMethodNotSupportedException`。

### 2.3 `controller/ClientAuthController.java`（现 212 行）

**改 A：构造器注入 3 个新依赖（L40-58 附近）**
```diff
     private final ClientMetaService metaService;
+    private final ClientChallengeService challengeService;
+    private final ClientDeviceService deviceService;
```

**改 B：新增 `/challenge`（放在 `@GetMapping("/status")` 之前，L194 附近）**
```java
@GetMapping("/challenge")
public Map<String, Object> challenge(@RequestParam(required = false) String hwid,
                                     HttpServletRequest request) {
    return challengeService.issue(hwid == null ? "" : hwid.trim(), clientIp(request));
}
```

**改 C：4 个写端点补 `nonce` 形参**
```diff
 @PostMapping("/login")
 public Map<String, Object> login(@RequestBody Map<String, Object> body,
                                  HttpServletRequest request) {
+    String nonce = request.getHeader("X-Np-Nonce");
     return authService.login(..., nonce);
```
（`recharge` / `unbind` / `password` 同形，各自把 nonce 透传给 service）

### 2.4 `service/ClientAuthService.java`（现 490 行）

| 锚点 | 改动 |
|---|---|
| L125 `login(...)` | 形参加 `String nonce`；开头 `deviceService.verifyOrThrow(...)`；响应加 `trust_require/trust_state/features` |
| L218 `authenticate(...)` | 形参加 `String nonce`；同样过指纹 |
| L262 `heartbeat(...)` | 响应加 trust 字段；指纹变化改为抛 `ApiCodeException(DEVICE_MISMATCH)` |
| L381 `changePassword(...)` | 形参加 `String nonce` |
| L415 `effectiveExpire` | 不动 |
| L453 `normalizeHwid` | 保留（设备服务内部复用） |
| 新增 `trustState(...)` | 私有：算 score、返回 `features` 映射 |

login 的 diff 骨架：
```diff
 public Map<String, Object> login(String username, String password, String hwid,
-                                 String ip, String userAgent) {
+                                 String ip, String userAgent, String nonce,
+                                 Map<String, String> components) {
+    String fingerprint = normalizeHwid(hwid);              // 已经是 64hex 指纹
+    if (fingerprint.isEmpty()) throw new ApiCodeException(DEVICE_MISMATCH, "缺少设备指纹", 403);
+    ClientDeviceService.MatchResult match = deviceService.match(u.getId(), fingerprint, components);
+    // same → 放行；fuzzy → 更新指纹并放行；new → 首次绑定放行；revoked → 拒绝
     ...
     out.put("trust_require", Map.of("min_score", trustMinScore, "items", List.of("resp_sig","pin","code_hash")));
     out.put("trust_state", Map.of("score", 40, "missing", List.of()));
     out.put("features", featuresFor(40));
```

控制器侧负责把 `device_components` 从 body 里取成 `Map<String,String>`（值统一 `String.valueOf`，null → `""`）。

### 2.5 `sql/migrations/20261211_tls_sign_device.sql`（新增）

```sql
-- P0-1：会话序号 + 设备指纹表 + pin 上报表
SET @sql := IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'client_session'
                  AND COLUMN_NAME = 'last_seq') = 0,
  'ALTER TABLE client_session ADD COLUMN last_seq int NOT NULL DEFAULT 0 COMMENT ''客户端请求序号（防重放）''',
  'DO 0');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
-- 幂等守卫模板与 20261210 迁移一致
-- ...（client_device / client_pin_report 两表 DDL 见 P0 方案 §5.3）
```

### 2.6 `NeptuneAuthApplication.java`（现 20 行）

```diff
-@SpringBootApplication
+@SpringBootApplication
+@EnableScheduling   // P0-1：challenge / nonce 定期清理
 public class NeptuneAuthApplication {
```

### 2.7 `config/ClientSignFilter.java`（新增，约 160 行）

```java
@Component
public class ClientSignFilter extends OncePerRequestFilter {
    protected void doFilterInternal(req, resp, chain) {
        if (!signEnabled || !req.getRequestURI().startsWith("/api/v1/client/")) { chain.doFilter(req, resp); return; }
        var cached = new CachedBodyRequestWrapper(req);
        signService.verify(req.getMethod(), req.getRequestURI(),
                           req.getHeader("X-Np-Ts"), req.getHeader("X-Np-Seq"),
                           req.getHeader("X-Np-Nonce"), cached.getBody());
        var respWrap = new ContentCachingResponseWrapper(resp);
        chain.doFilter(cached, respWrap);
        if (responseEnabled) respWrap.setHeader("X-Np-Sign", signService.signResponse(now, echoNonce, respWrap.getContentAsByteArray()));
        respWrap.copyBodyToResponse();
    }
}
```

---

## 3. 一次 login 的完整时序（校验点逐条标号）

```
客户端                                 服务端
  │ GET /client/challenge?hwid&seq=17     │
  │──────────────────────────────────────►│ ① rate limit（6/60s）
  │◄──────────────────────────────────────│ ② 生成 challenge + nonce_id（TTL 60s）
  │ POST /client/login                    │
  │  X-Np-Ts/Seq/Nonce/Sig                │
  │──────────────────────────────────────►│ ③ ts 窗口 ±60s
  │                                       │ ④ HMAC 常量时间比较
  │                                       │ ⑤ nonce 消费（一次性）
  │                                       │ ⑥ 指纹匹配（same/fuzzy/new/revoked）
  │                                       │ ⑦ 账号/卡有效期（现有逻辑）
  │◄──────────────────────────────────────│ ⑧ 响应体 + X-Np-Sign
  │ ⑨ 验签 + ts + echo nonce              │
```
⑤ 必须在 ④ 之后：签名不对时**不消费** nonce，避免攻击者用一个错签名把正常用户的 challenge 耗掉（DoS 小细节）。

---

## 4. 测试清单（`tools/auth_smoke.ps1` 扩 16 条）

| # | 用例 | 断言 |
|---|---|---|
| 1 | 不带头 login（sign 开） | 401 + `sig_missing` |
| 2 | 正确签名 login | 200 |
| 3 | 改 body 不改签名 | 401 + `sig_bad` |
| 4 | 重放同一请求（同 nonce） | 401 + `nonce_used` |
| 5 | nonce 过期 61s 后 | 401 + `nonce_unknown` |
| 6 | seq 回退 | 401 + `seq_regress` |
| 7 | ts 偏差 300s | 401 + `ts_skew` |
| 8 | 无 nonce 打 login | 401 + `nonce_required` |
| 9 | 指纹改 2 项（3 命中） | 200 + `device= fuzzy` |
| 10 | 指纹改 4 项（1 命中） | 403 + `device_mismatch`（enforce 开） |
| 11 | 解绑后旧指纹 | 403 |
| 12 | 心跳低于阈值 | 200 且 `features.aimbot=false` |
| 13 | 低分持续 180s | `force_exit=true` |
| 14 | `POST /client/version` | **405**（原 500） |
| 15 | 8081 直连（`server.address` 生效） | 连接被拒 |
| 16 | `sign.enabled=false` 全套老用例 | 37 条仍全绿（回归） |

> 测试脚本需要补一个 HMAC-SHA256 实现（PowerShell 5.1 里用 `[System.Security.Cryptography.HMACSHA256]`，可用）。

---

## 5. 验收标准

1. `sign.enabled=false`：现有 37 条全绿（不能回归）
2. `sign.enabled=true` + `challenge-enabled=true`：16 条新用例全绿
3. `device.enforce=false` 期间：客户端换机只记录不拦（`client_device` 有数据）
4. 日志里能看到 `cert_unpinned` / `device_mismatch` / `nonce_used` 的审计行
5. 全部开关单独关闭都能回到上一版本行为（幂等可回退）

## 6. 施工顺序（保证每步可编译）

```
① ApiCodes + ApiCodeException + GlobalExceptionHandler（纯新增，零依赖）
② application.yml + @EnableScheduling
③ CachedBodyRequestWrapper + ApiSignService（先只做 canonical/sha256/hmac，不接过滤器）
④ ClientSignFilter + application.yml 里 sign.enabled=false 注册
⑤ ClientChallengeService + /challenge 端点
⑥ ClientDeviceService + 登录链路接入（enforce=false）
⑦ DDL 迁移 + 重启验证
⑧ 扩 auth_smoke.ps1 → 跑 37+16
⑨ 开 sign.enabled=true，再跑一遍
```

## 7. 风险与对策

| 风险 | 对策 |
|---|---|
| 签名 canonical 两边实现不一致 → 全量 401 | canonical 的拼接只允许在 `ApiSignService.canonical()` 一处；测试脚本用同一串硬编码样例对拍 |
| nonce 存内存，重启后客户端拿旧 nonce 来打 | 重启后 `nonce_unknown` → 客户端逻辑是"重试一次取新 challenge"，不会死循环 |
| `server.address=127.0.0.1` 挡住你现在的调试习惯 | 验收第 15 条就是验证这个；要临时放开就注释掉那行 |
| 指纹算法客户端/服务端不一致 → 全员 device_mismatch | `device.enforce=false` 先观察一周 `client_device`，确认同一台机器指纹稳定再开 |

---

## 8. 落地记录（2026-12-11 00:11，服务端部分）

已实现并验证，客户端一行未动。

### 8.1 与本文档的偏差（都是实现时发现必须改的）

| 原设计 | 实际 | 原因 |
|---|---|---|
| seq 存 `client_session.last_seq` | 改存 `X-Np-Hwid` 头 + 服务端内存 Map | 过滤器在 DispatcherServlet 之前，拿不到 body 里的 `session_id`；解析 JSON 只为取会话太重 |
| `device.enforce=false` = 只记录不拦 | 改为：`false` = 严格（指纹不同即拒，等同改造前）；`true` = 允许 5 项模糊放行 | 客户端还没上传 5 项组件，若 false 就放行等于直接关掉绑定 |
| 过滤器里直接 `throw` | 改成 `catch BusinessException` + 自己写 JSON | **过滤器的异常不会被 `@RestControllerAdvice` 捕获**，实测返回 Spring 默认 500 |
| trust 字段常驻 | 由 `neptune.auth.trust.enabled` 门控（默认 false） | 否则未来客户端读到 `score=0` 会直接关功能 |
| `/challenge` 免签名 | 也要签名（但不需要 nonce） | 它同样在 `/api/v1/client/**` 下，统一走过滤器更简单 |

### 8.2 实装清单

新增 9 个文件：`ApiCodes`、`ApiCodeException`、`CachedBodyRequestWrapper`、`ClientSignFilter`、`ApiSignService`、`ClientChallengeService`、`ClientDeviceService`、`ClientDevice`(entity)、`ClientDeviceMapper`。

修改 6 个：`application.yml`、`GlobalExceptionHandler`（code + 405）、`ClientAuthController`（`/challenge` + `device_components`）、`ClientAuthService`（login 接指纹 + trust 门控 + heartbeat 错误码）、`ClientUnbindService`（`revokeAll`）、`sql/migrations/20261211_*.sql`。

### 8.3 验证结果

| 套件 | 结果 |
|---|---|
| `tools/auth_smoke.ps1`（默认配置，签名关） | **37 / 37** —— 无回归 |
| `tools/auth_sign_smoke.ps1`（8082，签名开） | **11 / 11** —— `sig_missing / sig_bad / ts_skew / nonce_required / nonce_used / seq_regress / 签A发B` 全部按预期 |

其它已实测：
- `GET /challenge` 正常发放（`challenge` 64hex + `nonce_id` 32hex + `exp`）
- `POST /client/version` → **405** + `code=method_not_allowed`（原来是 500）
- `client_device` 已入库 11 条；解绑后旧指纹 `revoked`，新机 `active`

### 8.4 测试脚本踩的坑（都写进注释了）

1. **POST 的头必须在写 body 之前加**：`GetRequestStream().Close()` 之后请求已发出，之后的 `Headers.Add` 不会生效 → 表现是服务端报"缺少签名头"
2. **PowerShell 的 `if` 表达式会把 0 长度 `byte[]` 展开成 `$null`** → `ComputeHash($null)` 报"multiple ambiguous overloads"；改用显式赋值
3. mysql 的密码警告走 stderr，在 `$ErrorActionPreference='Stop'` 下会被当成终止错误 → 包一个局部 `Continue` 的 helper

### 8.5 现在还不能开的开关

`sign.enabled` / `sign.response-enabled` / `trust.enabled` / `device.enforce(true)` —— 这四项都要等客户端接入。
服务端能力已就绪，按 §0.8 单独打开即可，无需再改代码。

---

## 9. 第二批：管理端视图 + 风控落库 + 部署脚手架（2026-12-11 00:16）

### 9.1 新增管理端接口（只读）

| 端点 | 用途 |
|---|---|
| `GET /api/v1/admin/client-devices?page&page_size&keyword&status` | 设备指纹列表（keyword 可搜指纹/IP/user_id） |
| `GET /api/v1/admin/pin-reports?page&page_size&result` | 证书 pin 上报明细 |
| `GET /api/v1/admin/pin-summary?days=30` | **按 pin 集合摘要分组计数** —— 证书轮换时看"还有多少老客户端" |
| `GET /api/v1/admin/risk`（已有） | 风控列表，现在有数据了 |

新增文件：`AdminClientDeviceController`、`ClientPinReport`(entity)、`ClientPinReportMapper`。

### 9.2 客户端上报端点

```
POST /api/v1/client/pin-report
{ "session_id":"可选", "pin_set_hash":"16字符", "cert_spki":"256字符内", "result":"ok|unpinned|chain_fail" }
→ { "ok": true }
```
服务端只记录 + 异常时写风控，**不改变授权结果**（soft fallback 的设计就是"不误伤自己"）。
`chain_fail` → `risk_alert` 级别 high；`unpinned` → low。

### 9.3 风控落库

复用现成的 `AdminConfigService.raiseRisk(rule, level, subject, detail)`：

| rule | 触发 |
|---|---|
| `device_mismatch` | 登录时指纹不匹配被拒（medium） |
| `device_fuzzy` | 5 项命中达阈值、换硬件放行（low） |
| `cert_unpinned` | 客户端报告 SPKI 未命中 pin 集合（low） |
| `cert_chain_fail` | 客户端报告证书链校验失败（high，真 MITM 特征） |

`subject` 为空时写空串而不是字符串 `"null"`（管理端显示过难看）。

### 9.4 部署脚手架（`deploy/`）

| 文件 | 用途 |
|---|---|
| `Caddyfile` | 反代 + HSTS + 屏蔽 `/actuator*` + 透传真实 IP；自有 CA / LE 两种写法都给了 |
| `gen-certs.ps1` | 生成 10 年 CA + 1 年叶子 + **自动算出客户端要钉的 SPKI**（`sha256/...`） |
| `neptune-auth.service` | systemd unit（含 `ProtectSystem=strict`、`NoNewPrivileges`） |
| `README.md` | 生成→收口→起反代→本机自测→轮换→逃生门→上线清单 |

### 9.5 验证结果

| 套件 | 结果 |
|---|---|
| `auth_smoke.ps1` | **41 / 41**（原 37 + 设备/pin 4 条） |
| `auth_sign_smoke.ps1` | **11 / 11** |

实测：`client-devices` 返回真实设备行；`pin-summary` 返回 `by_pin_set` 分布；`pin-report` 落 `client_pin_report` 并按 `result` 写风控；`risk_alert.subject` 为空串（不再是 `"null"`）。

### 9.6 服务端还剩什么（都不需要客户端）

1. 客户端 IPA/QA 用的 **`GET /client/trust-report`**：把信任分明细落库（现在只回字段，没有落库）—— 依赖客户端先上报，暂缓
2. 管理端 **前端页面**（`AdminDevices.vue` / `AdminPinReports.vue`）：接口已就绪，页面属 P0-4
3. `client_device` 的**清理任务**（保留 90 天）：一行 `@Scheduled` 即可，等你确认保留期


