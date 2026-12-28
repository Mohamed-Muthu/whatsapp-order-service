package com.projecta.orderservice.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

/**
 * Staying logged in, logging out and changing the password, end to end,
 * the way the iPhone app will do it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class SessionFlowTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.1");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    private static final String PASSWORD = "first-password-123";

    @Autowired private MockMvc mockMvc;
    @Autowired private ShopRepository shopRepository;
    @Autowired private ShopOwnerRepository ownerRepository;
    @Autowired private RefreshTokenRepository refreshTokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private String username;

    /** A new owner for every test, so the tests don't affect each other. */
    @BeforeEach
    void createOwner() {
        username = "sess" + System.nanoTime();
        Shop shop = shopRepository.save(new Shop("Shop " + username, Instant.now()));
        ownerRepository.save(new ShopOwner(shop.getId(), username, passwordEncoder.encode(PASSWORD), Instant.now()));
    }

    private ResultActions postJson(String url, String json) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String login(String password) throws Exception {
        return postJson("/api/auth/login", "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return postJson("/api/auth/refresh", "{\"refreshToken\":\"" + refreshToken + "\"}");
    }

    private static String field(String json, String name) {
        return JsonPath.read(json, "$." + name);
    }

    @Test
    void loginGivesShortAccessTokenAndLongRefreshToken() throws Exception {
        postJson("/api/auth/login", "{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.expiresIn").value(900))            // 15 minutes
                .andExpect(jsonPath("$.refreshExpiresIn").value(2592000)) // 30 days
                .andExpect(jsonPath("$.refreshToken").isString());
    }

    @Test
    void refreshGivesNewTokensThatWork() throws Exception {
        String first = login(PASSWORD);

        String second = refresh(field(first, "refreshToken")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(field(second, "refreshToken")).isNotEqualTo(field(first, "refreshToken"));
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + field(second, "accessToken")))
                .andExpect(status().isOk());
    }

    @Test
    void usingAnOldRefreshTokenAgainEndsAllSessions() throws Exception {
        String first = login(PASSWORD);
        String second = refresh(field(first, "refreshToken")).andReturn().getResponse().getContentAsString();

        // Someone replays the FIRST token, which was already used.
        refresh(field(first, "refreshToken")).andExpect(status().isUnauthorized());

        // To be safe, the newest token stops working too: everyone must log in again.
        refresh(field(second, "refreshToken")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Your session has ended. Please log in again."));
    }

    @Test
    void logoutEndsThatSessionOnly() throws Exception {
        String phone = login(PASSWORD);
        String tablet = login(PASSWORD);

        postJson("/api/auth/logout", "{\"refreshToken\":\"" + field(phone, "refreshToken") + "\"}")
                .andExpect(status().isNoContent());

        refresh(field(phone, "refreshToken")).andExpect(status().isUnauthorized());
        refresh(field(tablet, "refreshToken")).andExpect(status().isOk());
    }

    @Test
    void changingThePasswordEndsOtherSessions() throws Exception {
        String phone = login(PASSWORD);
        String tablet = login(PASSWORD);

        String changed = mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", "Bearer " + field(phone, "accessToken"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"second-password-456\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        // The tablet is logged out; the phone got fresh tokens and stays in.
        refresh(field(tablet, "refreshToken")).andExpect(status().isUnauthorized());
        refresh(field(changed, "refreshToken")).andExpect(status().isOk());
        // Old password no longer works, the new one does.
        postJson("/api/auth/login", "{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isUnauthorized());
        login("second-password-456");
        Long ownerId = ownerRepository.findByUsername(username).orElseThrow().getId();
        assertThat(refreshTokenRepository.countByOwnerIdAndRevokedAtIsNull(ownerId)).isEqualTo(2);
    }

    @Test
    void wrongCurrentPasswordOrShortNewPasswordIs400() throws Exception {
        String token = field(login(PASSWORD), "accessToken");

        mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"guess-123456\",\"newPassword\":\"second-password-456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("The current password is not correct"));

        mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"short\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePasswordNeedsALogin() throws Exception {
        postJson("/api/auth/change-password", "{\"currentPassword\":\"a\",\"newPassword\":\"second-password-456\"}")
                .andExpect(status().isUnauthorized());
    }

    @Test
    void adminLoginHasNoRefreshToken() throws Exception {
        postJson("/api/admin/login", "{\"username\":\"admin\",\"password\":\"admin-pass-123\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refreshToken").doesNotExist());
    }
}
