package com.reviewbot.common.hash;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

public final class Fingerprint {
    private Fingerprint() {
    }

    public static String of(String file, String category, String message) {
        String normalized = message == null ? "" : message.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        String categoryNorm = category == null ? "" : category.toLowerCase(Locale.ROOT).trim();
        String fileNorm = file == null ? "" : file.replace('\\', '/').trim();
        return sha256(fileNorm + "\n" + categoryNorm + "\n" + normalized);
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
