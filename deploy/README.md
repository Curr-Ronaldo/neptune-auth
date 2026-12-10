# 部署作业单（P0-2 服务端部分）

> 目标：把 8081 收回回环、对外只留 443（Caddy），证书用**自有 CA** 签，客户端钉 **CA 的 SPKI**。

## 0. 前置

| 项 | 值 |
|---|---|
| 对外域名 | `auth.example.com`（换成你的） |
| 反代 | Caddy 2.x（推荐）或 Nginx |
| 证书 | `deploy/gen-certs.ps1` 生成（CA 10 年 / 叶子 1 年） |

## 1. 生成证书（本机或服务器都行）

```powershell
powershell -File deploy\gen-certs.ps1 -Domain auth.example.com
```

产物在 `deploy/certs/`：
- `ca.crt` / `ca.key` —— **ca.key 丢了就再也签不出新叶子**，请单独备份
- `leaf.crt` / `leaf.key` —— 1 年，可随时重签，**pin 不受影响**
- `pins.txt` —— 客户端 `license_keys.hpp` 要用的 `sha256/...` 字符串

## 2. 后端只监听回环

`backend/src/main/resources/application.yml`：

```yaml
server:
  port: 8081
  address: 127.0.0.1     # 关键：没有这行就等于裸奔在公网
```

验证：从别的机器 `curl http://SERVER_IP:8081/api/v1/client/version` 应该连不上。

## 3. Caddy 起反代

```bash
caddy run --config deploy/Caddyfile
# 或 systemd：写 /etc/systemd/system/caddy.service，WorkingDirectory 指到仓库根
```

Caddyfile 里已经包含：HSTS、去掉 `Server` 头、屏蔽 `/actuator*`、访问日志、`X-Forwarded-For` 透传。

## 4. 本机自测（不需要真实域名）

```powershell
# ① 自签一个 127.0.0.1 的证书（或改 Caddyfile 的 tls 指令为本机自签）
# ② 校验链 + 看 SPKI 与 pins.txt 是否一致
curl.exe -s -o NUL -w "%{http_code}`n" --cacert deploy/certs/ca.crt https://127.0.0.1/api/v1/client/version
openssl s_client -connect 127.0.0.1:443 -servername 127.0.0.1 </dev/null 2>/dev/null |
  openssl x509 -pubkey -noout | openssl pkey -pubin -outform der |
  openssl dgst -sha256 -binary | openssl base64
```

## 5. 证书轮换流程（不断服）

```
① 生成新 CA（或新 key），把新 SPKI **追加**进客户端 pin 集合
② 发一版客户端（pin 集合里有两个：当前 + 新）
③ 看 /api/v1/admin/pin-summary 的 by_pin_set 分布，等 99% 都带新集合
④ 服务端切到新 CA 签的叶子
⑤ 下一版客户端删掉旧 pin
```

轮换期间客户端上报的 `unpinned`（soft fallback）会进 `client_pin_report` + `risk_alert`，不会断服。

## 6. 逃生门（写进值班手册）

pin 集合写错 = 全网登录失败。逐级降级手段：

| 症状 | 动作 |
|---|---|
| 客户端报 pin 不匹配，但证书正常 | 别急着换证书：先看 `pin-summary`，多半是客户端带的集合旧了 |
| 需要立刻放行 | 服务端把 `neptune.auth.tls.pin-mode` 置 `off`（客户端读配置后不再强制比对） |
| 客户端完全连不上 | 检查 Caddy 是否在跑、`server.address` 是否把 8081 锁回环导致反代打不通 |

> `tls.*` 这组配置是**服务端下发**给客户端的行为开关，前提是客户端实现时读它。
> 现阶段（客户端未接入）它只是文档契约。

## 7. 上线检查清单

- [ ] `server.address=127.0.0.1` 生效，公网直连 8081 失败
- [ ] `https://域名/api/v1/client/version` 200，`http://` 自动跳转或被拒
- [ ] HSTS 头存在，`Server` 头不存在
- [ ] `deploy/certs/` 与 `backend/keys/` 不在版本库里（`.gitignore` 已含 `*.pem`，`.key` 需要你确认不进库）
- [ ] `pin-summary` 里能看到客户端上报
- [ ] MySQL 只监听本机（`bind-address=127.0.0.1`）
