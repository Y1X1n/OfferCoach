package com.offercoach.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import com.offercoach.common.error.BizException;
import com.offercoach.common.error.ErrorCode;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * 管理端 baseUrl 校验：仅 https，本机地址允许 http；沿用旧 Key 时主机守卫按生效 baseUrl 判定且 fail-closed。
 */
class AiRuntimeConfigServiceTest {

    private static final AiRuntimeConfigService.ToolSwitches TOOLS =
            new AiRuntimeConfigService.ToolSwitches(true, true, true, true, true, "stella");

    @Test
    void acceptsHttpsAndTrimsTrailingSlash() {
        assertEquals(
                "https://api.deepseek.com/v1",
                AiRuntimeConfigService.validateBaseUrl(" https://api.deepseek.com/v1/ ", false));
    }

    @Test
    void allowsHttpForLocalhostAndLoopbackOnly() {
        assertEquals(
                "http://127.0.0.1:8080/v1", AiRuntimeConfigService.validateBaseUrl("http://127.0.0.1:8080/v1", true));
        assertEquals("http://localhost:8000", AiRuntimeConfigService.validateBaseUrl("http://localhost:8000", true));
        BizException exception = assertThrows(
                BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("http://api.example.com/v1", false));
        assertEquals(ErrorCode.VALIDATION_FAILED, exception.errorCode());
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("https://127.0.0.1/v1", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("https://10.0.0.1/v1", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("https://127.0.0.2/v1", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("https://0.0.0.0/v1", false));
    }

    @Test
    void rejectsUnsupportedSchemeAndMalformedUrl() {
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("ftp://example.com/v1", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("api.deepseek.com/v1", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl("https://", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl(" ", false));
        assertThrows(BizException.class, () -> AiRuntimeConfigService.validateBaseUrl(null, false));
    }

    @Test
    void detectsNonPublicAddressesWithoutDns() throws UnknownHostException {
        for (String literal : new String[] {
            "127.0.0.2",
            "10.0.0.1",
            "172.16.1.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.100.100.200",
            "100.64.0.1",
            "0.0.0.0",
            "198.18.0.1",
            "198.51.100.9",
            "203.0.113.9",
            "224.0.0.1",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "::1"
        }) {
            assertTrue(
                    AiRuntimeConfigService.isNonPublicAddress(InetAddress.getByName(literal)),
                    literal + " should be non-public");
        }
        assertFalse(AiRuntimeConfigService.isNonPublicAddress(InetAddress.getByName("8.8.8.8")));
        assertFalse(AiRuntimeConfigService.isNonPublicAddress(InetAddress.getByName("2001:4860:4860::8888")));
    }

    @Test
    void rejectsHostChangeWhenStoredBaseUrlIsNullAndEnvKeyWouldBeReused() {
        // 迁移初始行 base_url=NULL 时实际生效的是环境变量默认网关 + 环境变量 Key，必须按生效域名比较
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = null;
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://evil.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertEquals(ErrorCode.VALIDATION_FAILED, exception.errorCode());
        assertTrue(exception.details().get("fields").toString().contains("apiKey"));
        assertTrue(jdbc.updates.isEmpty());
    }

    @Test
    void rejectsHostChangeWhenRowMissingAndEnvBaseUrlInUse() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.rowPresent = false;
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://evil.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertTrue(jdbc.updates.isEmpty());
    }

    @Test
    void allowsSavingSameHostAsEnvDefaultWhenRowMissing() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.rowPresent = false;
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        service.update(1L, true, "https://env-gateway.example.com:8443/v2", "deepseek-chat", null, null, false, TOOLS);

        assertEquals(1, jdbc.updates.size());
        assertEquals("https://env-gateway.example.com:8443/v2", jdbc.updates.getFirst()[1]);
    }

    @Test
    void rejectsHostChangeWhenStoredBaseUrlDiffers() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = "https://gateway.example.com/v1";
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://evil.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertEquals(ErrorCode.VALIDATION_FAILED, exception.errorCode());
        assertTrue(jdbc.updates.isEmpty());
    }

    @Test
    void allowsSameHostWhenReusingKey() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = "https://gateway.example.com/v1";
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        service.update(1L, true, "https://gateway.example.com/v2", "deepseek-chat", null, null, false, TOOLS);

        assertEquals(1, jdbc.updates.size());
        assertEquals("https://gateway.example.com/v2", jdbc.updates.getFirst()[1]);
    }

