package com.projecta.orderservice.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The app.bootstrap-owner.* settings: the first shop and owner to create. */
@ConfigurationProperties("app.bootstrap-owner")
public record BootstrapOwnerProperties(String shopName, String username, String password) {

    public BootstrapOwnerProperties {
        if (shopName == null || shopName.isBlank()) {
            shopName = "My Shop";
        }
    }
}
