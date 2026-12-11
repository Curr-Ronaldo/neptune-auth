package com.neptune.auth.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 客户端版本发布（自动更新）。
 *
 * <p>一次发布 = 一个发布包（exe/zip）+ 版本号 + 更新说明 + 强制策略。
 * 客户端启动时拿 /client/version 返回的 latest/sha256/download_url 与自己版本比对。
 */
@TableName("client_release")
public class ClientRelease {

    @TableId(type = IdType.AUTO)
    private Long id;
    /** 版本号，1.0.3 这种逐段数字比较，不用字符串比 */
    private String version;
    /** stable / beta */
    private String channel;
    private String fileName;
    private Long fileSize;
    /** 小写 hex，客户端下载后校验 */
    private String sha256;
    /** Gitee 附件直链 */
    private String downloadUrl;
    /** Gitee release id，便于后台清理附件 */
    private Long giteeReleaseId;
    private String changelog;
    /** 1 = 强制更新 */
    private Integer forceUpdate;
    /** 低于此版本必须更新 */
    private String minVersion;
    /** 0 草稿 / 1 已发布 / 2 已下线 */
    private Integer status;
    private Long downloadCount;
    private String createBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }
    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }
    public String getDownloadUrl() { return downloadUrl; }
    public void setDownloadUrl(String downloadUrl) { this.downloadUrl = downloadUrl; }
    public Long getGiteeReleaseId() { return giteeReleaseId; }
    public void setGiteeReleaseId(Long giteeReleaseId) { this.giteeReleaseId = giteeReleaseId; }
    public String getChangelog() { return changelog; }
    public void setChangelog(String changelog) { this.changelog = changelog; }
    public Integer getForceUpdate() { return forceUpdate; }
    public void setForceUpdate(Integer forceUpdate) { this.forceUpdate = forceUpdate; }
    public String getMinVersion() { return minVersion; }
    public void setMinVersion(String minVersion) { this.minVersion = minVersion; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Long getDownloadCount() { return downloadCount; }
    public void setDownloadCount(Long downloadCount) { this.downloadCount = downloadCount; }
    public String getCreateBy() { return createBy; }
    public void setCreateBy(String createBy) { this.createBy = createBy; }
    public LocalDateTime getCreateTime() { return createTime; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
    public LocalDateTime getUpdateTime() { return updateTime; }
    public void setUpdateTime(LocalDateTime updateTime) { this.updateTime = updateTime; }
    public Integer getDeleted() { return deleted; }
    public void setDeleted(Integer deleted) { this.deleted = deleted; }
}
