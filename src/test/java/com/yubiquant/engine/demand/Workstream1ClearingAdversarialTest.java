package com.yubiquant.engine.demand;

import com.yubiquant.engine.error.EngineException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Workstream1ClearingAdversarialTest {

    @Test
    void handlesAllExtremeDomainInputsAndSupplyShapes() {
        // Extremely small & large elasticity, tiny & large reference quantities
        ElasticityFit tinyE = ElasticityFit.scenario(100.0, 1e-6, 1e-4);
        assertThat(tinyE.quantityAt(120.0)).isPositive();

        ElasticityFit largeE = ElasticityFit.scenario(100.0, 1e9, 25.0);
        assertThat(largeE.quantityAt(105.0)).isPositive();

        // Underflow to 0.0 is non-negative and finite
        assertThat(largeE.quantityAt(1e20)).isEqualTo(0.0);

        // Overflow rejected cleanly
        assertThatThrownBy(() -> largeE.quantityAt(1e-12))
                .isInstanceOf(EngineException.FitRejectedException.class);

        // NaN / Inf / negative elasticity rejected
        ElasticityFit negE = new ElasticityFit(-1.0, 5.0, 1.0, 0.0, 4, -1.0);
        assertThatThrownBy(() -> negE.quantityAt(100.0)).isInstanceOf(EngineException.FitRejectedException.class);
        ElasticityFit nanE = new ElasticityFit(Double.NaN, 5.0, 1.0, 0.0, 4, 1.0);
        assertThatThrownBy(() -> nanE.quantityAt(100.0)).isInstanceOf(EngineException.FitRejectedException.class);

        // Strictly decreasing supply crossing D(P)
        ElasticityFit d = ElasticityFit.scenario(100.0, 1000.0, 1.0); // 100000 / P
        var decSupply = ClearingPriceSolver.solveEquilibrium(d, p -> 2100.0 - 10.0 * p, 50.0, 120.0);
        assertThat(decSupply.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(Math.abs(decSupply.excessDemandResidual())).isLessThan(1e-6);

        // Nonlinear piecewise supply
        var piecewise = ClearingPriceSolver.solveEquilibrium(d,
                p -> p < 100.0 ? 500.0 : 500.0 + 40.0 * (p - 100.0), 50.0, 150.0);
        assertThat(piecewise.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(Math.abs(piecewise.excessDemandResidual())).isLessThan(1e-6);
    }

    @Test
    void detectsMultipleRootsTangentialRootsBoundariesDiscontinuitiesAndExceptions() {
        ElasticityFit demand = ElasticityFit.scenario(100.0, 10_000.0, 1.5);

        // 1. Upper boundary root
        var upper = ClearingPriceSolver.solveEquilibrium(demand, p -> demand.quantityAt(150.0), 50.0, 150.0);
        assertThat(upper.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.BOUNDARY);
        assertThat(upper.clearingPrice()).isEqualTo(150.0);

        // 2. Multiple roots: S(P) = D(P) + 200 * sin((P - 70)/8) -> multiple crossings on [60, 140]
        var multi = ClearingPriceSolver.solveEquilibrium(demand,
                p -> demand.quantityAt(p) + 200.0 * Math.sin((p - 70.0) / 8.0), 60.0, 140.0);
        assertThat(multi.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.CONVERGED);
        assertThat(multi.multipleRootsDetected()).isTrue();
        assertThat(multi.iterations()).isGreaterThan(0);

        // 3. Tangential root (touches zero at P = 100 without changing sign!)
        var tangent = ClearingPriceSolver.solveEquilibrium(demand,
                p -> demand.quantityAt(p) + 0.5 * (p - 100.0) * (p - 100.0), 60.0, 140.0);
        assertThat(tangent.status()).isEqualTo(ClearingPriceSolver.EquilibriumStatus.TANGENTIAL_ROOT);
        assertThat(tangent.clearingPrice()).isCloseTo(100.0, org.assertj.core.data.Offset.offset(1e-4));

        // 4. Discontinuous step supply jumping across D(P) -> must NOT report false CONVERGED!
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand,
                p -> p < 100.0 ? 100.0 : 50_000.0, 50.0, 150.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("DISCONTINUOUS_SUPPLY_NO_ROOT");

        // 5. Supply returning NaN / Infinity
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> Double.NaN, 50.0, 150.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("non-finite");
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> Double.POSITIVE_INFINITY, 50.0, 150.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("non-finite");

        // 6. Supply throwing runtime exception
        assertThatThrownBy(() -> ClearingPriceSolver.solveEquilibrium(demand, p -> {
            throw new IllegalStateException("order book unavailable");
        }, 50.0, 150.0))
                .isInstanceOf(EngineException.FitRejectedException.class)
                .hasMessageContaining("threw exception");
    }
}
