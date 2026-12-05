package com.reviewbot.common.hash;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class FingerprintTest {
    @Test
    void normalizesWhitespaceAndCase() {
        String left = Fingerprint.of("src/A.java", "SQL_Injection", "SQL  is built");
        String right = Fingerprint.of("src/A.java", "sql_injection", "sql is built");
        assertEquals(left, right);
        assertEquals(64, left.length());
    }

    @Test
    void differentFilesDoNotCollapse() {
        assertNotEquals(Fingerprint.of("a.java", "sql_injection", "same"),
                Fingerprint.of("b.java", "sql_injection", "same"));
    }
}
