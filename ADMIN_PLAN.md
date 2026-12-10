# Neptune 管理员后台 · 完整实现方案（唯一事实来源）

> **本文件是管理端开发的唯一依据。每次开工前必读，避免遗忘需求。**
> 最后更新：2025-12-02

---

## 0. 关键前提（必须记住）

### 0.1 Neptune 客户端有账号体系

客户端登录界面（截图已确认）有 5 个页签：

| 页签 | 字段 | 说明 |
|---|---|---|
| **登录** | 用户名、密码 | 已有账号登录 |
| **注册** | 用户名、密码、确认密码 | 自助注册 |
| **充值** | 用户名、卡密 | **卡密就是代理生成的卡密** |
| **改密** | 用户名、密码、确认密码 | 修改密码 |
| **转换** | — | （含义待确认） |

**结论**：
- **用户 = Neptune 账号**（用户名 + 密码），不是机器码
- **卡密 = 给账号充值时长的凭证**，由代理生成
- **机器码 = 设备指纹**，是用户的一个属性（可能用于一机一号限制）

### 0.2 因此「用户管理」的正确设计

**错误做法**（当前已实现，需改）：从 `agent_card.machine_code` 聚合终端。

**正确做法**：
- 新建 `client_user` 表存 Neptune 注册账号
- 卡密兑换时关联到 `client_user`
- 用户管理页管理 `client_user`，机器码作为其中一列

### 0.3 代理创建代理（无自助注册）

代理**全部由上级创建**，不存在代理自助注册。「代理审核」模块已删除。

---

## 1. 平台总览 /admin/dashboard

比代理版多出**平台维度**：

| 指标 | 说明 |
|---|---|
| 总收入 / 今日收入 / 本月收入 | `agent_ledger` 汇总 |
| 在售卡密总时长 | `Σ duration_days × 未使用数量` |
| 活跃终端数 | 有 `machine_code` 且未过期的去重数 |
| 代理总数 / 活跃代理 / 被封禁 | `agent.enabled` / `deleted` |
| 代理余额总池 | `Σ agent.balance`（平台负债） |
| 今日新绑终端 / 今日解绑 | `agent_card.activated_time` |
| 卡密消耗速率 | 近 7 天日均激活数，预测库存耗尽天数 |
| 异常预警卡片 | 见风控模块 |

---

## 2. 用户管理（用户账号）/admin/users

**数据源**：`client_user` 表（Neptune 注册账号）

### 列表字段

| 列 | 来源 |
|---|---|
| 用户名 | `client_user.username` |
| 当前状态 | 有效 / 已过期 / 已封停 |
| 到期时间 | `MAX(card.expire_time)` 该用户所有卡中最新 |
| 累计充值 | `Σ agent_card.unit_price × duration_days × 24` |
| 持卡数 | 该用户名绑过的卡数（含已过期） |
| 机器码 | `client_user.machine_code`（脱敏 `前6***后4`） |
| 来源代理 | 该用户卡的 `agent_id` 列表；无卡/无代理归属时显示「超级管理员」 |
| 注册时间 / 最后登录 | `create_time` / `last_login_time` |
| 最后验证 IP | `agent_redeem_order.client_ip` |

### 行操作

| 操作 | 行为 | 接口 |
|---|---|---|
| **查看详情** | 抽屉：绑卡历史、充值记录、登录/验证轨迹、IP 变化 | `GET /admin/users/{id}` |
| **加时** | 选天数 → 延长该用户所有有效卡的 `expire_time` | `POST /admin/users/{id}/extend` |
| **封停** | 该用户所有卡 `status='disabled'` + `disabled_by='admin'` + 原因 | `POST /admin/users/{id}/ban` |
| **解封** | 恢复 `status='activated'` | `POST /admin/users/{id}/unban` |
| **重置密码** | 生成随机密码，用户下次登录需改 | `POST /admin/users/{id}/reset-pwd` |
| **换绑机器码** | 清空 `machine_code`，允许新设备登录 | `POST /admin/users/{id}/rebind` |
| **删除账号** | 软删 `deleted=1`，卡保留 | `POST /admin/users/{id}/delete` |
| **发送通知** | 写一条推送（客户端下次心跳拉取） | `POST /admin/notices` |

### 批量操作
勾选多行 → 批量加时 / 批量封停 / 批量解封 / 批量重置密码 / 导出 CSV

