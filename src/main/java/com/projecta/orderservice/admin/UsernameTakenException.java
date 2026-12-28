package com.projecta.orderservice.admin;

/** Usernames are unique across ALL shops, because login only asks for a username. */
public class UsernameTakenException extends RuntimeException {

    public UsernameTakenException(String username) {
        super("Username '" + username + "' is already taken");
    }
}
