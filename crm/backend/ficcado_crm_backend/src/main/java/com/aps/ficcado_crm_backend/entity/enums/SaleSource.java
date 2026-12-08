package com.aps.ficcado_crm_backend.entity.enums;

/** Where a sale came from. Values match the CHECK constraint on sales.sale_source (V8). */
public enum SaleSource {
    ADMIN,
    WEBSITE,
    WHATSAPP,
    CUSTOM
}