    @Test
    void allowsHostChangeWhenNewApiKeySubmitted() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = "https://old.example.com/v1";
        AiProperties properties = permissiveProperties();
        properties.setSecret("unit-test-secret");
        AiRuntimeConfigService service = service(jdbc, properties);

        service.update(1L, true, "https://new.example.com/v1", "deepseek-chat", null, "sk-new", false, TOOLS);

        assertEquals(1, jdbc.updates.size());
        Object[] args = jdbc.updates.getFirst();
        assertEquals("https://new.example.com/v1", args[1]);
        assertTrue(args[2].toString().startsWith("v1:"));
    }

    @Test
    void failsClosedWhenConfigReadFailsDuringUpdate() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.readFailure = new DataAccessResourceFailureException("db down");
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        BizException exception = assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://gateway.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertEquals(ErrorCode.INTERNAL_ERROR, exception.errorCode());
        assertTrue(jdbc.updates.isEmpty());
    }

    @Test
    void rejectsWhenEffectiveBaseUrlIsBlankAndNoKeySubmitted() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = null;
        AiProperties properties = permissiveProperties();
        properties.setBaseUrl("");
        AiRuntimeConfigService service = service(jdbc, properties);

        assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://gateway.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertTrue(jdbc.updates.isEmpty());
    }

    @Test
    void rejectsWhenStoredBaseUrlHostCannotBeParsed() {
        StubJdbcTemplate jdbc = new StubJdbcTemplate();
        jdbc.baseUrl = "://not-a-url";
        AiRuntimeConfigService service = service(jdbc, permissiveProperties());

        assertThrows(
                BizException.class,
                () -> service.update(
                        1L, true, "https://gateway.example.com/v1", "deepseek-chat", null, null, false, TOOLS));

        assertTrue(jdbc.updates.isEmpty());
    }

    private static AiRuntimeConfigService service(StubJdbcTemplate jdbc, AiProperties properties) {
        return new AiRuntimeConfigService(jdbc, properties, new SecretCipher(properties));
    }

    private static AiProperties permissiveProperties() {
        AiProperties properties = new AiProperties();
        // 测试只验证主机守卫，不触发真实 DNS；私网校验本身由 validateBaseUrl/isNonPublicAddress 用例覆盖。
        properties.setAllowPrivateHosts(true);
        properties.setBaseUrl("https://env-gateway.example.com/v1");
        properties.setApiKey("sk-env");
        return properties;
    }

    private static final class StubJdbcTemplate extends JdbcTemplate {

        private final List<Object[]> updates = new ArrayList<>();
        private String baseUrl;
        private String apiKeyCipher;
        private boolean rowPresent = true;
        private RuntimeException readFailure;

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper) {
            if (readFailure != null) {
                throw readFailure;
            }
            if (!rowPresent) {
                return List.of();
            }
            ResultSet resultSet = mock(ResultSet.class, invocation -> {
                if ("getString".equals(invocation.getMethod().getName())) {
                    String column = invocation.getArgument(0);
                    if ("base_url".equals(column)) {
                        return baseUrl;
                    }
                    if ("api_key_cipher".equals(column)) {
                        return apiKeyCipher;
                    }
                }
                return RETURNS_DEFAULTS.answer(invocation);
            });
            try {
                return List.of(rowMapper.mapRow(resultSet, 0));
            } catch (SQLException exception) {
                throw new DataRetrievalFailureException("模拟结果集映射失败", exception);
            }
        }

        @Override
        public int update(String sql, Object... args) {
            updates.add(args);
            return 1;
        }
    }
}
