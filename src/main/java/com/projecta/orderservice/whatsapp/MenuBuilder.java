package com.projecta.orderservice.whatsapp;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.projecta.orderservice.order.Order;
import com.projecta.orderservice.order.OrderItem;
import com.projecta.orderservice.menu.Menu;
import com.projecta.orderservice.menu.MenuItem;

/** All the texts we send on WhatsApp, in one place. */
@Component
public class MenuBuilder {

    static final String HOW_TO_ORDER =
            "To add to your cart, reply with the item number and quantity, for example: 1 x2, 2 x1";

    // The ids behind the buttons (Milestone 22). Meta sends the id back when one is tapped.
    static final String ADD_MORE = "MENU";
    static final String CHECKOUT = "CHECKOUT";
    static final String CLEAR = "CLEAR";
    /** A list row's id is "P:" + the product id, e.g. "P:7". */
    static final String PRODUCT = "P:";

    public String build(String shopName, Menu menu) {
        if (menu.isEmpty()) {
            return "Welcome to " + shopName + "! Sorry, we have no products available right now.";
        }
        StringBuilder text = new StringBuilder("Welcome to " + shopName + "! Here is what we have today:\n\n");
        List<MenuItem> items = menu.items();
        for (int i = 0; i < items.size(); i++) {
            MenuItem item = items.get(i);
            text.append(i + 1).append(". ").append(item.name())
                    .append(" - ").append(Money.format(item.price())).append('\n');
        }
        text.append('\n').append(HOW_TO_ORDER);
        return text.toString();
    }

    /**
     * The menu as WhatsApp's list: one "View menu" button that opens the products,
     * each with its number, so typing "1 x2" still works. More than 10 products
     * don't fit in a list (Meta's limit), so then it is the numbered text menu.
     */
    public WhatsAppReply menu(String shopName, Menu menu, String intro) {
        String start = intro == null ? "" : intro + "\n\n";
        if (menu.isEmpty() || menu.items().size() > WhatsAppReply.MAX_ROWS) {
            return new WhatsAppReply.Text(start + build(shopName, menu));
        }
        List<WhatsAppReply.Row> rows = new ArrayList<>();
        List<MenuItem> items = menu.items();
        for (int i = 0; i < items.size(); i++) {
            MenuItem item = items.get(i);
            rows.add(new WhatsAppReply.Row(PRODUCT + item.productId(), (i + 1) + ". " + item.name(),
                    Money.format(item.price())));
        }
        return new WhatsAppReply.MenuList(shopName,
                start + "Welcome to " + shopName + "! Tap *View menu* and pick an item to add it to your cart.\n\n"
                        + "Or type item numbers, for example: 1 x2, 2 x1",
                "View menu", rows);
    }

    /** The cart with today's prices, and the three buttons under it. */
    public WhatsAppReply cart(String intro, Map<Long, Integer> lines, Menu menu) {
        Map<Long, MenuItem> byId = new HashMap<>();
        menu.items().forEach(item -> byId.put(item.productId(), item));
        StringBuilder text = new StringBuilder(intro).append("\n\nYour cart:\n");
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Long, Integer> line : lines.entrySet()) {
            MenuItem item = byId.get(line.getKey());
            if (item == null) {
                text.append(line.getValue()).append(" x (no longer available)\n");
                continue;
            }
            BigDecimal lineTotal = item.price().multiply(BigDecimal.valueOf(line.getValue()));
            total = total.add(lineTotal);
            text.append(line.getValue()).append(" x ").append(item.name())
                    .append(" = ").append(Money.format(lineTotal)).append('\n');
        }
        text.append("\nTotal: ").append(Money.format(total));
        return new WhatsAppReply.Buttons(text.toString(), List.of(
                new WhatsAppReply.Button(ADD_MORE, "Add more"),
                new WhatsAppReply.Button(CHECKOUT, "Checkout"),
                new WhatsAppReply.Button(CLEAR, "Clear cart")));
    }

    /** "2 x Coffee, 1 x Tea" */
    public String added(Map<Long, Integer> products, Menu menu) {
        Map<Long, String> names = new HashMap<>();
        menu.items().forEach(item -> names.put(item.productId(), item.name()));
        StringBuilder text = new StringBuilder("Added ");
        String separator = "";
        for (Map.Entry<Long, Integer> p : products.entrySet()) {
            text.append(separator).append(p.getValue()).append(" x ").append(names.getOrDefault(p.getKey(), "item"));
            separator = ", ";
        }
        return text.append('.').toString();
    }

    public String confirmation(Order order) {
        StringBuilder text = new StringBuilder("Thank you, " + order.getCustomerName() + "! Your order #"
                + order.getId() + " is placed:\n\n");
        for (OrderItem item : order.getItems()) {
            text.append(item.quantity()).append(" x ").append(item.productName())
                    .append(" = ").append(Money.format(item.lineTotal())).append('\n');
        }
        text.append("\nTotal: ").append(Money.format(order.getTotal()))
                .append("\n\nThe shop will confirm your order soon. Send Hi to order again.");
        return text.toString();
    }

    /** Sent once when a customer sends too many messages in one minute. */
    public String slowDown() {
        return "You are sending messages very quickly. Please wait a minute, then send your order again.";
    }

    /** Why checkout failed. Your cart is kept, so the customer can clear it or try again. */
    public String problem(String reason) {
        return "Sorry, we could not place your order: " + reason + ".";
    }
}
