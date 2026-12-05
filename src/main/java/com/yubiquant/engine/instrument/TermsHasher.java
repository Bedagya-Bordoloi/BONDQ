package com.yubiquant.engine.instrument;

import com.yubiquant.engine.EngineInfo;

/**
 * SHA-256 over a fixed-order canonical rendering of the terms plus the engine version. Doubles use
 * Double.toString (shortest round-trip representation, locale independent), so equal terms always hash equal.
 */
public final class TermsHasher {
    private TermsHasher() {}

    public static String canonical(BondTerms t) {
        return "engine=" + EngineInfo.ENGINE_VERSION
                + "|id=" + t.bondId()
                + "|type=" + t.type()
                + "|face=" + t.faceValue().stripTrailingZeros().toPlainString()
                + "|coupon=" + t.couponRate()
                + "|freq=" + t.frequency()
                + "|issue=" + t.issueDate()
                + "|maturity=" + t.maturityDate()
                + "|dc=" + t.dayCount()
                + "|bdc=" + t.businessDayConvention()
                + "|cal=" + t.calendar()
                + "|eom=" + t.eomRule()
                + "|adjAcc=" + t.adjustAccrual()
                + "|first=" + t.firstCouponDate()
                + "|lastReg=" + t.lastRegularDate()
                + "|exDays=" + t.exCouponDays()
                + "|spread=" + t.floatingSpread()
                + "|reset=" + t.lastResetRate();
    }

    public static String hash(BondTerms t) {
        return EngineInfo.sha256Hex(canonical(t));
    }
}
