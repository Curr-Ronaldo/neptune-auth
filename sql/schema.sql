-- neptune-auth 完整表结构（25 张表，2026-12-10 从运行库导出）
-- 用法：CREATE DATABASE neptune_auth DEFAULT CHARSET utf8mb4; 然后导入本文件
-- 迁移：再按顺序跑 migrations/ 下的脚本
-- 原始 7 表版本保留在 schema_legacy_7tables.sql

/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;


DROP TABLE IF EXISTS `admin`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `username` varchar(64) NOT NULL,
  `password` varchar(128) NOT NULL,
  `role` varchar(16) NOT NULL DEFAULT 'operator' COMMENT 'superadmin/operator/support',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `last_login_time` datetime DEFAULT NULL,
  `last_login_ip` varchar(64) DEFAULT NULL,
  `deleted` tinyint NOT NULL DEFAULT '0',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `username` (`username`)
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='管理员账号';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `admin_audit_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_audit_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `admin_id` bigint NOT NULL,
  `admin_name` varchar(64) DEFAULT NULL,
  `action` varchar(64) NOT NULL COMMENT '动作标识',
  `target` varchar(255) DEFAULT NULL COMMENT '操作对象',
  `before_value` text,
  `after_value` text,
  `ip` varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_admin` (`admin_id`),
  KEY `idx_time` (`create_time`)
) ENGINE=InnoDB AUTO_INCREMENT=23 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='管理员操作审计';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `admin_compensation`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_compensation` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `type` varchar(16) NOT NULL COMMENT 'extend/newcard/balance/recharge',
  `target` varchar(128) NOT NULL COMMENT 'machine_code 或 agent 用户名',
  `amount` decimal(12,2) DEFAULT NULL,
  `days` int DEFAULT NULL,
  `reason` varchar(255) NOT NULL,
  `admin_id` bigint NOT NULL,
  `admin_name` varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_target` (`target`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='补偿发放记录';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `admin_extend_detail`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_extend_detail` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `batch_no` varchar(48) NOT NULL,
  `card_id` bigint NOT NULL,
  `machine_code` varchar(128) DEFAULT NULL,
  `old_expire` datetime DEFAULT NULL,
  `new_expire` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_batch` (`batch_no`),
  KEY `idx_card` (`card_id`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='批量加时明细';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `admin_extend_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_extend_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `batch_no` varchar(48) NOT NULL COMMENT '一次操作一个批次号',
  `scope` varchar(32) NOT NULL COMMENT 'all/unexpired/expired/agent/type/batch/manual',
  `scope_value` varchar(255) DEFAULT NULL COMMENT '筛选值：代理id/类型id/批次号等',
  `add_mode` varchar(16) NOT NULL DEFAULT 'days' COMMENT 'days/percent/until',
  `add_days` int NOT NULL DEFAULT '0',
  `add_percent` decimal(6,2) DEFAULT NULL,
  `until_date` date DEFAULT NULL,
  `affected_machines` int NOT NULL DEFAULT '0',
  `affected_cards` int NOT NULL DEFAULT '0',
  `reason` varchar(255) NOT NULL,
  `admin_id` bigint NOT NULL,
  `admin_name` varchar(64) DEFAULT NULL,
  `reversible` tinyint NOT NULL DEFAULT '1',
  `reverted` tinyint NOT NULL DEFAULT '0',
  `reverted_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_batch` (`batch_no`),
  KEY `idx_time` (`create_time`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='批量加时记录';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `admin_notice`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `admin_notice` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `title` varchar(128) NOT NULL,
  `content` text NOT NULL,
  `target` varchar(16) NOT NULL DEFAULT 'agent' COMMENT 'agent/client/both',
  `priority` varchar(16) NOT NULL DEFAULT 'normal' COMMENT 'normal/high',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `admin_id` bigint DEFAULT NULL,
  `admin_name` varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_target` (`target`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='公告与推送';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `username` varchar(64) NOT NULL COMMENT '登录账号',
  `password` varchar(128) NOT NULL COMMENT 'BCrypt 密码密文',
  `balance` decimal(12,2) NOT NULL DEFAULT '0.00' COMMENT '账户余额（元）',
  `discount` decimal(5,2) NOT NULL DEFAULT '1.00' COMMENT '折扣系数：0.70 表示七折',
  `unit_price` decimal(12,4) NOT NULL DEFAULT '2.0000' COMMENT '平台基准单价（元/天）',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：1 启用，0 停用',
  `max_batch` int NOT NULL DEFAULT '500' COMMENT '单批次最大张数',
  `can_create_type` tinyint NOT NULL DEFAULT '1' COMMENT '是否允许自建卡密类型：1 允许，0 只读',
  `tier` varchar(16) DEFAULT 'normal' COMMENT 'normal/senior/core/direct',
  `must_change_pwd` tinyint NOT NULL DEFAULT '0' COMMENT '是否强制改密：1 是，0 否',
  `last_login_time` datetime DEFAULT NULL COMMENT '最后登录时间',
  `last_login_ip` varchar(64) DEFAULT NULL COMMENT '最后登录 IP',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '删除标记：1 删除，0 正常',
  `create_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `update_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `total_recharge` decimal(12,2) NOT NULL DEFAULT '0.00' COMMENT '累计充值金额，只增不减，用于自动升档',
  `manual_tier` tinyint NOT NULL DEFAULT '0' COMMENT '1=管理员手动指定档位，不参与自动升档',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_username` (`username`)
) ENGINE=InnoDB AUTO_INCREMENT=2 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='代理商';
/*!40101 SET character_set_client = @saved_cs_client */;
CREATE TABLE `agent_login_failure_guard` (
  `agent_id` bigint NOT NULL,
  `failure_1_at` datetime(6) DEFAULT NULL,
  `failure_2_at` datetime(6) DEFAULT NULL,
  `failure_3_at` datetime(6) DEFAULT NULL,
  `failure_4_at` datetime(6) DEFAULT NULL,
  `failure_5_at` datetime(6) DEFAULT NULL,
  `frozen_at` datetime(6) DEFAULT NULL,
  `updated_at` datetime(6) NOT NULL,
  PRIMARY KEY (`agent_id`),
  KEY `idx_agent_login_guard_frozen` (`frozen_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='代理登录错误冻结';
DROP TABLE IF EXISTS `agent_card`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_card` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `card_type_id` bigint NOT NULL COMMENT '卡密类型 ID',
  `agent_id` bigint NOT NULL COMMENT '归属代理商 ID',
  `user_id` bigint DEFAULT NULL COMMENT '兑换到的 Neptune 用户',
  `code` varchar(64) NOT NULL COMMENT '卡密码，格式：前缀-32位大写十六进制',
  `status` varchar(16) NOT NULL DEFAULT 'unused' COMMENT '状态：unused 未激活 / activated 已激活 / expired 已过期 / disabled 已作废',
  `batch_id` varchar(48) NOT NULL DEFAULT '' COMMENT '生成批次号：batch_{16位十六进制}',
  `duration_days` int NOT NULL COMMENT '快照：生成时的有效期天数',
  `duration_hours` int NOT NULL DEFAULT '0' COMMENT '快照：生成时的额外有效期小时数',
  `unit_price` decimal(12,4) NOT NULL COMMENT '快照：生成时的单价（元/小时）',
  `points_cost` decimal(12,2) NOT NULL COMMENT '快照：生成时消耗的点数（天数×每天点数）',
  `activated_time` datetime DEFAULT NULL COMMENT '首次激活时间',
  `expire_time` datetime DEFAULT NULL COMMENT '到期时间 = 激活时间 + 有效期天数',
  `machine_code` varchar(128) NOT NULL DEFAULT '' COMMENT '绑定的机器码',
  `redeemed_count` int NOT NULL DEFAULT '0' COMMENT '兑换（校验）次数',
  `last_redeem_time` datetime DEFAULT NULL COMMENT '最后一次兑换时间',
  `disabled_reason` varchar(255) DEFAULT NULL COMMENT '作废原因',
  `disabled_by` varchar(16) DEFAULT NULL COMMENT 'agent/admin/system',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '删除标记：1 删除，0 正常',
  `create_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `update_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_card_code` (`code`),
  KEY `idx_card_batch` (`batch_id`),
  KEY `idx_card_agent_status` (`agent_id`,`status`,`deleted`),
  KEY `idx_card_machine` (`machine_code`),
  KEY `idx_card_expire` (`expire_time`),
  KEY `idx_user` (`user_id`)
) ENGINE=InnoDB AUTO_INCREMENT=8 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡密';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_card_type`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_card_type` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agent_id` bigint NOT NULL DEFAULT '0' COMMENT '归属代理商 ID，0 表示平台公共类型',
  `name` varchar(64) NOT NULL COMMENT '类型名称，例如「月卡-30天」',
  `prefix` varchar(8) NOT NULL COMMENT '卡密前缀，例如 NEP',
  `duration_days` int NOT NULL COMMENT '有效期天数',
  `duration_hours` int NOT NULL DEFAULT '0' COMMENT '额外有效期小时数（支持纯小时卡种）',
  `points_per_day` decimal(12,2) NOT NULL DEFAULT '1.00' COMMENT '每小时消耗点数（决定单张卡密消耗的总点数）',
  `unit_price` decimal(12,4) NOT NULL DEFAULT '1.4000' COMMENT '代理商单价（元/小时）',
  `original_price` decimal(12,4) NOT NULL DEFAULT '2.0000' COMMENT '平台基准单价（元/小时），仅用于展示划线价',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：1 启用，0 停用',
  `once_per_machine` tinyint NOT NULL DEFAULT '0' COMMENT '1=开启：同一台机器只能激活一次该类型卡密（换账号/新注册账号同样受限）',
  `sort_order` int NOT NULL DEFAULT '0' COMMENT '排序值，越小越靠前',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '删除标记：1 删除，0 正常',
  `create_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `update_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_card_type_agent` (`agent_id`,`enabled`,`deleted`),
  KEY `idx_card_type_prefix` (`prefix`)
) ENGINE=InnoDB AUTO_INCREMENT=10 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡密类型';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `card_type_machine_lock`;
CREATE TABLE `card_type_machine_lock` (
  `card_type_id` bigint NOT NULL,
  `machine_code` varchar(128) NOT NULL,
  `card_id` bigint DEFAULT NULL,
  `user_id` bigint DEFAULT NULL,
  `created_at` datetime(6) NOT NULL,
  PRIMARY KEY (`card_type_id`,`machine_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='卡密类型一机一次占用记录';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_generate_batch`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_generate_batch` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `batch_id` varchar(48) NOT NULL COMMENT '批次号：batch_{16位十六进制}',
  `agent_id` bigint NOT NULL COMMENT '代理商 ID',
  `card_type_id` bigint NOT NULL COMMENT '卡密类型 ID',
  `type_name` varchar(64) NOT NULL DEFAULT '' COMMENT '快照：类型名称',
  `cards` int NOT NULL COMMENT '本批张数',
  `days_each` int NOT NULL COMMENT '每张卡密的天数',
  `hours_each` int NOT NULL DEFAULT '0' COMMENT '每张卡密的额外小时数',
  `unit_price` decimal(12,4) NOT NULL COMMENT '快照：单价（元/小时）',
  `amount` decimal(12,2) NOT NULL COMMENT '本批总扣款（元）',
  `remark` varchar(255) DEFAULT NULL COMMENT '批次备注',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '删除标记：1 删除，0 正常',
  `create_by` varchar(64) DEFAULT NULL COMMENT '创建人',
  `update_by` varchar(64) DEFAULT NULL COMMENT '更新人',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_id` (`batch_id`),
  KEY `idx_batch_agent_time` (`agent_id`,`create_time`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生成批次';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_ledger`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_ledger` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `agent_id` bigint NOT NULL COMMENT '代理商 ID',
  `amount` decimal(12,2) NOT NULL COMMENT '变动金额：正数入账，负数扣款',
  `balance_after` decimal(12,2) NOT NULL COMMENT '变动后余额',
  `biz_type` varchar(24) NOT NULL COMMENT '业务类型：generate 生成扣款 / refund 退款 / recharge 充值 / adjust 调整',
  `unit_price` decimal(12,4) NOT NULL DEFAULT '0.0000' COMMENT '当时单价',
  `ref` varchar(64) NOT NULL DEFAULT '' COMMENT '关联单号：批次号或订单号',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `operator` varchar(64) NOT NULL DEFAULT '' COMMENT '操作者：agent:账号 或 admin:账号',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_ledger_agent_time` (`agent_id`,`create_time`),
  KEY `idx_ledger_ref` (`ref`),
  KEY `idx_ledger_biz` (`biz_type`)
) ENGINE=InnoDB AUTO_INCREMENT=9 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='余额流水';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `trace_id` varchar(64) NOT NULL DEFAULT '' COMMENT '链路追踪 ID',
  `category` varchar(24) NOT NULL DEFAULT 'agent' COMMENT '日志分类：agent 代理商 / client 客户端',
  `action` varchar(32) NOT NULL COMMENT '动作：login / logout / generate / redeem / create-type 等',
  `level` varchar(12) NOT NULL DEFAULT 'info' COMMENT '级别：info / warn / error',
  `message` varchar(500) NOT NULL DEFAULT '' COMMENT '日志内容',
  `operator` varchar(64) NOT NULL DEFAULT '' COMMENT '操作者标识',
  `source_ip` varchar(64) NOT NULL DEFAULT '' COMMENT '来源 IP',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  KEY `idx_log_operator_time` (`operator`,`create_time`),
  KEY `idx_log_action` (`action`),
  KEY `idx_log_level` (`level`)
) ENGINE=InnoDB AUTO_INCREMENT=77 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作日志';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_recharge_code`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_recharge_code` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `code` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '充值码（区分大小写）',
  `amount` decimal(12,2) NOT NULL COMMENT '面额（元）',
  `status` varchar(16) NOT NULL DEFAULT 'unused' COMMENT 'unused/used/disabled',
  `agent_id` bigint DEFAULT NULL COMMENT '使用者代理 id',
  `for_agent_id` bigint DEFAULT NULL COMMENT '指定接收方（NULL=公开码）',
  `used_time` datetime DEFAULT NULL COMMENT '兑换时间',
  `expire_time` datetime DEFAULT NULL COMMENT '有效期，NULL=永久',
  `remark` varchar(255) DEFAULT NULL,
  `deleted` tinyint NOT NULL DEFAULT '0',
  `create_by` varchar(64) DEFAULT NULL,
  `update_by` varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`code`),
  KEY `idx_status` (`status`),
  KEY `idx_agent` (`agent_id`)
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='充值码';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_redeem_order`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_redeem_order` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '主键',
  `order_no` varchar(48) NOT NULL COMMENT '兑换单号：RD{yyyyMMddHHmmss}{8位十六进制}',
  `card_id` bigint NOT NULL COMMENT '卡密 ID',
  `card_code` varchar(64) NOT NULL COMMENT '卡密码（冗余，便于检索）',
  `card_type_id` bigint NOT NULL COMMENT '卡密类型 ID',
  `card_type_name` varchar(64) NOT NULL DEFAULT '' COMMENT '快照：类型名称',
  `agent_id` bigint NOT NULL COMMENT '归属代理商 ID',
  `machine_code` varchar(128) NOT NULL DEFAULT '' COMMENT '客户端机器码',
  `client_ip` varchar(64) NOT NULL DEFAULT '' COMMENT '客户端 IP',
  `result` varchar(16) NOT NULL DEFAULT 'ok' COMMENT '校验结果：ok 成功 / fail 失败',
  `message` varchar(255) DEFAULT NULL COMMENT '结果说明',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_redeem_order_no` (`order_no`),
  KEY `idx_redeem_card` (`card_id`),
  KEY `idx_redeem_agent_time` (`agent_id`,`create_time`),
  KEY `idx_redeem_machine` (`machine_code`)
) ENGINE=InnoDB AUTO_INCREMENT=17 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='兑换记录';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `agent_tier`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `agent_tier` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `level` int NOT NULL COMMENT '等级序号，1=最低',
  `name` varchar(64) NOT NULL COMMENT '档位名称',
  `code` varchar(32) NOT NULL DEFAULT '' COMMENT '英文缩写',
  `discount` decimal(4,2) NOT NULL COMMENT '折扣系数，0.50 = 五折',
  `max_batch` int NOT NULL DEFAULT '500' COMMENT '单批次最大张数',
  `can_create_type` tinyint NOT NULL DEFAULT '1' COMMENT '1=可自建卡型 0=仅用已有',
  `threshold` decimal(12,2) NOT NULL DEFAULT '0.00' COMMENT '升档门槛：累计充值金额',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_level` (`level`)
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='代理等级档位';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_ban`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_ban` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `type` varchar(16) NOT NULL DEFAULT 'hwid' COMMENT 'hwid/ip/user',
  `value` varchar(255) NOT NULL COMMENT 'hwid 或 ip 或 user_id',
  `reason` varchar(255) DEFAULT NULL,
  `expire_at` datetime DEFAULT NULL COMMENT 'NULL = 永久',
  `enabled` tinyint NOT NULL DEFAULT '1',
  `created_by` varchar(64) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_type_value` (`type`,`value`),
  KEY `idx_enabled` (`enabled`)
) ENGINE=InnoDB AUTO_INCREMENT=4 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='客户端黑名单';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_card_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_card_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `card_id` bigint DEFAULT NULL COMMENT '卡密 id',
  `card_code` varchar(64) DEFAULT NULL COMMENT '卡密码',
  `user_id` bigint DEFAULT NULL COMMENT '账号 id',
  `username` varchar(64) DEFAULT NULL COMMENT '账号名',
  `action` varchar(24) NOT NULL COMMENT 'login/logout/redeem/activate/unbind/ban/unban/deduct',
  `source` varchar(16) NOT NULL DEFAULT 'client' COMMENT 'client/admin/system',
  `ip` varchar(64) DEFAULT NULL,
  `machine_code` varchar(128) DEFAULT NULL,
  `mac` varchar(64) DEFAULT NULL COMMENT '客户端自报，可空',
  `region` varchar(64) DEFAULT NULL COMMENT '地区，可空',
  `detail` varchar(500) DEFAULT NULL COMMENT '说明/结果',
  `result` varchar(16) NOT NULL DEFAULT 'ok' COMMENT 'ok/fail',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_card` (`card_id`),
  KEY `idx_code` (`card_code`),
  KEY `idx_action` (`action`),
  KEY `idx_time` (`create_time`)
) ENGINE=InnoDB AUTO_INCREMENT=51 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='卡密操作日志';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_login_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_login_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint DEFAULT NULL,
  `username` varchar(64) DEFAULT NULL,
  `hwid` varchar(128) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `user_agent` varchar(255) DEFAULT NULL,
  `result` varchar(16) NOT NULL DEFAULT 'ok' COMMENT 'ok/fail',
  `message` varchar(255) DEFAULT NULL COMMENT '失败原因或备注',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_time` (`create_time`),
  KEY `idx_result` (`result`)
) ENGINE=InnoDB AUTO_INCREMENT=48 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='客户端登录日志';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_session`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_session` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` varchar(48) NOT NULL COMMENT '会话令牌',
  `user_id` bigint NOT NULL,
  `username` varchar(64) DEFAULT NULL,
  `hwid` varchar(128) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `user_agent` varchar(255) DEFAULT NULL,
  `card_id` bigint DEFAULT NULL COMMENT '当前使用的卡',
  `expire_at` datetime NOT NULL COMMENT '会话过期时间',
  `last_seen` datetime DEFAULT NULL COMMENT '最后心跳',
  `kicked` tinyint NOT NULL DEFAULT '0',
  `kick_reason` varchar(255) DEFAULT NULL,
  `env_report_at` datetime(6) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_session` (`session_id`),
  KEY `idx_user` (`user_id`),
  KEY `idx_hwid` (`hwid`),
  KEY `idx_expire` (`expire_at`)
) ENGINE=InnoDB AUTO_INCREMENT=18 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='客户端会话';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_unbind_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_unbind_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` bigint NOT NULL,
  `username` varchar(64) DEFAULT NULL,
  `hwid` varchar(128) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `result` varchar(16) NOT NULL COMMENT 'ok/fail',
  `message` varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_unbind_user` (`user_id`)
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='客户端解绑审计';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `client_user`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `client_user` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `username` varchar(64) NOT NULL COMMENT 'Neptune 登录用户名',
  `password` varchar(128) NOT NULL COMMENT 'BCrypt',
  `machine_code` varchar(128) DEFAULT '' COMMENT '绑定的设备指纹',
  `status` varchar(16) NOT NULL DEFAULT 'active' COMMENT 'active/banned',
  `ban_reason` varchar(255) DEFAULT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `last_login_time` datetime DEFAULT NULL,
  `last_login_ip` varchar(64) DEFAULT NULL,
  `last_heartbeat` datetime DEFAULT NULL COMMENT '客户端心跳时间',
  `last_heartbeat_ip` varchar(64) DEFAULT NULL COMMENT '最后心跳 IP',
  `register_ip` varchar(64) DEFAULT NULL,
  `remark` varchar(255) DEFAULT NULL,
  `deleted` tinyint NOT NULL DEFAULT '0',
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `expire_time` datetime DEFAULT NULL COMMENT '账号有效期（充值累加，心跳按它判定）',
  `super_password` varchar(128) DEFAULT NULL COMMENT '超级密码 BCrypt（改密用）',
  `unbind_count` int NOT NULL DEFAULT '0' COMMENT '已解绑次数',
  `last_unbind_time` datetime DEFAULT NULL COMMENT '最后一次解绑时间（冷却判定）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `username` (`username`),
  KEY `idx_machine` (`machine_code`),
  KEY `idx_status` (`status`)
) ENGINE=InnoDB AUTO_INCREMENT=12 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Neptune 客户端用户账号';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `platform_campaign`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `platform_campaign` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `name` varchar(64) NOT NULL,
  `discount` decimal(5,2) NOT NULL,
  `scope` varchar(16) NOT NULL DEFAULT 'all' COMMENT 'all/tier/agents',
  `scope_value` text,
  `start_time` datetime NOT NULL,
  `end_time` datetime NOT NULL,
  `enabled` tinyint NOT NULL DEFAULT '1',
  `note` varchar(255) DEFAULT NULL,
  `admin_id` bigint DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_time` (`start_time`,`end_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='限时折扣活动';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `platform_pricing_log`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `platform_pricing_log` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `old_price` decimal(12,4) NOT NULL,
  `new_price` decimal(12,4) NOT NULL,
  `effective_at` datetime NOT NULL,
  `admin_id` bigint NOT NULL,
  `admin_name` varchar(64) DEFAULT NULL,
  `note` varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=10 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='平台基准单价变更历史';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `risk_alert`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `risk_alert` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `rule` varchar(32) NOT NULL COMMENT 'multi_card/high_speed_switch/ip_spread/burst_register/brute_force/balance_anomaly',
  `level` varchar(8) NOT NULL DEFAULT 'medium' COMMENT 'high/medium/low',
  `subject` varchar(128) NOT NULL COMMENT 'machine_code 或 ip 或 agent',
  `detail` text,
  `handled` tinyint NOT NULL DEFAULT '0',
  `handled_by` bigint DEFAULT NULL,
  `handled_at` datetime DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_handled` (`handled`),
  KEY `idx_rule` (`rule`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='风控预警';
/*!40101 SET character_set_client = @saved_cs_client */;
DROP TABLE IF EXISTS `system_setting`;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `system_setting` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `k` varchar(64) NOT NULL COMMENT '配置键',
  `v` text COMMENT '配置值',
  `label` varchar(128) DEFAULT NULL COMMENT '中文说明',
  `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `k` (`k`)
) ENGINE=InnoDB AUTO_INCREMENT=30 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='系统设置';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;



-- Client trial and login guard (2026-12-16)
-- Additive upgrade; application startup applies the same upgrade automatically.
SET NAMES utf8mb4;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='disabled_by_agent_id')=0, 'ALTER TABLE agent_card ADD COLUMN disabled_by_agent_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='disabled_by_admin_id')=0, 'ALTER TABLE agent_card ADD COLUMN disabled_by_admin_id BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_locked')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_locked TINYINT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_reason')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_reason VARCHAR(255) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_by')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_by VARCHAR(32) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='agent_card' AND column_name='login_guard_reset_at')=0, 'ALTER TABLE agent_card ADD COLUMN login_guard_reset_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS client_trial_grant (
hwid VARCHAR(128) NOT NULL PRIMARY KEY,
user_id BIGINT NOT NULL UNIQUE,
expire_at DATETIME(6) NOT NULL,
created_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS client_login_guard_event (
id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
user_id BIGINT NOT NULL,
card_id BIGINT NOT NULL,
logged_at DATETIME(6) NOT NULL,
KEY idx_guard_card_time(card_id,logged_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_login_guard_lock (
user_id BIGINT NOT NULL,
card_id BIGINT NOT NULL,
created_at DATETIME(6) NOT NULL,
PRIMARY KEY(user_id,card_id),
KEY idx_guard_lock_card(card_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_login_guard_audit (
id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
card_id BIGINT NOT NULL,
user_id BIGINT NULL,
action VARCHAR(32) NOT NULL,
actor VARCHAR(80) NOT NULL,
reason VARCHAR(255) NULL,
created_at DATETIME(6) NOT NULL,
KEY idx_guard_audit_card(card_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO system_setting(k,v,label) VALUES('auth_trial_enabled','false','启用设备一次性试用') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_trial_minutes','30','试用时长（分钟，1-1440）') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_login_guard_enabled','false','启用每小时登录频率封卡') ON DUPLICATE KEY UPDATE k=VALUES(k);

INSERT INTO system_setting(k,v,label) VALUES('auth_login_guard_max_per_hour','10','每张卡滚动一小时最大登录次数（1-10000）') ON DUPLICATE KEY UPDATE k=VALUES(k);
INSERT INTO system_setting(k,v,label) VALUES('security_client_hash_enforce','0','客户端发布包哈希校验') ON DUPLICATE KEY UPDATE k=VALUES(k);

-- Durable manual card lock identity, independent of automatic login-frequency locks.
CREATE TABLE IF NOT EXISTS client_manual_card_lock (
    user_id BIGINT NOT NULL,
    card_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY(user_id,card_id),
    KEY idx_manual_lock_card(card_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Backfill only presently provable agent-ban identities; detached hardware has no inferred owner.
INSERT IGNORE INTO client_manual_card_lock(user_id,card_id,created_at)
SELECT u.id,c.id,CURRENT_TIMESTAMP(6)
FROM agent_card c JOIN client_user u
  ON c.user_id=u.id OR (c.user_id IS NULL AND c.machine_code=u.machine_code AND c.machine_code<>'')
WHERE c.deleted=0 AND u.deleted=0 AND c.status='disabled'
  AND c.disabled_by='agent-ban' AND COALESCE(c.login_guard_locked,0)=0;

-- 内核 _EPROCESS 布局表（按 ntkrnlmp.pdb 的 GUID+Age 索引；数据由后端启动时从 classpath:kernel_layouts.json 导入）
CREATE TABLE IF NOT EXISTS kernel_layout (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  guid CHAR(32) NOT NULL,
  image_age INT NOT NULL,
  pdb_name VARCHAR(32) NOT NULL DEFAULT 'ntkrnlmp.pdb',
  eprocess_size INT NOT NULL,
  pid INT NOT NULL,
  vm INT NOT NULL,
  section_base INT NOT NULL,
  create_time INT NOT NULL,
  full_size INT NOT NULL DEFAULT 0,
  instance INT NOT NULL DEFAULT 0,
  instance_size INT NOT NULL DEFAULT 0,
  working_set INT NOT NULL,
  working_set_width INT NOT NULL DEFAULT 0,
  support_kind VARCHAR(16) NOT NULL DEFAULT 'full',
  enabled TINYINT NOT NULL DEFAULT 1,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_kernel_layout_guid_age (guid, image_age)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 客户端运行库完整性策略 + 上报（2026-12-17，见 sql/migrations/20261217a_client_integrity.sql）
CREATE TABLE IF NOT EXISTS client_integrity_policy (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  file_name VARCHAR(128) NOT NULL,
  mode VARCHAR(16) NOT NULL DEFAULT 'report',
  allow_unknown TINYINT NOT NULL DEFAULT 1,
  hashes TEXT NULL,
  note VARCHAR(255) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  updated_by VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_integrity_policy_file (file_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_integrity_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NULL,
  session_id VARCHAR(128) NULL,
  hwid VARCHAR(128) NULL,
  file_name VARCHAR(128) NOT NULL,
  found_hash VARCHAR(64) NULL,
  kind VARCHAR(32) NOT NULL,
  detail VARCHAR(512) NULL,
  proof_ok TINYINT NOT NULL DEFAULT 1,
  ip VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  KEY idx_integrity_log_user (user_id, created_at),
  KEY idx_integrity_log_file (file_name, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_env_rule (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  match_type VARCHAR(24) NOT NULL,
  pattern VARCHAR(128) NOT NULL,
  label VARCHAR(128) NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  auto_delete TINYINT NOT NULL DEFAULT 0,
  note VARCHAR(255) NULL,
  created_at DATETIME(6) NOT NULL,
  updated_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_env_rule_type_pattern (match_type, pattern)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_env_report (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NULL,
  session_id VARCHAR(128) NULL,
  username VARCHAR(64) NULL,
  hwid VARCHAR(128) NULL,
  ip VARCHAR(64) NULL,
  items MEDIUMTEXT NULL,
  items_sha CHAR(64) NULL,
  hit_count INT NOT NULL DEFAULT 0,
  exempt_hits INT NOT NULL DEFAULT 0,
  banned TINYINT NOT NULL DEFAULT 0,
  whitelisted TINYINT NOT NULL DEFAULT 0,
  proof_ok TINYINT NOT NULL DEFAULT 1,
  self_sha256 CHAR(64) NULL,
  delete_receipt MEDIUMTEXT NULL,
  created_at DATETIME(6) NOT NULL,
  KEY idx_env_report_user (user_id, created_at),
  KEY idx_env_report_hwid (hwid, created_at),
  KEY idx_env_report_sha (user_id, hwid, items_sha, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS client_env_whitelist (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  hwid VARCHAR(128) NOT NULL,
  rule_id BIGINT NULL,
  rule_type VARCHAR(24) NOT NULL DEFAULT '',
  rule_pattern VARCHAR(128) NOT NULL DEFAULT '',
  note VARCHAR(255) NULL,
  created_by VARCHAR(64) NULL,
  created_at DATETIME(6) NOT NULL,
  UNIQUE KEY uk_env_whitelist_scope (hwid, rule_type, rule_pattern)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
