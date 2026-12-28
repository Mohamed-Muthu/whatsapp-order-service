package com.projecta.orderservice.notification;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.projecta.orderservice.order.OrderStatus;

public interface OrderNotificationRepository extends JpaRepository<OrderNotification, Long> {

    boolean existsByOrderIdAndStatus(Long orderId, OrderStatus status);

    List<OrderNotification> findAllByOrderId(Long orderId);
}
