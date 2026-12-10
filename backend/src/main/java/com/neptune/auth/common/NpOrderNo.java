package com.neptune.auth.common;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * 兑换/充值单号：RD + yyyyMMddHHmmss + 8 位随机十六进制。
 *
 * 与 RedeemService 里那份实现等价，抽出来给新的充值流程复用，
 * 不动 RedeemService 自己的私有实现（那边保持原样，减少回归面）。
 */
public final class NpOrderNo {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();
    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT);

    private NpOrderNo() {
    }

    public static String next() {
        byte[] buf = new byte[4];
        RANDOM.nextBytes(buf);
        StringBuilder sb = new StringBuilder(24);
        sb.append("RD").append(LocalDateTime.now().format(FMT));
        for (byte b : buf) {
            int v = b & 0xFF;
            sb.append(Character.toLowerCase(HEX[v >>> 4])).append(Character.toLowerCase(HEX[v & 0x0F]));
        }
        return sb.toString();
    }
}
