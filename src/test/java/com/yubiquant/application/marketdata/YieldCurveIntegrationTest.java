package com.yubiquant.application.marketdata;

import com.yubiquant.application.CurveService;
import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.infrastructure.memory.InMemoryCurveStore;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class YieldCurveIntegrationTest {

    @Test
    void buildsVersionedGsecCurveWithoutLookaheadAndComputesCorporateSpread() {
        var canonical = new CanonicalMarketDataService(
                new NseMarketDataProvider("datasets/nse", true),
                null, null);
        var curveService = new CurveService(new InMemoryCurveStore());
        var builder = new GsecYieldCurveBuilder(canonical, curveService);

        // Historical curve as of 03-Dec-2026 (anti-lookahead: must not include 04-Dec observations)
        var res03 = builder.buildFromGenuineWdm(LocalDate.of(2026, 12, 3));
        var res04 = builder.buildFromGenuineWdm(LocalDate.of(2026, 12, 4));

        System.out.println("G-Sec Curve 03-Dec: nodes=" + res03.eligibleNodes()
                + " range=[" + res03.minTenorYears() + "y, " + res03.maxTenorYears() + "y]"
                + " rates=[" + res03.minRate() + ", " + res03.maxRate() + "]"
                + " excluded=" + res03.excluded().size());
        System.out.println("G-Sec Curve 04-Dec: nodes=" + res04.eligibleNodes()
                + " range=[" + res04.minTenorYears() + "y, " + res04.maxTenorYears() + "y]"
                + " rates=[" + res04.minRate() + ", " + res04.maxRate() + "]"
                + " excluded=" + res04.excluded().size());

        assertThat(res04.eligibleNodes()).isGreaterThanOrEqualTo(5);
        assertThat(res04.minRate()).isPositive();
        assertThat(res04.maxRate()).isLessThan(0.20);
        assertThat(res04.curve().versionId()).isNotEqualTo(res03.curve().versionId());

        // Verify strictly increasing tenors & discount factors < 1.0
        var pts = res04.curve().points();
        for (int i = 1; i < pts.size(); i++) {
            assertThat(pts.get(i).timeYears()).isGreaterThan(pts.get(i - 1).timeYears());
        }
        var dc = curveService.priceable(res04.curve().versionId(), InterpolationMethod.LINEAR_ZERO, true);
        assertThat(dc.discountFactor(LocalDate.of(2030, 12, 4))).isBetween(0.40, 0.99);

        // Corporate bond spread calculation with full provenance (INE020B08FZ9 from WDM/Corp master)
        var spread = builder.computeCorporateSpread("INE020B08FZ9", LocalDate.of(2026, 12, 4));
        System.out.println("Corp Spread INE020B08FZ9: " + spread);
        assertThat(spread.benchmarkCurveVersionId()).isEqualTo(res04.curve().versionId());
        assertThat(spread.inputObservationIds()).isNotEmpty();
        assertThat(spread.observedSpreadBps()).isGreaterThan(0.0);

        // Historical replay: 03-Dec snapshot remains immutable & retrievable
        var replayed03 = curveService.get(res03.curve().versionId());
        assertThat(replayed03.asOf()).isEqualTo(LocalDate.of(2026, 12, 3));
    }
}