### 筛选
- 状态：全部 / 有效 / 即将到期(≤3天) / 已过期 / 已封停
- 来源代理（下拉，含「超级管理员」）
- 到期时间区间
- 用户名 / 机器码 / IP 关键词

---

## 3. 在线会话 /admin/sessions

从 `client_user.last_heartbeat` 或 `agent_card.last_redeem_time` 推导。

| 列 | 说明 |
|---|---|
| 用户名 | |
| 机器码 | |
| 最后验证时间 | |
| 客户端 IP | `agent_redeem_order.client_ip` |
| 卡密 | 当前生效的 `code` |
| 剩余时长 | 到期时间 - now |

**操作**：踢下线（对应卡置 `disabled`）。

> 需要 Neptune 客户端有心跳接口才好用。无心跳则此页面意义有限，可最后做。

---

## 4. 登录与验证日志 /admin/auth-logs

`agent_redeem_order` 的全量视图，比代理版多 `client_ip`、`machine_code`、失败原因。

| 列 | 来源 |
|---|---|
| 时间 | `create_time` |
| 用户名 | join `client_user` |
| 机器码 | |
| 卡密 | |
| IP | |
| 结果 | 成功 / 卡密无效 / 已过期 / 已封停 / 已达上限 |
| 代理 | |

**用途**：排查「用户说卡用不了」类问题。

---

## 5. 风控预警 /admin/risk

| 规则 | 判定 | 建议动作 |
|---|---|---|
| 一号多卡 | 同一用户绑定 ≥3 张未过期卡 | 提示：可能转卖 |
| 高速换机 | 同一用户 24h 内 `machine_code` 变化 ≥2 次 | 可能是共享账号 |
| 异常 IP 段 | 同一用户 1h 内 IP 跨度 >3 个省份 | 可能是代理池 |
| 批量注册 | 同一 IP 24h 内注册 ≥10 个账号 | 可能是刷单 |
| 卡密爆破 | 同一 IP 1h 内失败验证 ≥20 次 | 限流 / 拉黑 |
| 余额异常 | 代理 1h 内扣费 > 阈值 | 提示核对 |

每条预警可**一键封停**或**标记忽略**。

---

## 6. 代理管理 /admin/agents ✅ 已实现

### 列表字段
用户名、余额、折扣、专属单价、累计制卡、累计消耗、状态、最后登录、创建时间

### 行操作

| 操作 | 说明 | 接口 |
|---|---|---|
| 查看详情 | 抽屉：基本信息 + 制卡统计 + 余额曲线 + 最近操作 | `GET /admin/agents/{id}` |
| 修改折扣 | 0.1–1.0，立即影响该代理所有新制卡 | `POST /admin/agents/{id}/discount` |
| 修改专属单价 | 留空 = 跟随平台基准 | `POST /admin/agents/{id}/unit-price` |
| 调整余额 | 赠款(+)/扣款(−)/设为指定值，**必须填备注** | `POST /admin/agents/{id}/balance` |
| 重置密码 | 生成随机密码，标记 `must_change_pwd=1` | `POST /admin/agents/{id}/reset-pwd` |
| 封禁 | `enabled=0`，无法登录，已有卡不受影响 | `POST /admin/agents/{id}/toggle` |
| 解封 | `enabled=1` | 同上 |
| 提升上限 | `max_batch` | `POST /admin/agents/{id}/limits` |
| 开放/关闭自建类型 | `can_create_type` | 同上 |
| 删除 | 软删；名下有未过期卡则拒绝 | `POST /admin/agents/{id}/delete` |
| 强制下线 | 使该代理所有 JWT 失效 | `POST /admin/agents/{id}/kick` |

### 新增代理（抽屉表单）
```
用户名 *          [____________]  （唯一）
初始密码 *        [____________]  [随机生成]
折扣 *            [0.70]  快捷：7折/8折/9折/原价
专属单价          [____]  留空跟随平台基准
初始余额          [0.00]
单批制卡上限      [500]
允许自建卡密类型  [✓]
备注              [____________]
→ 提交后弹窗显示：用户名 / 密码（可复制/导出），密码仅显示一次
```

### 批量操作
批量封禁 / 批量解封 / 批量改折扣 / 导出 CSV

---

## 7. ~~代理审核~~ 已删除

