package bflow.subscription.controllers;

import bflow.subscription.services.PolarWebhookService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public endpoint for Polar's signed raw webhooks. */
@RestController
@RequestMapping({"/api/v1/webhooks/polar", "/webhooks/polar"})
@RequiredArgsConstructor
public final class PolarWebhookController {
    private final PolarWebhookService webhookService;

    @PostMapping
    public ResponseEntity<Void> receive(
            @RequestBody final String rawBody,
            @RequestHeader(value = "webhook-id", required = false)
            final String eventId,
            @RequestHeader(value = "webhook-timestamp", required = false)
            final String timestamp,
            @RequestHeader(value = "webhook-signature", required = false)
            final String signature) {
        webhookService.process(rawBody, eventId, timestamp, signature);
        return ResponseEntity.ok().build();
    }
}
