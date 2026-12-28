package com.projecta.orderservice.auth;

/** Change password: the "current password" typed was not right. */
public class WrongCurrentPasswordException extends RuntimeException {

    public WrongCurrentPasswordException() {
        super("The current password is not correct");
    }
}