**无自助注册**，代理全部由上级创建。模块已从菜单和路由中移除。

---

## 8. 代理等级与折扣 /admin/agent-tiers

| 等级 | 折扣 | 单批上限 | 自建类型 |
|---|---|---|---|
| 普通代理 | 0.90 | 100 | ✗ |
| 高级代理 | 0.80 | 500 | ✓ |
| 核心代理 | 0.70 | 2000 | ✓ |
| 超级管理员 | 1.00 | 9999 | ✓ |

选代理 → 套用等级 → 批量生效。

---

## 9. 全网卡密 /admin/cards

代理版「我的卡密」的全量视图。

**比代理版多**：所属代理、机器码（完整可复制）、客户端 IP、封停原因

### 行操作
封停 / 解封 / 作废（永久，不可解封）/ 延期 / 换绑 / 强制解绑 / 查看轨迹 / 转移代理

### 批量
批量封停 / 作废 / 延期 / 导出

---

## 10. 卡密类型（平台级）/admin/card-types

- 可创建 `agent_id = 0` 的**平台公共类型**（所有代理可见）
- 可修改/删除代理商自建的类型
- 多一列：**创建者**（平台 / 代理名）

---

## 11. 生成批次 /admin/batches

全量视图，多一列「所属代理」。

**操作**：按批次批量封停 / 导出 / 查看明细

---

## 12. 批量加时 /admin/extend ⭐ 重点

### 三步式向导

**第 1 步：选择加时对象**
```
○ 全体用户（含已过期）—— 所有注册账号
● 仅未到期用户 —— 当前有生效卡
○ 仅已过期用户 —— 卡已过期但曾激活
○ 按代理筛选 —— [选择代理 ▾]
○ 按卡密类型筛选 —— [选择类型 ▾]
○ 按批次筛选 —— [选择批次 ▾]
○ 手动选择 —— [导入用户名列表] 或 从用户列表勾选
```

**第 2 步：加时时长**
```
加时方式：
● 固定天数 [ 7 ] 天   快捷：1/3/7/15/30/90/365
○ 按比例   [ 20 ]%   （延长现有剩余时长的 20%）
○ 延长到指定日期 [ 2026-01-01 ]

☑ 已过期的也一并加时（从当前时间起算）
☐ 只加时最新一张卡（不加时已过期的旧卡）
```

**第 3 步：确认**
```
影响用户：1,247 个
影响卡密：1,389 张
加时总计：8,729 天（≈ 23.9 年）

加时原因 *  [ 平台故障补偿 2024-12-05 ]
☑ 同步到用户可见的补偿记录

[ 上一步 ]  [ 确认执行 ]
```

### 执行逻辑（按卡维度）
```sql
-- 未到期卡：在原到期时间上累加
UPDATE agent_card
SET expire_time = expire_time + INTERVAL ? DAY
WHERE machine_code IN (...) AND expire_time > NOW() AND status = 'activated';

-- 已过期卡（勾选时）：从现在起算
UPDATE agent_card
SET expire_time = NOW() + INTERVAL ? DAY, status = 'activated'
WHERE machine_code IN (...) AND (expire_time <= NOW() OR expire_time IS NULL)
  AND status IN ('activated', 'expired');
```

### 关键保护
1. 执行前**预演**（dry-run）显示影响数量
2. **二次确认**：输入「确认加时」四个字
3. 写 `admin_extend_log`：谁、何时、加多少、影响谁、原因
4. **加时不扣代理余额**（平台承担）
5. **支持撤销**：记录批次，**24h 内可一键回滚**

---

## 13. 补偿发放 /admin/compensation

| 补偿类型 | 说明 |
|---|---|
| 加时 | 给指定用户加 N 天 |
| 补卡 | 作废旧卡 + 发一张新卡给同一用户 |
| 返余额 | 给代理账户充钱 |
| 发充值码 | 生成一个专属充值码给代理 |

每笔补偿**必须填理由**，进审计。

---

## 14. 平台基准单价 /admin/pricing ⭐ 价格总开关

### 当前生效价格
```
平台基准单价    ¥ 0.7143 / 小时
               （¥ 17.14 / 天）
[ 调整单价 ]
```

