package com.projecta.orderservice.auth;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

/**
 * Creates the first shop and its owner when the app starts, if there is no
 * owner yet.
 *
 * Why? Login needs an owner, but there is no "sign up" screen yet, and a
 * password must never be written into a SQL file. So the username and
 * password come from settings (environment variables on AWS), and the
 * password is hashed here before it is saved.
 *
 * ApplicationRunner runs once, after the app has fully started.
 */
@Component
public class BootstrapOwnerRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BootstrapOwnerRunner.class);

    private final ShopRepository shopRepository;
    private final ShopOwnerRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final BootstrapOwnerProperties properties;
    private final Clock clock;

    public BootstrapOwnerRunner(ShopRepository shopRepository, ShopOwnerRepository repository,
                                PasswordEncoder passwordEncoder,
                                BootstrapOwnerProperties properties, Clock clock) {
        this.shopRepository = shopRepository;
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
    }

    // @Transactional: the shop and the owner are saved together, or not at all.
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (repository.count() > 0) {
            return; // owners already exist: never overwrite them
        }
        if (properties.username() == null || properties.username().isBlank()
                || properties.password() == null || properties.password().isBlank()) {
            log.warn("No shop owner exists and OWNER_USERNAME/OWNER_PASSWORD are not set. Nobody can log in.");
            return;
        }
        Shop shop = shopRepository.save(new Shop(properties.shopName(), Instant.now(clock)));
        repository.save(new ShopOwner(
                shop.getId(),
                properties.username(),
                passwordEncoder.encode(properties.password()),
                Instant.now(clock)));
        log.info("Created the first shop '{}' with owner '{}'", shop.getName(), properties.username());
    }
}
