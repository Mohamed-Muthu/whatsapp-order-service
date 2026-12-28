package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.jayway.jsonpath.JsonPath;
import com.projecta.orderservice.order.Order;
import com.projecta.orderservice.order.OrderRepository;
import com.projecta.orderservice.order.OrderSource;

/**
 * The WhatsApp webhook end to end, with a real PostgreSQL.
 * We play the part of Meta: we build Meta's JSON and sign it with the app
 * secret. The WhatsAppClient (which would call Meta) is replaced by a mock,
 * so we can check what reply would have been sent.
 */
@SpringBootTest(properties = {
        "app.whatsapp.verify-token=test-verify-token",
        "app.whatsapp.app-secret=test-app-secret",
        "app.whatsapp.max-messages-per-minute=5"})
@AutoConfigureMockMvc
@Testcontainers
class WhatsAppFlowTest {

    private static final String SECRET = "test-app-secret";
    private static final String PHONE_NUMBER_ID = "1065403522429";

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
    private WhatsAppMessageRepository messageRepository;

    @MockitoBean
    private WhatsAppClient whatsAppClient;

    private static boolean shopReady = false;

    private String login(String url, String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    /** Once: link the first shop to a WhatsApp number and give it two products. */
    @BeforeEach
    void prepareShop() throws Exception {
        if (shopReady) {
            return;
        }
        String admin = login("/api/admin/login", "admin", "admin-pass-123");
        mockMvc.perform(put("/api/admin/shops/1/whatsapp")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phoneNumberId\":\"" + PHONE_NUMBER_ID + "\"}"))
                .andExpect(status().isOk());
        String owner = login("/api/auth/login", "owner", "owner-pass-123");
        for (String product : List.of(
                "{\"name\":\"Linen shirt\",\"price\":1499.00,\"stock\":20}",
                "{\"name\":\"Belt\",\"price\":599.50,\"stock\":10}",
                "{\"name\":\"Sold out cap\",\"price\":299.00,\"stock\":0}")) {
            mockMvc.perform(post("/api/products")
                            .header("Authorization", "Bearer " + owner)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(product))
                    .andExpect(status().isCreated());
        }
        shopReady = true;
    }

    /** Meta's JSON for one text message. */
    private static String metaPayload(String phoneNumberId, String messageId, String from, String text) {
        return """
                {"object":"whatsapp_business_account","entry":[{"id":"WABA_ID","changes":[{"field":"messages",
                 "value":{"messaging_product":"whatsapp",
                  "metadata":{"display_phone_number":"15550001111","phone_number_id":"%s"},
                  "contacts":[{"profile":{"name":"Ravi"},"wa_id":"%s"}],
                  "messages":[{"from":"%s","id":"%s","timestamp":"1797915000","type":"text","text":{"body":"%s"}}]}}]}]}
                """.formatted(phoneNumberId, from, from, messageId, text);
    }

