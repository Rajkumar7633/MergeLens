package com.reviewbot.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WebhookController {
    private static final Logger log = LoggerFactory.getLogger(WebhookController.class);
    private final WebhookIngress ingress;

    public WebhookController(WebhookIngress ingress) {
        this.ingress = ingress;
    }

    @PostMapping("/webhooks/github")
    public ResponseEntity<Void> receive(
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(value = "X-GitHub-Event", required = false) String githubEvent,
            @RequestBody byte[] body) {
        if (!GithubSignatureVerifier.isValid(body, signature, ingress.secret())) {
            return ResponseEntity.status(401).build();
        }
        try {
            WebhookIngress.Result result = ingress.accept(githubEvent == null ? "" : githubEvent, deliveryId, body);
            if (result == WebhookIngress.Result.DUPLICATE) {
                return ResponseEntity.accepted().header("X-Deduped", "true").build();
            }
            return ResponseEntity.accepted().build();
        } catch (IllegalArgumentException ex) {
            log.warn("rejected webhook delivery={} reason={}", deliveryId, ex.getMessage());
            return ResponseEntity.badRequest().build();
        } catch (DataAccessException ex) {
            log.error("webhook persistence failed delivery={}", deliveryId, ex);
            return ResponseEntity.status(503).build();
        }
    }
}
