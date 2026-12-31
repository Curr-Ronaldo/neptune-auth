package com.neptune.auth.service;

import com.neptune.auth.common.BusinessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;

/**
 * 账号登录失败计数 / 账号锁定（封禁账号，不封 IP）。
 *
 * <p>规则（默认值，可在管理端「账号安全」配置调整）：</p>
 * <ul>
 *   <li>单账号在窗口内密码错误 ≥ 阈值 → 锁定该账号（默认 1 小时）</li>
 *   <li>锁定期间登录直接被拒（423），不进入 BCrypt；成功后清零</li>
 *   <li>重复锁定按次数升级：1h → 6h → 24h</li>
 * </ul>
 *
 * <p>状态存库（{@code account_login_lock}），重启不丢、多实例共享。</p>
 */
@Service
public class AgentLoginLockService {

    /** 默认值：10 分钟窗口 5 次失败 → 锁 1 小时 */
    public static final int DEFAULT_WINDOW_SECONDS = 600;
    public static final int DEFAULT_THRESHOLD = 5;
    public static final int DEFAULT_LOCK_MINUTES = 60;

    private final JdbcTemplate jdbc;

    public AgentLoginLockService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 是否处于登录锁定；返回剩余秒数，未锁返回 0 */
    public long lockedSeconds(String accountType, long accountId) {
        try {
            Long until = jdbc.query(
                    "SELECT locked_until FROM account_login_lock WHERE account_type=? AND account_id=?",
                    (rs, i) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).getTime(),
                    accountType, accountId).stream().findFirst().orElse(null);
            if (until == null) return 0;
            long left = (until - System.currentTimeMillis()) / 1000;
            return Math.max(0, left);
        } catch (Exception e) {
            return 0;
        }
    }

    /** 是否已锁定（快速判断） */
    public boolean isLocked(String accountType, long accountId) {
        return lockedSeconds(accountType, accountId) > 0;
    }

    /**
     * 记录一次密码失败并判断是否触发锁定。
     *
     * @return 本次是否触发了新的锁定
     */
    public boolean recordFailure(String accountType, long accountId, int threshold, int windowSeconds,
                                 int lockMinutes) {
        try {
            int t = Math.max(1, threshold);
            int w = Math.max(1, windowSeconds);
            int m = Math.max(1, lockMinutes);

            LocalDateTime now = LocalDateTime.now();
            LocalDateTime windowStart = now.minusSeconds(w);

            Integer recent = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM account_login_attempt " +
                            "WHERE account_type=? AND account_id=? AND success=0 AND created_at >= ?",
                    Integer.class, accountType, accountId, Timestamp.valueOf(windowStart));
            int fails = (recent == null ? 0 : recent) + 1;

            jdbc.update("INSERT INTO account_login_attempt (account_type, account_id, success, created_at) " +
                    "VALUES (?, ?, 0, ?)", accountType, accountId, Timestamp.valueOf(now));

            if (fails >= t) {
                // 锁定；累计次数决定时长
                Integer count = jdbc.queryForObject(
                        "SELECT lock_count FROM account_login_lock WHERE account_type=? AND account_id=?",
                        Integer.class, accountType, accountId);
                int n = (count == null ? 0 : count) + 1;
                int minutes = n == 1 ? m : n == 2 ? m * 6 : m * 24;
                jdbc.update("INSERT INTO account_login_lock (account_type, account_id, locked_until, lock_count, updated_at) " +
                                "VALUES (?, ?, ?, ?, ?) " +
                                "ON DUPLICATE KEY UPDATE locked_until=VALUES(locked_until), lock_count=VALUES(lock_count), updated_at=VALUES(updated_at)",
                        accountType, accountId, Timestamp.valueOf(now.plusMinutes(minutes)), n, Timestamp.valueOf(now));

                // 清掉本次窗口内的失败记录，避免下一次立刻再次触发
                jdbc.update("DELETE FROM account_login_attempt WHERE account_type=? AND account_id=? AND created_at >= ?",
                        accountType, accountId, Timestamp.valueOf(windowStart));
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** 登录成功：清掉失败计数 */
    public void recordSuccess(String accountType, long accountId) {
        try {
            jdbc.update("DELETE FROM account_login_attempt WHERE account_type=? AND account_id=?",
                    accountType, accountId);
        } catch (Exception ignored) {
        }
    }

    /** 管理端手动解除锁定；也清掉累计次数 */
    public void unlock(String accountType, long accountId) {
        try {
            jdbc.update("DELETE FROM account_login_lock WHERE account_type=? AND account_id=?",
                    accountType, accountId);
            jdbc.update("DELETE FROM account_login_attempt WHERE account_type=? AND account_id=?",
                    accountType, accountId);
        } catch (Exception ignored) {
        }
    }

    /** 抛出给调用方：账号被锁定 */
    public BusinessException lockedException(long seconds) {
        long mins = Math.max(1, (seconds + 59) / 60);
        BusinessException e = new BusinessException(
                "登录失败次数过多，账号已临时锁定，请 " + mins + " 分钟后再试", 423);
        return e;
    }

    // ══ 管理端查询 / 解封 ════════════════════════════════════════

    /** 当前处于锁定状态的账号列表（含剩余秒数、累计次数、用户名） */
    public java.util.List<java.util.Map<String, Object>> listLocks() {
        java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
        try {
            jdbc.query("SELECT account_type, account_id, locked_until, lock_count FROM account_login_lock " +
                            "WHERE locked_until > NOW() ORDER BY locked_until DESC",
                    rs -> {
                        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                        String type = rs.getString("account_type");
                        long id = rs.getLong("account_id");
                        m.put("account_type", type);
                        m.put("account_id", id);
                        m.put("username", usernameOf(type, id));
                        m.put("locked_until", rs.getTimestamp("locked_until").getTime());
                        m.put("remaining_seconds", Math.max(0,
                                (rs.getTimestamp("locked_until").getTime() - System.currentTimeMillis()) / 1000));
                        m.put("lock_count", rs.getInt("lock_count"));
                        out.add(m);
                    });
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 最近的登录失败记录（按时间倒序） */
    public java.util.List<java.util.Map<String, Object>> listAttempts(int limit) {
        java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
        int n = Math.min(Math.max(1, limit), 200);
        try {
            jdbc.query("SELECT account_type, account_id, success, created_at FROM account_login_attempt " +
                            "ORDER BY created_at DESC LIMIT " + n,
                    rs -> {
                        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
                        String type = rs.getString("account_type");
                        long id = rs.getLong("account_id");
                        m.put("account_type", type);
                        m.put("account_id", id);
                        m.put("username", usernameOf(type, id));
                        m.put("success", rs.getInt("success"));
                        m.put("created_at", rs.getTimestamp("created_at").getTime());
                        out.add(m);
                    });
        } catch (Exception ignored) {
        }
        return out;
    }

    private String usernameOf(String accountType, long id) {
        try {
            String table = "admin".equals(accountType) ? "admin" : "agent";
            return jdbc.query("SELECT username FROM " + table + " WHERE id=?",
                    (rs, i) -> rs.getString(1), id).stream().findFirst().orElse("#" + id);
        } catch (Exception e) {
            return "#" + id;
        }
    }
}
