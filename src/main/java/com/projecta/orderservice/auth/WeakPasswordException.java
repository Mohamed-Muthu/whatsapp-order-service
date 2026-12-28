package com.projecta.orderservice.auth;

/** Change password: the new password breaks one of our rules. */
public class WeakPasswordException extends RuntimeException {

    public WeakPasswordException(String reason) {
        super(reason);
    }
}
