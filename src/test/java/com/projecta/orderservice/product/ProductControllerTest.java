package com.projecta.orderservice.product;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import com.projecta.orderservice.auth.SecurityConfig;
import com.projecta.orderservice.common.GlobalExceptionHandler;

@WebMvcTest(ProductController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class ProductControllerTest {

    private static final JwtRequestPostProcessor OWNER_OF_SHOP_1 =
            jwt().jwt(t -> t.claim("shopId", 1L)).authorities(new SimpleGrantedAuthority("SCOPE_owner"));
    private static final JwtRequestPostProcessor ADMIN =
            jwt().authorities(new SimpleGrantedAuthority("SCOPE_admin"));

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ProductService productService;

    private Product belt() {
        Product belt = new Product(1L, "Belt", new BigDecimal("599.50"), 10, Instant.parse("2026-12-22T10:00:00Z"));
        ReflectionTestUtils.setField(belt, "id", 5L);
        return belt;
    }

    @Test
    void createReturns201() throws Exception {
        when(productService.create(eq(1L), any())).thenReturn(belt());

        mockMvc.perform(post("/api/products").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Belt\",\"price\":599.50,\"stock\":10}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/products/5"))
                .andExpect(jsonPath("$.id").value(5))
                .andExpect(jsonPath("$.stock").value(10))
                .andExpect(jsonPath("$.shopId").doesNotExist())
                .andExpect(jsonPath("$.version").doesNotExist());
    }

    @Test
    void badValuesAreListedPerField() throws Exception {
        mockMvc.perform(post("/api/products").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"price\":-5,\"stock\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.price").exists())
                .andExpect(jsonPath("$.errors.stock").exists());

        verify(productService, never()).create(any(), any());
    }

    @Test
    void textInsteadOfNumberNamesTheField() throws Exception {
        mockMvc.perform(post("/api/products").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Belt\",\"price\":\"cheap\",\"stock\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Invalid value 'cheap' for field 'price'"));
    }

    @Test
    void updateReturnsProduct() throws Exception {
        when(productService.update(eq(1L), eq(5L), any())).thenReturn(belt());

        mockMvc.perform(put("/api/products/5").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Belt\",\"price\":599.50,\"stock\":10,\"active\":true}"))
                .andExpect(status().isOk());
    }

    @Test
    void sameNameReturns409() throws Exception {
        when(productService.create(eq(1L), any())).thenThrow(new ProductNameTakenException("Belt"));

        mockMvc.perform(post("/api/products").with(OWNER_OF_SHOP_1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Belt\",\"price\":599.50,\"stock\":10}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Your shop already has a product called 'Belt'"));
    }

    @Test
    void adminCannotManageProducts() throws Exception {
        mockMvc.perform(get("/api/products").with(ADMIN)).andExpect(status().isForbidden());
    }
}
