package com.projecta.orderservice.product;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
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
 * Products and stock end to end, with a real PostgreSQL:
 * prices come from the catalogue, stock goes down and comes back,
 * and two customers can never both buy the last item.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ProductFlowTest {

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

    private String token;

    @BeforeEach
    void login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"))
                .andReturn();
        token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private Integer createProduct(String name, String price, int stock) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\",\"price\":" + price + ",\"stock\":" + stock + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private MvcResult order(Integer productId, int quantity) throws Exception {
        return mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerName":"Ravi","customerPhone":"+919800000001",
                                 "items":[{"productId":%d,"quantity":%d}]}
                                """.formatted(productId, quantity)))
                .andReturn();
    }

    private int stockOf(Integer productId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/products/" + productId)
                        .header("Authorization", "Bearer " + token))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.stock");
    }

    @Test
    void orderUsesCatalogueAndStockGoesDownAndBack() throws Exception {
        Integer shirt = createProduct("Linen shirt", "1499.00", 5);

        MvcResult created = order(shirt, 2);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String json = created.getResponse().getContentAsString();
        assertThat(JsonPath.<Double>read(json, "$.total")).isEqualTo(2998.0);
        assertThat(JsonPath.<String>read(json, "$.items[0].productName")).isEqualTo("Linen shirt");
        assertThat(stockOf(shirt)).isEqualTo(3);

        // The shop raises the price. The old order keeps the price it was sold at.
        mockMvc.perform(put("/api/products/" + shirt)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Linen shirt\",\"price\":1799.00,\"stock\":3}"))
                .andExpect(status().isOk());
        Integer orderId = JsonPath.read(json, "$.id");
        mockMvc.perform(get("/api/orders/" + orderId).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.items[0].unitPrice").value(1499.00));

        // More than in stock -> 409, nothing taken.
        assertThat(order(shirt, 4).getResponse().getStatus()).isEqualTo(409);
        assertThat(stockOf(shirt)).isEqualTo(3);

        // Cancelling gives the 2 shirts back.
        mockMvc.perform(patch("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk());
        assertThat(stockOf(shirt)).isEqualTo(5);
    }

    @Test
    void inactiveProductCannotBeOrdered() throws Exception {
        Integer scarf = createProduct("Silk scarf", "899.00", 5);
        mockMvc.perform(put("/api/products/" + scarf)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Silk scarf\",\"price\":899.00,\"stock\":5,\"active\":false}"))
                .andExpect(status().isOk());

        MvcResult result = order(scarf, 1);
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).contains("no longer available");
    }

    /**
     * Two customers try to buy the LAST belt at the same moment.
     * Exactly one may succeed; the other gets 409, and stock never goes below 0.
     */
    @Test
    void lastItemCanOnlyBeSoldOnce() throws Exception {
        Integer belt = createProduct("Last belt", "599.50", 1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Callable<Integer>> buyers = List.of(
                    () -> order(belt, 1).getResponse().getStatus(),
                    () -> order(belt, 1).getResponse().getStatus());
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : pool.invokeAll(buyers)) {
                statuses.add(answer.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdown();
        }
        assertThat(stockOf(belt)).isZero();
    }
}
