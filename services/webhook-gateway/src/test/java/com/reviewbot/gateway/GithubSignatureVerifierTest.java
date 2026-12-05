package com.reviewbot.gateway;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubSignatureVerifierTest {
    @Test
    void acceptsAValidSignatureAndRejectsAReplayWithADifferentBody() throws Exception {
        byte[] body = "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8);
        String header = "sha256=" + hex(hmac(body, "secret"));
        assertTrue(GithubSignatureVerifier.isValid(body, header, "secret"));
        assertFalse(GithubSignatureVerifier.isValid("tampered".getBytes(StandardCharsets.UTF_8), header, "secret"));
        assertFalse(GithubSignatureVerifier.isValid(body, null, "secret"));
        assertFalse(GithubSignatureVerifier.isValid(body, "sha1=abcd", "secret"));
    }

    private static byte[] hmac(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return mac.doFinal(body);
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(Character.forDigit((b >> 4) & 0xF, 16));
            out.append(Character.forDigit(b & 0xF, 16));
        }
        return out.toString();
    }
}
