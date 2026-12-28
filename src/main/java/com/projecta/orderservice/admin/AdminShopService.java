package com.projecta.orderservice.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projecta.orderservice.auth.ShopOwner;
import com.projecta.orderservice.auth.ShopOwnerRepository;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

/** Onboarding: everything an admin does with shops. */
@Service
public class AdminShopService {

    private final ShopRepository shopRepository;
    private final ShopOwnerRepository ownerRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public AdminShopService(ShopRepository shopRepository, ShopOwnerRepository ownerRepository,
                            PasswordEncoder passwordEncoder, Clock clock) {
        this.shopRepository = shopRepository;
        this.ownerRepository = ownerRepository;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    /**
     * Creates the shop AND its first owner in one transaction.
     * If the owner can't be created (for example the username is taken),
     * the shop is rolled back too, so we never get a shop nobody can log in to.
     */
    @Transactional
    public ShopCreatedResponse createShop(CreateShopRequest request) {
        if (ownerRepository.findByUsername(request.ownerUsername()).isPresent()) {
            throw new UsernameTakenException(request.ownerUsername());
        }
        Instant now = Instant.now(clock);
        Shop shop = shopRepository.save(new Shop(request.shopName(), now));
        try {
            // saveAndFlush sends the INSERT now, so a duplicate username is
            // caught here even if two admins create the same username at once.
            ownerRepository.saveAndFlush(new ShopOwner(
                    shop.getId(),
                    request.ownerUsername(),
                    passwordEncoder.encode(request.ownerPassword()),
                    now));
        } catch (DataIntegrityViolationException e) {
            throw new UsernameTakenException(request.ownerUsername());
        }
        return new ShopCreatedResponse(shop.getId(), shop.getName(), request.ownerUsername(), now);
    }

    /**
     * Connects a shop to its WhatsApp business number (Meta's "phone number id").
     * One number can belong to only one shop, otherwise we wouldn't know
     * whose menu to send.
     */
    @Transactional
    public Shop linkWhatsApp(Long shopId, String phoneNumberId) {
        Shop shop = shopRepository.findById(shopId)
                .orElseThrow(() -> new ShopNotFoundException(shopId));
        shopRepository.findByWhatsappPhoneNumberId(phoneNumberId)
                .filter(other -> !other.getId().equals(shopId))
                .ifPresent(other -> {
                    throw new WhatsAppNumberTakenException(phoneNumberId);
                });
        shop.linkWhatsApp(phoneNumberId);
        return shop;
    }

    @Transactional(readOnly = true)
    public List<Shop> listShops() {
        return shopRepository.findAll(Sort.by("id"));
    }
}
