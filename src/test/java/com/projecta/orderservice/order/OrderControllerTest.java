package com.projecta.orderservice.order;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;

import com.projecta.orderservice.auth.SecurityConfig;
import com.projecta.orderservice.common.GlobalExceptionHandler;
import com.projecta.orderservice.product.OutOfStockException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Tests only the HTTP layer. The service is replaced by a Mockito mock,
 * so here we check URLs, status codes, JSON and validation, nothing else.
 *
 * Our real SecurityConfig is loaded, so every request needs a token.
 * .with(OWNER_OF_SHOP_1) pretends the request carries a valid token from a logged-in
 * owner of shop 1, without having to log in first.
 */
@WebMvcTest(OrderController.class)
@Import({GlobalExceptionHandler.class, SecurityConfig.class})
class OrderControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OrderService orderService;

    /** A fake token for an owner of shop 1 (role "owner" + shopId 1). */
    private static final JwtRequestPostProcessor OWNER_OF_SHOP_1 =
            jwt().jwt(token -> token.claim("shopId", 1L))
                    .authorities(new SimpleGrantedAuthority("SCOPE_owner"));

    private final Order sample = sampleOrder();

    /** The database normally sets the id, so in this test we set it ourselves. */
    private static Order sampleOrder() {
        Order order = new Order(1L, "Ravi", "+919800000001",
                List.of(new OrderItem(11L, "Belt", 1, new BigDecimal("599.50"))),
                new BigDecimal("599.50"), OrderStatus.NEW,
                Instant.parse("2026-12-21T10:00:00Z"));
        ReflectionTestUtils.setField(order, "id", 1L);
        return order;
    }

    @Test
    void createReturns201WithLocation() throws Exception {
        when(orderService.create(eq(1L), any())).thenReturn(sample);

        mockMvc.perform(post("/api/orders").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+919800000001",
                                 "items":[{"productId":11,"quantity":1}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/orders/1"))
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.status").value("NEW"));
    }

    @Test
    void createWithNoItemsReturns400() throws Exception {
        mockMvc.perform(post("/api/orders").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+919800000001","items":[]}
                                """))
                .andExpect(status().isBadRequest());

        verify(orderService, never()).create(any(), any());
    }

    @Test
    void getReturnsOrder() throws Exception {
        when(orderService.get(1L, 1L)).thenReturn(sample);

        mockMvc.perform(get("/api/orders/1").with(OWNER_OF_SHOP_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerName").value("Ravi"))
                .andExpect(jsonPath("$.total").value(599.50));
    }

    @Test
    void getUnknownReturns404WithMessage() throws Exception {
        when(orderService.get(1L, 99L)).thenThrow(new OrderNotFoundException(99L));

        mockMvc.perform(get("/api/orders/99").with(OWNER_OF_SHOP_1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Order 99 not found"));
    }

    @Test
    void listReturnsPage() throws Exception {
        when(orderService.list(1L, 0, 20))
                .thenReturn(new PageImpl<>(List.of(sample), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/orders").with(OWNER_OF_SHOP_1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(1))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void listWithTooLargeSizeReturns400() throws Exception {
        mockMvc.perform(get("/api/orders").with(OWNER_OF_SHOP_1).param("size", "500"))
                .andExpect(status().isBadRequest());

        verify(orderService, never()).list(any(), anyInt(), anyInt());
    }

    @Test
    void changeStatusReturnsUpdatedOrder() throws Exception {
        when(orderService.changeStatus(1L, 1L, OrderStatus.CONFIRMED)).thenReturn(sample);

        mockMvc.perform(patch("/api/orders/1/status").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk());

        verify(orderService).changeStatus(1L, 1L, OrderStatus.CONFIRMED);
    }

    @Test
    void invalidStatusChangeReturns409() throws Exception {
        when(orderService.changeStatus(1L, 1L, OrderStatus.CANCELLED))
                .thenThrow(new InvalidStatusChangeException(OrderStatus.DELIVERED, OrderStatus.CANCELLED));

        mockMvc.perform(patch("/api/orders/1/status").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail")
                        .value("Cannot change order status from DELIVERED to CANCELLED"));
    }

    @Test
    void unknownStatusValueReturns400() throws Exception {
        mockMvc.perform(patch("/api/orders/1/status").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SHIPPED\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void withoutTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isUnauthorized());

        verify(orderService, never()).list(any(), anyInt(), anyInt());
    }

    @Test
    void oldTokenWithoutShopReturns401() throws Exception {
        mockMvc.perform(get("/api/orders").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_owner"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Your login token is out of date. Please log in again."));
    }

    @Test
    void adminTokenCannotReadOrders() throws Exception {
        mockMvc.perform(get("/api/orders").with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_admin"))))
                .andExpect(status().isForbidden());

        verify(orderService, never()).list(any(), anyInt(), anyInt());
    }

    @Test
    void misspelledFieldIsNamedInTheError() throws Exception {
        mockMvc.perform(post("/api/orders").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+91","items":[{"productID":11,"quantity":1}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "Unknown field 'productID'. Check the spelling (field names are case-sensitive)"));
    }

    @Test
    void missingFieldIsNamedInTheError() throws Exception {
        mockMvc.perform(post("/api/orders").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerPhone":"+91","items":[{"productId":11,"quantity":1}]}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.customerName").value("must not be blank"));
    }

    @Test
    void outOfStockReturns409() throws Exception {
        when(orderService.create(eq(1L), any())).thenThrow(new OutOfStockException("Belt", 0));

        mockMvc.perform(post("/api/orders").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+91","items":[{"productId":11,"quantity":1}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Only 0 left of 'Belt'"));
    }
}
