package com.aps.ficcado_crm_backend.entity;

import com.aps.ficcado_crm_backend.entity.enums.DeliveryStatus;
import com.aps.ficcado_crm_backend.entity.enums.FulfilmentSource;
import com.aps.ficcado_crm_backend.entity.enums.PaymentMode;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "sales")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Sale {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "invoice_number", nullable = false, unique = true, length = 100)
    private String invoiceNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    // Denormalized customer snapshot at time of sale
    @Column(name = "customer_name", nullable = false, length = 255)
    private String customerName;

    @Column(name = "customer_phone_number", length = 50)
    private String customerPhoneNumber;

    @Column(name = "customer_address", columnDefinition = "TEXT")
    @Builder.Default
    private String customerAddress = "Address_Not_Provided_Yet";

    @Column(name = "customer_email", length = 255)
    @Builder.Default
    private String customerEmail = "No_Email_Provided";

    @Enumerated(EnumType.STRING)
    @Column(name = "sale_source", nullable = false, length = 20)
    private SaleSource saleSource;

    @Enumerated(EnumType.STRING)
    @Column(name = "sale_status", nullable = false, length = 100)
    @Builder.Default
    private SaleStatus saleStatus = SaleStatus.COMPLETED;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 50)
    @Builder.Default
    private PaymentStatus paymentStatus = PaymentStatus.PAID;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode_of_payment", length = 50)
    private PaymentMode modeOfPayment;

    @Column(name = "transaction_id", length = 100)
    @Builder.Default
    private String transactionId = "No_transaction_id_Collected_Yet";

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status", nullable = false, length = 100)
    @Builder.Default
    private DeliveryStatus deliveryStatus = DeliveryStatus.DELIVERED;

    @Column(name = "delivery_charge_enabled", nullable = false)
    @Builder.Default
    private Boolean deliveryChargeEnabled = false;

    @Column(name = "delivery_charge_amount", precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal deliveryChargeAmount = BigDecimal.ZERO;

    @Column(name = "fulfilment_request_status", length = 100)
    @Builder.Default
    private String fulfilmentRequestStatus = "Normal";

    @Enumerated(EnumType.STRING)
    @Column(name = "fulfilment_source", length = 100)
    @Builder.Default
    private FulfilmentSource fulfilmentSource = FulfilmentSource.TAKE_FROM_INVENTORY;

    @Column(name = "discount", precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal discount = BigDecimal.ZERO;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal totalAmount = BigDecimal.ZERO;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sale_closed_by_admin_id")
    private Admin saleClosedByAdmin;

    @Column(name = "razorpay_order_id", length = 100)
    private String razorpayOrderId;

    @Column(name = "paid_amount", precision = 12, scale = 2)
    private BigDecimal paidAmount;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "courier_name", length = 100)
    private String courierName;

    @Column(name = "tracking_number", length = 100)
    private String trackingNumber;

    @Column(name = "tracking_url", length = 500)
    private String trackingUrl;

    @Column(name = "expected_delivery_date")
    private LocalDate expectedDeliveryDate;

    /** Server-generated idempotency key for WhatsApp orders placed on the website. */
    @Column(name = "submission_id", length = 64)
    private String submissionId;

    @Column(name = "received_by", length = 255)
    @Builder.Default
    private String receivedBy = "Not_Received_Yet";

    @Column(name = "remarks", columnDefinition = "TEXT")
    @Builder.Default
    private String remarks = "No_Remarks";

    @Version
    @Column(name = "version", nullable = false)
    @Builder.Default
    private Integer version = 1;

    // Sale line items — replaces comma-separated items/sizes/prices columns
    @OneToMany(mappedBy = "sale", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @Builder.Default
    private List<SaleLineItem> lineItems = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by_admin_id")
    private Admin createdByAdmin;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by_admin_id")
    private Admin updatedByAdmin;
}
