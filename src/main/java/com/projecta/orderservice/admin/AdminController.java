package com.projecta.orderservice.admin;

import java.net.URI;
import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.projecta.orderservice.auth.LoginRequest;
import com.projecta.orderservice.auth.LoginResponse;
import com.projecta.orderservice.shop.Shop;

/**
 * Endpoints for platform admins. Who may call them is decided in
 * SecurityConfig: login is open, everything else needs the "admin" role.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminAuthService adminAuthService;
    private final AdminShopService adminShopService;

    public AdminController(AdminAuthService adminAuthService, AdminShopService adminShopService) {
        this.adminAuthService = adminAuthService;
        this.adminShopService = adminShopService;
    }

    /** POST /api/admin/login -> a token with the "admin" role. */
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return adminAuthService.login(request);
    }

    /** POST /api/admin/shops -> 201 Created with the new shop's id. */
    @PostMapping("/shops")
    public ResponseEntity<ShopCreatedResponse> createShop(@Valid @RequestBody CreateShopRequest request) {
        ShopCreatedResponse created = adminShopService.createShop(request);
        return ResponseEntity.created(URI.create("/api/admin/shops/" + created.shopId())).body(created);
    }

    /** PUT /api/admin/shops/{id}/whatsapp with {"phoneNumberId":"..."}. */
    @PutMapping("/shops/{id}/whatsapp")
    public Shop linkWhatsApp(@PathVariable Long id, @Valid @RequestBody LinkWhatsAppRequest request) {
        return adminShopService.linkWhatsApp(id, request.phoneNumberId());
    }

    /** GET /api/admin/shops -> all shops, oldest first. */
    @GetMapping("/shops")
    public List<Shop> listShops() {
        return adminShopService.listShops();
    }
}
