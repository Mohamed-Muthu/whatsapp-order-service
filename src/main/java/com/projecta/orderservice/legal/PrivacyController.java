package com.projecta.orderservice.legal;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /privacy: a short privacy policy page (Milestone 21).
 *
 * Why it is here: Meta only sends REAL WhatsApp messages to an app in "Live"
 * mode, and switching to Live needs a privacy policy address. Serving it from
 * our own app means no extra website is needed. It says what we store and why.
 */
@RestController
public class PrivacyController {

    static final String PAGE = """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Privacy policy</title></head>
            <body style="font-family: sans-serif; max-width: 40em; margin: 2em auto; padding: 0 1em; line-height: 1.5">
            <h1>Privacy policy</h1>
            <p>This service lets customers order from a shop through WhatsApp.</p>
            <h2>What we store</h2>
            <ul>
              <li>Your WhatsApp phone number and the name on your WhatsApp profile.</li>
              <li>The messages you send to the shop's WhatsApp number, and the shop's replies.</li>
              <li>Your orders: items, amounts and their status.</li>
            </ul>
            <h2>Why</h2>
            <p>Only to take your orders, answer your messages and tell you about your order's status.
            We do not sell or share this data, and we do not use it for advertising.</p>
            <h2>Where and how long</h2>
            <p>The data is stored on Amazon Web Services servers in Mumbai, India, and kept while the shop
            needs it for its orders. Messages pass through WhatsApp (Meta), whose own privacy policy applies to them.</p>
            <h2>Your choices</h2>
            <p>To have your data deleted, ask the shop in the same WhatsApp chat.</p>
            </body>
            </html>
            """;

    @GetMapping(value = "/privacy", produces = MediaType.TEXT_HTML_VALUE)
    public String privacy() {
        return PAGE;
    }
}
