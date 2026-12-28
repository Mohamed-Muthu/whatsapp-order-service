package com.projecta.orderservice.whatsapp;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.projecta.orderservice.order.CreateOrderRequest;
import com.projecta.orderservice.order.Order;
import com.projecta.orderservice.order.OrderService;
import com.projecta.orderservice.order.OrderSource;
import com.projecta.orderservice.menu.Menu;
import com.projecta.orderservice.menu.ShopMenuService;
import com.projecta.orderservice.product.OutOfStockException;
import com.projecta.orderservice.product.ProductNotFoundException;
import com.projecta.orderservice.product.ProductUnavailableException;
import com.projecta.orderservice.shop.Shop;
import com.projecta.orderservice.shop.ShopRepository;

import tools.jackson.databind.JsonNode;

/**
 * Handles what Meta sends to the webhook.
 *
 * Meta's JSON looks like this (shortened):
 * <pre>
 * {"object":"whatsapp_business_account",
 *  "entry":[{"changes":[{"field":"messages","value":{
 *      "metadata":{"phone_number_id":"123456"},          <- which shop
 *      "contacts":[{"profile":{"name":"Ravi"}}],         <- customer's WhatsApp name
 *      "messages":[{"from":"919800000001",               <- which customer
 *                   "id":"wamid.ABC...",                 <- Meta's message id
 *                   "type":"text",
 *                   "text":{"body":"1 x2, 2 x1"}}]}}]}]}
 * </pre>
 * We read it as a JSON tree (JsonNode) rather than fixed Java classes,
 * because Meta sends many fields we don't need and adds new ones over time.
 *
 * What we answer (Milestone 22: with a cart):
 *   - "Hi" or anything else      -> the menu, as a list to tap ("View menu")
 *   - a tapped product           -> 1 of it into the cart, then the cart with
 *                                   buttons: Add more / Checkout / Clear cart
 *   - typed numbers ("1 x2, 3")  -> those items into the cart (not an order yet!)
 *   - Checkout (button or word)  -> the cart becomes a real order, confirmed
 *   - Clear cart, or "clear"     -> empty cart, and the menu again
 *   - "cart"                     -> shows the cart
 *
 * Note: this class is NOT one big @Transactional. Each step (save message,
 * place order, remember menu) commits on its own. That way a failed order
 * (out of stock) does not undo saving the message, and we never hold a
 * database connection while waiting for Meta's API.
 */