    private ResultActions postSigned(String json, String secret) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String signature = "sha256=" + HexFormat.of().formatHex(WebhookSignatureVerifier.sign(body, secret));
        return mockMvc.perform(post("/api/whatsapp/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Hub-Signature-256", signature)
                .content(body));
    }

    @Test
    void verifyHandshakeEchoesChallenge() throws Exception {
        mockMvc.perform(get("/api/whatsapp/webhook")
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", "test-verify-token")
                        .param("hub.challenge", "1158201444"))
                .andExpect(status().isOk())
                .andExpect(content().string("1158201444"));
    }

    @Test
    void verifyHandshakeWithWrongTokenIsRefused() throws Exception {
        mockMvc.perform(get("/api/whatsapp/webhook")
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", "guess")
                        .param("hub.challenge", "1158201444"))
                .andExpect(status().isForbidden());
    }

    @Test
    void customerMessageIsSavedAndAnsweredWithTheMenu() throws Exception {
        postSigned(metaPayload(PHONE_NUMBER_ID, "wamid.HELLO1", "919800000001", "Hi"), SECRET)
                .andExpect(status().isOk());

        // Since Milestone 22 the menu is a list to tap: only what is active and in stock, A to Z.
        ArgumentCaptor<WhatsAppReply> reply = ArgumentCaptor.forClass(WhatsAppReply.class);
        verify(whatsAppClient).send(eq(PHONE_NUMBER_ID), eq("919800000001"), reply.capture());
        assertThat(reply.getValue()).isInstanceOf(WhatsAppReply.MenuList.class);
        WhatsAppReply.MenuList list = (WhatsAppReply.MenuList) reply.getValue();
        assertThat(list.rows()).extracting(WhatsAppReply.Row::title).containsExactly("1. Belt", "2. Linen shirt");
        assertThat(list.rows()).extracting(WhatsAppReply.Row::description).containsExactly("Rs. 599.50", "Rs. 1,499.00");
        assertThat(list.rows().get(0).id()).startsWith("P:");
        assertThat(list.allText()).doesNotContain("Sold out cap");

        WhatsAppMessage saved = messageRepository.findAll().stream()
                .filter(m -> m.getWaMessageId().equals("wamid.HELLO1")).findFirst().orElseThrow();
        assertThat(saved.getText()).isEqualTo("Hi");
        assertThat(saved.getFromPhone()).isEqualTo("919800000001");
        assertThat(saved.isReplied()).isTrue();
    }

    @Test
    void sameMessageTwiceIsHandledOnce() throws Exception {
        String json = metaPayload(PHONE_NUMBER_ID, "wamid.TWICE", "919800000002", "Menu please");
        postSigned(json, SECRET).andExpect(status().isOk());
        postSigned(json, SECRET).andExpect(status().isOk());

        verify(whatsAppClient, times(1)).send(any(), eq("919800000002"), any());
        assertThat(messageRepository.findAll().stream()
                .filter(m -> m.getWaMessageId().equals("wamid.TWICE"))).hasSize(1);
    }

    @Test
    void wrongSignatureIsRejectedAndNothingIsSaved() throws Exception {
        postSigned(metaPayload(PHONE_NUMBER_ID, "wamid.FAKE", "919800000003", "Hi"), "not-the-secret")
                .andExpect(status().isUnauthorized());

        assertThat(messageRepository.findAll().stream()
                .filter(m -> m.getWaMessageId().equals("wamid.FAKE"))).isEmpty();
        verify(whatsAppClient, never()).send(any(), eq("919800000003"), any());
    }

    @Test
    void missingSignatureIsRejected() throws Exception {
        mockMvc.perform(post("/api/whatsapp/webhook")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(metaPayload(PHONE_NUMBER_ID, "wamid.NOSIG", "919800000004", "Hi")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void messageToUnknownNumberIsIgnoredButAccepted() throws Exception {
        // 200 so Meta doesn't retry; but no shop, so nothing is saved or sent.
        postSigned(metaPayload("999999999", "wamid.NOSHOP", "919800000005", "Hi"), SECRET)
                .andExpect(status().isOk());

        verify(whatsAppClient, never()).send(eq("999999999"), any(), any());
    }

    @Test
    void deliveryStatusUpdatesAreAccepted() throws Exception {
        String statuses = """
                {"object":"whatsapp_business_account","entry":[{"changes":[{"field":"messages",
                 "value":{"metadata":{"phone_number_id":"%s"},
                  "statuses":[{"id":"wamid.X","status":"delivered","recipient_id":"919800000001"}]}}]}]}
                """.formatted(PHONE_NUMBER_ID);
        postSigned(statuses, SECRET).andExpect(status().isOk());
    }

    // ---------- Milestone 12: ordering on WhatsApp ----------

    @Autowired
    private OrderRepository orderRepository;

    /** Sends one signed customer message and returns the reply we would send back. */
    private String chat(String from, String text) throws Exception {
        reset(whatsAppClient);
        postSigned(metaPayload(PHONE_NUMBER_ID, "wamid." + java.util.UUID.randomUUID(), from, text), SECRET)
                .andExpect(status().isOk());
        return lastReply(from).allText();
    }

    private WhatsAppReply lastReply(String from) {
        ArgumentCaptor<WhatsAppReply> reply = ArgumentCaptor.forClass(WhatsAppReply.class);
        verify(whatsAppClient).send(eq(PHONE_NUMBER_ID), eq(from), reply.capture());
        return reply.getValue();
    }

    @Test
    void customerOrdersFromTheMenu() throws Exception {
        String customer = "919811111111";
        // The menu: 1. Belt (599.50), 2. Linen shirt (1499.00).
        assertThat(chat(customer, "Hi")).contains("1. Belt").contains("2. Linen shirt").contains("1 x2, 2 x1");

        long before = orderRepository.count();
        // Since Milestone 22, typed numbers go into the CART, not straight into an order.
        String cart = chat(customer, "2 x2, 1 x1");
        assertThat(cart)
                .startsWith("Added 2 x Linen shirt, 1 x Belt.")
                .contains("2 x Linen shirt = Rs. 2,998.00")
                .contains("Total: Rs. 3,597.50")
                .contains("[Add more] [Checkout] [Clear cart]");
        assertThat(orderRepository.count()).isEqualTo(before);

        String confirmation = chat(customer, "checkout");

        assertThat(confirmation)
                .contains("Your order #")
                .contains("2 x Linen shirt = Rs. 2,998.00")
                .contains("1 x Belt = Rs. 599.50")
                .contains("Total: Rs. 3,597.50");
        Order order = orderRepository.findAll().stream()
                .filter(o -> o.getCustomerPhone().equals("+" + customer)).findFirst().orElseThrow();
        assertThat(order.getSource()).isEqualTo(OrderSource.WHATSAPP);
        assertThat(order.getCustomerName()).isEqualTo("Ravi"); // from the WhatsApp profile
        assertThat(order.getShopId()).isEqualTo(1L);
    }

    @Test
    void tooManyItemsGetsAClearAnswerAndNoOrder() throws Exception {
        String customer = "919822222222";
        chat(customer, "menu");
        long before = orderRepository.count();

        chat(customer, "1 x50");  // into the cart: stock is checked at checkout

        assertThat(chat(customer, "checkout"))
                .startsWith("Sorry, we could not place your order: Only")
                .contains("left of 'Belt'")
                .contains("50 x Belt");        // the cart is kept, so the customer can clear it
        assertThat(orderRepository.count()).isEqualTo(before);
    }

    @Test
    void numberNotOnTheMenuIsExplained() throws Exception {
        String customer = "919833333333";
        chat(customer, "Hi");

        assertThat(chat(customer, "7 x1")).contains("there is no item 7 on the menu (it has 2 items)");
    }

    @Test
    void orderingBeforeSeeingAMenuSendsTheMenu() throws Exception {
        assertThat(chat("919844444444", "1 x1"))
                .contains("Please order from our latest menu.")
                .contains("1. Belt");
    }

    @Test
    void tooManyMessagesGetOneWarningThenSilence() throws Exception {
        String spammer = "919800000099";
        for (int i = 1; i <= 8; i++) {
            postSigned(metaPayload(PHONE_NUMBER_ID, "wamid.SPAM" + i, spammer, "Hi " + i), SECRET)
                    .andExpect(status().isOk()); // Meta always gets 200, or it would resend
        }

        // 5 menus (the limit), then ONE "slow down", then nothing for messages 7 and 8.
        verify(whatsAppClient, times(5)).send(any(), eq(spammer), argThat(r -> r.allText().contains("View menu")));
        verify(whatsAppClient, times(1)).send(any(), eq(spammer), argThat(r -> r.allText().contains("very quickly")));
        verify(whatsAppClient, times(6)).send(any(), eq(spammer), any());
        // All 8 are still saved, so the owner can see them.
        assertThat(messageRepository.findAll().stream()
                .filter(m -> m.getFromPhone().equals(spammer))).hasSize(8);

        // Another customer of the same shop is not affected.
        postSigned(metaPayload(PHONE_NUMBER_ID, "wamid.CALM1", "919800000098", "Hi"), SECRET)
                .andExpect(status().isOk());
        verify(whatsAppClient).send(any(), eq("919800000098"), argThat(r -> r.allText().contains("View menu")));
    }

    // ---------- Milestone 22: the cart ----------

    @Autowired
    private CartItemRepository cartItemRepository;

    /** Meta's JSON when the customer taps a list row or a button. */
    private static String tapPayload(String messageId, String from, String kind, String id, String title) {
        return """
                {"object":"whatsapp_business_account","entry":[{"id":"WABA_ID","changes":[{"field":"messages",
                 "value":{"messaging_product":"whatsapp",
                  "metadata":{"display_phone_number":"15550001111","phone_number_id":"%s"},
                  "contacts":[{"profile":{"name":"Ravi"},"wa_id":"%s"}],
                  "messages":[{"from":"%s","id":"%s","timestamp":"1797915000","type":"interactive",
                    "interactive":{"type":"%s","%s":{"id":"%s","title":"%s"}}}]}}]}]}
                """.formatted(PHONE_NUMBER_ID, from, from, messageId, kind, kind, id, title);
    }

    private WhatsAppReply tap(String from, String kind, String id, String title) throws Exception {
        reset(whatsAppClient);
        postSigned(tapPayload("wamid." + java.util.UUID.randomUUID(), from, kind, id, title), SECRET)
                .andExpect(status().isOk());
        return lastReply(from);
    }

    private String beltRowId(String customer) throws Exception {
        chat(customer, "Hi");
        WhatsAppReply.MenuList menu = (WhatsAppReply.MenuList) lastReplyAfter(customer);
        return menu.rows().get(0).id(); // 1. Belt
    }

    private WhatsAppReply lastReplyAfter(String from) {
        return lastReply(from);
    }

    @Test
    void tappingAddsToTheCartAndCheckoutPlacesTheOrder() throws Exception {
        String customer = "919855555555";
        String belt = beltRowId(customer);

        WhatsAppReply first = tap(customer, "list_reply", belt, "1. Belt");
        assertThat(first).isInstanceOf(WhatsAppReply.Buttons.class);
        assertThat(((WhatsAppReply.Buttons) first).buttons()).extracting(WhatsAppReply.Button::id)
                .containsExactly("MENU", "CHECKOUT", "CLEAR");
        assertThat(first.allText()).startsWith("Added 1 x Belt.").contains("Total: Rs. 599.50");

        // "Add more" shows the list again; then a Linen shirt joins the Belt.
        WhatsAppReply.MenuList again = (WhatsAppReply.MenuList) tap(customer, "button_reply", "MENU", "Add more");
        String shirt = again.rows().get(1).id();
        assertThat(tap(customer, "list_reply", shirt, "2. Linen shirt").allText())
                .contains("1 x Belt = Rs. 599.50").contains("1 x Linen shirt = Rs. 1,499.00")
                .contains("Total: Rs. 2,098.50");

        long before = orderRepository.count();
        WhatsAppReply done = tap(customer, "button_reply", "CHECKOUT", "Checkout");
        assertThat(done.allText()).contains("Your order #").contains("Total: Rs. 2,098.50");
        assertThat(orderRepository.count()).isEqualTo(before + 1);
        assertThat(cartItemRepository.countByShopIdAndCustomerPhone(1L, customer)).isZero();

        // The owner sees what was tapped.
        assertThat(messageRepository.findAll().stream()
                .filter(m -> m.getFromPhone().equals(customer)).map(WhatsAppMessage::getText))
                .contains("1. Belt", "Add more", "2. Linen shirt", "Checkout");
    }

    @Test
    void theCartIsKeptInTheDatabase() throws Exception {
        String customer = "919866666666";
        chat(customer, "Hi");
        chat(customer, "2 x1");

        // A row in whatsapp_cart_items: it is still there after a restart or a new version.
        assertThat(cartItemRepository.findByShopIdAndCustomerPhoneOrderByAddedAtAscIdAsc(1L, customer))
                .singleElement().extracting(CartItem::getQuantity).isEqualTo(1);
        assertThat(chat(customer, "cart")).startsWith("Here is your cart.").contains("1 x Linen shirt");
        // Typing an item again adds to it, it doesn't make a second line.
        assertThat(chat(customer, "2 x3")).contains("4 x Linen shirt");
        assertThat(cartItemRepository.countByShopIdAndCustomerPhone(1L, customer)).isEqualTo(1);
    }

    @Test
    void clearCartEmptiesItAndShowsTheMenu() throws Exception {
        String customer = "919877777777";
        chat(customer, "Hi");
        chat(customer, "1 x1, 2 x1");

        WhatsAppReply cleared = tap(customer, "button_reply", "CLEAR", "Clear cart");

        assertThat(cleared).isInstanceOf(WhatsAppReply.MenuList.class);
        assertThat(cleared.allText()).contains("Your cart is empty now.");
        assertThat(cartItemRepository.countByShopIdAndCustomerPhone(1L, customer)).isZero();
        assertThat(chat(customer, "checkout")).contains("Your cart is empty.");
    }

    @Test
    void anOldTapOnAProductThatIsGoneIsExplained() throws Exception {
        String customer = "919888888888";
        chat(customer, "Hi");
        // "P:999999" is not on today's menu (as if it sold out after the list was sent).
        assertThat(tap(customer, "list_reply", "P:999999", "9. Old item").allText())
                .contains("Sorry, that item is not available any more.")
                .contains("1. Belt");
        assertThat(cartItemRepository.countByShopIdAndCustomerPhone(1L, customer)).isZero();
    }

    @Test
    void twoCheckoutsAtTheSameMomentMakeOneOrder() throws Exception {
        String customer = "919899999999";
        chat(customer, "Hi");
        chat(customer, "2 x1");
        long before = orderRepository.count();

        // A double tap: both "Checkout" messages arrive together.
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<?>> both = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String id = "wamid.DOUBLE" + i;
            both.add(pool.submit(() -> {
                start.await();
                postSigned(tapPayload(id, customer, "button_reply", "CHECKOUT", "Checkout"), SECRET)
                        .andExpect(status().isOk());
                return null;
            }));
        }
        start.countDown();
        for (java.util.concurrent.Future<?> f : both) {
            f.get();
        }
        pool.shutdown();

        assertThat(orderRepository.count()).isEqualTo(before + 1);
    }
}
