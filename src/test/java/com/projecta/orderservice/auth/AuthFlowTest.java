package com.projecta.orderservice.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

/**
 * The whole app, end to end, with a real PostgreSQL in Docker:
 * Flyway creates the tables, the first owner is created at startup,
 * and we log in and use the token exactly like the iOS app will.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AuthFlowTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    // Since Milestone 13 the app also needs Kafka to start.
    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.1.1");

    // Since Milestone 14 the menu cache lives in Redis.
    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ShopOwnerRepository ownerRepository;

    @Autowired
    private ShopRepository shopRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    /** Adds a product through the API and returns its id. */
    private Integer createProduct(String token, String name, String price, int stock) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"price\":" + price + ",\"stock\":" + stock + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    /**
     * The most important test of Milestone 8: two shops, each with its own
     * owner. Shop A's order must be invisible to shop B in every way.
     */
    @Test
    void ownersOnlySeeTheirOwnShopsOrders() throws Exception {
        Shop shopB = shopRepository.save(new Shop("Shop B", Instant.now()));
        ownerRepository.save(new ShopOwner(shopB.getId(), "owner-b",
                passwordEncoder.encode("owner-b-pass"), Instant.now()));

        String tokenA = login("owner", "owner-pass-123");   // the first shop, made at startup
        String tokenB = login("owner-b", "owner-b-pass");

        // Shop A adds a product and creates an order for it.
        Integer beltId = createProduct(tokenA, "Belt", "599.50", 10);
        MvcResult created = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+919800000001",
                                 "items":[{"productId":%d,"quantity":1}]}
                                """.formatted(beltId)))
                .andExpect(status().isCreated())
                .andReturn();
        Integer orderId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        // Shop A sees it.
        mockMvc.perform(get("/api/orders/" + orderId).header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk());

        // Shop B can't read it, can't change it, and doesn't see it in its list.
        mockMvc.perform(get("/api/orders/" + orderId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Shop B can't see shop A's product either, or use it in an order.
        mockMvc.perform(get("/api/products/" + beltId).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Thief","customerPhone":"+91",
                                 "items":[{"productId":%d,"quantity":1}]}
                                """.formatted(beltId)))
                .andExpect(status().isNotFound());
    }

    @Test
    void firstShopAndOwnerAreCreatedWithHashedPassword() {
        ShopOwner owner = ownerRepository.findByUsername("owner").orElseThrow();
        assertThat(owner.getPasswordHash()).startsWith("{bcrypt}");
        assertThat(shopRepository.findById(owner.getShopId()).orElseThrow().getName()).isEqualTo("My Shop");
    }

    @Test
    void loginThenUseTokenToListOrders() throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();
        String token = JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken");
        assertThat(token).isNotBlank();

        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void wrongPasswordReturns401() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid username or password"));
    }

    @Test
    void ordersWithoutTokenReturn401() throws Exception {
        mockMvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
    }

    @Test
    void ordersWithFakeTokenReturn401() throws Exception {
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer not.a.real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void healthNeedsNoToken() throws Exception {
        mockMvc.perform(get("/api/health")).andExpect(status().isOk());
    }
}