@Service
public class WhatsAppMessageService {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppMessageService.class);
    private static final String DEFAULT_CUSTOMER_NAME = "WhatsApp customer";

    private final ShopRepository shopRepository;
    private final ShopMenuService shopMenuService;
    private final WhatsAppMessageRepository messageRepository;
    private final WhatsAppConversationRepository conversationRepository;
    private final OrderMessageParser parser;
    private final OrderService orderService;
    private final MenuBuilder menuBuilder;
    private final WhatsAppClient whatsAppClient;
    private final CustomerRateLimiter rateLimiter;
    private final CartService cartService;
    private final Clock clock;

    public WhatsAppMessageService(ShopRepository shopRepository, ShopMenuService shopMenuService,
                                  WhatsAppMessageRepository messageRepository,
                                  WhatsAppConversationRepository conversationRepository,
                                  OrderMessageParser parser, OrderService orderService,
                                  MenuBuilder menuBuilder, WhatsAppClient whatsAppClient,
                                  CustomerRateLimiter rateLimiter, CartService cartService, Clock clock) {
        this.shopRepository = shopRepository;
        this.shopMenuService = shopMenuService;
        this.messageRepository = messageRepository;
        this.conversationRepository = conversationRepository;
        this.parser = parser;
        this.orderService = orderService;
        this.menuBuilder = menuBuilder;
        this.whatsAppClient = whatsAppClient;
        this.rateLimiter = rateLimiter;
        this.cartService = cartService;
        this.clock = clock;
    }

    /** Goes through every message in one webhook call. */
    public void handle(JsonNode payload) {
        for (JsonNode entry : payload.path("entry")) {
            for (JsonNode change : entry.path("changes")) {
                JsonNode value = change.path("value");
                String phoneNumberId = value.path("metadata").path("phone_number_id").asString("");
                String customerName = value.path("contacts").path(0).path("profile").path("name")
                        .asString(DEFAULT_CUSTOMER_NAME);
                // "statuses" (sent, delivered, read) have no "messages": nothing to do.
                for (JsonNode message : value.path("messages")) {
                    handleMessage(phoneNumberId, customerName, message);
                }
            }
        }
    }

    private void handleMessage(String phoneNumberId, String customerName, JsonNode message) {
        String waMessageId = message.path("id").asString("");
        String from = message.path("from").asString("");
        if (waMessageId.isEmpty() || from.isEmpty()) {
            return;
        }
        Optional<Shop> found = shopRepository.findByWhatsappPhoneNumberId(phoneNumberId);
        if (found.isEmpty()) {
            log.warn("WhatsApp message to unknown number id {}; no shop is linked to it", phoneNumberId);
            return;
        }
        Shop shop = found.get();
        String type = message.path("type").asString("unknown");
        String text = message.path("text").path("body").asString(null);
        // A tapped button or list row (Milestone 22): Meta sends its id and title.
        String choiceId = null;
        if ("interactive".equals(type)) {
            JsonNode interactive = message.path("interactive");
            JsonNode choice = interactive.has("list_reply") ? interactive.path("list_reply") : interactive.path("button_reply");
            choiceId = choice.path("id").asString(null);
            text = choice.path("title").asString(null);   // saved, so the owner sees what was tapped
        }

        // Save FIRST. Meta may send the same message again; the unique message
        // id makes the second save fail, so we never place an order twice.
        WhatsAppMessage saved;
        try {
            if (messageRepository.existsByWaMessageId(waMessageId)) {
                log.info("Ignoring duplicate WhatsApp message {}", waMessageId);
                return;
            }
            saved = messageRepository.save(new WhatsAppMessage(
                    waMessageId, shop.getId(), from, type, text, Instant.now(clock)));
        } catch (DataIntegrityViolationException duplicate) {
            log.info("Ignoring duplicate WhatsApp message {}", waMessageId);
            return;
        }

        // Too many messages from this customer this minute? (Milestone 15)
        // Checked AFTER the duplicate check, so Meta re-sending a message
        // does not count against the customer.
        CustomerRateLimiter.Decision decision = rateLimiter.check(shop.getId(), from);
        if (decision == CustomerRateLimiter.Decision.BLOCK) {
            log.info("Not answering message {} from {}: over the limit", waMessageId, from);
            return; // saved, but no order and no reply
        }

        WhatsAppReply reply;
        if (decision == CustomerRateLimiter.Decision.WARN) {
            reply = new WhatsAppReply.Text(menuBuilder.slowDown()); // only once per minute
        } else {
            reply = answer(shop, from, customerName, text, choiceId);
        }

        try {
            whatsAppClient.send(phoneNumberId, from, reply);
            saved.markReplied();
            messageRepository.save(saved);
        } catch (RuntimeException e) {
            // Sending failed (Meta down, wrong token ...). The message stays
            // with replied = false, and we still answer Meta with 200,
            // otherwise Meta would send the same message again and again.
            log.error("Could not send WhatsApp reply to {}: {}", from, e.getMessage());
        }
    }

    /** Decides the answer to one message. */
    private WhatsAppReply answer(Shop shop, String from, String customerName, String text, String choiceId) {
        if (choiceId != null) {
            if (choiceId.startsWith(MenuBuilder.PRODUCT)) {
                return addTapped(shop, from, choiceId.substring(MenuBuilder.PRODUCT.length()));
            }
            return switch (choiceId) {
                case MenuBuilder.CHECKOUT -> checkout(shop, from, customerName);
                case MenuBuilder.CLEAR -> clear(shop, from);
                default -> menu(shop, from, null); // "Add more", or an id we don't know
            };
        }
        String word = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        switch (word) {
            case "checkout", "check out" -> { return checkout(shop, from, customerName); }
            case "clear", "clear cart" -> { return clear(shop, from); }
            case "cart" -> { return showCart(shop, from); }
            default -> { }
        }
        return parser.parse(text)
                .map(lines -> addTyped(shop, from, lines))
                .orElseGet(() -> menu(shop, from, null));
    }

    /** Builds the menu, remembers its numbering for this customer (for typed numbers). */
    private WhatsAppReply menu(Shop shop, String customerPhone, String intro) {
        // From the Redis cache when possible (Milestone 14), else from the database.
        Menu menu = shopMenuService.forShop(shop.getId());

        WhatsAppConversation conversation = conversationRepository
                .findByShopIdAndCustomerPhone(shop.getId(), customerPhone)
                .orElseGet(() -> new WhatsAppConversation(shop.getId(), customerPhone));
        conversation.rememberMenu(menu.productIds(), Instant.now(clock));
        conversationRepository.save(conversation);

        return menuBuilder.menu(shop.getName(), menu, intro);
    }

    /** A product tapped in the list: 1 of it into the cart. */
    private WhatsAppReply addTapped(Shop shop, String customerPhone, String productIdText) {
        Menu menu = shopMenuService.forShop(shop.getId());
        Long productId;
        try {
            productId = Long.valueOf(productIdText);
        } catch (NumberFormatException e) {
            return menu(shop, customerPhone, null);
        }
        if (!menu.productIds().contains(productId)) {
            // Tapped in an old list: sold out or switched off since then.
            return menu(shop, customerPhone, "Sorry, that item is not available any more.");
        }
        return addToCart(shop, customerPhone, Map.of(productId, 1), menu);
    }

    /** "1 x2, 3" typed: those items into the cart, using the menu this customer saw. */
    private WhatsAppReply addTyped(Shop shop, String customerPhone, List<OrderMessageParser.Line> lines) {
        Optional<WhatsAppConversation> conversation =
                conversationRepository.findByShopIdAndCustomerPhone(shop.getId(), customerPhone);
        if (conversation.isEmpty() || !conversation.get().hasValidMenu(Instant.now(clock))) {
            // No menu yet, or it's more than a day old: the numbers may mean other products now.
            return menu(shop, customerPhone, "Please order from our latest menu.");
        }
        List<Long> numbered = conversation.get().getMenuProductIds();
        Map<Long, Integer> products = new LinkedHashMap<>();
        for (OrderMessageParser.Line line : lines) {
            if (line.menuNumber() > numbered.size()) {
                return new WhatsAppReply.Text("Sorry, there is no item " + line.menuNumber()
                        + " on the menu (it has " + numbered.size() + " items). " + MenuBuilder.HOW_TO_ORDER);
            }
            products.merge(numbered.get(line.menuNumber() - 1), line.quantity(), Integer::sum);
        }
        Menu menu = shopMenuService.forShop(shop.getId());
        if (!menu.productIds().containsAll(products.keySet())) {
            return menu(shop, customerPhone, "Sorry, something you chose is not available any more.");
        }
        return addToCart(shop, customerPhone, products, menu);
    }

    private WhatsAppReply addToCart(Shop shop, String customerPhone, Map<Long, Integer> products, Menu menu) {
        if (cartService.add(shop.getId(), customerPhone, products) == CartService.AddResult.CART_FULL) {
            return menuBuilder.cart("Your cart is full (" + CartItem.MAX_LINES
                    + " different items). Please check out first.", cartService.lines(shop.getId(), customerPhone), menu);
        }
        return menuBuilder.cart(menuBuilder.added(products, menu), cartService.lines(shop.getId(), customerPhone), menu);
    }

    private WhatsAppReply showCart(Shop shop, String customerPhone) {
        Map<Long, Integer> lines = cartService.lines(shop.getId(), customerPhone);
        if (lines.isEmpty()) {
            return menu(shop, customerPhone, "Your cart is empty.");
        }
        return menuBuilder.cart("Here is your cart.", lines, shopMenuService.forShop(shop.getId()));
    }

    private WhatsAppReply clear(Shop shop, String customerPhone) {
        cartService.clear(shop.getId(), customerPhone);
        return menu(shop, customerPhone, "Your cart is empty now.");
    }

    /** The cart becomes a real order. If that fails, the cart is put back as it was. */
    private WhatsAppReply checkout(Shop shop, String customerPhone, String customerName) {
        Map<Long, Integer> lines = cartService.takeAll(shop.getId(), customerPhone);
        if (lines.isEmpty()) {
            return menu(shop, customerPhone, "Your cart is empty.");
        }
        Menu menu = shopMenuService.forShop(shop.getId());
        Set<Long> gone = lines.keySet().stream()
                .filter(id -> !menu.productIds().contains(id)).collect(Collectors.toSet());
        if (!gone.isEmpty()) {
            // Sold out or switched off since it was added: take it out and let the customer decide.
            lines.keySet().removeAll(gone);
            if (lines.isEmpty()) {
                return menu(shop, customerPhone, "Sorry, what was in your cart is not available any more.");
            }
            cartService.putBack(shop.getId(), customerPhone, lines);
            return menuBuilder.cart("Sorry, " + gone.size() + " item(s) in your cart are not available any more,"
                    + " so we took them out. Tap Checkout again to order the rest.", lines, menu);
        }

        List<CreateOrderRequest.Item> items = new ArrayList<>();
        lines.forEach((productId, quantity) -> items.add(new CreateOrderRequest.Item(productId, quantity)));
        String reason;
        try {
            // The SAME service the owner's app uses: same prices, stock and rules.
            Order order = orderService.create(shop.getId(),
                    new CreateOrderRequest(customerName, "+" + customerPhone, items),
                    OrderSource.WHATSAPP);
            log.info("WhatsApp order #{} placed for shop {}", order.getId(), shop.getId());
            return new WhatsAppReply.Text(menuBuilder.confirmation(order));
        } catch (OutOfStockException | ProductUnavailableException e) {
            reason = e.getMessage();
        } catch (ProductNotFoundException e) {
            reason = "one of the items is no longer sold";
        } catch (ObjectOptimisticLockingFailureException e) {
            reason = "someone else just bought the same item. Please tap Checkout again";
        }
        cartService.putBack(shop.getId(), customerPhone, lines);
        return menuBuilder.cart(menuBuilder.problem(reason), lines, menu);
    }
}
