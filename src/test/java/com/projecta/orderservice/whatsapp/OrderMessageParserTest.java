package com.projecta.orderservice.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.projecta.orderservice.whatsapp.OrderMessageParser.Line;

class OrderMessageParserTest {

    private final OrderMessageParser parser = new OrderMessageParser();

    @Test
    void readsSeveralItems() {
        assertThat(parser.parse("1 x2, 2 x1")).contains(List.of(new Line(1, 2), new Line(2, 1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1x2", "1 x 2", "1 X2", "1*2", "1 × 2", "  1 x2  "})
    void acceptsCommonWaysToWriteQuantity(String text) {
        assertThat(parser.parse(text)).contains(List.of(new Line(1, 2)));
    }

    @Test
    void numberAloneMeansOne() {
        assertThat(parser.parse("3")).contains(List.of(new Line(3, 1)));
    }

    @Test
    void oneItemPerLineWorks() {
        assertThat(parser.parse("1 x2\n3 x1")).contains(List.of(new Line(1, 2), new Line(3, 1)));
    }

    @Test
    void sameItemTwiceIsAddedUp() {
        assertThat(parser.parse("1 x2, 1 x1")).contains(List.of(new Line(1, 3)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Hi", "menu", "price of 1?", "1 x2, hello", "0 x1", "1 x0", "1 x100", "", "   ", "-1", "1.5"})
    void anythingElseIsNotAnOrder(String text) {
        assertThat(parser.parse(text)).isEmpty();
    }

    @Test
    void nullIsNotAnOrder() {
        assertThat(parser.parse(null)).isEmpty();
    }
}
