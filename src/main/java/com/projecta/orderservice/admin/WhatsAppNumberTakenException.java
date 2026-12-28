package com.projecta.orderservice.admin;

public class WhatsAppNumberTakenException extends RuntimeException {

    public WhatsAppNumberTakenException(String phoneNumberId) {
        super("WhatsApp number " + phoneNumberId + " is already linked to another shop");
    }
}
