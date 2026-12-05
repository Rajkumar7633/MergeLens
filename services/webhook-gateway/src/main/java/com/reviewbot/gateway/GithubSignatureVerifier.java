package com.reviewbot.gateway;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class GithubSignatureVerifier {
    private GithubSignatureVerifier() {
    }

    public static boolean isValid(byte[] body, String header, String secret) {
        if (body == null || header == null || secret == null || secret.isBlank() || !header.startsWith("sha256=")) {
            return false;
        }
        byte[] actual = decodeHex(header.substring("sha256=".length()));
        if (actual.length == 0) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = mac.doFinal(body);
            if (expected.length != actual.length) {
                return false;
            }
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception ex) {
            return false;
        }
    }

    static byte[] decodeHex(String hex) {
        String value = hex.trim();
        if ((value.length() % 2) != 0) {
            return new byte[0];
        }
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(value.charAt(i * 2), 16);
            int lo = Character.digit(value.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return new byte[0];
            }
            out[i] = (byte) ((hi << 4) + lo);
        }
        return out;
    }
}
