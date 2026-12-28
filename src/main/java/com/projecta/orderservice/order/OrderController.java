package com.projecta.orderservice.order;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.projecta.orderservice.common.PageResponse;
import com.projecta.orderservice.shop.CurrentShop;

/**
 * HTTP endpoints for orders. It only translates HTTP to service calls.
 *
 * @AuthenticationPrincipal Jwt gives us the checked login token of the caller.
 * We read the shop id from it and pass it to the service on every call.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * POST /api/orders creates an order.
     * Returns 201 Created with a Location header pointing to the new order,
     * which is the REST convention for "something new was made".
     * @Valid runs the rules in CreateOrderRequest; bad input gets 400.
     */
    @PostMapping
    public ResponseEntity<Order> create(@AuthenticationPrincipal Jwt jwt,
                                        @Valid @RequestBody CreateOrderRequest request) {
        Order order = orderService.create(CurrentShop.idFrom(jwt), request);
        return ResponseEntity
                .created(URI.create("/api/orders/" + order.getId()))
                .body(order);
    }

    /** GET /api/orders/{id} returns one order, or 404 if it does not exist. */
    @GetMapping("/{id}")
    public Order get(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return orderService.get(CurrentShop.idFrom(jwt), id);
    }

    /**
     * GET /api/orders?page=0&size=20 returns one page of orders, newest first.
     * page starts at 0. size is limited to 100 so nobody can ask for a
     * million orders at once; asking for more gets 400 Bad Request.
     */
    @GetMapping
    public PageResponse<Order> list(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(orderService.list(CurrentShop.idFrom(jwt), page, size));
    }

    /**
     * PATCH /api/orders/{id}/status with {"status":"CONFIRMED"}.
     *
     * PATCH (not PUT) because we change one field, not the whole order.
     * A separate /status URL makes it clear this is the only thing that can
     * be changed here. Breaking a rule gets 409 Conflict.
     */
    @PatchMapping("/{id}/status")
    public Order changeStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                              @Valid @RequestBody UpdateStatusRequest request) {
        return orderService.changeStatus(CurrentShop.idFrom(jwt), id, request.status());
    }
}
