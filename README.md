# neptune-auth

Neptune 卡密代理与客户端验证后端：Spring Boot 3.5 + MyBatis-Plus + MySQL，前端 Vue 3 + Vite。

## 目录

```
backend/     Spring Boot 服务（端口 8081）
frontend/    Vue 3 + Vite 前端（开发端口 5174，/api 代理到 8081）
sql/         schema.sql 与 migrations/
docs/        设计与改造方案
tools/       自测脚本
```

## 跑起来

**1. 数据库**：MySQL 8.0，建库 `neptune_auth`（utf8mb4），导入 `sql/schema.sql`，再跑 `sql/migrations/` 下的迁移。

**2. 后端**

```powershell
cd backend
mvn -DskipTests package
java -jar target/neptune-auth-1.0.0.jar
```

数据库连接在 `backend/src/main/resources/application.yml`（默认 `root/root@127.0.0.1:3306`）。
`mvn` 拉不到包时用阿里云镜像（`~/.m2/settings.xml` 里配 `mirrorOf=central`）。

**3. 前端**

```powershell
cd frontend
npm install
npm run dev
```

## 入口与默认账号

| 面板 | 地址 | 账号 |
|---|---|---|
| 代理端 | http://127.0.0.1:5174/agent_panel/login | `admin` / `admin123` |
| 作者（管理）端 | http://127.0.0.1:5174/admin_panel/login | `superadmin` / `Admin@123` |

两个默认账号都是首次启动时由 `DataInitializer` 自动创建/重置，**上线前必须改掉**。

## 客户端验证接口

`/api/v1/client/*`，不需要代理商令牌：

| 方法 | 路径 | 用途 |
|---|---|---|
| POST | `/register` | 注册（带 `card` 则注册即充值） |
| POST | `/login` | 登录，返回 `session_id` + 账号有效期 |
| POST | `/heartbeat` | 心跳，滚动续期；到期/被封返回 `force_exit` |
| POST | `/logout` | 退出 |
| POST | `/password` | 改密（认超级密码） |
| POST | `/unbind` | 解绑设备（配额 + 冷却） |
| POST | `/recharge` | 卡密充进账号（天数叠加） |
| POST | `/redeem` | 卡密 ↔ 机器（老模式，硬件绑定） |
| GET | `/status` | 卡密状态 |
| GET | `/version` | 版本 / 强更 / 停服 / 心跳间隔 |
| GET | `/bulletin` | 公告 |

公告、版本、心跳间隔等配置存在 `system_setting` 表的 `client.*` 键，管理端「配置」页可直接改，60 秒内生效。

## 自测

```powershell
powershell -File tools\auth_smoke.ps1
```

37 条断言覆盖注册/登录/充值/心跳续期/到期踢人/解绑/改密/限流/老接口回归。
限流计数在服务端内存，连跑两次前先重启后端。

## 说明

- `backend/_dbdump/`、`backend/logs/`、`*_src_backup_*/`、`_screenshots/` 都在 `.gitignore` 里，不进仓库。
- 生产环境必须替换 `application.yml` 里的 `jwt-secret` / `admin-jwt-secret`。
