package com.projecta.orderservice.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

/**
 * An order placed by a customer, stored in the "orders" table.
 *
 * Why a class now and not a record? JPA needs to create the object empty and
 * fill it in, and to track changes, which records (always immutable) do not allow.
 *
 * The table is called "orders" because ORDER is a reserved word in SQL
 * (as in ORDER BY).
 */
// Puts "id" first in the JSON, which is easier to read.
@JsonPropertyOrder({"id", "status", "source", "customerName", "customerPhone", "items", "total", "createdAt"})
@Entity
@Table(name = "orders")
public class Order {

    // The database creates the id (1, 2, 3 ...), so two app instances can
    // never hand out the same number.
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // The shop this order belongs to. Not sent in the JSON (@JsonIgnore):
    // the owner already knows their own shop.
    @JsonIgnore
    @Column(name = "shop_id", nullable = false)
    private Long shopId;

    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(name = "customer_phone", nullable = false)
    private String customerPhone;

    // Items live in their own table "order_items". EAGER loads them together
    // with the order, because we always show them.
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    private List<OrderItem> items = new ArrayList<>();

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total;

    // STRING stores "NEW", not 0. If we ever reorder the enum, old rows stay correct.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // API or WHATSAPP. Stored as text, like status.
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderSource source = OrderSource.API;

    /** Required by JPA. Protected so our own code cannot create an empty order. */
    protected Order() {
    }

    public Order(Long shopId, String customerName, String customerPhone, List<OrderItem> items,
                 BigDecimal total, OrderStatus status, Instant createdAt) {
        this.shopId = shopId;
        this.customerName = customerName;
        this.customerPhone = customerPhone;
        this.items = new ArrayList<>(items);
        this.total = total;
        this.status = status;
        this.createdAt = createdAt;
    }

    /** Same as above, but says where the order came from. */
    public Order(Long shopId, String customerName, String customerPhone, List<OrderItem> items,
                 BigDecimal total, OrderStatus status, Instant createdAt, OrderSource source) {
        this(shopId, customerName, customerPhone, items, total, status, createdAt);
        this.source = source;
    }

    /**
     * The only way to change the status. It checks the rules first, so an
     * order can never end up in an impossible state (like DELIVERED -> NEW).
     * This is why there is no setStatus() method.
     */
    public void changeStatus(OrderStatus next) {
        if (!status.canChangeTo(next)) {
            throw new InvalidStatusChangeException(status, next);
        }
        this.status = next;
    }

    // Getters only, no setters: the order is changed through methods with
    // rules (like changeStatus), not by setting any field freely.
    // Jackson uses these getters to build the JSON.
    public Long getId() { return id; }
    public Long getShopId() { return shopId; }
    public String getCustomerName() { return customerName; }
    public String getCustomerPhone() { return customerPhone; }
    public List<OrderItem> getItems() { return List.copyOf(items); }
    public BigDecimal getTotal() { return total; }
    public OrderStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public OrderSource getSource() { return source; }
}
