package com.projecta.orderservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the Order Management backend.
 *
 * @SpringBootApplication tells Spring to scan this package (and sub-packages)
 * for our classes and to auto-configure things like the web server.
 */
@SpringBootApplication
public class OrderServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderServiceApplication.class, args);
    }
}
