package com.projecta.orderservice.admin;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;

/**
 * Onboarding a new shop end to end, with a real PostgreSQL:
 * the admin creates "Sample Boutique", its owner logs in and takes an order,
 * and nobody crosses into anyone else's area.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class AdminFlowTest {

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

    private String login(String url, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post(url)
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

    @Test
    void adminOnboardsShopAndItsOwnerCanWork() throws Exception {
        String admin = login("/api/admin/login", "admin", "admin-pass-123");

        // 1. The admin creates the shop and its owner.
        mockMvc.perform(post("/api/admin/shops")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"Sample Boutique","ownerUsername":"sample.boutique","ownerPassword":"boutique-pass-123"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shopName").value("Sample Boutique"));

        // 2. The same username again -> 409.
        mockMvc.perform(post("/api/admin/shops")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"shopName":"Copy","ownerUsername":"sample.boutique","ownerPassword":"another-pass-1"}
                                """))
                .andExpect(status().isConflict());

        // 3. The list has the first shop (made at startup) and the new one,
        //    but not "Copy": the failed request left nothing behind.
        mockMvc.perform(get("/api/admin/shops").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[1].name").value("Sample Boutique"));

        // 4. The new owner logs in and creates an order in their own shop.
        String boutique = login("/api/auth/login", "sample.boutique", "boutique-pass-123");
        Integer shirtId = createProduct(boutique, "Linen shirt", "1499.00", 20);
        mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + boutique)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Arun","customerPhone":"+919800000003",
                                 "items":[{"productId":%d,"quantity":1}]}
                                """.formatted(shirtId)))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + boutique))
                .andExpect(jsonPath("$.totalElements").value(1));

        // 5. The first shop's owner still sees none of Sample Boutique's orders.
        String firstOwner = login("/api/auth/login", "owner", "owner-pass-123");
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + firstOwner))
                .andExpect(jsonPath("$.totalElements").value(0));

        // 6. Roles don't mix: owners can't use admin endpoints, admins can't read orders.
        mockMvc.perform(get("/api/admin/shops").header("Authorization", "Bearer " + boutique))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/orders").header("Authorization", "Bearer " + admin))
                .andExpect(status().isForbidden());
    }

    @Test
    void wrongAdminPasswordReturns401() throws Exception {
        mockMvc.perform(post("/api/admin/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerPasswordDoesNotWorkOnAdminLogin() throws Exception {
        mockMvc.perform(post("/api/admin/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"))
                .andExpect(status().isUnauthorized());
    }
}
