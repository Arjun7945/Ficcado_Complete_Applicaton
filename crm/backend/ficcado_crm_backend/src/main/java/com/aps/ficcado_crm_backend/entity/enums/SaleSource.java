package com.aps.ficcado_crm_backend.entity.enums;

/**
 * Where a sale came from, and the per-source rules (D3). Values match the CHECK constraint on sales.sale_source (V8).
 * To change who may edit a source's sales, change its flags here; nothing else holds these rules.
 *
 * fullEditAllowed: admins may change customer, items, payment and amounts after creation.
 *                  Otherwise only the delivery section (PATCH /api/sales/{id}/delivery) may change.
 * takesStockOnCreation: stock is taken when the sale is saved. Otherwise it is taken when an admin confirms the order.
 */
public enum SaleSource {
    ADMIN(true, true),
    WEBSITE(false, true),
    WHATSAPP(false, false),
    CUSTOM(false, true);

    private final boolean fullEditAllowed;
    private final boolean takesStockOnCreation;

    SaleSource(boolean fullEditAllowed, boolean takesStockOnCreation) {
        this.fullEditAllowed = fullEditAllowed;
        this.takesStockOnCreation = takesStockOnCreation;
    }

    public boolean fullEditAllowed() {
        return fullEditAllowed;
    }

    public boolean takesStockOnCreation() {
        return takesStockOnCreation;
    }
}
