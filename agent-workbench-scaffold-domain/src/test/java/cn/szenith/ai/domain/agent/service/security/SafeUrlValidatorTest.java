package cn.szenith.ai.domain.agent.service.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * SSRF 防护回归用例，对应 P1-08 / P1-13。
 */
class SafeUrlValidatorTest {

    @Test
    void acceptsPublicHttps() {
        assertEquals("https://1.1.1.1", SafeUrlValidator.validateBaseUrl("https://1.1.1.1").toString());
    }

    @Test
    void blankReturnsNull() {
        assertNull(SafeUrlValidator.validateBaseUrl(null));
        assertNull(SafeUrlValidator.validateBaseUrl("   "));
    }

    @Test
    void rejectsHttp() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("http://1.1.1.1"));
    }

    @Test
    void rejectsLoopback() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://127.0.0.1"));
    }

    @Test
    void rejectsSiteLocal() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://10.0.0.1"));
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://192.168.1.1"));
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://172.16.0.1"));
    }

    @Test
    void rejectsLinkLocalMetadata() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://169.254.169.254"));
    }

    @Test
    void rejectsCgnat() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://100.64.0.1"));
    }

    @Test
    void rejectsUserInfo() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://user:pass@1.1.1.1"));
    }

    @Test
    void rejectsNonStandardPort() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("https://1.1.1.1:8443"));
    }

    @Test
    void allowsExplicitLocalHostWhenPolicyEnabled() {
        CustomModelUrlPolicy policy = new CustomModelUrlPolicy();
        policy.setAllowHttp(true);
        policy.setAllowedHosts(List.of("127.0.0.1", "localhost"));

        assertEquals("http://127.0.0.1:8777",
                SafeUrlValidator.validateBaseUrl("http://127.0.0.1:8777", policy).toString());
        assertEquals("http://localhost:11434",
                SafeUrlValidator.validateBaseUrl("http://localhost:11434", policy).toString());
    }

    @Test
    void stillRejectsHttpWhenPolicyDisallows() {
        CustomModelUrlPolicy policy = new CustomModelUrlPolicy();
        policy.setAllowHttp(false);
        policy.setAllowedHosts(List.of("127.0.0.1"));

        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("http://127.0.0.1:8777", policy));
    }

    @Test
    void privateHostOutsideAllowlistIsStillRejected() {
        CustomModelUrlPolicy policy = new CustomModelUrlPolicy();
        policy.setAllowHttp(true);
        policy.setAllowedHosts(List.of("127.0.0.1"));

        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("http://10.0.0.1:8777", policy));
    }

    @Test
    void userInfoIsRejectedEvenForAllowedHost() {
        CustomModelUrlPolicy policy = new CustomModelUrlPolicy();
        policy.setAllowHttp(true);
        policy.setAllowedHosts(List.of("127.0.0.1"));

        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.validateBaseUrl("http://user:pass@127.0.0.1:8777", policy));
    }

    @Test
    void normalizesCompletionsPath() {
        assertEquals("/v1/chat/completions",
                SafeUrlValidator.normalizeCompletionsPath("v1/chat/completions"));
        assertEquals("/v1/chat/completions",
                SafeUrlValidator.normalizeCompletionsPath("/v1/chat/completions"));
        assertNull(SafeUrlValidator.normalizeCompletionsPath(""));
    }

    @Test
    void rejectsAbsoluteOrTraversalCompletionsPath() {
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.normalizeCompletionsPath("https://evil.example.com/v1"));
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.normalizeCompletionsPath("../admin"));
        assertThrows(IllegalArgumentException.class,
                () -> SafeUrlValidator.normalizeCompletionsPath("v1/chat\r\nHost: evil"));
    }
}
