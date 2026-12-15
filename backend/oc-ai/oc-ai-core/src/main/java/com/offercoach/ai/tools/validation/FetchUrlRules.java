package com.offercoach.ai.tools.validation;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 抓取 URL 的合法性校验（纵深防御）。
 *
 * <p>成员与 oc-app 的两道关卡共用：内部抓取服务执行前、编排层调用前。
 * 只允许 http/https、必须含 host、不得内嵌用户名密码、不得指向本机/私网/云元数据地址。</p>
 *
 * <p>这里只做基于字面量的判定，不做 DNS 解析：解析在抓取方（工具服务）侧进行，
 * 本侧解析既不能代表抓取方的网络视图，又会把用户可控的主机名变成请求线程上的阻塞调用。
 * 因此对「主机名解析到私网」这一类的最终拦截由抓取侧负责，本侧负责把字面量地址全部挡掉。</p>
 */
public final class FetchUrlRules {

    public static final int MAX_URL_LENGTH = 8192;

    private static final Pattern DECIMAL_LABEL = Pattern.compile("\\d+");

    /** 云元数据/内部服务常用主机名；字面量之外的第二道拦截。 */
    private static final String[] BLOCKED_HOST_SUFFIXES = {"localhost", "local", "internal", "metadata.google.internal"
    };

    private FetchUrlRules() {}

