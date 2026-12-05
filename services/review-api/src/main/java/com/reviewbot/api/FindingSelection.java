package com.reviewbot.api;

import com.reviewbot.common.json.Jsons;
import com.reviewbot.common.model.DraftFindingSnapshot;
import com.reviewbot.common.model.ReviewContent;
import com.reviewbot.common.model.ReviewFinding;
import com.reviewbot.common.persistence.ReviewDraftEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

final class FindingSelection {
    private FindingSelection() {
    }

    static List<ReviewFinding> options(ReviewDraftEntity draft) {
        return draft.getFindingSnapshot() == null ? List.of()
                : Jsons.read(draft.getFindingSnapshot(), DraftFindingSnapshot.class).findings();
    }

    static SelectedReview render(ReviewDraftEntity draft, List<Choice> choices) {
        if (draft.getFindingSnapshot() == null || choices == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This draft requires a finding selection and a saved snapshot");
        }
        var snapshot = Jsons.read(draft.getFindingSnapshot(), DraftFindingSnapshot.class);
        var available = snapshot.findings().stream().map(ReviewFinding::id).collect(Collectors.toSet());
        Map<UUID, Choice> byId = new HashMap<>();
        for (Choice choice : choices) {
            if (choice == null || !available.contains(choice.id()) || byId.putIfAbsent(choice.id(), choice) != null
                    || (choice.message() != null && choice.message().isBlank())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose each eligible finding once and supply a nonempty message for edits");
            }
        }
        List<ReviewFinding> selected = new ArrayList<>();
        Map<UUID, Boolean> feedback = new HashMap<>();
        for (ReviewFinding finding : snapshot.findings()) {
            Choice choice = byId.get(finding.id());
            feedback.put(finding.id(), choice != null);
            if (choice != null) {
                selected.add(choice.message() == null ? finding : finding.withMessage(choice.message().strip()));
            }
        }
        String note = snapshot.reducedConfidence() ? " Reduced confidence: the fallback model was used." : "";
        return new SelectedReview(ReviewContent.render(selected, snapshot.unfinished(), note), feedback);
    }

    record Choice(UUID id, String message) {
    }

    record SelectedReview(ReviewContent content, Map<UUID, Boolean> feedback) {
    }
}
