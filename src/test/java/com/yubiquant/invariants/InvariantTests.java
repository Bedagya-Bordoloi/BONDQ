package com.yubiquant.invariants;

import com.yubiquant.TestSupport;
import com.yubiquant.application.InvariantSuite;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.datagen.DatasetWriter;
import com.yubiquant.datagen.OrderBookGenerator;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValidationResult;
import com.yubiquant.engine.validation.ValuationCase;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * One named nested class per invariant (docs/invariants.md maps I1..I20 to these). Numeric invariants run on
 * 500 generated out-of-sample bonds; the jqwik suite (InvariantPropertiesTest) re-checks the core ones with
 * shrinking over arbitrary seeds.
 */
class InvariantTests {
    static final List<ValuationCase> CASES = TestSupport.cases(TestSupport.SEED, 500);
    static final InvariantChecks CHECKS = TestSupport.checks();

    static CurveSnapshot sampleCurve() {
        DatasetWriter.NamedCurve c = DatasetWriter.sampleCurves().get(0);
        return CurveSnapshot.create(c.asOf(), c.source(), c.points(), Compounding.CONTINUOUS);
    }

    static void ok(ValidationResult r) {
        assertThat(r.passed()).as(r.invariant() + ": " + r.detail()).isTrue();
        assertThat(r.checked()).isPositive();
    }

    @Nested class I1_DirtyEqualsCleanPlusAccrued { @Test void holds() { ok(CHECKS.i1DirtyEqualsCleanPlusAccrued(CASES)); } }

    @Nested class I2_PriceStrictlyDecreasingInYield { @Test void holds() { ok(CHECKS.i2PriceDecreasingInYield(CASES)); } }

    @Nested class I3_ConvexityPositive { @Test void holds() { ok(CHECKS.i3ConvexityPositive(CASES)); } }

    @Nested class I4_YieldRoundTrip { @Test void holds() { ok(CHECKS.i4YieldRoundTrip(CASES)); } }

    @Nested class I5_ParBondPricesAt100 { @Test void holds() { ok(CHECKS.i5ParBond(500, 5)); } }

    @Nested class I6_ZeroCouponMacaulayEqualsMaturity { @Test void holds() { ok(CHECKS.i6ZeroDuration(CASES)); } }

    @Nested class I7_Dv01MatchesCentralDifference { @Test void holds() { ok(CHECKS.i7Dv01MatchesFiniteDifference(CASES)); } }

    @Nested class I8_ScheduleWellFormed { @Test void holds() { ok(CHECKS.i8ScheduleWellFormed(CASES)); } }

    @Nested class I9_NoFlowOnOrBeforeSettlement { @Test void holds() { ok(CHECKS.i9NoFlowOnOrBeforeSettlement(CASES)); } }

    @Nested class I10_TypedErrorsNeverNaN { @Test void holds() { ok(CHECKS.i10TypedErrors(CASES.subList(0, 100))); } }

    @Nested class I11_CurveTenorsAndDiscountFactors { @Test void holds() { ok(InvariantChecks.i11CurveShape(sampleCurve())); } }

    @Nested class I12_CompoundingNeverMixed { @Test void holds() { ok(InvariantChecks.i12CompoundingConsistency(sampleCurve())); } }

    @Nested class I13_RejectedSnapshotNeverPrices { @Test void holds() { ok(InvariantChecks.i13RejectedNeverPrices()); } }

    @Nested class I14_ThreadCountDeterminism {
        @Test void holds() {
            InvariantSuite suite = new InvariantSuite(TestSupport.CALENDARS, TestSupport.services().batch(),
                    TestSupport.services().valuations(), TestSupport.services().replay());
            InvariantSuite.DeterminismReport r = suite.determinism(TestSupport.cases(TestSupport.SEED + 1, 500));
            assertThat(r.hashesEqual()).as(r.hashByThreads().toString()).isTrue();
        }
    }

    @Nested class I15_ReplayReproducesOutputHash {
        @Test void holds() {
            TestSupport.Services s = TestSupport.services();
            int replayed = 0;
            for (ValuationCase c : CASES.subList(0, 25)) {
                PriceResponse p = s.valuations().price(new PriceRequest(c.terms(), c.settlement(), c.yield(), null));
                assertThat(s.replay().replay(p.valuationId()).match()).isTrue();
                replayed++;
            }
            assertThat(replayed).isEqualTo(25);
        }
    }

    @Nested class I16_DemandFitRecoversElasticity {
        @Test void holds() { ok(InvariantChecks.i16DemandRecovery(new OrderBookGenerator(7, 0.02).generate(30))); }
    }

    @Nested class I17_IcmaFullPeriodIsCouponOverFrequency { @Test void holds() { ok(CHECKS.i17IcmaFullPeriod(CASES)); } }

    @Nested class I18_Thirty360UsVsEurobond { @Test void holds() { ok(InvariantChecks.i18ThirtyUsVsE(20_000, 18)); } }

    @Nested class I19_BusinessDayDirection {
        @Test void holds() { ok(InvariantChecks.i19BusinessDayDirection(TestSupport.CALENDARS.get("NSE"), 20_000, 19)); }
    }

    @Nested class I20_BatchPreservesInputOrder {
        @Test void holds() {
            InvariantSuite suite = new InvariantSuite(TestSupport.CALENDARS, TestSupport.services().batch(),
                    TestSupport.services().valuations(), TestSupport.services().replay());
            assertThat(suite.determinism(TestSupport.cases(TestSupport.SEED + 2, 300)).orderPreserved()).isTrue();
        }
    }
}
