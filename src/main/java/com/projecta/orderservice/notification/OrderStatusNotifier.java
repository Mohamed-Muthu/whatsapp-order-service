package com.projecta.orderservice.notification;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.projecta.orderservice.order.OrderSource;
import com.projecta.orderservice.order.OrderStatus;
import com.projecta.orderservice.order.OrderStatusChangedEvent;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;
import com.projecta.orderservice.whatsapp.WhatsAppClient;
import com.projecta.orderservice.whatsapp.WhatsAppMessage;
import com.projecta.orderservice.whatsapp.WhatsAppMessageRepository;
import com.projecta.orderservice.whatsapp.WhatsAppProperties;

import tools.jackson.databind.ObjectMapper;

/**
 * Listens to "order-status-changed" and tells WhatsApp customers.
 *
 * This runs separately from the owner's request: the owner gets their answer
 * at once, and this listener sends the WhatsApp message in the background.
 * If Meta is slow or down, the owner's app is not affected.
 */
@Component
public class OrderStatusNotifier {

    private static final Logger log = LoggerFactory.getLogger(OrderStatusNotifier.class);

    /** Meta allows free text only within 24 hours of the customer's last message. */
    static final Duration CUSTOMER_SERVICE_WINDOW = Duration.ofHours(24);

    private final ObjectMapper objectMapper;
    private final ShopRepository shopRepository;
    private final WhatsAppMessageRepository messageRepository;
    private final OrderNotificationRepository notificationRepository;
    private final WhatsAppClient whatsAppClient;
    private final WhatsAppProperties whatsAppProperties;
    private final Clock clock;

    public OrderStatusNotifier(ObjectMapper objectMapper, ShopRepository shopRepository,
                               WhatsAppMessageRepository messageRepository,
                               OrderNotificationRepository notificationRepository,
                               WhatsAppClient whatsAppClient, WhatsAppProperties whatsAppProperties,
                               Clock clock) {
        this.objectMapper = objectMapper;
        this.shopRepository = shopRepository;
        this.messageRepository = messageRepository;
        this.notificationRepository = notificationRepository;
        this.whatsAppClient = whatsAppClient;
        this.whatsAppProperties = whatsAppProperties;
        this.clock = clock;
    }

    /**
     * groupId: every listener with the same group shares the work, and Kafka
     * remembers how far the group has read. After a restart we continue where
     * we stopped, so no event is missed.
     */
    @KafkaListener(topics = KafkaTopics.ORDER_STATUS_CHANGED, groupId = "whatsapp-notifier")
    public void onStatusChanged(String json) {
        OrderStatusChangedEvent event = objectMapper.readValue(json, OrderStatusChangedEvent.class);

        if (event.source() != OrderSource.WHATSAPP) {
            return; // orders made in the owner's app have no WhatsApp customer to tell
        }
        if (notificationRepository.existsByOrderIdAndStatus(event.orderId(), event.newStatus())) {
            log.info("Already told the customer that order {} is {}", event.orderId(), event.newStatus());
            return;
        }
        Optional<Shop> shop = shopRepository.findById(event.shopId());
        if (shop.isEmpty() || shop.get().getWhatsappPhoneNumberId() == null) {
            log.warn("Shop {} has no WhatsApp number; can't notify order {}", event.shopId(), event.orderId());
            return;
        }
        String phoneNumberId = shop.get().getWhatsappPhoneNumberId();
        String to = event.customerPhone().replace("+", ""); // WhatsApp ids have no "+"

        OrderNotification.Channel channel;
        if (insideCustomerServiceWindow(shop.get().getId(), to)) {
            whatsAppClient.sendText(phoneNumberId, to, text(event, shop.get().getName()));
            channel = OrderNotification.Channel.WHATSAPP_TEXT;
        } else {
            // More than 24 hours since the customer wrote: only a template
            // that Meta has approved in advance may be sent.
            whatsAppClient.sendTemplate(phoneNumberId, to, whatsAppProperties.statusTemplate(),
                    List.of(event.customerName(), String.valueOf(event.orderId()), statusWord(event.newStatus())));
            channel = OrderNotification.Channel.WHATSAPP_TEMPLATE;
        }
        // If sending threw an exception, we never get here: nothing is
        // recorded, and the error handler retries (see KafkaTopics).
        try {
            notificationRepository.save(new OrderNotification(
                    event.orderId(), event.newStatus(), channel, Instant.now(clock)));
        } catch (DataIntegrityViolationException alreadyRecorded) {
            log.info("Notification for order {} {} was recorded by another listener", event.orderId(), event.newStatus());
        }
    }

    private boolean insideCustomerServiceWindow(Long shopId, String customerPhone) {
        return messageRepository.findFirstByShopIdAndFromPhoneOrderByReceivedAtDesc(shopId, customerPhone)
                .map(WhatsAppMessage::getReceivedAt)
                .map(last -> last.plus(CUSTOMER_SERVICE_WINDOW).isAfter(Instant.now(clock)))
                .orElse(false);
    }

    static String text(OrderStatusChangedEvent event, String shopName) {
        return switch (event.newStatus()) {
            case CONFIRMED -> "Good news, " + event.customerName() + "! " + shopName
                    + " has confirmed your order #" + event.orderId() + ".";
            case DELIVERED -> "Your order #" + event.orderId() + " from " + shopName
                    + " has been delivered. Thank you for shopping with us!";
            case CANCELLED -> "Sorry, " + event.customerName() + ", your order #" + event.orderId()
                    + " from " + shopName + " has been cancelled. Reply Hi to see the menu again.";
            case NEW -> "Your order #" + event.orderId() + " is placed.";
        };
    }

    private static String statusWord(OrderStatus status) {
        return status.name().toLowerCase(); // "confirmed", "delivered", "cancelled"
    }
}
