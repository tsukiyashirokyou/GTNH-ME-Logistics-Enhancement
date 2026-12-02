package com.kyou.gtnhmelogisticsenhancement.gui;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/** Decimal prefixes for player-facing quantities. Keep the source value for tooltips. */
public final class CompactAmount {

    private static final String[] PREFIXES = { "", "k", "M", "G", "T", "P", "E", "Z", "Y", "R", "Q" };
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    private CompactAmount() {}

    public static String format(final long amount) {
        return format(BigDecimal.valueOf(amount));
    }

    public static String format(final BigInteger amount, final int divisor) {
        return format(new BigDecimal(amount).divide(BigDecimal.valueOf(divisor), 2, RoundingMode.HALF_UP));
    }

    private static String format(BigDecimal amount) {
        int unit = 0;
        while (unit < PREFIXES.length - 1 && amount.abs()
            .compareTo(THOUSAND) >= 0) {
            amount = amount.movePointLeft(3);
            unit++;
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        if (unit < PREFIXES.length - 1 && amount.abs()
            .compareTo(THOUSAND) >= 0) {
            amount = amount.movePointLeft(3)
                .setScale(2, RoundingMode.HALF_UP);
            unit++;
        }
        return amount.stripTrailingZeros()
            .toPlainString() + PREFIXES[unit];
    }
}
