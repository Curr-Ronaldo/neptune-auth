-- 卡密类型「每台机器仅激活一次」开关（测试卡防多拍）
-- 全部为新增字段与新增表，不改动现有数据。

ALTER TABLE agent_card_type
    ADD COLUMN once_per_machine TINYINT NOT NULL DEFAULT 0
        COMMENT '1=开启：同一台机器只能激活一次该类型卡密（换账号/新注册账号同样受限）';

-- 机器+卡型 唯一占用表：记录某台机器已成功激活过该卡型的第一张卡
CREATE TABLE IF NOT EXISTS card_type_machine_lock (
    card_type_id BIGINT       NOT NULL,
    machine_code VARCHAR(128) NOT NULL,
    card_id      BIGINT       NULL,
    user_id      BIGINT       NULL,
    created_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (card_type_id, machine_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='卡密类型一机一次占用记录';
