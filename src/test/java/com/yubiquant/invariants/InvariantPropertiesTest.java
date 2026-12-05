package com.yubiquant.invariants;

import com.yubiquant.TestSupport;
import com.yubiquant.datagen.SyntheticBondGenerator;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValidationResult;
import com.yubiquant.engine.validation.ValuationCase;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * jqwik properties over generated bonds. Each try draws a generator seed, so a failure shrinks to a single
 * reproducible bond. Tries: 500 by default, 5,000 under `make test-full` (jqwik.tries.default).
 * The fixed jqwik seed makes CI runs reproducible.
 */
class InvariantPropertiesTest {
    private static final InvariantChecks CHECKS = TestSupport.checks();

    private static List<ValuationCase> one(long seed) {
        return new SyntheticBondGenerator(seed).generate(1);
    }

    private static void ok(ValidationResult r) {
        assertThat(r.passed()).as(r.invariant() + ": " + r.detail()).isTrue();
    }

    @Property(seed = "20261206")
    void i2_priceDecreasesInYield(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(CHECKS.i2PriceDecreasingInYield(one(seed)));
    }

    @Property(seed = "20261206")
    void i3_convexityPositive(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(CHECKS.i3ConvexityPositive(one(seed)));
    }

    @Property(seed = "20261206")
    void i4_yieldRoundTrip(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(CHECKS.i4YieldRoundTrip(one(seed)));
    }

    @Property(seed = "20261206")
    void i7_dv01MatchesFiniteDifference(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(CHECKS.i7Dv01MatchesFiniteDifference(one(seed)));
    }

    @Property(seed = "20261206")
    void i8_scheduleWellFormed(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(CHECKS.i8ScheduleWellFormed(one(seed)));
    }

    @Property(seed = "20261206")
    void i18_thirty360UsMatchesEurobondOffThe31st(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(InvariantChecks.i18ThirtyUsVsE(20, seed));
    }

    @Property(seed = "20261206")
    void i19_businessDayDirection(@ForAll @LongRange(min = 1, max = Long.MAX_VALUE / 2) long seed) {
        ok(InvariantChecks.i19BusinessDayDirection(TestSupport.CALENDARS.get("NSE"), 20, seed));
    }
}
