package com.offercoach.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.offercoach.ai.AiRuntimeConfigService.AiRuntimeSettings;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * 管理端连通性探测与对话调用一样必须复查网关地址，防止 probe 成为绕过 SSRF 复查的入口。
 */
class OpenAiCompatibleProviderTest {

    @Test
    void probeRejectsUnsafeGatewayBeforeHttpCall() {
        AiRuntimeConfigService runtimeConfig = mock(AiRuntimeConfigService.class);
        String baseUrl = "http://127.0.0.1:9999/v1";
        when(runtimeConfig.current())
                .thenReturn(new AiRuntimeSettings(
                        true, baseUrl, "sk-test", "deepseek-chat", "deepseek-chat", Duration.ofSeconds(1), 16, 0.0));
        when(runtimeConfig.isSafeRuntimeUrl(baseUrl)).thenReturn(false);
        OpenAiCompatibleProvider provider =
                new OpenAiCompatibleProvider(runtimeConfig, mock(ObjectMapper.class), mock(AiCallGuard.class));

        assertThatThrownBy(() -> provider.probe("sys", "user", Duration.ofSeconds(1)))
                .isInstanceOf(AiUnavailableException.class)
                .hasMessageContaining("不安全");
        verify(runtimeConfig).isSafeRuntimeUrl(baseUrl);
    }

    @Test
    void probeRejectsWhenDisabledOrMissingKey() {
        AiRuntimeConfigService runtimeConfig = mock(AiRuntimeConfigService.class);
        when(runtimeConfig.current())
                .thenReturn(new AiRuntimeSettings(
                        false,
                        "https://api.deepseek.com/v1",
                        "sk-test",
                        "deepseek-chat",
                        "deepseek-chat",
                        Duration.ofSeconds(1),
                        16,
                        0.0));
        OpenAiCompatibleProvider provider =
                new OpenAiCompatibleProvider(runtimeConfig, mock(ObjectMapper.class), mock(AiCallGuard.class));

        assertThatThrownBy(() -> provider.probe("sys", "user", Duration.ofSeconds(1)))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void providerIsUnavailableWithoutRuntimeSettings() {
        AiRuntimeConfigService runtimeConfig = mock(AiRuntimeConfigService.class);
        when(runtimeConfig.current())
                .thenReturn(new AiRuntimeSettings(
                        true,
                        "https://api.deepseek.com/v1",
                        "",
                        "deepseek-chat",
                        "deepseek-chat",
                        Duration.ofSeconds(1),
                        16,
                        0.0));
        OpenAiCompatibleProvider provider =
                new OpenAiCompatibleProvider(runtimeConfig, mock(ObjectMapper.class), mock(AiCallGuard.class));

        assertThat(provider.available()).isFalse();
    }
}
