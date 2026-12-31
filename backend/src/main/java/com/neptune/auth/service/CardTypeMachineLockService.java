package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.AgentCardType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * 卡密类型「一机一次」限制：卡型开启 once_per_machine 后，
 * 同一台机器（machine_code）只能成功激活一次该类型的卡密，
 * 换账号或新注册账号同样受限（限制按机器维度，不按账号）。
 *
 * <p>占用记录以（卡型, 机器）为主键存入 card_type_machine_lock；
 * 激活时先占用，激活事务失败回滚时占用记录一并回滚。</p>
 */
@Service
public class CardTypeMachineLockService {

    private final JdbcTemplate jdbc;

    public CardTypeMachineLockService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 校验并占用当前机器在该卡型下的唯一激活名额。
     * 卡型未开启开关或机器码为空时直接放行；同一张卡重试激活不拦截，
     * 该机器已被其他卡占用则抛出业务异常。
     */
    public void claim(AgentCardType type, String machineCode, Long cardId, Long userId) {
        if (type == null || type.getOncePerMachine() == null || type.getOncePerMachine() != 1) {
            return;
        }
        String machine = normalize(machineCode);
        if (machine.isEmpty()) {
            return;
        }

        // 开关打开前该机器已经成功激活过同类型卡密的，同样算已用过（按历史卡记录判断）
        Integer used = jdbc.queryForObject(
                "SELECT COUNT(*) FROM agent_card WHERE card_type_id=? AND deleted=0 " +
                        "AND activated_time IS NOT NULL AND id<>? AND UPPER(TRIM(machine_code))=?",
                Integer.class, type.getId(), cardId == null ? 0L : cardId, machine);
        if (used != null && used > 0) {
            throw new BusinessException("该类型卡密每台机器只能激活一次，此机器已激活过该类型卡密");
        }

        int inserted = jdbc.update(
                "INSERT IGNORE INTO card_type_machine_lock (card_type_id, machine_code, card_id, user_id, created_at) " +
                        "VALUES (?, ?, ?, ?, ?)",
                type.getId(), machine, cardId, userId, Timestamp.valueOf(LocalDateTime.now()));
        if (inserted == 1) {
            return;
        }
        // 并发下被其他请求抢先占用：锁定读最新记录，确认归属
        List<Long> owners = jdbc.query(
                "SELECT card_id FROM card_type_machine_lock WHERE card_type_id=? AND machine_code=? FOR UPDATE",
                (rs, i) -> {
                    long v = rs.getLong(1);
                    return rs.wasNull() ? null : v;
                },
                type.getId(), machine);
        Long owner = owners.isEmpty() ? null : owners.get(0);
        if (owner != null && owner.equals(cardId)) {
            return;
        }
        throw new BusinessException("该类型卡密每台机器只能激活一次，此机器已激活过该类型卡密");
    }

    private static String normalize(String machineCode) {
        return machineCode == null ? "" : machineCode.trim().toUpperCase(Locale.ROOT);
    }
}
