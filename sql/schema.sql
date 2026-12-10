-- ============================================================================
-- Neptune 卡密代理与验证系统 —— 建表脚本
-- 数据库：neptune_auth
--
-- 计量模型（按需求确认）：
--   卡密 = 一段时长（duration_days 天）
--   生成扣代理余额 = cards × days_each × unit_price
--   兑换：Neptune 客户端输卡密 → 激活 → 写 redeem_order，redeemed_count + 1
-- ============================================================================

SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 1. 代理商
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent`;
CREATE TABLE `agent` (
  `id`               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `username`         VARCHAR(64)   NOT NULL COMMENT '登录账号',
  `password`         VARCHAR(128)  NOT NULL COMMENT 'BCrypt 密码密文',
  `balance`          DECIMAL(12,2) NOT NULL DEFAULT 0.00 COMMENT '账户余额（元）',
  `discount`         DECIMAL(5,2)  NOT NULL DEFAULT 1.00 COMMENT '折扣系数：0.70 表示七折',
  `unit_price`       DECIMAL(12,4) NOT NULL DEFAULT 2.00 COMMENT '平台基准单价（元/天）',
  `enabled`          TINYINT       NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用，0 停用',
  `max_batch`        INT           NOT NULL DEFAULT 500 COMMENT '单批次最大张数',
  `can_create_type`  TINYINT       NOT NULL DEFAULT 1 COMMENT '是否允许自建卡密类型：1 允许，0 只读',
  `must_change_pwd`  TINYINT       NOT NULL DEFAULT 0 COMMENT '是否强制改密：1 是，0 否',
  `last_login_time`  DATETIME      DEFAULT NULL COMMENT '最后登录时间',
  `last_login_ip`    VARCHAR(64)   DEFAULT NULL COMMENT '最后登录 IP',
  `deleted`          TINYINT       NOT NULL DEFAULT 0 COMMENT '删除标记：1 删除，0 正常',
  `create_by`        VARCHAR(64)   DEFAULT NULL COMMENT '创建人',
  `update_by`        VARCHAR(64)   DEFAULT NULL COMMENT '更新人',
  `create_time`      DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`      DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='代理商';

