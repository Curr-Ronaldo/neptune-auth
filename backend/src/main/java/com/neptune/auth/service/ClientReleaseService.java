package com.neptune.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.neptune.auth.common.BusinessException;
import com.neptune.auth.domain.entity.ClientRelease;
import com.neptune.auth.mapper.ClientReleaseMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端版本发布。
 *
 * <p>设计取舍（2026-12 定稿）：
 * <ul>
 *   <li>服务端**不承接上传**：发布包由作者自己传到 Gitee / 自建 / CDN，面板只登记直链；
 *       原因是走 Cloudflare 传大包会 524（免费版单请求 100 秒）。</li>
 *   <li>登记时服务端把直链下载一遍算 sha256 / size 入库，保证客户端校验用的 hash 与登记一致。</li>
 *   <li>渠道（gitee / self / cdn …）由 {@link ReleaseChannelService} 按优先级决策，
 *       某个渠道挂了就停用，客户端无感切换。</li>
 * </ul>
 */
@Service
public class ClientReleaseService {

    private static final Logger log = LoggerFactory.getLogger(ClientReleaseService.class);

    private static final long MAX_BYTES = 200L * 1024 * 1024;   // 发布包上限 200MB

    private final ClientReleaseMapper mapper;
    private final ReleaseChannelService channelService;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public ClientReleaseService(ClientReleaseMapper mapper, ReleaseChannelService channelService) {
        this.mapper = mapper;
        this.channelService = channelService;
    }

    // ══ 查询 ══════════════════════════════════════════════════════

    public Map<String, Object> list(int page, int pageSize, String channel) {
        LambdaQueryWrapper<ClientRelease> qw = new LambdaQueryWrapper<ClientRelease>()
                .orderByDesc(ClientRelease::getCreateTime)
                .orderByDesc(ClientRelease::getId);
        if (channel != null && !channel.isBlank()) {
            qw.eq(ClientRelease::getChannel, channel.trim());
        }
        Page<ClientRelease> p = mapper.selectPage(new Page<>(page, pageSize), qw);
        List<Map<String, Object>> items = new ArrayList<>();
        for (ClientRelease r : p.getRecords()) {
            items.add(view(r));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", p.getTotal());
        out.put("page", page);
        out.put("page_size", pageSize);
        ClientRelease cur = current();
        out.put("current_version", cur == null ? null : cur.getVersion());
        out.put("current_channel", cur == null ? null : cur.getChannel());
        return out;
    }

    /** 客户端视角的当前版本：按渠道优先级取第一个启用渠道的当前版本 */
    public ClientRelease current() {
        return channelService.currentForClient();
    }

    // ══ 登记 / 上线 / 下线 / 删除 ═══════════════════════════════════

    /**
     * 按直链登记一个版本：服务端下载一遍算 sha256 / size 后入库，并置为该渠道当前版本。
     */
    public Map<String, Object> registerByUrl(String version, String channel, String downloadUrl,
                                             String changelog, int forceUpdate, String minVersion,
                                             String operator) {
        return registerByUrl(version, channel, downloadUrl, changelog, forceUpdate, minVersion,
                operator, null, null);
    }

    /**
     * 按直链登记（可带客户端算好的 sha256 / size）。
     *
     * <p>带了 sha256 就**不再下载整包**：只发一个 HEAD 拿 Content-Length 核对大小，
     * 省掉服务器 25MB 下载（发布包大时那一趟要十几秒到几分钟）。
     * sha256 由发布脚本本地算，和登记值一起入库，客户端校验用的就是它。
     */
    public Map<String, Object> registerByUrl(String version, String channel, String downloadUrl,
                                             String changelog, int forceUpdate, String minVersion,
                                             String operator, String providedSha256, Long providedSize) {
        String ver = version == null ? "" : version.trim();
        if (!ver.matches("\\d+(\\.\\d+){1,3}")) {
            throw new BusinessException("版本号格式应为 1.0.8 这样（1~4 段数字）");
        }
        String url = downloadUrl == null ? "" : downloadUrl.trim();
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new BusinessException("下载直链必须以 http:// 或 https:// 开头");
        }
        String ch = channel == null || channel.isBlank() ? "gitee" : channel.trim();
        Long exists = mapper.selectCount(new LambdaQueryWrapper<ClientRelease>()
                .eq(ClientRelease::getVersion, ver).eq(ClientRelease::getChannel, ch));
        if (exists != null && exists > 0) {
            throw new BusinessException("渠道 " + ch + " 下版本 " + ver + " 已存在");
        }

        String sha;
        long size;
        String hint = providedSha256 == null ? "" : providedSha256.trim().toLowerCase();
        if (!hint.isEmpty()) {
            // 脚本已经把 sha256 算好了：只 HEAD 一次核对大小，不下载整包
            if (!hint.matches("[0-9a-f]{64}")) {
                throw new BusinessException("sha256 必须是 64 位十六进制");
            }
            long headLen = headContentLength(url);
            if (providedSize != null && providedSize > 0 && headLen > 0 && headLen != providedSize) {
                throw new BusinessException("直链文件大小(" + headLen + ")与登记值(" + providedSize + ")不一致");
            }
            sha = hint;
            size = providedSize != null && providedSize > 0 ? providedSize : (headLen > 0 ? headLen : 0);
            if (size > MAX_BYTES) {
                throw new BusinessException("发布包不能超过 200MB");
            }
        } else {
            byte[] bytes;
            try {
                HttpRequest get = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(300))
                        .GET()
                        .build();
                HttpResponse<byte[]> resp = http.send(get, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                    throw new BusinessException("下载直链失败：HTTP " + resp.statusCode());
                }
                bytes = resp.body();
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                throw new BusinessException("下载直链失败：" + e.getMessage());
            }
            if (bytes == null || bytes.length == 0) {
                throw new BusinessException("直链内容为空");
            }
            if (bytes.length > MAX_BYTES) {
                throw new BusinessException("发布包不能超过 200MB");
            }
            sha = sha256Hex(bytes);
            size = bytes.length;
        }

