package com.projecta.orderservice.product;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.projecta.orderservice.common.PageResponse;
import com.projecta.orderservice.shop.CurrentShop;

/**
 * The owner's product endpoints. There is no DELETE on purpose: old orders
 * point to their products. To stop selling something, set "active": false.
 */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @PostMapping
    public ResponseEntity<Product> create(@AuthenticationPrincipal Jwt jwt,
                                          @Valid @RequestBody ProductRequest request) {
        Product product = productService.create(CurrentShop.idFrom(jwt), request);
        return ResponseEntity.created(URI.create("/api/products/" + product.getId())).body(product);
    }

    @GetMapping
    public PageResponse<Product> list(@AuthenticationPrincipal Jwt jwt,
                                      @RequestParam(defaultValue = "0") @Min(0) int page,
                                      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return PageResponse.from(productService.list(CurrentShop.idFrom(jwt), page, size));
    }

    @GetMapping("/{id}")
    public Product get(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return productService.get(CurrentShop.idFrom(jwt), id);
    }

    /** PUT = replace all editable fields at once (name, price, stock, active). */
    @PutMapping("/{id}")
    public Product update(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                          @Valid @RequestBody ProductRequest request) {
        return productService.update(CurrentShop.idFrom(jwt), id, request);
    }
}
