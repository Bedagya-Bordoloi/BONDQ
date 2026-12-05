package com.yubiquant.engine.risk;

import java.util.List;

public record ShockTable(List<ShockScenario> scenarios) {
    public static final int[] DEFAULT_SHOCKS_BP = {-200, -100, -50, -25, -10, 10, 25, 50, 100, 200};

    public ShockTable {
        scenarios = List.copyOf(scenarios);
    }
}
