package com.aps.ficcado_crm_backend.repository;

import com.aps.ficcado_crm_backend.dto.SaleDto.SaleListFilter;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** The sales list filters (C3/C5) as one JPA Specification, shared by the page query and the per-tab counts. */
public final class SaleSpecifications {

    /** Date filters are calendar days in India; stored times are UTC. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private SaleSpecifications() {}

    /** UNPAID and NOT_PAID are both shown as "Not Paid", so filtering on either finds both. */
    private static List<PaymentStatus> sameMeaning(PaymentStatus status) {
        return status == PaymentStatus.UNPAID || status == PaymentStatus.NOT_PAID
                ? List.of(PaymentStatus.UNPAID, PaymentStatus.NOT_PAID)
                : List.of(status);
    }

    public static Specification<Sale> matching(SaleListFilter filter, boolean includeSource) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (includeSource && filter.source() != null) {
                predicates.add(cb.equal(root.get("saleSource"), filter.source()));
            }
            if (filter.paymentStatus() != null) {
                predicates.add(root.get("paymentStatus").in(sameMeaning(filter.paymentStatus())));
            }
            if (filter.saleStatus() != null) {
                predicates.add(cb.equal(root.get("saleStatus"), filter.saleStatus()));
            }
            if (filter.deliveryStatus() != null) {
                predicates.add(cb.equal(root.get("deliveryStatus"), filter.deliveryStatus()));
            }
            if (filter.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"),
                        filter.from().atStartOfDay(BUSINESS_ZONE).toInstant()));
            }
            if (filter.to() != null) {
                predicates.add(cb.lessThan(root.get("createdAt"),
                        filter.to().plusDays(1).atTime(LocalTime.MIDNIGHT).atZone(BUSINESS_ZONE).toInstant()));
            }

            String q = filter.q() == null ? "" : filter.q().trim().toLowerCase(Locale.ROOT);
            if (!q.isEmpty()) {
                String pattern = "%" + escapeLike(q) + "%";
                List<Predicate> anyField = new ArrayList<>();
                for (String field : List.of("invoiceNumber", "transactionId", "razorpayOrderId", "customerName", "customerEmail")) {
                    Expression<String> value = cb.lower(root.get(field));
                    anyField.add(cb.like(value, pattern, LIKE_ESCAPE));
                }
                String digits = q.replaceAll("[^0-9]", "");
                if (PHONE_LIKE.matcher(q).matches() && digits.length() >= 3) {
                    // Phones are matched on digits so "+91 98765-43210" finds "9876543210".
                    Expression<String> phoneDigits = cb.function("regexp_replace", String.class,
                            root.get("customerPhoneNumber"), cb.literal("[^0-9]"), cb.literal(""), cb.literal("g"));
                    anyField.add(cb.like(phoneDigits, "%" + digits.substring(Math.max(0, digits.length() - 10)) + "%"));
                }
                predicates.add(cb.or(anyField.toArray(Predicate[]::new)));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static final char LIKE_ESCAPE = '!';

    /** Only a query made of phone characters is also matched against phone digits. */
    private static final Pattern PHONE_LIKE = Pattern.compile("[0-9+()\\s-]+");

    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
