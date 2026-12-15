package com.offercoach.pay.service.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.offercoach.pay.config.PayProperties;
import com.offercoach.pay.service.TestKeys;
import com.offercoach.pay.service.config.PayChannelProperties;
import com.offercoach.pay.service.config.PayOpsProperties;
import com.offercoach.pay.service.crypto.Pem;
import com.offercoach.pay.service.crypto.RsaSigner;
import com.offercoach.pay.service.error.PayErrorKind;
import com.offercoach.pay.service.error.PayException;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.security.PrivateKey;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class WechatPayChannelTest {

    private static final String API_V3_KEY = "01234567890123456789012345678901";
    private static final String NONCE = "123456789012";
    private static final String AAD = "transaction";

    private final ObjectMapper mapper = new ObjectMapper();
    private TestKeys.Generated keys;
    private WechatPayChannel channel;

    @BeforeEach
    void setUp() {
        keys = TestKeys.generate();
        PayChannelProperties properties = new PayChannelProperties();
        PayChannelProperties.Wechat wechat = properties.getWechat();
        wechat.setEnabled(true);
        wechat.setAppId("wx-app");
        wechat.setMchId("mch-1");
        wechat.setMerchantSerialNo("serial-1");
        wechat.setApiV3Key(API_V3_KEY);
        wechat.setPrivateKeyPem(keys.privatePem());
        wechat.setPlatformPublicKeyPem(keys.publicPem());
        channel = new WechatPayChannel(properties, new PayOpsProperties(), mapper, new PayProperties());
    }

    @Test
    void availableWhenConfigured() {
        assertThat(channel.available()).isTrue();
        assertThat(channel.notifyPath()).isEqualTo("/pay/notify/wechat");
    }

    @Test
    void notAvailableWithoutPlatformVerifier() {
        PayChannelProperties properties = new PayChannelProperties();
        PayChannelProperties.Wechat wechat = properties.getWechat();
        wechat.setEnabled(true);
        wechat.setAppId("wx-app");
        wechat.setMchId("mch-1");
        wechat.setMerchantSerialNo("serial-1");
        wechat.setApiV3Key(API_V3_KEY);
        wechat.setPrivateKeyPem(keys.privatePem());
        WechatPayChannel noVerifier =
                new WechatPayChannel(properties, new PayOpsProperties(), mapper, new PayProperties());

        assertThat(noVerifier.available()).isFalse();
    }

    @Test
    void classifiesHttpStatusForRefundConvergence() {
        assertThat(WechatPayChannel.errorKindForStatus(400)).isEqualTo(PayErrorKind.CHANNEL_REJECTED);
        assertThat(WechatPayChannel.errorKindForStatus(404)).isEqualTo(PayErrorKind.CHANNEL_REJECTED);
        assertThat(WechatPayChannel.errorKindForStatus(429)).isEqualTo(PayErrorKind.UPSTREAM_FAILED);
        assertThat(WechatPayChannel.errorKindForStatus(500)).isEqualTo(PayErrorKind.UPSTREAM_FAILED);
        assertThat(WechatPayChannel.errorKindForStatus(503)).isEqualTo(PayErrorKind.UPSTREAM_FAILED);
    }

    @Test
    void parseNotifyVerifiesAndDecrypts() {
        String body = notifyBody();
        Map<String, String> headers = signedHeaders(body, freshTimestamp(), "nonce-abc");

        PaymentChannel.ChannelNotify notify = channel.parseNotify(headers, body);

        assertThat(notify.paid()).isTrue();
        assertThat(notify.orderNo()).isEqualTo("OC202611170001");
        assertThat(notify.providerTxnId()).isEqualTo("WX-TXN-1");
        assertThat(notify.amountCents()).isEqualTo(3900);
    }

    @Test
    void parseNotifyRejectsStaleTimestamp() {
        String body = notifyBody();
        Map<String, String> headers = signedHeaders(body, "1700000000", "nonce-abc");

        assertThatThrownBy(() -> channel.parseNotify(headers, body)).isInstanceOf(PayException.class);
    }

    @Test
    void parseNotifyRejectsBadSignature() {
        String body = notifyBody();
        Map<String, String> headers = signedHeaders(body, freshTimestamp(), "nonce-abc");
        headers.put("Wechatpay-Signature", "invalid-signature");

        assertThatThrownBy(() -> channel.parseNotify(headers, body)).isInstanceOf(PayException.class);
    }

    @Test
    void parseNotifyDecryptFailureBecomesValidationFailed() {
        ObjectNode resource = mapper.createObjectNode();
        resource.put("algorithm", "AEAD_AES_256_GCM");
        resource.put("ciphertext", "not-a-valid-ciphertext");
        resource.put("nonce", NONCE);
        resource.put("associated_data", AAD);
        ObjectNode root = mapper.createObjectNode();
        root.put("event_type", "TRANSACTION.SUCCESS");
        root.set("resource", resource);
        String body = root.toString();
        Map<String, String> headers = signedHeaders(body, freshTimestamp(), "nonce-abc");

        assertThatThrownBy(() -> channel.parseNotify(headers, body))
                .isInstanceOf(PayException.class)
                .satisfies(exception ->
                        assertThat(((PayException) exception).kind()).isEqualTo(PayErrorKind.VALIDATION_FAILED));
    }

    @Test
    void verifyResponseRejectsWhenPlatformCertificateMissing() {
        PayChannelProperties properties = new PayChannelProperties();
        PayChannelProperties.Wechat wechat = properties.getWechat();
        wechat.setEnabled(true);
        wechat.setAppId("wx-app");
        wechat.setMchId("mch-1");
        wechat.setMerchantSerialNo("serial-1");
        wechat.setApiV3Key(API_V3_KEY);
        wechat.setPrivateKeyPem(keys.privatePem());
        WechatPayChannel noKeyChannel =
                new WechatPayChannel(properties, new PayOpsProperties(), mapper, new PayProperties());

        assertThatThrownBy(() -> noKeyChannel.verifyResponseSignature(response(Map.of())))
                .isInstanceOf(PayException.class);
    }

    @Test
    void verifyResponseRejectsMissingSignatureHeaders() {
        assertThatThrownBy(() -> channel.verifyResponseSignature(response(Map.of())))
                .isInstanceOf(PayException.class);
    }

    @Test
    void verifyResponseRejectsStaleTimestamp() {
        String timestamp = "1700000000";
        Map<String, List<String>> headers = Map.of(
                "Wechatpay-Timestamp", List.of(timestamp),
                "Wechatpay-Nonce", List.of("nonce-1"),
                "Wechatpay-Signature", List.of("invalid"));

        assertThatThrownBy(() -> channel.verifyResponseSignature(response(headers)))
                .isInstanceOf(PayException.class);
    }

    @Test
    void verifyResponseAcceptsValidSignature() {
        String body = "{\"code_url\":\"weixin://qr\"}";
        String timestamp = freshTimestamp();
        String nonce = "nonce-response";
        PrivateKey privateKey = Pem.privateKey(null, keys.privatePem());
        String signature = RsaSigner.signBase64(privateKey, timestamp + "\n" + nonce + "\n" + body + "\n");
        Map<String, List<String>> headers = Map.of(
                "Wechatpay-Timestamp", List.of(timestamp),
                "Wechatpay-Nonce", List.of(nonce),
                "Wechatpay-Signature", List.of(signature));

        assertThatCode(() -> channel.verifyResponseSignature(response(headers, body)))
                .doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(Map<String, List<String>> headers) {
        return response(headers, "{}");
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(Map<String, List<String>> headers, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.headers()).thenReturn(HttpHeaders.of(headers, (name, value) -> true));
        when(response.body()).thenReturn(body);
        return response;
    }

    private String notifyBody() {
        String plain =
                """
                {"out_trade_no":"OC202611170001","transaction_id":"WX-TXN-1","trade_state":"SUCCESS",\
                "amount":{"total":3900},"success_time":"2026-11-17T10:00:00Z"}""";
        String ciphertext = TestKeys.encryptGcm(API_V3_KEY, NONCE, AAD, plain);
        ObjectNode resource = mapper.createObjectNode();
        resource.put("algorithm", "AEAD_AES_256_GCM");
        resource.put("ciphertext", ciphertext);
        resource.put("nonce", NONCE);
        resource.put("associated_data", AAD);
        ObjectNode root = mapper.createObjectNode();
        root.put("event_type", "TRANSACTION.SUCCESS");
        root.set("resource", resource);
        return root.toString();
    }

    private static String freshTimestamp() {
        return Long.toString(System.currentTimeMillis() / 1000);
    }

    private Map<String, String> signedHeaders(String body, String timestamp, String nonce) {
        PrivateKey privateKey = com.offercoach.pay.service.crypto.Pem.privateKey(null, keys.privatePem());
        String signature = RsaSigner.signBase64(privateKey, timestamp + "\n" + nonce + "\n" + body + "\n");
        Map<String, String> headers = new HashMap<>();
        headers.put("Wechatpay-Timestamp", timestamp);
        headers.put("Wechatpay-Nonce", nonce);
        headers.put("Wechatpay-Signature", signature);
        return headers;
    }

    /**
     * 配了平台证书却收到无签名头的响应：不能"缺头就放行"。
     *
     * <p>对账路径（PaymentSweeper.reconcile）会拿这条响应去 markPaid 并发额度，
     * 放行等于给伪造的 trade_state=SUCCESS 开口子。</p>
     */
    @Test
    void rejectsResponseWithoutSignatureHeaders() {
        HttpResponse<String> response = response(Map.of(), "{\"trade_state\":\"SUCCESS\"}");

        assertThatThrownBy(() -> channel.verifyResponseSignature(response))
                .isInstanceOf(PayException.class)
                .hasMessageContaining("签名头");
    }

    @Test
    void acceptsCorrectlySignedResponse() {
        String body = "{\"trade_state\":\"SUCCESS\"}";
        Map<String, String> headers = signedHeaders(body, freshTimestamp(), "nonce-resp");

        assertThatCode(() -> channel.verifyResponseSignature(response(headers, body)))
                .doesNotThrowAnyException();
    }

    private static HttpResponse<String> response(Map<String, String> headers, String body) {
        Map<String, List<String>> headerMap = new HashMap<>();
        headers.forEach((name, value) -> headerMap.put(name, List.of(value)));
        HttpHeaders httpHeaders = HttpHeaders.of(headerMap, (name, value) -> true);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.headers()).thenReturn(httpHeaders);
        when(response.body()).thenReturn(body);
        when(response.statusCode()).thenReturn(200);
        return response;
    }
}
