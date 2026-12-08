package com.aps.ficcado_payment_gateway_data.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * The only place rupees and Razorpay paise are converted (Phase 2 D4). Everything inside the system is
 * rupees as BigDecimal; paise exist only on the wire to and from Razorpay.
 */
public final class Paise {

    private Paise() {}

    /** A fraction of a paisa means a wrong amount upstream, so it throws instead of rounding. */
    public static long fromRupees(BigDecimal rupees) {
        return rupees.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    public static BigDecimal toRupees(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }
}