        String fileName = url.substring(url.lastIndexOf('/') + 1);
        if (fileName.isBlank()) {
            fileName = "Neptune-" + ver + ".exe";
        }
        mapper.purgeDeleted(ver, ch);   // 清掉同版本的历史软删除行，避免撞唯一键
        ClientRelease r = new ClientRelease();
        r.setVersion(ver);
        r.setChannel(ch);
        r.setFileName(fileName);
        r.setFileSize(size);
        r.setSha256(sha);
        r.setDownloadUrl(url);
        r.setChangelog(changelog);
        r.setForceUpdate(forceUpdate == 1 ? 1 : 0);
        r.setMinVersion(minVersion == null || minVersion.isBlank() ? null : minVersion.trim());
        r.setStatus(1);
        r.setDownloadCount(0L);
        r.setCreateBy(operator);
        mapper.insert(r);
        retroOffline(r.getId(), ch);
        // 登记时就带强制标记的，也要把同渠道旧版本的强制取消（互斥）
        if (r.getForceUpdate() != null && r.getForceUpdate() == 1) {
            clearForceOthers(r.getId(), ch);
        }
        log.info("版本登记成功 version={} channel={} size={} sha={} url={}",
                ver, ch, size, sha, url);
        return view(r);
    }

    /**
     * 切换某个版本的「强制更新」开关（1=强制，0=可选）。
     *
     * <p>强制更新是**互斥**的：同一渠道下只有一个版本能带这个标记。
     * 1.0.4 是强制、上传 1.0.5 后再把 1.0.5 设为强制，1.0.4 的标记必须自动取消 ——
     * 否则后台会同时挂两个「强制」，而且回滚到 1.0.4 时会毫无征兆地把用户强制降级。
     */
    public void setForceUpdate(Long id, int forceUpdate) {
        ClientRelease r = mapper.selectById(id);
        if (r == null || (r.getDeleted() != null && r.getDeleted() == 1)) {
            throw new IllegalArgumentException("版本不存在");
        }
        int value = forceUpdate == 1 ? 1 : 0;
        ClientRelease patch = new ClientRelease();
        patch.setId(id);
        patch.setForceUpdate(value);
        mapper.updateById(patch);
        if (value == 1) {
            clearForceOthers(id, r.getChannel());
        }
    }

    /** 把某个历史版本重新设为该渠道当前版本（渠道级回滚） */
    public void setCurrent(Long id) {
        ClientRelease r = mustGet(id);
        r.setStatus(1);
        mapper.updateById(r);
        retroOffline(id, r.getChannel());
        // 回滚到的版本本身带强制标记时，同样要保证同渠道只有它一个
        if (r.getForceUpdate() != null && r.getForceUpdate() == 1) {
            clearForceOthers(id, r.getChannel());
        }
    }

    public void offline(Long id) {
        ClientRelease r = mustGet(id);
        r.setStatus(2);
        mapper.updateById(r);
    }

    public void delete(Long id) {
        mustGet(id);
        mapper.deleteById(id);
    }

    // ══ 工具 ═══════════════════════════════════════════════════════

    /** 同一渠道只保留一个 status=1（当前版本） */
    private void retroOffline(Long keepId, String channel) {
        for (ClientRelease other : mapper.selectList(new LambdaQueryWrapper<ClientRelease>()
                .eq(ClientRelease::getChannel, channel).eq(ClientRelease::getStatus, 1))) {
            if (!other.getId().equals(keepId)) {
                other.setStatus(2);
                mapper.updateById(other);
            }
        }
    }

    /**
     * 强制更新互斥：把同渠道里除 keepId 之外的「强制更新」全部清成可选。
     * 一条 UPDATE 搞定，不做逐行读改写。
     */
    private void clearForceOthers(Long keepId, String channel) {
        if (keepId == null || channel == null || channel.isBlank()) {
            return;
        }
        ClientRelease patch = new ClientRelease();
        patch.setForceUpdate(0);
        mapper.update(patch, new LambdaQueryWrapper<ClientRelease>()
                .eq(ClientRelease::getChannel, channel)
                .eq(ClientRelease::getForceUpdate, 1)
                .ne(ClientRelease::getId, keepId));
    }

    private ClientRelease mustGet(Long id) {
        ClientRelease r = mapper.selectById(id);
        if (r == null) {
            throw new BusinessException("版本记录不存在");
        }
        return r;
    }

    private Map<String, Object> view(ClientRelease r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("version", r.getVersion());
        m.put("channel", r.getChannel());
        m.put("file_name", r.getFileName());
        m.put("file_size", r.getFileSize());
        m.put("sha256", r.getSha256());
        m.put("download_url", r.getDownloadUrl());
        m.put("changelog", r.getChangelog());
        m.put("force_update", r.getForceUpdate());
        m.put("min_version", r.getMinVersion());
        m.put("status", r.getStatus());
        m.put("download_count", r.getDownloadCount());
        m.put("create_by", r.getCreateBy());
        m.put("create_time", r.getCreateTime());
        return m;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 语义化版本比较：1.2.10 > 1.2.9 */
    public static int compareVersion(String a, String b) {
        if (a == null) a = "0";
        if (b == null) b = "0";
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            long l = i < x.length ? parsePart(x[i]) : 0;
            long r = i < y.length ? parsePart(y[i]) : 0;
            if (l != r) {
                return Long.compare(l, r);
            }
        }
        return 0;
    }

    private static long parsePart(String s) {
        String digits = s.replaceAll("[^0-9]", "");
        try {
            return digits.isEmpty() ? 0 : Long.parseLong(digits);
        } catch (Exception e) {
            return 0;
        }
    }

    /** HEAD 一次拿 Content-Length；拿不到返回 -1（不阻断登记） */
    private long headContentLength(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() < 200 || resp.statusCode() >= 400) {
                throw new BusinessException("直链不可访问：HTTP " + resp.statusCode());
            }
            return resp.headers().firstValueAsLong("content-length").orElse(-1L);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("HEAD 直链失败（继续登记）：{}", e.toString());
            return -1L;
        }
    }

    /** 客户端下载计数（粗略统计，失败也无所谓） */
    public void countDownload(Long id) {        ClientRelease r = mapper.selectById(id);
        if (r != null) {
            r.setDownloadCount((r.getDownloadCount() == null ? 0L : r.getDownloadCount()) + 1);
            r.setUpdateTime(LocalDateTime.now());
            mapper.updateById(r);
        }
    }
}
