package com.yubiquant.application.dashboard;

import com.yubiquant.TestSupport;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The dashboard read model is consistent with itself and with the engine. */
class DashboardAssemblerTest {
    private final DashboardAssembler assembler = new DashboardAssembler(TestSupport.CALENDARS::get);

    @Test
    void summaryIsConsistent() {
        DashboardView v = assembler.assemble(LocalDate.of(2026, 12, 5), List.of());
        assertThat(v.warnings()).isEmpty();
        assertThat(v.holdings()).hasSize(8);
        double mv = v.holdings().stream().mapToDouble(DashboardView.HoldingView::marketValue).sum();
        assertThat(mv).isCloseTo(v.kpis().marketValue(), within(1.0));
        assertThat(v.allocationByType().stream().mapToDouble(DashboardView.Slice::weight).sum()).isCloseTo(1.0, within(1e-5));
        assertThat(v.allocationByMaturity().stream().mapToDouble(DashboardView.Slice::weight).sum()).isCloseTo(1.0, within(1e-5));
        assertThat(v.performance()).hasSize(53);
        assertThat(v.performance().get(52).date()).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(v.marketWatch()).hasSize(6);
        assertThat(v.events()).isNotEmpty().allSatisfy(e -> assertThat(e.date()).isAfter(LocalDate.of(2026, 12, 5)));
        assertThat(v.kpis().dv01()).isPositive();
    }


    @Test
    void scenarioAnalysisReconcilesToTheBasePortfolioAndHoldings() {
        LocalDate asOf = LocalDate.of(2026, 12, 5);
        ScenarioAnalysisView view = assembler.scenarios(asOf);

        assertThat(view.scenarios()).hasSize(7);
        assertThat(view.scenarios().stream().map(ScenarioAnalysisView.Scenario::shockBp).toList())
                .containsExactly(-100, -50, -25, 0, 25, 50, 100);
        ScenarioAnalysisView.Scenario base = view.scenarios().get(3);
        DashboardView summary = assembler.assemble(asOf, List.of());
        assertThat(base.marketValue()).isCloseTo(summary.kpis().marketValue(), within(0.02));
        assertThat(base.pnl()).isCloseTo(0.0, within(0.01));
        assertThat(base.holdings()).hasSize(8);
        assertThat(base.holdings().stream().mapToDouble(ScenarioAnalysisView.HoldingScenario::marketValue).sum())
                .isCloseTo(base.marketValue(), within(0.02));
        assertThat(base.holdings().stream().mapToDouble(ScenarioAnalysisView.HoldingScenario::pnl).sum())
                .isCloseTo(base.pnl(), within(0.02));
    }

    @Test
    void parallelYieldShockRepricesFixedRateBondsInTheExpectedDirection() {
        ScenarioAnalysisView view = assembler.scenarios(LocalDate.of(2026, 12, 5));
        ScenarioAnalysisView.Scenario down = view.scenarios().get(0);
        ScenarioAnalysisView.Scenario base = view.scenarios().get(3);
        ScenarioAnalysisView.Scenario up = view.scenarios().get(6);

        assertThat(down.marketValue()).isGreaterThan(base.marketValue());
        assertThat(up.marketValue()).isLessThan(base.marketValue());
        assertThat(down.pnl()).isPositive();
        assertThat(up.pnl()).isNegative();
        assertThat(view.methodology()).contains("parallel discount-yield").contains("benchmark resets");
    }

    @Test
    void scenarioAnalysisIsDeterministic() {
        LocalDate asOf = LocalDate.of(2027, 3, 1);
        assertThat(assembler.scenarios(asOf)).isEqualTo(assembler.scenarios(asOf));
    }

    @Test
    void deterministicForTheSameDate() {
        LocalDate d = LocalDate.of(2027, 3, 1);
        assertThat(assembler.assemble(d, List.of())).isEqualTo(assembler.assemble(d, List.of()));
    }
}
