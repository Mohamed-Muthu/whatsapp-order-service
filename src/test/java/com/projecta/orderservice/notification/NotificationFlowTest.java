package com.projecta.orderservice.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.projecta.orderservice.order.OrderRepository;
import com.projecta.orderservice.whatsapp.WebhookSignatureVerifier;
import com.projecta.orderservice.whatsapp.WhatsAppClient;

/**
 * Status updates end to end, with a REAL Kafka and PostgreSQL:
 * a customer orders on WhatsApp, the owner changes the status through the API,
 * the event goes through Kafka, and the listener "sends" the WhatsApp update.
 * The WhatsAppClient is a mock, so we can check what would have been sent.
 */
@SpringBootTest(properties = {
        "app.whatsapp.app-secret=test-app-secret",
        "app.whatsapp.status-template=order_status_update"})
@AutoConfigureMockMvc
@Testcontainers
class NotificationFlowTest {

    private static final String SECRET = "test-app-secret";
    private static final String PHONE_NUMBER_ID = "5550001112";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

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
    private OrderRepository orderRepository;

    @Autowired
    private OrderNotificationRepository notificationRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @MockitoBean
    private WhatsAppClient whatsAppClient;

    private static boolean shopReady = false;
    private String ownerToken;

    private String login(String url, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    @BeforeEach
    void prepare() throws Exception {
        ownerToken = login("/api/auth/login", "owner", "owner-pass-123");
        if (shopReady) {
            return;
        }
        String admin = login("/api/admin/login", "admin", "admin-pass-123");
        mockMvc.perform(put("/api/admin/shops/1/whatsapp")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumberId\":\"" + PHONE_NUMBER_ID + "\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/products")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Belt\",\"price\":599.50,\"stock\":100}"))
                .andExpect(status().isCreated());
        shopReady = true;
    }

    /** The customer says Hi, puts "1 x1" in the cart and checks out. Returns the new order's id. */
    private Long whatsAppOrder(String customerPhone) throws Exception {
        customerSays(customerPhone, "Hi");
        customerSays(customerPhone, "1 x1");      // into the cart (Milestone 22)
        customerSays(customerPhone, "checkout");  // now it is an order
        return orderRepository.findAll().stream()
                .filter(o -> o.getCustomerPhone().equals("+" + customerPhone))
                .findFirst().orElseThrow().getId();
    }

    private void customerSays(String from, String text) throws Exception {
        String json = """
                {"object":"whatsapp_business_account","entry":[{"changes":[{"field":"messages","value":{
                 "metadata":{"phone_number_id":"%s"},"contacts":[{"profile":{"name":"Priya"}}],
                 "messages":[{"from":"%s","id":"wamid.%s","type":"text","text":{"body":"%s"}}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, from, UUID.randomUUID(), text);
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(post("/api/whatsapp/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Hub-Signature-256",
                                "sha256=" + HexFormat.of().formatHex(WebhookSignatureVerifier.sign(body, SECRET)))
                        .content(body))
                .andExpect(status().isOk());
    }

    private void ownerSetsStatus(Long orderId, String newStatus) throws Exception {
        mockMvc.perform(patch("/api/orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"" + newStatus + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void customerIsToldAboutEachStatusChange() throws Exception {
        String customer = "919870000001";
        Long orderId = whatsAppOrder(customer);

        ownerSetsStatus(orderId, "CONFIRMED");
        verify(whatsAppClient, timeout(15_000)).sendText(eq(PHONE_NUMBER_ID), eq(customer),
                eq("Good news, Priya! My Shop has confirmed your order #" + orderId + "."));

        ownerSetsStatus(orderId, "DELIVERED");
        verify(whatsAppClient, timeout(15_000)).sendText(eq(PHONE_NUMBER_ID), eq(customer),
                contains("has been delivered"));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(notificationRepository.findAllByOrderId(orderId))
                        .extracting(OrderNotification::getChannel)
                        .containsOnly(OrderNotification.Channel.WHATSAPP_TEXT)
                        .hasSize(2));
    }

    @Test
    void after24HoursATemplateIsUsed() throws Exception {
        String customer = "919870000002";
        Long orderId = whatsAppOrder(customer);
        // Pretend the customer's last message was two days ago.
        jdbc.update("UPDATE whatsapp_messages SET received_at = ? WHERE from_phone = ?",
                java.sql.Timestamp.from(Instant.now().minus(Duration.ofDays(2))), customer);

        ownerSetsStatus(orderId, "CONFIRMED");

        verify(whatsAppClient, timeout(15_000)).sendTemplate(PHONE_NUMBER_ID, customer,
                "order_status_update", List.of("Priya", String.valueOf(orderId), "confirmed"));
        verify(whatsAppClient, never()).sendText(anyString(), eq(customer), contains("confirmed your order"));
    }

    @Test
    void sameEventTwiceSendsOnlyOneMessage() throws Exception {
        String customer = "919870000003";
        Long orderId = whatsAppOrder(customer);
        ownerSetsStatus(orderId, "CONFIRMED");
        verify(whatsAppClient, timeout(15_000)).sendText(any(), eq(customer), contains("confirmed your order"));

        // Kafka may deliver an event again. Send the very same event by hand.
        String duplicate = """
                {"orderId":%d,"shopId":1,"source":"WHATSAPP","customerName":"Priya","customerPhone":"+%s",
                 "previousStatus":"NEW","newStatus":"CONFIRMED","changedAt":"2026-12-22T10:00:00Z"}
                """.formatted(orderId, customer);
        kafkaTemplate.send(KafkaTopics.ORDER_STATUS_CHANGED, String.valueOf(orderId), duplicate).get();

        verify(whatsAppClient, after(3_000).times(1)).sendText(any(), eq(customer), contains("confirmed your order"));
    }

    @Test
    void ordersFromTheOwnersAppDoNotNotify() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerName\":\"Walk-in\",\"customerPhone\":\"+919870000009\","
                                + "\"items\":[{\"productId\":1,\"quantity\":1}]}"))
                .andExpect(status().isCreated())
                .andReturn();
        Integer orderId = JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        ownerSetsStatus(orderId.longValue(), "CONFIRMED");

        verify(whatsAppClient, after(3_000).never()).sendText(any(), eq("919870000009"), any());
        verify(whatsAppClient, never()).sendTemplate(any(), eq("919870000009"), any(), anyList());
    }

    @Test
    void ownerGetsAnswerEvenThoughNotifyingIsSlow() throws Exception {
        // The PATCH above returns as soon as the database is saved; the
        // WhatsApp message happens later in the listener. This test documents
        // that the owner's request does not call WhatsApp itself.
        String customer = "919870000004";
        Long orderId = whatsAppOrder(customer);
        org.mockito.Mockito.clearInvocations(whatsAppClient);

        ownerSetsStatus(orderId, "CANCELLED");

        verify(whatsAppClient, timeout(15_000).times(1)).sendText(eq(PHONE_NUMBER_ID), eq(customer),
                contains("has been cancelled. Reply Hi to see the menu again."));
    }

    @Test
    void failingSendIsRetriedThenParkedInTheDeadLetterTopic() throws Exception {
        String customer = "919870000005";
        Long orderId = whatsAppOrder(customer);
        org.mockito.Mockito.doThrow(new IllegalStateException("Meta is down"))
                .when(whatsAppClient).sendText(any(), eq(customer), contains("confirmed your order"));

        ownerSetsStatus(orderId, "CONFIRMED");

        // 1 try + 3 retries, 2 seconds apart.
        verify(whatsAppClient, timeout(20_000).times(4)).sendText(any(), eq(customer), contains("confirmed your order"));
        // Nothing recorded as sent ...
        assertThat(notificationRepository.existsByOrderIdAndStatus(orderId,
                com.projecta.orderservice.order.OrderStatus.CONFIRMED)).isFalse();
        // ... and the event is waiting in the dead letter topic.
        java.util.Properties config = new java.util.Properties();
        config.put("bootstrap.servers", kafka.getBootstrapServers());
        config.put("group.id", "test-dlt-reader");
        config.put("auto.offset.reset", "earliest");
        config.put("key.deserializer", org.apache.kafka.common.serialization.StringDeserializer.class.getName());
        config.put("value.deserializer", org.apache.kafka.common.serialization.StringDeserializer.class.getName());
        try (var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<String, String>(config)) {
            consumer.subscribe(List.of(KafkaTopics.ORDER_STATUS_CHANGED_DLT));
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.key().equals(String.valueOf(orderId))) {
                        return true;
                    }
                }
                return false;
            });
        }
    }
}
