package com.kyou.gtnhmelogisticsenhancement.gui;

import static org.junit.Assert.assertEquals;

import java.math.BigInteger;

import org.junit.Test;

public class CompactAmountTest {

    @Test
    public void showsCompactAmountsAndCarriesRoundedPrefixes() {
        assertEquals("0", CompactAmount.format(0));
        assertEquals("999", CompactAmount.format(999));
        assertEquals("1k", CompactAmount.format(1000));
        assertEquals("12.5k", CompactAmount.format(12500));
        assertEquals("1M", CompactAmount.format(999995));
        assertEquals("1.28M", CompactAmount.format(1278941));
        assertEquals("3.2G", CompactAmount.format(3200000000L));
        assertEquals("9.22E", CompactAmount.format(Long.MAX_VALUE));
    }

    @Test
    public void keepsWideStockAndFractionalEnergyRatesReadable() {
        assertEquals("18.45E", CompactAmount.format(BigInteger.valueOf(Long.MAX_VALUE).shiftLeft(1), 1));
        assertEquals("0.05", CompactAmount.format(BigInteger.ONE, 20));
        assertEquals("1k", CompactAmount.format(BigInteger.valueOf(20000), 20));
    }
}
