package com.projecta.orderservice.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.projecta.orderservice.auth.SecurityConfig;
import com.projecta.orderservice.common.GlobalExceptionHandler;

/** The admin endpoints: who may call them, and what they answer. */
@WebMvcTest(AdminController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class AdminControllerTest {

    private static final JwtRequestPostProcessor ADMIN =
            jwt().authorities(new SimpleGrantedAuthority("SCOPE_admin"));
    private static final JwtRequestPostProcessor OWNER =
            jwt().jwt(t -> t.claim("shopId", 1L)).authorities(new SimpleGrantedAuthority("SCOPE_owner"));

    private static final String NEW_SHOP = """
            {"shopName":"Sample Boutique","ownerUsername":"sample.boutique","ownerPassword":"boutique-pass-123"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AdminAuthService adminAuthService;

    @MockitoBean
    private AdminShopService adminShopService;

    @Test
    void adminCreatesShop() throws Exception {
        when(adminShopService.createShop(any())).thenReturn(new ShopCreatedResponse(
                2L, "Sample Boutique", "sample.boutique", Instant.parse("2026-12-22T10:00:00Z")));

        mockMvc.perform(post("/api/admin/shops").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_SHOP))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/admin/shops/2"))
                .andExpect(jsonPath("$.shopId").value(2))
                .andExpect(jsonPath("$.ownerPassword").doesNotExist());
    }

    @Test
    void ownerCannotCreateShops() throws Exception {
        mockMvc.perform(post("/api/admin/shops").with(OWNER)
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_SHOP))
                .andExpect(status().isForbidden());

        verify(adminShopService, never()).createShop(any());
    }

    @Test
    void withoutTokenReturns401() throws Exception {
        mockMvc.perform(post("/api/admin/shops")
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_SHOP))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void takenUsernameReturns409() throws Exception {
        when(adminShopService.createShop(any())).thenThrow(new UsernameTakenException("sample.boutique"));

        mockMvc.perform(post("/api/admin/shops").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(NEW_SHOP))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Username 'sample.boutique' is already taken"));
    }

    @Test
    void shortPasswordOrBadUsernameReturns400() throws Exception {
        mockMvc.perform(post("/api/admin/shops").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"X","ownerUsername":"Bad Name!","ownerPassword":"short"}
                                """))
                .andExpect(status().isBadRequest());

        verify(adminShopService, never()).createShop(any());
    }

    @Test
    void adminLoginIsOpen() throws Exception {
        when(adminAuthService.login(any()))
                .thenReturn(new com.projecta.orderservice.auth.LoginResponse("t.o.k", "Bearer", 3600));

        mockMvc.perform(post("/api/admin/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin-pass-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("t.o.k"));
    }

    @Test
    void unknownPathIsRefused() throws Exception {
        // "Deny by default": even an admin can't call a path without a rule.
        mockMvc.perform(post("/api/something-new").with(ADMIN))
                .andExpect(status().isForbidden());
    }

    @Test
    void phoneNumberIdMustBeDigits() throws Exception {
        mockMvc.perform(put("/api/admin/shops/1/whatsapp").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumberId\":\"+91 98000\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.phoneNumberId").value("must be only digits (Meta's Phone number ID)"));
    }

    @Test
    void numberLinkedElsewhereReturns409() throws Exception {
        when(adminShopService.linkWhatsApp(1L, "123456789"))
                .thenThrow(new WhatsAppNumberTakenException("123456789"));

        mockMvc.perform(put("/api/admin/shops/1/whatsapp").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumberId\":\"123456789\"}"))
                .andExpect(status().isConflict());
    }
}