### 调整单价
```
新基准单价  [ 0.7143 ] 元/小时
生效时间    ● 立即生效
            ○ 定时生效 [日期时间]

── 影响预览 ──
现有代理折扣（按新单价重算后）：
┌──────────┬────────┬──────────┬─────────┐
│ 代理      │ 折扣   │ 原到手价  │ 新到手价 │
├──────────┼────────┼──────────┼─────────┤
│ admin    │ 0.70   │ 0.50     │ 0.50    │
│ vip01    │ 0.80   │ 0.57     │ 0.57    │
└──────────┴────────┴──────────┴─────────┘

☐ 同步更新所有代理的 unit_price
☐ 通知所有代理（站内信）

[ 取消 ]  [ 确认调整 ]
```

### 价格变更历史
时间 / 旧价 / 新价 / 操作人

### 核心逻辑
```
到手单价 = 平台基准价 × 折扣
```
调整基准价时可选：
- 只改基准，代理单价不动（折扣相对变化）
- 按新基准重算所有代理单价（保持折扣比例）

---

## 15. 折扣活动 /admin/campaigns

| 字段 | 示例 |
|---|---|
| 名称 | 双十二特惠 |
| 折扣 | 0.8 |
| 适用范围 | 全体代理 / 指定等级 / 指定代理 |
| 开始 / 结束时间 | |
| 状态 | 未开始 / 进行中 / 已结束 |

**进行中时，代理制卡按「活动折扣」和「自身折扣」取更优的那个。**

---

## 16. 充值码管理 /admin/recharge-codes ⭐

### 批量生成
```
面额        [ 100 ]  快捷：10/50/100/200/500/1000
数量        [ 100 ]
有效期      [ 90 ] 天（留空 = 永久）
指定接收方  [ 选择代理 ▾ ]  留空 = 公开码
备注        [____________]

→ 生成后：[ 复制全部 ]  [ 导出 CSV ]  [ 打印 ]
```

### 列表
| 列 | |
|---|---|
| 充值码 | `NEP-1000-XXXX-YYYY` |
| 面额 | |
| 状态 | 未使用 / 已使用 / 已作废 / 已过期 |
| 使用者 | 代理名 + 使用时间 |
| 有效期至 | |
| 创建者 | |

**操作**：作废 / 延长有效期 / 导出未使用的

---

## 17. 资金与结算

### 平台流水 /admin/ledger
所有代理的余额变动汇总，可按代理筛选。

### 代理结算 /admin/settlement
```
结算周期：[ 本月 ▾ ]
┌──────────┬────────┬────────┬────────┬─────────┐
│ 代理      │ 期初    │ 期间充值│ 期间消耗│ 期末余额 │
├──────────┼────────┼────────┼────────┼─────────┤
│ admin    │ 10.30  │ 200.00 │ 84.00  │ 126.30  │
└──────────┴────────┴────────┴────────┴─────────┘
                            [ 导出对账单 ]
```

---

## 18. 系统模块

### 管理员账号 /admin/admins
列表、新增、改密、删除。
**权限分级**：超管（全部）/ 运营（不能改价格）/ 客服（只能查看+加时）

### 操作审计 /admin/audit
所有管理员动作的完整记录：
时间、管理员、动作、目标、变更前后、IP
**不可删除、不可修改**

### 系统设置 /admin/settings
- 站点名称、Logo
- 客服联系方式
- Neptune 客户端下载地址
- 卡密格式规则
- 防爆破参数（失败次数 / 锁定时间）

### 公告与推送 /admin/notices
- 站内公告（代理登录后弹窗）
- 客户端推送（Neptune 启动时拉取）

---

## 19. 数据库

### 已建表（15 张）

| 表 | 说明 |
|---|---|
| `admin` | 管理员账号 |
| `admin_extend_log` | 批量加时记录（含撤销） |
| `admin_extend_detail` | 加时明细（精确回滚） |
| `platform_pricing_log` | 基准价变更历史 |
| `platform_campaign` | 限时折扣活动 |
| `risk_alert` | 风控预警 |
| `admin_compensation` | 补偿发放 |
| `agent` | 代理商（已加 `tier`） |
| `agent_card` | 卡密（已加 `disabled_by`） |
| `agent_card_type` | 卡密类型 |
| `agent_generate_batch` | 生成批次 |
| `agent_ledger` | 余额流水 |
| `agent_log` | 操作日志 |
| `agent_recharge_code` | 充值码 |
| `agent_redeem_order` | 兑换记录 |

