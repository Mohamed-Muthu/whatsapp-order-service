package com.projecta.orderservice.auth;

/** Unknown, expired, used or logged-out refresh token: the app must show the login screen. */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Your session has ended. Please log in again.");
    }
}
