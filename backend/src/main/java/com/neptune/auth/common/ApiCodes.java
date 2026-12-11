package com.neptune.auth.common;

/**
 * 客户端错误码：客户端按 code 分支，而不是匹配中文文案。
 *
 * 与 docs/P0-1_逐文件diff.md §0.6 一一对应。
 */
public final class ApiCodes {

    // 签名相关
    public static final String SIG_MISSING = "sig_missing";
    public static final String SIG_BAD = "sig_bad";
    public static final String TS_SKEW = "ts_skew";
    public static final String SEQ_REGRESS = "seq_regress";

    // 挑战应答
    public static final String NONCE_REQUIRED = "nonce_required";
    public static final String NONCE_UNKNOWN = "nonce_unknown";
    public static final String NONCE_USED = "nonce_used";

    // 载荷加密层
    public static final String ENC_BAD = "enc_bad";

    // 封禁
    public static final String BANNED = "banned";

    // 到期
    public static final String EXPIRED = "expired";

    // 设备
    public static final String DEVICE_MISMATCH = "device_mismatch";
    /** 设备变更且 IP 也变了：需要解绑（自助扣时长 / 找代理免费） */
    public static final String UNBIND_REQUIRED = "unbind_required";

    // 传输层（由软降级路径使用，服务端只负责下发语义）
    public static final String CERT_UNPINNED = "cert_unpinned";

    private ApiCodes() {
    }
}
