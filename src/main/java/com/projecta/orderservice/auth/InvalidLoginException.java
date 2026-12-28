package com.projecta.orderservice.auth;

/**
 * Wrong username OR wrong password. We deliberately never say which one,
 * so an attacker can't use the login to find out which usernames exist.
 */
public class InvalidLoginException extends RuntimeException {

    public InvalidLoginException() {
        super("Invalid username or password");
    }
}