-- ---------------------------------------------------------------------------
-- 2. 卡密类型（有效期天数自己加）
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_card_type`;
CREATE TABLE `agent_card_type` (
  `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agent_id`        BIGINT        NOT NULL DEFAULT 0 COMMENT '归属代理商 ID，0 表示平台公共类型',
  `name`            VARCHAR(64)   NOT NULL COMMENT '类型名称，例如「月卡-30天」',
  `prefix`          VARCHAR(8)    NOT NULL COMMENT '卡密前缀，例如 NEP',
  `duration_days`   INT           NOT NULL COMMENT '有效期天数',
  `points_per_day`  DECIMAL(12,2) NOT NULL DEFAULT 1.00 COMMENT '每天消耗点数（决定单张卡密消耗的总点数）',
  `unit_price`      DECIMAL(12,4) NOT NULL DEFAULT 1.40 COMMENT '代理商单价（元/天）',
  `original_price`  DECIMAL(12,4) NOT NULL DEFAULT 2.00 COMMENT '平台基准单价（元/天），仅用于展示划线价',
  `enabled`         TINYINT       NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用，0 停用',
  `sort_order`      INT           NOT NULL DEFAULT 0 COMMENT '排序值，越小越靠前',
  `remark`          VARCHAR(255)  DEFAULT NULL COMMENT '备注',
  `deleted`         TINYINT       NOT NULL DEFAULT 0 COMMENT '删除标记：1 删除，0 正常',
  `create_by`       VARCHAR(64)   DEFAULT NULL COMMENT '创建人',
  `update_by`       VARCHAR(64)   DEFAULT NULL COMMENT '更新人',
  `create_time`     DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_card_type_agent` (`agent_id`, `enabled`, `deleted`),
  KEY `idx_card_type_prefix` (`prefix`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡密类型';

-- ---------------------------------------------------------------------------
-- 3. 卡密
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_card`;
CREATE TABLE `agent_card` (
  `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `card_type_id`    BIGINT        NOT NULL COMMENT '卡密类型 ID',
  `agent_id`        BIGINT        NOT NULL COMMENT '归属代理商 ID',
  `code`            VARCHAR(64)   NOT NULL COMMENT '卡密码，格式：前缀-32位大写十六进制',
  `status`          VARCHAR(16)   NOT NULL DEFAULT 'unused'
                    COMMENT '状态：unused 未激活 / activated 已激活 / expired 已过期 / disabled 已作废',
  `batch_id`        VARCHAR(48)   NOT NULL DEFAULT '' COMMENT '生成批次号：batch_{16位十六进制}',
  `duration_days`   INT           NOT NULL COMMENT '快照：生成时的有效期天数',
  `unit_price`      DECIMAL(12,4) NOT NULL COMMENT '快照：生成时的单价（元/天）',
  `points_cost`     DECIMAL(12,2) NOT NULL COMMENT '快照：生成时消耗的点数（天数×每天点数）',
  `activated_time`  DATETIME      DEFAULT NULL COMMENT '首次激活时间',
  `expire_time`     DATETIME      DEFAULT NULL COMMENT '到期时间 = 激活时间 + 有效期天数',
  `machine_code`    VARCHAR(128)  NOT NULL DEFAULT '' COMMENT '绑定的机器码',
  `redeemed_count`  INT           NOT NULL DEFAULT 0 COMMENT '兑换（校验）次数',
  `last_redeem_time` DATETIME     DEFAULT NULL COMMENT '最后一次兑换时间',
  `disabled_reason` VARCHAR(255)  DEFAULT NULL COMMENT '作废原因',
  `deleted`         TINYINT       NOT NULL DEFAULT 0 COMMENT '删除标记：1 删除，0 正常',
  `create_by`       VARCHAR(64)   DEFAULT NULL COMMENT '创建人',
  `update_by`       VARCHAR(64)   DEFAULT NULL COMMENT '更新人',
  `create_time`     DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`     DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_card_code` (`code`),
  KEY `idx_card_batch` (`batch_id`),
  KEY `idx_card_agent_status` (`agent_id`, `status`, `deleted`),
  KEY `idx_card_machine` (`machine_code`),
  KEY `idx_card_expire` (`expire_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡密';

-- ---------------------------------------------------------------------------
-- 4. 生成批次
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_generate_batch`;
CREATE TABLE `agent_generate_batch` (
  `id`            BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `batch_id`      VARCHAR(48)   NOT NULL COMMENT '批次号：batch_{16位十六进制}',
  `agent_id`      BIGINT        NOT NULL COMMENT '代理商 ID',
  `card_type_id`  BIGINT        NOT NULL COMMENT '卡密类型 ID',
  `type_name`     VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '快照：类型名称',
  `cards`         INT           NOT NULL COMMENT '本批张数',
  `days_each`     INT           NOT NULL COMMENT '每张卡密的天数',
  `unit_price`    DECIMAL(12,4) NOT NULL COMMENT '快照：单价（元/天）',
  `amount`        DECIMAL(12,2) NOT NULL COMMENT '本批总扣款（元）',
  `deleted`       TINYINT       NOT NULL DEFAULT 0 COMMENT '删除标记：1 删除，0 正常',
  `create_by`     VARCHAR(64)   DEFAULT NULL COMMENT '创建人',
  `update_by`     VARCHAR(64)   DEFAULT NULL COMMENT '更新人',
  `create_time`   DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time`   DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_id` (`batch_id`),
  KEY `idx_batch_agent_time` (`agent_id`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生成批次';

-- ---------------------------------------------------------------------------
-- 5. 余额流水
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_ledger`;
CREATE TABLE `agent_ledger` (
  `id`             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agent_id`       BIGINT        NOT NULL COMMENT '代理商 ID',
  `amount`         DECIMAL(12,2) NOT NULL COMMENT '变动金额：正数入账，负数扣款',
  `balance_after`  DECIMAL(12,2) NOT NULL COMMENT '变动后余额',
  `biz_type`       VARCHAR(24)   NOT NULL COMMENT '业务类型：generate 生成扣款 / refund 退款 / recharge 充值 / adjust 调整',
  `unit_price`     DECIMAL(12,4) NOT NULL DEFAULT 0.0000 COMMENT '当时单价',
  `ref`            VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '关联单号：批次号或订单号',
  `remark`         VARCHAR(255)  DEFAULT NULL COMMENT '备注',
  `operator`       VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '操作者：agent:账号 或 admin:账号',
  `create_time`    DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_ledger_agent_time` (`agent_id`, `create_time`),
  KEY `idx_ledger_ref` (`ref`),
  KEY `idx_ledger_biz` (`biz_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='余额流水';

-- ---------------------------------------------------------------------------
-- 6. 兑换记录（Neptune 客户端每次校验都写一条）
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_redeem_order`;
CREATE TABLE `agent_redeem_order` (
  `id`              BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_no`        VARCHAR(48)   NOT NULL COMMENT '兑换单号：RD{yyyyMMddHHmmss}{8位十六进制}',
  `card_id`         BIGINT        NOT NULL COMMENT '卡密 ID',
  `card_code`       VARCHAR(64)   NOT NULL COMMENT '卡密码（冗余，便于检索）',
  `card_type_id`    BIGINT        NOT NULL COMMENT '卡密类型 ID',
  `card_type_name`  VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '快照：类型名称',
  `agent_id`        BIGINT        NOT NULL COMMENT '归属代理商 ID',
  `machine_code`    VARCHAR(128)  NOT NULL DEFAULT '' COMMENT '客户端机器码',
  `client_ip`       VARCHAR(64)   NOT NULL DEFAULT '' COMMENT '客户端 IP',
  `result`          VARCHAR(16)   NOT NULL DEFAULT 'ok' COMMENT '校验结果：ok 成功 / fail 失败',
  `message`         VARCHAR(255)  DEFAULT NULL COMMENT '结果说明',
  `create_time`     DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_redeem_order_no` (`order_no`),
  KEY `idx_redeem_card` (`card_id`),
  KEY `idx_redeem_agent_time` (`agent_id`, `create_time`),
  KEY `idx_redeem_machine` (`machine_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='兑换记录';

-- ---------------------------------------------------------------------------
-- 7. 操作日志
-- ---------------------------------------------------------------------------
DROP TABLE IF EXISTS `agent_log`;
CREATE TABLE `agent_log` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  `trace_id`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '链路追踪 ID',
  `category`    VARCHAR(24)  NOT NULL DEFAULT 'agent' COMMENT '日志分类：agent 代理商 / client 客户端',
  `action`      VARCHAR(32)  NOT NULL COMMENT '动作：login / logout / generate / redeem / create-type 等',
  `level`       VARCHAR(12)  NOT NULL DEFAULT 'info' COMMENT '级别：info / warn / error',
  `message`     VARCHAR(500) NOT NULL DEFAULT '' COMMENT '日志内容',
  `operator`    VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '操作者标识',
  `source_ip`   VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '来源 IP',
  `create_time` DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_log_operator_time` (`operator`, `create_time`),
  KEY `idx_log_action` (`action`),
  KEY `idx_log_level` (`level`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作日志';

-- ============================================================================
-- 初始数据
-- ============================================================================

-- 默认代理商 admin / admin123（BCrypt strength=10）
-- 首次登录会触发 must_change_pwd=1，要求改密
INSERT INTO `agent` (`username`, `password`, `balance`, `discount`, `unit_price`, `enabled`, `max_batch`, `can_create_type`, `must_change_pwd`, `create_by`)
VALUES ('admin', '$2a$10$7EqJtq98hPqEX7fNZaFWoO5uK8nZ3G1yQ2bK4cM6dN8eP0fR2sT4u', 100.00, 0.70, 2.00, 1, 500, 1, 1, 'system')
ON DUPLICATE KEY UPDATE `username` = `username`;

-- 公共卡密类型（agent_id=0）
INSERT INTO `agent_card_type` (`agent_id`, `name`, `prefix`, `duration_days`, `points_per_day`, `unit_price`, `original_price`, `enabled`, `sort_order`, `create_by`) VALUES
  (0, '天卡-1天',    'D1',   1,   1.00, 1.40, 2.00, 1, 10, 'system'),
  (0, '周卡-7天',    'D7',   7,   1.00, 1.40, 2.00, 1, 20, 'system'),
  (0, '月卡-30天',   'D30',  30,  1.00, 1.40, 2.00, 1, 30, 'system'),
  (0, '季卡-90天',   'D90',  90,  1.00, 1.40, 2.00, 1, 40, 'system'),
  (0, '半年卡-180天','D180', 180, 1.00, 1.40, 2.00, 1, 50, 'system'),
  (0, '年卡-365天',  'D365', 365, 1.00, 1.40, 2.00, 1, 60, 'system');
