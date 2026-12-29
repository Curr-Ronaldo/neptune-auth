package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.KernelLayout;
import com.neptune.auth.mapper.KernelLayoutMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内核 _EPROCESS 布局：客户端按 GUID+Age 取单条记录，不再随客户端版本重编内置表。
 * 表结构见 sql/migrations/20261216c_kernel_layout.sql。
 */
@Service
public class KernelLayoutService {

    private static final Logger log = LoggerFactory.getLogger(KernelLayoutService.class);
    private static final int CLIENT_UPLOAD_LIMIT = 5;
    private static final long CLIENT_UPLOAD_WINDOW_MS = 10 * 60_000L;

    private final KernelLayoutMapper mapper;
    private final ConcurrentHashMap<String, Deque<Long>> clientUploads = new ConcurrentHashMap<>();

    public KernelLayoutService(KernelLayoutMapper mapper) {
        this.mapper = mapper;
    }

    /** GET /api/v1/client/kernel-layout?guid=..&age=.. */
    public Map<String, Object> lookup(String rawGuid, int age) {
        String guid = normalizeGuid(rawGuid);
        if (age <= 0) {
            throw new BusinessException("age 必须大于 0", 400);
        }
        KernelLayout row = mapper.selectOne(new LambdaQueryWrapper<KernelLayout>()
                .eq(KernelLayout::getGuid, guid)
                .eq(KernelLayout::getImageAge, age)
                .eq(KernelLayout::getEnabled, 1)
                .last("LIMIT 1"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("found", row != null);
        if (row != null) {
            out.put("guid", row.getGuid());
            out.put("age", row.getImageAge());
            out.put("pdb_name", row.getPdbName() == null ? "" : row.getPdbName());
            out.put("eprocess_size", nz(row.getEprocessSize()));
            out.put("pid", nz(row.getPid()));
            out.put("vm", nz(row.getVm()));
            out.put("section_base", nz(row.getSectionBase()));
            out.put("create_time", nz(row.getCreateTime()));
            // 与 kernel_layouts.inc 一致：working_set 是 Instance + WorkingSet 的合成值。
            out.put("working_set", nz(row.getInstance()) + nz(row.getWorkingSet()));
            out.put("support_kind", row.getSupportKind() == null ? "legacy" : row.getSupportKind());
        }
        return out;
    }

    /** 管理端列表/搜索（q 匹配 guid 或 pdb_name）。 */
    public List<KernelLayout> list(String query) {
        LambdaQueryWrapper<KernelLayout> wrapper = new LambdaQueryWrapper<>();
        if (query != null && !query.isBlank()) {
            String q = query.trim();
            wrapper.and(w -> w.like(KernelLayout::getGuid, q.toUpperCase(Locale.ROOT))
                    .or().like(KernelLayout::getPdbName, q));
        }
        wrapper.orderByDesc(KernelLayout::getUpdatedAt);
        return mapper.selectList(wrapper);
    }

    /**
     * 新增或按 GUID+Age 更新一条记录。
     * 字段名同时接受 snake_case 与 KernelLayoutProbe/tools/kernel_layouts.json 的 PascalCase。
     */
    @Transactional
    public KernelLayout upsert(Map<String, Object> body) {
        if (body == null) {
            throw new BusinessException("请求体不能为空", 400);
        }
        String guid = normalizeGuid(str(body, "guid"));
        int age = requiredInt(body, "image_age", "imageAge");
        if (age <= 0) {
            throw new BusinessException("image_age 必须大于 0", 400);
        }
        KernelLayout row = find(guid, age);
        boolean insert = row == null;
        if (insert) {
            row = new KernelLayout();
            row.setCreatedAt(LocalDateTime.now());
        }
        fill(body, row);
        row.setUpdatedAt(LocalDateTime.now());
        if (insert) {
            mapper.insert(row);
        } else {
            mapper.updateById(row);
        }
        return row;
    }

    /**
     * 客户端自动适配后上传：只插入不覆盖，新记录直接启用。
     * 入口走 /api/v1/client/** 请求签名，不需要账号登录。
     */
    @Transactional
    public Map<String, Object> uploadFromClient(Map<String, Object> body, String hwid, String ip) {
        if (body == null) {
            throw new BusinessException("请求体不能为空", 400);
        }
        String guid = normalizeGuid(str(body, "guid"));
        int age = requiredInt(body, "image_age", "imageAge");
        if (age <= 0) {
            throw new BusinessException("image_age 必须大于 0", 400);
        }
        limitClientUpload(hwid, ip);
        KernelLayout existing = find(guid, age);
        if (existing != null) {
            return uploadResult(false, true, existing);
        }
        KernelLayout row = new KernelLayout();
        fill(body, row);
        row.setEnabled(1);
        LocalDateTime now = LocalDateTime.now();
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        try {
            mapper.insert(row);
        } catch (DataIntegrityViolationException e) {
            KernelLayout raced = find(guid, age);
            if (raced != null) {
                return uploadResult(false, true, raced);
            }
            throw e;
        }
        log.info("kernel layout uploaded by client guid={} age={} hwid={} ip={} size={} pid={} vm={} working_set={}",
                row.getGuid(), row.getImageAge(), hwid, ip, row.getEprocessSize(), row.getPid(),
                row.getVm(), row.getWorkingSet());
        return uploadResult(true, false, row);
    }

    private KernelLayout find(String guid, int age) {
        return mapper.selectOne(new LambdaQueryWrapper<KernelLayout>()
                .eq(KernelLayout::getGuid, guid)
                .eq(KernelLayout::getImageAge, age)
                .last("LIMIT 1"));
    }

    private void limitClientUpload(String hwid, String ip) {
        String key = (hwid != null && !hwid.isBlank()) ? hwid.trim() : "ip:" + (ip == null ? "" : ip);
        if (key.length() > 128) {
            key = key.substring(0, 128);
        }
        Deque<Long> times = clientUploads.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (times) {
            long now = System.currentTimeMillis();
            while (!times.isEmpty() && now - times.peekFirst() > CLIENT_UPLOAD_WINDOW_MS) {
                times.pollFirst();
            }
            if (times.size() >= CLIENT_UPLOAD_LIMIT) {
                throw new BusinessException("内核布局上传过于频繁，请稍后再试", 429);
            }
            times.addLast(now);
        }
    }

    private Map<String, Object> uploadResult(boolean inserted, boolean existed, KernelLayout row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("inserted", inserted);
        out.put("existed", existed);
        out.put("guid", row.getGuid());
        out.put("age", row.getImageAge());
        return out;
    }

    private void fill(Map<String, Object> body, KernelLayout row) {
        String guid = normalizeGuid(str(body, "guid"));
        int age = requiredInt(body, "image_age", "imageAge");
        if (age <= 0) {
            throw new BusinessException("image_age 必须大于 0", 400);
        }
        int eprocessSize = requiredInt(body, "eprocess_size", "EprocessSize");
        int pid = requiredInt(body, "pid", "Pid");
        int vm = requiredInt(body, "vm", "Vm");
        int sectionBase = requiredInt(body, "section_base", "SectionBase");
        int createTime = requiredInt(body, "create_time", "CreateTime");
        int workingSet = requiredInt(body, "working_set", "WorkingSet");
        int instance = optionalInt(body, 0, "instance", "Instance");
        if (eprocessSize <= 0 || vm <= 0 || workingSet <= 0) {
            throw new BusinessException("eprocess_size/vm/working_set 必须大于 0", 400);
        }
        if (pid <= 0 || sectionBase <= 0 || createTime <= 0 || instance < 0) {
            throw new BusinessException("pid/section_base/create_time 必须大于 0，instance 不能为负", 400);
        }
        if ((long) pid + 8 > eprocessSize || (long) sectionBase + 8 > eprocessSize ||
                (long) createTime + 8 > eprocessSize ||
                (long) vm + instance + workingSet + 8 > eprocessSize) {
            throw new BusinessException("偏移越界：字段超出 eprocess_size", 400);
        }
        String supportKind = strDefault(body, "full", "support_kind", "supportKind");
        if (!"full".equalsIgnoreCase(supportKind) && !"legacy".equalsIgnoreCase(supportKind)) {
            throw new BusinessException("support_kind 必须是 full 或 legacy", 400);
        }
        row.setGuid(guid);
        row.setImageAge(age);
        row.setPdbName(strDefault(body, "ntkrnlmp.pdb", "pdb_name", "pdbName"));
        row.setEprocessSize(eprocessSize);
        row.setPid(pid);
        row.setVm(vm);
        row.setSectionBase(sectionBase);
        row.setCreateTime(createTime);
        row.setFullSize(optionalInt(body, 0, "full_size", "FullSize"));
        row.setInstance(instance);
        row.setInstanceSize(optionalInt(body, 0, "instance_size", "InstanceSize"));
        row.setWorkingSet(workingSet);
        row.setWorkingSetWidth(optionalInt(body, 8, "working_set_width", "WorkingSetWidth"));
        row.setSupportKind(supportKind.toLowerCase(Locale.ROOT));
        Integer enabled = optionalInt(body, 1, "enabled");
        row.setEnabled(enabled != null && enabled == 0 ? 0 : 1);
    }

    /** 批量导入（body 里的 records 数组，字段格式同 tools/kernel_layouts.json）。 */
    @Transactional
    public int importRecords(List<Map<String, Object>> records) {
        if (records == null || records.isEmpty()) {
            throw new BusinessException("records 不能为空", 400);
        }
        int count = 0;
        for (Map<String, Object> record : records) {
            if (record == null) {
                continue;
            }
            upsert(record);
            count++;
        }
        return count;
    }

    public void delete(Long id) {
        if (id == null || mapper.deleteById(id) == 0) {
            throw new BusinessException("记录不存在", 404);
        }
    }

    private static String normalizeGuid(String raw) {
        String guid = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!guid.matches("[0-9A-F]{32}")) {
            throw new BusinessException("guid 必须是 32 位十六进制", 400);
        }
        return guid;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    private static String str(Map<String, Object> body, String key) {
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value).trim();
    }

    private static String strDefault(Map<String, Object> body, String fallback, String... keys) {
        for (String key : keys) {
            String value = str(body, key);
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        return fallback;
    }

    private static int requiredInt(Map<String, Object> body, String... keys) {
        Integer value = optionalInt(body, null, keys);
        if (value == null) {
            throw new BusinessException("缺少字段：" + keys[0], 400);
        }
        return value;
    }

    private static Integer optionalInt(Map<String, Object> body, Integer fallback, String... keys) {
        for (String key : keys) {
            Object raw = body.get(key);
            if (raw == null) {
                continue;
            }
            if (raw instanceof Number number) {
                return number.intValue();
            }
            String text = String.valueOf(raw).trim();
            if (text.isEmpty()) {
                continue;
            }
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException e) {
                throw new BusinessException("字段不是整数：" + key, 400);
            }
        }
        return fallback;
    }
}
