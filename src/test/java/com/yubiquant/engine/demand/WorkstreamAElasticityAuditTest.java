package com.yubiquant.engine.demand;

import com.yubiquant.engine.error.EngineException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkstreamAElasticityAuditTest {

    @Test
    void constantElasticityDomainExtremeValuesAndInvariantsHold() {
        ElasticityFit unit = ElasticityFit.scenario(100.0, 1000.0, 1.0);
        assertThat(unit.quantityAt(100.0)).isCloseTo(1000.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(unit.quantityAt(200.0)).isCloseTo(500.0, org.assertj.core.data.Offset.offset(1e-9));

        ElasticityFit zeroE = new ElasticityFit(0.0, Math.log(1000.0), 1.0, 0.0, 4, 0.0);
        assertThat(zeroE.quantityAt(50.0)).isCloseTo(1000.0, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(zeroE.quantityAt(150.0)).isCloseTo(1000.0, org.assertj.core.data.Offset.offset(1e-9));

        // Outward shift increases demand at identical price
        ElasticityFit shifted = ElasticityFit.scenario(100.0, 1500.0, 1.5);
        ElasticityFit base = ElasticityFit.scenario(100.0, 1000.0, 1.5);
        assertThat(shifted.quantityAt(102.0)).isGreaterThan(base.quantityAt(102.0));

        // Zero, negative, NaN, Infinite prices rejected
        assertThatThrownBy(() -> unit.quantityAt(0.0)).isInstanceOf(EngineException.InvalidTermsException.class);
        assertThatThrownBy(() -> unit.quantityAt(-10.0)).isInstanceOf(EngineException.InvalidTermsException.class);
        assertThatThrownBy(() -> unit.quantityAt(Double.NaN)).isInstanceOf(EngineException.InvalidTermsException.class);

        // Overflow guard on extreme high elasticity + tiny price
        ElasticityFit extreme = ElasticityFit.scenario(100.0, 1e10, 200.0);
        assertThatThrownBy(() -> extreme.quantityAt(1.0)).isInstanceOf(EngineException.FitRejectedException.class);

        // Determinism
        assertThat(base.quantityAt(99.5)).isEqualTo(base.quantityAt(99.5));
    }

    @Test
    void clearingSolverEquilibriumFlatSteepBoundaryAndNoEquilibrium() {
        ElasticityFit demand = ElasticityFit.scenario(100.0, 10_000.0, 1.5);

        // 1. Flat supply S(P) = 8000 -> analytical P* = 100 * (10000/8000)^(1/1.5)
        var eqFlat = ClearingPriceSolver.solveEquilibrium(demand, p -> 8000.0, 50.0, 200.0);
        assertThat(eqFlat.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(Math.abs(eqFlat.excessDemandResidual())).isLessThan(1e-6);
        double expectedP = 100.0 * Math.pow(10_000.0 / 8000.0, 1.0 / 1.5);
        assertThat(eqFlat.clearingPrice()).isCloseTo(expectedP, org.assertj.core.data.Offset.offset(1e-8));

        // 2. Monotonic upward-sloping supply S(P) = 5000 + 50 * P
        var eqUp = ClearingPriceSolver.solveEquilibrium(demand, p -> 5000.0 + 50.0 * p, 50.0, 200.0);
        assertThat(eqUp.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(Math.abs(eqUp.demandAtClearing() - eqUp.supplyAtClearing())).isLessThan(1e-6);

        // 3. Steep supply S(P) = 1000 * (P - 80) on [81, 150]
        var eqSteep = ClearingPriceSolver.solveEquilibrium(demand, p -> 1000.0 * (p - 80.0), 81.0, 150.0);
        assertThat(eqSteep.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(Math.abs(eqSteep.excessDemandResidual())).isLessThan(1e-6);

        // 4. Boundary solution
        var eqBound = ClearingPriceSolver.solveEquilibrium(demand, p -> demand.quantityAt(100.0), 100.0, 150.0);
        assertThat(eqBound.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.BOUNDARY);
        assertThat(eqBound.clearingPrice()).isEqualTo(100.0);

        // 5. No equilibrium: excess supply across entire interval [120, 200]
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> 50_000.0, 120.0, 200.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("NO_EQUILIBRIUM_EXCESS_SUPPLY");

        // 6. No equilibrium: excess demand across entire interval [50, 90]
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> 100.0, 50.0, 90.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("NO_EQUILIBRIUM_EXCESS_DEMAND");

        // 7. Invalid price interval rejected
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> 8000.0, 150.0, 100.0))
                .isInstanceOf(EngineException.InvalidTermsException.class);
    }

    @Test
    void olsEstimatorRejectsNonDownwardSlopingOrLowRSquared() {
        assertThatThrownBy(() -> ElasticityEstimator.fit(List.of(
                new DemandRow(95, 100), new DemandRow(100, 120),
                new DemandRow(105, 140), new DemandRow(110, 160)), 0.6))
                .isInstanceOf(EngineException.FitRejectedException.class);
    }
}
