package com.projecta.orderservice.admin;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The app.bootstrap-admin.* settings: the first admin to create. */
@ConfigurationProperties("app.bootstrap-admin")
public record BootstrapAdminProperties(String username, String password) {
}
