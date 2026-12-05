package com.yubiquant.engine.daycount;

import java.time.LocalDate;

/**
 * 30/360 US (Bond Basis): D1 = min(D1, 30); if D1 == 30 then D2 = min(D2, 30).
 * Deliberately WITHOUT the February end-of-month rule (that is 30/360 ISDA EOM / SIA). Matches
 * QuantLib Thirty360(BondBasis).
 */
public final class Thirty360US implements DayCount {
    @Override
    public double yearFraction(LocalDate a, LocalDate b, ReferencePeriod refPeriod, int frequency) {
        int d1 = Math.min(a.getDayOfMonth(), 30);
        int d2 = b.getDayOfMonth();
        if (d1 == 30) {
            d2 = Math.min(d2, 30);
        }
        return thirty360(a, b, d1, d2);
    }

    static double thirty360(LocalDate a, LocalDate b, int d1, int d2) {
        return (360.0 * (b.getYear() - a.getYear()) + 30.0 * (b.getMonthValue() - a.getMonthValue()) + (d2 - d1)) / 360.0;
    }
}
