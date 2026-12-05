package com.yubiquant.api;

import com.yubiquant.application.dashboard.DashboardService;
import com.yubiquant.application.dashboard.DashboardView;
import com.yubiquant.application.dashboard.ScenarioAnalysisView;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** Read model for the web dashboard served at / (src/main/resources/static). */
@RestController
@RequestMapping("/v1/dashboard")
public class DashboardController {
    private final DashboardService dashboard;

    public DashboardController(DashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @Operation(summary = "Demo bond book valued by the engine: KPIs, history, allocation, curve watch, holdings, cash flows, audit")
    @GetMapping("/summary")
    public DashboardView summary(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return dashboard.summary(asOf);
    }

    @Operation(summary = "Full-reprice the demo bond book under parallel discount-yield shocks of -100 to +100 basis points")
    @GetMapping("/scenarios")
    public ScenarioAnalysisView scenarios(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return dashboard.scenarios(asOf);
    }
}
