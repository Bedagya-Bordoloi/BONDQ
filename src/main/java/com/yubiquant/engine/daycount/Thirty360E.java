package com.yubiquant.engine.daycount;

import java.time.LocalDate;

/** 30E/360 (Eurobond basis): D1 = min(D1, 30), D2 = min(D2, 30) unconditionally. */
public final class Thirty360E implements DayCount {
    @Override
    public double yearFraction(LocalDate a, LocalDate b, ReferencePeriod refPeriod, int frequency) {
        return Thirty360US.thirty360(a, b, Math.min(a.getDayOfMonth(), 30), Math.min(b.getDayOfMonth(), 30));
    }
}
