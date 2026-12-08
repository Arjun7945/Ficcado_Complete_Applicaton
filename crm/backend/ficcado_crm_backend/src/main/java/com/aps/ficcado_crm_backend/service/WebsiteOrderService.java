package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.dto.InternalOrderDto.*;
import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.SaleLineItem;
import com.aps.ficcado_crm_backend.entity.enums.DeliveryStatus;
import com.aps.ficcado_crm_backend.entity.enums.FulfilmentSource;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.entity.enums.PaymentMode;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import com.aps.ficcado_crm_backend.exception.BusinessRuleException;
import com.aps.ficcado_crm_backend.mapper.SaleMapper;
import com.aps.ficcado_crm_backend.repository.CustomerRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static com.aps.ficcado_crm_backend.dto.InternalOrderDto.WHATSAPP_MAX_TOTAL_QTY;

/**
 * Service encapsulating business logic for website online sales and quotes (ADD-3, Section 5.2).
 * Operates strictly inside transactional boundaries and coordinates customer resolution,
 * catalog validation, stock verification, and SaleService delegation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WebsiteOrderService {

    private final SaleRepository saleRepository;
    private final ItemRepository itemRepository;
    private final InventoryRepository inventoryRepository;
    private final CustomerRepository customerRepository;
    private final SaleService saleService;
    private final DeliveryService deliveryService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    public ResponseEntity<InternalSaleResponse> createPaidWebsiteSale(CreatePaidSaleRequest request) {
        log.info("Processing website paid sale creation for transactionId={}, customer={}",
                request.transactionId(), request.customerEmail());

        // 1. Idempotency Check: Return existing sale if transaction already processed
        Optional<Sale> existing = saleRepository.findByTransactionId(request.transactionId());
        if (existing.isPresent()) {
            Sale s = existing.get();
            log.info("Duplicate payment transaction detected for transactionId={}. Returning existing sale [id={}, invoice={}]",
                    request.transactionId(), s.getId(), s.getInvoiceNumber());
            return ResponseEntity.ok(new InternalSaleResponse(
                    true,
                    "Sale already recorded for this transaction",
                    s.getId(),
                    s.getInvoiceNumber(),
                    s.getTotalAmount(),
                    s.getSaleStatus().name(),
                    true
            ));
        }

        // 2. Resolve customer details from database if customerId is present (never trust client)
        String custName = request.customerName();
        String custEmail = request.customerEmail();
        String custPhone = request.customerPhone();
        String custAddress = request.customerAddress();

        if (request.customerId() != null) {
            Optional<Customer> cOpt = customerRepository.findById(request.customerId());
            if (cOpt.isPresent()) {
                Customer c = cOpt.get();
                if (c.getCustomerName() != null && !c.getCustomerName().isBlank()) custName = c.getCustomerName();
                if (c.getEmailId() != null && !c.getEmailId().isBlank()) custEmail = c.getEmailId();
                if (c.getPhoneNumber() != null && !c.getPhoneNumber().isBlank()) custPhone = c.getPhoneNumber();
                if (c.getAddresses() != null && !c.getAddresses().isEmpty()) {
                    var matchedAddr = c.getAddresses().stream()
                            .filter(a -> a.getAddress() != null && a.getAddress().equalsIgnoreCase(request.customerAddress()))
                            .findFirst();
                    if (matchedAddr.isPresent()) {
                        custAddress = matchedAddr.get().getAddress();
                    } else if (custAddress == null || custAddress.isBlank()) {
                        var defaultAddr = c.getAddresses().stream()
                                .filter(a -> Boolean.TRUE.equals(a.getIsDefault()))
                                .findFirst();
                        if (defaultAddr.isPresent()) {
                            custAddress = defaultAddr.get().getAddress();
                        } else {
                            custAddress = c.getAddresses().get(0).getAddress();
                        }
                    }
                }
            }
        }

        // 3. Resolve Items & Validate Stock & Recompute Quote
        BigDecimal computedItemsTotal = BigDecimal.ZERO;
        List<SaleLineItem> lineItems = new ArrayList<>();

        // VW-003: Fixed lock order (item id, then size) to eliminate deadlock cycles (SQLSTATE 40P01)
        List<InternalOrderLineItem> sortedReqItems = new ArrayList<>(request.lineItems());
        sortedReqItems.sort(Comparator
                .comparing((InternalOrderLineItem li) -> li.itemId() != null ? li.itemId() : 0L)
                .thenComparing(li -> li.size() != null ? li.size() : "")
        );

        for (InternalOrderLineItem itemReq : sortedReqItems) {
            Optional<Item> itemOpt = Optional.empty();
            if (itemReq.itemId() != null) {
                itemOpt = itemRepository.findById(itemReq.itemId());
            }
            if (itemOpt.isEmpty() && itemReq.itemName() != null && !itemReq.itemName().isBlank()) {
                itemOpt = itemRepository.findByItemNameIgnoreCase(itemReq.itemName().trim());
            }

            if (itemOpt.isEmpty()) {
                log.error("Item '{}' not found in catalog during sale creation", itemReq.itemName());
                return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                        .body(new InternalSaleResponse(false, "Item not found: " + itemReq.itemName(), null, null, null, null, false));
            }

            Item item = itemOpt.get();
            if (item.getCurrentStatus() != ItemStatus.ACTIVE && item.getCurrentStatus() != ItemStatus.IN_STOCK) {
                log.error("Item '{}' is inactive (status={}) during sale creation", item.getItemName(), item.getCurrentStatus());
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new InternalSaleResponse(false, "Item is inactive: " + item.getItemName(), null, null, null, null, false));
            }

            // Check inventory stock (pre-validation before transactional createSale; pessimistic write lock findByItemIdAndSizeForUpdate is enforced in InventoryService)
            Optional<Inventory> invOpt = inventoryRepository.findByItemIdAndSize(item.getId(), itemReq.size());
            if (invOpt.isEmpty()) {
                invOpt = inventoryRepository.findByItemIdAndSizeForUpdate(item.getId(), itemReq.size());
            }
            int availableStock = invOpt.map(Inventory::getTotalQuantity).orElse(0);
            if (availableStock < itemReq.quantity()) {
                log.error("Insufficient stock for item '{}' (size {}). Available: {}, Requested: {}",
                        item.getItemName(), itemReq.size(), availableStock, itemReq.quantity());
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(new InternalSaleResponse(
                                false,
                                "INSUFFICIENT_STOCK: Item " + item.getItemName() + " (" + itemReq.size() + ") has " + availableStock + " left",
                                null, null, null, null, false
                        ));
            }

            BigDecimal unitPrice = item.getPriceOfItem() != null ? item.getPriceOfItem() : itemReq.priceEach();
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(itemReq.quantity()));
            computedItemsTotal = computedItemsTotal.add(lineTotal);

            SaleLineItem lineItem = SaleLineItem.builder()
                    .item(item)
                    .itemName(item.getItemName())
                    .size(itemReq.size())
                    .color(itemReq.color())
                    .quantity(itemReq.quantity())
                    .priceEach(unitPrice)
                    .totalPrice(lineTotal)
                    .build();

            lineItems.add(lineItem);
        }

        BigDecimal deliveryCharge = request.deliveryChargeAmount() != null ? request.deliveryChargeAmount() : BigDecimal.ZERO;
        BigDecimal expectedTotal = computedItemsTotal.add(deliveryCharge);
        if (expectedTotal.compareTo(request.amount()) != 0) {
            log.error("Amount mismatch for transactionId={}: expected {}, received {}",
                    request.transactionId(), expectedTotal, request.amount());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(new InternalSaleResponse(
                            false,
                            "AMOUNT_MISMATCH: Computed total " + expectedTotal + " does not match paid amount " + request.amount(),
                            null, null, null, null, false
                    ));
        }

        // 4. Generate unique invoice number: FIC-INV-[timestamp]
        String invoiceNumber = generateUniqueInvoiceNumber();

        // 5. Construct Sale entity
        boolean deliveryEnabled = deliveryCharge.compareTo(BigDecimal.ZERO) > 0;

        Sale sale = Sale.builder()
                .invoiceNumber(invoiceNumber)
                .saleSource(SaleSource.WEBSITE)
                .saleStatus(SaleStatus.COMPLETED)
                .paymentStatus(PaymentStatus.PAID)
                .modeOfPayment(PaymentMode.fromRazorpayMethod(request.paymentMethod()))
                .transactionId(request.transactionId())
                .razorpayOrderId(request.razorpayOrderId())
                .paidAmount(request.amount())
                .paidAt(request.paidAt())
                .courierName(request.courierPartner())
                .deliveryStatus(DeliveryStatus.PENDING)
                .customerName(custName)
                .customerEmail(custEmail)
                .customerPhoneNumber(custPhone)
                .customerAddress(custAddress)
                .deliveryChargeEnabled(deliveryEnabled)
                .deliveryChargeAmount(deliveryCharge)
                .totalAmount(request.amount())
                .fulfilmentSource(FulfilmentSource.TAKE_FROM_INVENTORY)
                .fulfilmentRequestStatus("Normal")
                .lineItems(new ArrayList<>())
                .build();

        for (SaleLineItem li : lineItems) {
            li.setSale(sale);
            sale.getLineItems().add(li);
        }

        // 6. Delegate to SaleService.createSale with retry on invoice collision
        Sale saved = null;
        int attempts = 0;
        while (saved == null && attempts < 3) {
            attempts++;
            sale.setInvoiceNumber(generateUniqueInvoiceNumber());
            try {
                saved = saleService.createSale(sale, null);
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                // VW-002: Check if constraint violation was due to concurrent transaction_id duplicate
                Optional<Sale> duplicate = saleRepository.findByTransactionId(request.transactionId());
                if (duplicate.isPresent()) {
                    Sale existingSale = duplicate.get();
                    log.info("Duplicate transaction_id constraint violation for transactionId={}. Returning existing sale [id={}, invoice={}] as idempotent success",
                            request.transactionId(), existingSale.getId(), existingSale.getInvoiceNumber());
                    return ResponseEntity.ok(new InternalSaleResponse(
                            true,
                            "Sale already recorded for this transaction",
                            existingSale.getId(),
                            existingSale.getInvoiceNumber(),
                            existingSale.getTotalAmount(),
                            existingSale.getSaleStatus().name(),
                            true
                    ));
                }

                if (attempts >= 3) {
                    throw ex;
                }
                log.warn("Invoice number collision on [{}], retrying... (attempt {})", sale.getInvoiceNumber(), attempts);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            } catch (org.springframework.dao.PessimisticLockingFailureException ex) {
                // VW-003: Bounded retry (max 3 with jitter) on deadlock (SQLSTATE 40P01) or lock acquisition failure
                if (attempts >= 3) {
                    log.error("Exhausted max retries (3) on lock acquisition failure for transactionId={}: {}",
                            request.transactionId(), ex.getMessage());
                    throw ex;
                }
                long jitterMs = 25L * (1L << (attempts - 1)) + java.util.concurrent.ThreadLocalRandom.current().nextInt(25);
                log.warn("Deadlock or lock timeout detected on attempt {} for transactionId={}, retrying in {} ms: {}",
                        attempts, request.transactionId(), jitterMs, ex.getMessage());
                try {
                    Thread.sleep(jitterMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        log.info("Successfully recorded online sale [invoice={}, id={}, total={}]",
                saved.getInvoiceNumber(), saved.getId(), saved.getTotalAmount());

        return ResponseEntity.status(HttpStatus.CREATED).body(new InternalSaleResponse(
                true,
                "Sale created successfully",
                saved.getId(),
                saved.getInvoiceNumber(),
                saved.getTotalAmount(),
                saved.getSaleStatus().name(),
                false
        ));
    }

    /**
     * Saves a WhatsApp order placed on the website (D2). Prices and delivery come from calculateQuote, the same
     * server-side quote the paid flow uses. No stock is taken here (SaleSource.WHATSAPP): the admin's confirmation
     * takes it. A repeated submissionId returns the sale already saved for it.
     */
    public WhatsAppOrderResponse createWhatsAppOrder(CreateWhatsAppOrderRequest request) {
        Optional<Sale> existing = saleRepository.findBySubmissionId(request.submissionId());
        if (existing.isPresent()) {
            return toWhatsAppOrderResponse(existing.get().getId(), true);
        }

        int totalQuantity = request.lineItems().stream().mapToInt(WhatsAppOrderLineItem::quantity).sum();
        if (totalQuantity > WHATSAPP_MAX_TOTAL_QTY) {
            throw new IllegalArgumentException("An order can have at most " + WHATSAPP_MAX_TOTAL_QTY + " items.");
        }

        List<QuoteRequestItem> quoteItems = request.lineItems().stream()
                .map(li -> new QuoteRequestItem(li.itemId(), li.size().trim(), li.quantity()))
                .toList();
        OrderQuoteResponse quote = calculateQuote(new QuoteRequest(quoteItems, request.courierId())).getBody();
        if (quote == null || !quote.valid()) {
            throw new BusinessRuleException(quoteProblem(quote));
        }

        Sale sale = Sale.builder()
                .saleSource(SaleSource.WHATSAPP)
                .submissionId(request.submissionId())
                .saleStatus(SaleStatus.NOT_PROVIDED_OR_ORDER_ONLY_PLACED)
                .paymentStatus(PaymentStatus.NOT_PAID)
                .deliveryStatus(DeliveryStatus.PENDING)
                .customerName(request.customerName().trim())
                .customerEmail(SaleMapper.textOrNull(request.customerEmail()))
                .customerPhoneNumber(request.customerPhone())
                .customerAddress(request.customerAddress().trim())
                .courierName(quote.courierName())
                .deliveryChargeEnabled(quote.deliveryCharge().signum() > 0)
                .deliveryChargeAmount(quote.deliveryCharge())
                .totalAmount(quote.totalAmount())
                .fulfilmentSource(FulfilmentSource.TAKE_FROM_INVENTORY)
                .fulfilmentRequestStatus("Normal")
                .lineItems(new ArrayList<>())
                .build();

        // calculateQuote returns one line per requested line, in request order.
        for (int i = 0; i < quote.lineItems().size(); i++) {
            QuoteLineItem priced = quote.lineItems().get(i);
            Item item = itemRepository.findById(priced.itemId())
                    .orElseThrow(() -> new BusinessRuleException("Item not found: " + priced.itemId()));
            SaleLineItem lineItem = SaleLineItem.builder()
                    .sale(sale)
                    .item(item)
                    .itemName(priced.itemName())
                    .size(priced.size())
                    .color(SaleMapper.textOrNull(request.lineItems().get(i).color()))
                    .quantity(priced.quantity())
                    .priceEach(priced.unitPrice())
                    .totalPrice(priced.lineTotal())
                    .build();
            sale.getLineItems().add(lineItem);
        }

        sale.setInvoiceNumber(generateUniqueInvoiceNumber());
        try {
            Sale saved = saleService.createSale(sale, null);
            log.info("Recorded WhatsApp order [invoice={}, submissionId={}]", saved.getInvoiceNumber(), request.submissionId());
            return toWhatsAppOrderResponse(saved.getId(), false);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            // Two identical submissions raced; the unique index on submission_id let only one in.
            Sale winner = saleRepository.findBySubmissionId(request.submissionId()).orElseThrow(() -> ex);
            return toWhatsAppOrderResponse(winner.getId(), true);
        }
    }

    private WhatsAppOrderResponse toWhatsAppOrderResponse(Long saleId, boolean isDuplicate) {
        Sale sale = saleService.findById(saleId)
                .orElseThrow(() -> new IllegalStateException("Sale " + saleId + " vanished after saving"));
        List<WhatsAppOrderLine> lines = sale.getLineItems().stream()
                .map(li -> new WhatsAppOrderLine(li.getItem().getId(), li.getItemName(), li.getSize(), li.getColor(),
                        li.getQuantity(), li.getPriceEach(), li.getTotalPrice()))
                .toList();
        BigDecimal subtotal = lines.stream().map(WhatsAppOrderLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new WhatsAppOrderResponse(sale.getInvoiceNumber(), isDuplicate, lines, subtotal,
                sale.getDeliveryChargeAmount(), sale.getCourierName(), sale.getTotalAmount());
    }

    private static String quoteProblem(OrderQuoteResponse quote) {
        if (quote == null) {
            return "Could not price this order.";
        }
        return quote.lineItems().stream()
                .filter(li -> !li.available())
                .findFirst()
                .map(li -> li.itemName() + ": " + li.error())
                .orElse(quote.message());
    }

    @Transactional(readOnly = true)
    public ResponseEntity<OrderQuoteResponse> calculateQuote(QuoteRequest request) {
        if (request.items() == null || request.items().isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(new OrderQuoteResponse(false, "Quote items cannot be empty", List.of(), BigDecimal.ZERO, BigDecimal.ZERO, null, null, BigDecimal.ZERO));
        }

        boolean allAvailable = true;
        List<QuoteLineItem> lineItems = new ArrayList<>();
        BigDecimal subtotal = BigDecimal.ZERO;

        for (QuoteRequestItem reqItem : request.items()) {
            Optional<Item> itemOpt = itemRepository.findById(reqItem.itemId());
            if (itemOpt.isEmpty()) {
                allAvailable = false;
                lineItems.add(new QuoteLineItem(reqItem.itemId(), "Unknown Item", reqItem.size(), reqItem.quantity(), BigDecimal.ZERO, BigDecimal.ZERO, false, "Item not found in catalog"));
                continue;
            }

            Item item = itemOpt.get();
            if (item.getCurrentStatus() != ItemStatus.ACTIVE && item.getCurrentStatus() != ItemStatus.IN_STOCK) {
                allAvailable = false;
                lineItems.add(new QuoteLineItem(item.getId(), item.getItemName(), reqItem.size(), reqItem.quantity(), item.getPriceOfItem(), BigDecimal.ZERO, false, "Item is inactive"));
                continue;
            }

            Optional<Inventory> invOpt = inventoryRepository.findByItemIdAndSize(item.getId(), reqItem.size());
            int availableStock = invOpt.map(Inventory::getTotalQuantity).orElse(0);
            if (availableStock < reqItem.quantity()) {
                allAvailable = false;
                lineItems.add(new QuoteLineItem(item.getId(), item.getItemName(), reqItem.size(), reqItem.quantity(), item.getPriceOfItem(), BigDecimal.ZERO, false, "Insufficient stock. Available: " + availableStock));
                continue;
            }

            BigDecimal unitPrice = item.getPriceOfItem() != null ? item.getPriceOfItem() : BigDecimal.ZERO;
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(reqItem.quantity()));
            subtotal = subtotal.add(lineTotal);

            lineItems.add(new QuoteLineItem(item.getId(), item.getItemName(), reqItem.size(), reqItem.quantity(), unitPrice, lineTotal, true, null));
        }

        // Server-side delivery charge computation
        BigDecimal deliveryCharge = BigDecimal.ZERO;
        String courierName = "Express Surface Logistics";
        String courierId = request.courierId() != null && !request.courierId().isBlank() ? request.courierId().trim() : "del-standard";

        try {
            deliveryCharge = deliveryService.calculateDeliveryCharge(courierId);
            courierName = deliveryService.resolveCourierName(courierId);
        } catch (IllegalArgumentException e) {
            allAvailable = false;
            return ResponseEntity.badRequest().body(new OrderQuoteResponse(
                    false,
                    e.getMessage(),
                    lineItems,
                    subtotal,
                    BigDecimal.ZERO,
                    courierId,
                    null,
                    subtotal
            ));
        }

        BigDecimal totalAmount = subtotal.add(deliveryCharge);
        String message = allAvailable ? "Quote calculated successfully" : "One or more items are unavailable or out of stock";

        return ResponseEntity.ok(new OrderQuoteResponse(
                allAvailable,
                message,
                lineItems,
                subtotal,
                deliveryCharge,
                courierId,
                courierName,
                totalAmount
        ));
    }

    private String generateUniqueInvoiceNumber() {
        long timestamp = Instant.now().toEpochMilli();
        Long seqVal = null;
        try {
            seqVal = jdbcTemplate.queryForObject("SELECT nextval('invoice_number_seq')", Long.class);
        } catch (Exception e) {
            log.warn("Database sequence query failed, falling back to secure random: {}", e.getMessage());
            seqVal = java.util.concurrent.ThreadLocalRandom.current().nextLong(100000, 999999);
        }
        return String.format("FIC-INV-%d-%06d", timestamp, seqVal != null ? seqVal : 1L);
    }
}
