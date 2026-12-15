package com.offercoach.ai.tools.http;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * multipart/form-data 请求体构造：工具客户端与内部服务网关共用，避免两处重复实现。
 *
 * <p>字段名、文件名与 Content-Type 均来自调用方/用户输入，拼进 multipart 头前必须清洗：
 * 剥离 CR/LF、引号、分号与控制字符，文件名只保留 basename，Content-Type 只接受安全字符，
 * 避免 CRLF 头部注入或拼出额外的表单字段头。</p>
 */
public final class MultipartBody {

    private static final String BOUNDARY_PREFIX = "----ocAiMultipart";
    private static final String DEFAULT_NAME = "field";
    private static final String DEFAULT_FILE_NAME = "file";
    private static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";
    private static final int MAX_NAME_LENGTH = 128;
    private static final int MAX_FILE_NAME_LENGTH = 200;
    private static final Pattern SAFE_CONTENT_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+");

    private MultipartBody() {}

    public static Body of(List<Part> parts) {
        String boundary = BOUNDARY_PREFIX + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Part part : parts) {
            StringBuilder header = new StringBuilder();
            header.append("--").append(boundary).append("\r\n");
            header.append("Content-Disposition: form-data; name=\"")
                    .append(sanitizeName(part.name()))
                    .append('"');
            if (part.fileName() != null) {
                header.append("; filename=\"")
                        .append(sanitizeFileName(part.fileName()))
                        .append('"');
            }
            header.append("\r\n");
            String contentType = sanitizeContentType(part.contentType());
            if (contentType != null) {
                header.append("Content-Type: ").append(contentType).append("\r\n");
            }
            header.append("\r\n");
            out.writeBytes(header.toString().getBytes(StandardCharsets.UTF_8));
            out.writeBytes(part.content());
            out.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        out.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return new Body(out.toByteArray(), "multipart/form-data; boundary=" + boundary);
    }

    private static String sanitizeName(String name) {
        if (name == null) {
            return DEFAULT_NAME;
        }
        String cleaned = stripUnsafeHeaderChars(name).trim();
        return cleaned.isEmpty() ? DEFAULT_NAME : truncate(cleaned, MAX_NAME_LENGTH);
    }

    /**
     * 文件名只保留 basename（同时兼容 / 与 \ 分隔符），并剥离会破坏头结构的字符。
     */
    private static String sanitizeFileName(String fileName) {
        String normalized = fileName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String baseName = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        String cleaned = stripUnsafeHeaderChars(baseName).trim();
        return cleaned.isEmpty() ? DEFAULT_FILE_NAME : truncate(cleaned, MAX_FILE_NAME_LENGTH);
    }

    private static String stripUnsafeHeaderChars(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char ch = value.charAt(index);
            if (ch == '"' || ch == ';' || ch == '\\' || ch < 0x20 || ch == 0x7F) {
                continue;
            }
            builder.append(ch);
        }
        return builder.toString();
    }

    /**
     * Content-Type 只接受 {@code type/subtype} 形式的安全字符；不合法时回退为二进制流，不原样拼接。
     */
    private static String sanitizeContentType(String contentType) {
        if (contentType == null) {
            return null;
        }
        String trimmed = contentType.trim();
        return SAFE_CONTENT_TYPE.matcher(trimmed).matches() ? trimmed : DEFAULT_CONTENT_TYPE;
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    /**
     * 单个表单字段；fileName 与 contentType 仅用于文件字段。
     */
    public record Part(String name, String fileName, String contentType, byte[] content) {}

    /**
     * 构造结果：请求体字节与 Content-Type。
     */
    public record Body(byte[] bytes, String contentType) {}
}