    /**
     * 校验并返回去除首尾空白后的 URL；不合法时抛 {@link IllegalArgumentException}。
     */
    public static String requireValid(String raw) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("URL 不能为空");
        }
        if (value.length() > MAX_URL_LENGTH) {
            throw new IllegalArgumentException("URL 过长");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("URL 不是合法的地址", exception);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalArgumentException("仅支持 http/https 链接");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("URL 缺少主机名");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("URL 不允许携带用户名或密码");
        }
        String normalizedHost = normalizeHost(stripBrackets(host));
        if (normalizedHost.isEmpty() || isBlockedHostName(normalizedHost) || isNonPublicLiteral(normalizedHost)) {
            throw new IllegalArgumentException("不允许抓取本机或元数据地址");
        }
        return value;
    }

    private static String stripBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    /**
     * 主机归一化：转小写并去掉尾点，拦截 {@code localhost.}、{@code metadata.google.internal.} 这类写法。
     */
    private static String normalizeHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '.') {
            end--;
        }
        return value.substring(0, end);
    }

    private static boolean isBlockedHostName(String host) {
        for (String suffix : BLOCKED_HOST_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 字面量地址判定：IPv4 私网/保留段（含非标准写法）、IPv6 环回/链路本地/唯一本地/映射地址。
     */
    static boolean isNonPublicLiteral(String host) {
        String normalized = normalizeHost(stripBrackets(host));
        if (normalized.isEmpty()) {
            return true;
        }
        if (normalized.indexOf(':') >= 0) {
            return isNonPublicIpv6(normalized);
        }
        if (normalized.indexOf('%') >= 0) {
            return true;
        }
        if (isNumericHost(normalized)) {
            return isNonPublicIpv4Literal(normalized);
        }
        return false;
    }

    /**
     * 主机是否形似 IPv4 字面量（十进制、八进制、十六进制或省略段写法）；
     * 例如 {@code 127.1}、{@code 2130706433}、{@code 0177.0.0.1}、{@code 0x7f.0.0.1} 都算，普通域名不算。
     */
    private static boolean isNumericHost(String host) {
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (label.isEmpty()) {
                // 连续点等非法点分形式按字面量处理，交给解析失败路径拒绝
                return true;
            }
            boolean decimal = DECIMAL_LABEL.matcher(label).matches();
            boolean hex =
                    label.length() >= 2 && label.charAt(0) == '0' && (label.charAt(1) == 'x' || label.charAt(1) == 'X');
            if (!decimal && !hex) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNonPublicIpv4Literal(String host) {
        byte[] bytes = parseIpv4Literal(host);
        if (bytes == null) {
            // 形似 IPv4 却无法解析的形式（如 0x7g.0.0.1、连续点）一律拒绝
            return true;
        }
        return isNonPublicIpv4(bytes);
    }

    /**
     * 按 inet_aton 兼容语义解析 IPv4 字面量：1~4 段十进制/八进制（前导 0）/十六进制（0x）写法。
     * 解析失败返回 null。{@code 0177.0.0.1} 按八进制解析为 127.0.0.1，避免被当成公网 177.x。
     */
    private static byte[] parseIpv4Literal(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length < 1 || parts.length > 4) {
            return null;
        }
        long[] values = new long[parts.length];
        for (int index = 0; index < parts.length; index++) {
            Long parsed = parseIpv4Part(parts[index]);
            if (parsed == null) {
                return null;
            }
            values[index] = parsed;
        }
        long address = 0L;
        for (int index = 0; index < parts.length - 1; index++) {
            if (values[index] > 0xFFL) {
                return null;
            }
            address = (address << 8) | values[index];
        }
        int lastBits = 8 * (5 - parts.length);
        long last = values[parts.length - 1];
        if (last < 0 || last >= (1L << lastBits)) {
            return null;
        }
        address = (address << lastBits) | last;
        return new byte[] {(byte) (address >>> 24), (byte) (address >>> 16), (byte) (address >>> 8), (byte) address};
    }

    private static Long parseIpv4Part(String part) {
        if (part.isEmpty()) {
            return null;
        }
        try {
            if (part.length() >= 2 && part.charAt(0) == '0' && (part.charAt(1) == 'x' || part.charAt(1) == 'X')) {
                String digits = part.substring(2);
                if (digits.isEmpty() || digits.length() > 8) {
                    return null;
                }
                return Long.parseLong(digits, 16);
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                if (part.length() > 12) {
                    return null;
                }
                return Long.parseLong(part.substring(1), 8);
            }
            if (part.length() > 10) {
                return null;
            }
            return Long.parseLong(part, 10);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static boolean isNonPublicIpv4(byte[] bytes) {
        int first = bytes[0] & 0xFF;
        int second = bytes[1] & 0xFF;
        int third = bytes[2] & 0xFF;
        if (first == 0 || first == 10 || first == 127 || first >= 224) {
            // 0/8 本网络、10/8 私网、127/8 环回、224/4 组播、240/4 保留与广播
            return true;
        }
        if (first == 169 && second == 254) {
            // 169.254.0.0/16 链路本地，含 169.254.169.254 云元数据
            return true;
        }
        if (first == 172 && second >= 16 && second <= 31) {
            return true;
        }
        if (first == 192 && second == 168) {
            return true;
        }
        if (first == 100 && second >= 64 && second <= 127) {
            // 100.64.0.0/10 CGNAT
            return true;
        }
        if (first == 192 && second == 0) {
            // 192.0.0.0/24 IETF 协议分配、192.0.2.0/24 文档段
            return true;
        }
        if (first == 198 && (second == 18 || second == 19 || second == 51)) {
            return true;
        }
        return first == 203 && second == 0 && third == 113;
    }

    private static boolean isNonPublicIpv6(String host) {
        String value = host;
        int scope = value.indexOf('%');
        if (scope >= 0) {
            value = value.substring(0, scope);
        }
        if (value.isEmpty() || !isIpv6LiteralChars(value)) {
            return true;
        }
        InetAddress address;
        try {
            address = InetAddress.getByName(value);
        } catch (UnknownHostException exception) {
            // 带冒号却无法解析为 IPv6 的主机一律拒绝，避免非标准写法落到后续链路
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            return isNonPublicIpv4(bytes);
        }
        if (bytes.length != 16) {
            return true;
        }
        return isNonPublicIpv6Bytes(bytes);
    }

    private static boolean isIpv6LiteralChars(String value) {
        for (int index = 0; index < value.length(); index++) {
            char ch = value.charAt(index);
            boolean hex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
            if (!hex && ch != ':' && ch != '.') {
                return false;
            }
        }
        return true;
    }

    /**
     * 按 16 字节归一结果判断 IPv6 非公网地址：未指定、环回、IPv4 映射/兼容地址、
     * 唯一本地 fc00::/7、链路本地 fe80::/10、废弃站点本地 fec0::/10 与组播 ff00::/8。
     */
    private static boolean isNonPublicIpv6Bytes(byte[] bytes) {
        if (isZero(bytes, 0, 10)) {
            int byte10 = bytes[10] & 0xFF;
            int byte11 = bytes[11] & 0xFF;
            if (byte10 == 0 && byte11 == 0) {
                if (isZero(bytes, 12, 16)) {
                    // :: 未指定地址
                    return true;
                }
                // ::a.b.c.d IPv4 兼容地址（含 ::127.0.0.1），按内嵌 IPv4 判断
                return isNonPublicIpv4(new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]});
            }
            if (byte10 == 0xFF && byte11 == 0xFF) {
                // ::ffff:a.b.c.d IPv4 映射地址
                return isNonPublicIpv4(new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]});
            }
        }
        int first = bytes[0] & 0xFF;
        int second = bytes[1] & 0xFF;
        if ((first & 0xFE) == 0xFC) {
            // fc00::/7 唯一本地地址
            return true;
        }
        if (first == 0xFE && (second & 0xC0) == 0x80) {
            // fe80::/10 链路本地
            return true;
        }
        if (first == 0xFE && (second & 0xC0) == 0xC0) {
            // fec0::/10 站点本地（已废弃，仍不可公网路由）
            return true;
        }
        return first == 0xFF;
    }

    private static boolean isZero(byte[] bytes, int from, int to) {
        for (int index = from; index < to; index++) {
            if (bytes[index] != 0) {
                return false;
            }
        }
        return true;
    }
}