### 待新建

**`client_user`** —— Neptune 注册账号（用户管理的核心）
```sql
CREATE TABLE client_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(64) NOT NULL UNIQUE,
  password VARCHAR(128) NOT NULL COMMENT 'BCrypt',
  machine_code VARCHAR(128) DEFAULT '' COMMENT '绑定的设备指纹',
  status VARCHAR(16) NOT NULL DEFAULT 'active' COMMENT 'active/banned',
  ban_reason VARCHAR(255) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  last_login_time DATETIME NULL,
  last_login_ip VARCHAR(64) NULL,
  last_heartbeat DATETIME NULL,
  register_ip VARCHAR(64) NULL,
  deleted TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_machine (machine_code),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Neptune 客户端用户';
```

**`agent_card` 需加字段**：
```sql
ALTER TABLE agent_card
  ADD COLUMN user_id BIGINT NULL COMMENT '兑换到的 Neptune 用户' AFTER agent_id,
  ADD KEY idx_user (user_id);
```

---

## 20. 菜单（25 项 / 8 组）

```
运营概览   1   平台总览 ✅
用户管理   4   终端用户 · 在线会话 · 登录与验证日志 · 风控预警
代理管理   3   代理列表 ✅ · 代理等级与折扣 · 代理余额调整
卡密与库存 4   全网卡密 · 卡密类型 · 生成批次 · 领取记录
加时与补偿 3   批量加时 · 补偿发放 · 加时记录
定价与营销 4   平台基准单价 · 折扣活动 · 充值码管理 · 充值订单
资金      2   平台流水 · 代理结算
系统      4   管理员账号 · 操作审计 · 系统设置 · 公告与推送
```

---

## 21. 实施进度

| 批次 | 内容 | 状态 |
|---|---|---|
| 0 | admin 表 + 认证 + 布局 + 总览 | ✅ 完成 |
| 1 | 代理管理（列表/新增/改折扣/调余额/封禁/删除） | ✅ 完成 |
| — | 数据库 16 表 + 25 菜单 + 26 页面 | ✅ 完成 |
| 2 | 用户管理（client_user 账号维度 + 加时/封停/改密） | ✅ 完成 |
| 3 | 批量加时（三步向导 + 预演 + 执行 + 撤销）+ 加时记录 | ✅ 完成 |
| 4 | 全网卡密（单卡/批量操作）+ 卡密类型 + 批次 + 领取记录 | ✅ 完成 |
| 5 | 平台基准单价 + 折扣活动 | ✅ 完成 |
| 6 | 充值码（批量生成/导出）+ 充值订单 | ✅ 完成 |
| 7 | 平台流水 + 代理结算（导出对账单） | ✅ 完成 |
| 8 | 代理等级与折扣 + 代理余额调整 | ✅ 完成 |
| 9 | 管理员账号 + 操作审计 + 系统设置 + 公告推送 | ✅ 完成 |
| 10 | 在线会话 + 验证日志 + 风控预警 | ✅ 完成（风控规则待引擎接入）|

### 剩余优化项（下次做）

1. **风控规则引擎** —— 6 条规则的定时扫描任务，`risk_alert` 表已就绪
2. **系统设置持久化** —— 当前存 localStorage，需后端 `system_settings` 表 + 接口
3. **公告持久化** —— 同上，需 `admin_notice` 表 + 接口
4. **补偿记录持久化** —— `admin_compensation` 表已建但未接入写入
5. **CSV 导出** —— 卡密、流水、结算已有导出按钮，部分未接后端
6. **客户端对接** —— Neptune 的注册/登录/充值/改密接口（`client_user` 表已备好）
7. **超级管理员权限分级** —— 三角色已存库，但接口层未做权限校验

---

## 22. 视觉系统（ui-ux-pro-max 落地）

检索依据见 `scripts/search.py`：
- 配色：**Monochrome + blue accent**（#18181B / #FAFAFA / #FFFFFF / #E4E4E7）
- 风格：**Glassmorphism 克制版** —— 仅用于顶栏、粘性表头、弹层遮罩
- 动效：**Stagger List (Subtle)** 250–350ms / power1.out / stagger .03
  · 数据表**禁用 back.out**（过冲在信息型 UI 上显轻浮）
