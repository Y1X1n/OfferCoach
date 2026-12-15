package com.offercoach.pay.service.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.offercoach.pay.config.PayProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

class PaySafetyValidatorTest {

    private static Environment prodEnvironment() {
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[] {"prod"});
        return environment;
    }

    private static PayOpsProperties prodOps() {
        PayOpsProperties ops = new PayOpsProperties();
        ops.setPublicBaseUrl("https://pay.example.com");
        ops.setAppBaseUrl("https://app.example.com");
        return ops;
    }

    private static PayProperties payProperties() {
        PayProperties payProperties = new PayProperties();
        payProperties.setInternalToken("token");
        return payProperties;
    }

    @Test
    void prodRejectsWechatWithoutPlatformVerifier() {
        PayChannelProperties channels = new PayChannelProperties();
        channels.getWechat().setEnabled(true);
        PaySafetyValidator validator = new PaySafetyValidator(channels, prodOps(), payProperties(), prodEnvironment());

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("平台证书");
    }

    @Test
    void prodAcceptsWechatWithPlatformPublicKey() {
        PayChannelProperties channels = new PayChannelProperties();
        channels.getWechat().setEnabled(true);
        channels.getWechat().setPlatformPublicKeyPem("-----BEGIN PUBLIC KEY-----");
        PaySafetyValidator validator = new PaySafetyValidator(channels, prodOps(), payProperties(), prodEnvironment());

        assertThatCode(validator::afterPropertiesSet).doesNotThrowAnyException();
    }

    @Test
    void prodRejectsAlipayWithoutPublicKeyWithCorrectMessage() {
        PayChannelProperties channels = new PayChannelProperties();
        channels.getAlipay().setEnabled(true);
        PaySafetyValidator validator = new PaySafetyValidator(channels, prodOps(), payProperties(), prodEnvironment());

        assertThatThrownBy(validator::afterPropertiesSet)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("回调验签");
    }
}
