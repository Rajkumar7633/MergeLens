package com.reviewbot.api;

import com.reviewbot.common.model.ReviewFinding;
import com.reviewbot.common.model.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DraftContextServiceTest {
    @Test
    void comparesFindingsAcrossLineMovesAndPreservesUnmatchedOccurrences() {
        var original = finding(10, "Prefer an immutable value");
        var resolved = finding(18, "Handle the empty case");
        var moved = finding(28, "Prefer an immutable value");
        var added = finding(9, "Validate the output");
        var duplicate = finding(34, "Prefer an immutable value");

        var changes = DraftContextService.compare("previous-head", List.of(original, resolved), List.of(moved, added, duplicate));

        assertEquals("previous-head", changes.previousHead());
        assertEquals(List.of(moved.id()), changes.open());
        assertEquals(List.of(added.id(), duplicate.id()), changes.added());
        assertEquals(List.of(resolved), changes.resolved());
    }

    private ReviewFinding finding(int line, String message) {
        return new ReviewFinding(UUID.randomUUID(), Severity.LOW, "design", "Item.java", line, message, List.of());
    }
}