- Vue：列表用稳定 key，长列表配 `v-memo`

### 样式文件

| 文件 | 作用 |
|---|---|
| `styles/admin-ui.css` | 管理端全部视觉系统（700+ 行），`.admin-shell` 作用域，不污染代理端 |
| `layouts/AdminLayout.vue` | 侧栏 + 玻璃顶栏 + 导航层次 |
| 各页面 `<style scoped>` | 仅保留页面独有布局，通用元素全部走 `a-*` 类 |

### 设计 token（`--a-*` 前缀）

| 组 | 变量 |
|---|---|
| 面层 | `--a-bg` `--a-bg-subtle` `--a-surface` |
| 描边 | `--a-line-faint` `--a-line` `--a-line-strong` |
| 文字 | `--a-ink` `--a-ink-2` `--a-ink-3` `--a-ink-4` |
| 主色 | `--a-primary` `--a-accent` `--a-accent-soft` |
| 语义 | `--a-success` `--a-warning` `--a-danger`（各带 `-soft` / `-line`）|
| 阴影 | `--a-shadow-xs/sm/md/lg/pop` 五档 |
| 玻璃 | `--a-glass` `--a-blind` `--a-blur` |
| 动效 | `--a-dur-1/2/3` `--a-ease` `--a-ease-out` |

### 通用类（`a-*`）

**骨架**：`a-head` `a-title` `a-sub` `a-head-actions` `a-panel` `a-panel-head` `a-panel-title` `a-panel-body`
**统计**：`a-stat`（+ `.is-accent` 深色强调）`a-stat-label` `a-stat-value` `a-stat-foot`
**表格**：`a-table-wrap` `a-table` `a-col-check` `a-col-actions` `a-num` `a-code` `a-code-sm` `a-cell-code` `a-td-center`
**徽章**：`a-badge.is-ok/.is-info/.is-warn/.is-bad/.is-idle` `a-tag.is-warn/.is-info/.is-idle` `a-prefix`
**按钮**：`a-btn.is-primary/.is-ghost/.is-quiet/.is-danger/.is-sm` `a-icon-btn`
**筛选**：`a-filter` `a-filter-input` `a-filter-sep` `a-filter-icon` `a-seg` `a-seg-btn`
**表单**：`a-field` `a-field-label` `a-input` `a-textarea` `a-req`
**弹层**：`a-modal-mask` `a-modal` `a-modal-title` `a-modal-foot` `a-drawer-mask` `a-drawer` `a-drawer-head` `a-drawer-body`
**其他**：`a-empty` `a-empty-art` `a-empty-title` `a-empty-desc` `a-note.is-info/.is-warn/.is-bad` `a-pager` `a-skeleton`
**动画**：`a-rise`（单元素入场）`a-stagger`（子元素错峰）
**工具**：`a-row` `a-stack` `a-truncate` `a-text-sm` `a-text-xs` `a-strong` `a-muted` `is-ok` `is-bad`

### 关键交互

- 表格行 hover：左侧 2px 蓝色强调条 + 背景微变
- 操作图标：默认 `opacity .72`，行 hover 时 `opacity 1`
- 菜单选中：**深色实底**（`--a-primary`）+ 内高光，非浅灰
- 按钮按压：`transform: scale(.975)` 80ms
- 数字滚动：统计卡从 0 缓动到目标值 620ms
- 玻璃顶栏：`backdrop-filter: saturate(180%) blur(20px)`
- **全部动画尊重 `prefers-reduced-motion`**

## 23. 技术事实

- **后端**：Spring Boot 3.5.14 + Java 25 + MyBatis-Plus 3.5.15 + MySQL 8.0.46，端口 **8081**
- **前端**：Vue 3.5 + TS + Vite 6 + vue-router 4，端口 **5174**
- **管理端路径**：`/admin_panel/*`（代理端是 `/agent_panel/*`）
- **管理员 JWT**：独立密钥 `neptune.auth.admin-jwt-secret`，12 小时有效
- **超管账号**：`admin` / `admin123`（与代理端初始账号一致；两端令牌密钥不同，互不通用）
- **样式**：全部走 `var(--xxx)` token（`tokens.css`），与代理端同一套浅色体系
- **菜单/页面**：`AdminLayout.vue` 的 `navGroups` + `router/index.ts` 的 `adminChildren`
