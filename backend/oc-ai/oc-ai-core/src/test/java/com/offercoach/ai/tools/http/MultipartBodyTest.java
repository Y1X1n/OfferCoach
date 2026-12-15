package com.offercoach.ai.tools.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * multipart 头部清洗：文件名只留 basename 并剥离 CR/LF、引号、分号，Content-Type 只接受安全字符。
 */
class MultipartBodyTest {

    @Test
    void writesRegularFilePart() {
        MultipartBody.Body body = MultipartBody.of(List.of(
                new MultipartBody.Part("file", "answer.wav", "audio/wav", "audio".getBytes(StandardCharsets.UTF_8))));
        String raw = new String(body.bytes(), StandardCharsets.UTF_8);

        assertThat(body.contentType()).startsWith("multipart/form-data; boundary=");
        assertThat(raw)
                .contains("Content-Disposition: form-data; name=\"file\"; filename=\"answer.wav\"\r\n")
                .contains("Content-Type: audio/wav\r\n")
                .contains("\r\n\r\naudio\r\n")
                .endsWith("--\r\n");
    }

    @Test
    void sanitizesFileNameAgainstHeaderInjection() {
        MultipartBody.Body body = MultipartBody.of(List.of(new MultipartBody.Part(
                "file", "evil\r\nX-Injected: 1\"; name=\"x\".wav", "audio/wav", new byte[] {1})));
        String raw = new String(body.bytes(), StandardCharsets.UTF_8);

        assertThat(raw).doesNotContain("\r\nX-Injected");
        assertThat(raw).contains("filename=\"evilX-Injected: 1 name=x.wav\"\r\n");
        assertThat(raw.split("\r\n", -1).length).isEqualTo(7);
    }

    @Test
    void keepsOnlyBaseNameForUnixAndWindowsPaths() {
        MultipartBody.Body unixPath = MultipartBody.of(
                List.of(new MultipartBody.Part("file", "../../secret/dir/answer.wav", "audio/wav", new byte[0])));
        assertThat(new String(unixPath.bytes(), StandardCharsets.UTF_8))
                .contains("filename=\"answer.wav\"")
                .doesNotContain("secret");

        MultipartBody.Body windowsPath = MultipartBody.of(
                List.of(new MultipartBody.Part("file", "C:\\Users\\me\\resume.pdf", "application/pdf", new byte[0])));
        assertThat(new String(windowsPath.bytes(), StandardCharsets.UTF_8))
                .contains("filename=\"resume.pdf\"")
                .doesNotContain("Users");
    }

    @Test
    void fallsBackWhenFileNameSanitizesToEmpty() {
        MultipartBody.Body body =
                MultipartBody.of(List.of(new MultipartBody.Part("file", "dir/", "audio/wav", new byte[0])));

        assertThat(new String(body.bytes(), StandardCharsets.UTF_8)).contains("filename=\"file\"");
    }

    @Test
    void sanitizesFieldNameAgainstHeaderInjection() {
        MultipartBody.Body body = MultipartBody.of(List.of(
                new MultipartBody.Part("fi\"le;\r\nX-Evil: 1", null, null, "x".getBytes(StandardCharsets.UTF_8))));
        String raw = new String(body.bytes(), StandardCharsets.UTF_8);

        assertThat(raw).doesNotContain("\r\nX-Evil");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"fileX-Evil: 1\"\r\n");
    }

    @Test
    void replacesUnsafeContentTypeWithOctetStream() {
        MultipartBody.Body body = MultipartBody.of(
                List.of(new MultipartBody.Part("file", "a.png", "image/png\r\nX-Evil: 1", new byte[] {1})));
        String raw = new String(body.bytes(), StandardCharsets.UTF_8);

        assertThat(raw).doesNotContain("X-Evil");
        assertThat(raw).doesNotContain("image/png");
        assertThat(raw).contains("Content-Type: application/octet-stream\r\n");
    }

    @Test
    void leavesContentTypeOmittedWhenNull() {
        MultipartBody.Body body = MultipartBody.of(
                List.of(new MultipartBody.Part("purpose", null, null, "ocr".getBytes(StandardCharsets.UTF_8))));
        String raw = new String(body.bytes(), StandardCharsets.UTF_8);

        assertThat(raw).doesNotContain("Content-Type:");
        assertThat(raw).contains("Content-Disposition: form-data; name=\"purpose\"\r\n\r\nocr\r\n");
    }
}
