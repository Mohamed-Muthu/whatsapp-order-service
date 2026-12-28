package com.projecta.orderservice.admin;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Creates the first platform admin at startup, if there is none yet.
 * Same idea as BootstrapOwnerRunner: the password comes from settings
 * (ADMIN_USERNAME / ADMIN_PASSWORD), is hashed, and is never overwritten.
 */
@Component
public class BootstrapAdminRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapAdminRunner.class);

    private final PlatformAdminRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final BootstrapAdminProperties properties;
    private final Clock clock;

    public BootstrapAdminRunner(PlatformAdminRepository repository, PasswordEncoder passwordEncoder,
                                BootstrapAdminProperties properties, Clock clock) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return;
        }
        if (properties.username() == null || properties.username().isBlank()
                || properties.password() == null || properties.password().isBlank()) {
            log.warn("No platform admin exists and ADMIN_USERNAME/ADMIN_PASSWORD are not set.");
            return;
        }
        repository.save(new PlatformAdmin(
                properties.username(),
                passwordEncoder.encode(properties.password()),
                Instant.now(clock)));
        log.info("Created the first platform admin '{}'", properties.username());
    }
}
