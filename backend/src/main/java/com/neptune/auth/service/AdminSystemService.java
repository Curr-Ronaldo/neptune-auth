package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.Admin;
import com.neptune.auth.domain.entity.AdminAuditLog;
import com.neptune.auth.mapper.AdminAuditLogMapper;
import com.neptune.auth.mapper.AdminMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端系统模块：管理员账号、操作审计、系统设置、公告。
 */
@Service
public class AdminSystemService {

    private final AdminMapper adminMapper;
    private final AdminAuditLogMapper auditMapper;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminSystemService(AdminMapper adminMapper, AdminAuditLogMapper auditMapper) {
        this.adminMapper = adminMapper;
        this.auditMapper = auditMapper;
    }

    // ══ 管理员账号 ════════════════════════════════════════════════

    public Map<String, Object> admins() {
        List<Admin> all = adminMapper.selectList(
                new LambdaQueryWrapper<Admin>().orderByAsc(Admin::getId));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Admin a : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("username", a.getUsername());
            m.put("role", a.getRole());
            m.put("enabled", a.getEnabled());
            m.put("last_login_time", a.getLastLoginTime());
            m.put("last_login_ip", a.getLastLoginIp());
            m.put("create_time", a.getCreateTime());
            items.add(m);
        }
        return Map.of("items", items);
    }

    public Map<String, Object> createAdmin(String username, String password, String role) {
        if (username == null || !username.trim().matches("[a-zA-Z0-9_]{6,32}")) {
            throw new BusinessException("用户名只能包含字母、数字、下划线，6-32 位");
        }
        if (password == null || password.length() < 6) {
            throw new BusinessException("密码至少 6 位");
        }
        Long exists = adminMapper.selectCount(new LambdaQueryWrapper<Admin>()
                .eq(Admin::getUsername, username.trim()));
        if (exists != null && exists > 0) {
            throw new BusinessException("用户名已存在");
        }

        Admin a = new Admin();
        a.setUsername(username.trim());
        a.setPassword(encoder.encode(password));
        a.setRole(role == null || role.isBlank() ? "operator" : role);
        a.setEnabled(1);
        a.setDeleted(0);
        adminMapper.insert(a);

        return Map.of("ok", true, "id", a.getId());
    }

    public Map<String, Object> updateAdmin(Long id, String role, Integer enabled) {
        Admin a = adminMapper.selectById(id);
        if (a == null) throw new BusinessException("管理员不存在", 404);
        if (role != null && !role.isBlank()) a.setRole(role);
        if (enabled != null) a.setEnabled(enabled);
        adminMapper.updateById(a);
        return Map.of("ok", true);
    }

    public Map<String, Object> deleteAdmin(Long id, Long currentAdminId) {
        if (id.equals(currentAdminId)) {
            throw new BusinessException("不能删除当前登录的账号");
        }
        Admin a = adminMapper.selectById(id);
        if (a == null) throw new BusinessException("管理员不存在", 404);
        Long count = adminMapper.selectCount(new LambdaQueryWrapper<Admin>()
                .eq(Admin::getEnabled, 1));
        if (count != null && count <= 1) {
            throw new BusinessException("至少保留一个启用的管理员");
        }
        a.setDeleted(1);
        adminMapper.updateById(a);
        return Map.of("ok", true);
    }

    // ══ 操作审计 ══════════════════════════════════════════════════

    /** 写一条审计 */
    public void audit(Long adminId, String adminName, String action, String target,
                      String before, String after, String ip) {
        try {
            AdminAuditLog log = new AdminAuditLog();
            log.setAdminId(adminId);
            log.setAdminName(adminName);
            log.setAction(action);
            log.setTarget(target);
            log.setBeforeValue(before);
            log.setAfterValue(after);
            log.setIp(ip);
            auditMapper.insert(log);
        } catch (Exception ignored) {
            // 审计失败不阻断业务
        }
    }

    public Map<String, Object> auditLogs(int page, int pageSize, String keyword) {
        LambdaQueryWrapper<AdminAuditLog> qw = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String k = keyword.trim();
            qw.and(w -> w.like(AdminAuditLog::getAdminName, k)
                    .or().like(AdminAuditLog::getAction, k)
                    .or().like(AdminAuditLog::getTarget, k));
        }
        qw.orderByDesc(AdminAuditLog::getId);

        var p = auditMapper.selectPage(
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, pageSize), qw);

        List<Map<String, Object>> items = new ArrayList<>();
        for (AdminAuditLog l : p.getRecords()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getId());
            m.put("admin_name", l.getAdminName());
            m.put("action", l.getAction());
            m.put("target", l.getTarget());
            m.put("before_value", l.getBeforeValue());
            m.put("after_value", l.getAfterValue());
            m.put("ip", l.getIp());
            m.put("create_time", l.getCreateTime());
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        return out;
    }
}
