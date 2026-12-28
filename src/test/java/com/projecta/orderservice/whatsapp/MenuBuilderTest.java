package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.projecta.orderservice.menu.Menu;
import com.projecta.orderservice.menu.MenuItem;

class MenuBuilderTest {

    private final MenuBuilder builder = new MenuBuilder();

    @Test
    void listsProductsWithIndianNumberFormat() {
        Menu menu = new Menu(List.of(
                new MenuItem(1L, "Belt", new BigDecimal("599.5")),
                new MenuItem(2L, "Linen shirt", new BigDecimal("1499"))));

        String text = builder.build("Sample Boutique", menu);

        assertThat(text).startsWith("Welcome to Sample Boutique!")
                .contains("1. Belt - Rs. 599.50")
                .contains("2. Linen shirt - Rs. 1,499.00");
    }

    @Test
    void saysSorryWhenNothingIsAvailable() {
        assertThat(builder.build("Sample Boutique", new Menu(List.of())))
                .contains("no products available");
    }

    // ---------- Milestone 22 ----------

    @Test
    void upToTenProductsBecomeAListToTap() {
        Menu menu = new Menu(List.of(new MenuItem(7L, "Tea", new java.math.BigDecimal("20.00"))));
        WhatsAppReply reply = builder.menu("My Shop", menu, null);
        assertThat(reply).isInstanceOf(WhatsAppReply.MenuList.class);
        assertThat(((WhatsAppReply.MenuList) reply).rows())
                .containsExactly(new WhatsAppReply.Row("P:7", "1. Tea", "Rs. 20.00"));
    }

    @Test
    void elevenProductsDontFitInAListSoTheyBecomeTheNumberedText() {
        List<MenuItem> items = java.util.stream.LongStream.rangeClosed(1, 11)
                .mapToObj(i -> new MenuItem(i, "Item " + i, java.math.BigDecimal.ONE)).toList();
        WhatsAppReply reply = builder.menu("My Shop", new Menu(items), null);
        assertThat(reply).isInstanceOf(WhatsAppReply.Text.class);
        assertThat(reply.body()).contains("11. Item 11").contains("1 x2, 2 x1");
    }

    @Test
    void theCartShowsTodaysPricesAndMarksWhatIsGone() {
        Menu menu = new Menu(List.of(new MenuItem(7L, "Tea", new java.math.BigDecimal("20.00"))));
        java.util.Map<Long, Integer> lines = new java.util.LinkedHashMap<>();
        lines.put(7L, 3);
        lines.put(8L, 1); // not on the menu any more
        String text = builder.cart("Added 3 x Tea.", lines, menu).allText();
        assertThat(text).contains("3 x Tea = Rs. 60.00").contains("1 x (no longer available)")
                .contains("Total: Rs. 60.00").contains("[Add more] [Checkout] [Clear cart]");
    }
}
