package com.projecta.orderservice.whatsapp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The address Meta calls: /api/whatsapp/webhook.
 *
 * GET  = a one-time handshake when you register the URL in Meta's dashboard.
 * POST = every time a customer sends a message (and for delivery updates).
 */
@RestController
@RequestMapping("/api/whatsapp/webhook")
public class WhatsAppWebhookController {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppWebhookController.class);

    private final WhatsAppProperties properties;
    private final WebhookSignatureVerifier signatureVerifier;
    private final WhatsAppMessageService messageService;
    private final ObjectMapper objectMapper;

    public WhatsAppWebhookController(WhatsAppProperties properties, WebhookSignatureVerifier signatureVerifier,
                                     WhatsAppMessageService messageService, ObjectMapper objectMapper) {
        this.properties = properties;
        this.signatureVerifier = signatureVerifier;
        this.messageService = messageService;
        this.objectMapper = objectMapper;
    }

    /**
     * Meta calls: GET ?hub.mode=subscribe&hub.verify_token=XYZ&hub.challenge=12345
     * If XYZ is our verify token, we must answer with exactly "12345".
     * That proves to Meta that this server belongs to us.
     */
    @GetMapping
    public ResponseEntity<String> verify(@RequestParam(name = "hub.mode", required = false) String mode,
                                         @RequestParam(name = "hub.verify_token", required = false) String token,
                                         @RequestParam(name = "hub.challenge", required = false) String challenge) {
        boolean ok = "subscribe".equals(mode)
                && properties.verifyToken() != null && !properties.verifyToken().isBlank()
                && properties.verifyToken().equals(token);
        if (!ok) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Verification failed");
        }
        return ResponseEntity.ok(challenge);
    }

    /**
     * A message from Meta.
     *
     * We take the body as raw bytes (byte[]), not as a Java object, because the
     * signature is computed over the EXACT bytes Meta sent. Reading it as an
     * object first and turning it back into JSON could change spaces or order.
     */
    @PostMapping
    public ResponseEntity<Void> receive(@RequestBody byte[] body,
                                        @RequestHeader(name = "X-Hub-Signature-256", required = false) String signature) {
        if (!properties.isConfigured()) {
            log.error("WhatsApp webhook called, but WHATSAPP_APP_SECRET is not set");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        if (!signatureVerifier.isValid(body, signature)) {
            log.warn("Rejected a WhatsApp webhook call with a missing or wrong signature");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        JsonNode payload;
        try {
            payload = objectMapper.readTree(body);
        } catch (JacksonException e) {
            return ResponseEntity.badRequest().build();
        }
        messageService.handle(payload);
        // 200 tells Meta "got it". Anything else makes Meta retry for days.
        return ResponseEntity.ok().build();
    }
}
