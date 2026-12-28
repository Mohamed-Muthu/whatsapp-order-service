package com.projecta.orderservice.shop;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Reads "which shop is this owner from?" out of the login token.
 *
 * The shop id comes ONLY from the token, which the server signed itself.
 * It never comes from the URL or the request body, because a client could
 * simply change those to another shop's number.
 */
public final class CurrentShop {

    public static final String CLAIM = "shopId";

    private CurrentShop() {
    }

    public static Long idFrom(Jwt jwt) {
        Object value = jwt.getClaim(CLAIM);
        if (value instanceof Number number) {
            return number.longValue();
        }
        // Tokens made before Milestone 8 have no shopId.
        throw new MissingShopException();
    }

    /** The token has no shop: the owner must log in again to get a new one. */
    public static class MissingShopException extends RuntimeException {
        public MissingShopException() {
            super("Your login token is out of date. Please log in again.");
        }
    }
}
