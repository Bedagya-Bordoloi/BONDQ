package com.yubiquant.application.dashboard;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.Canonicaliser;
import com.yubiquant.application.Valuation;
import com.yubiquant.application.ValuationStore;
import com.yubiquant.application.dashboard.DashboardView.RecentValuation;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/** Spring wrapper: engine-backed book from {@link DashboardAssembler} plus the latest audit records. */
@Service
public class DashboardService {
    public static final ZoneId MARKET_ZONE = ZoneId.of("Asia/Kolkata");

    private final DashboardAssembler assembler;
    private final ValuationStore store;
    private final Canonicaliser canon;

    public DashboardService(CalendarRegistry calendars, ValuationStore store, Canonicaliser canon) {
        this.assembler = new DashboardAssembler(calendars::get);
        this.store = store;
        this.canon = canon;
    }

    public DashboardView summary(LocalDate asOf) {
        LocalDate d = asOf == null ? LocalDate.now(MARKET_ZONE) : asOf;
        return assembler.assemble(d, recent(8));
    }

    public ScenarioAnalysisView scenarios(LocalDate asOf) {
        LocalDate d = asOf == null ? LocalDate.now(MARKET_ZONE) : asOf;
        return assembler.scenarios(d);
    }

    List<RecentValuation> recent(int n) {
        return store.latest(n).stream().map(this::toRecent).toList();
    }

    private RecentValuation toRecent(Valuation v) {
        String bondId = canon.tree(v.inputCanonicalJson()).path("terms").path("bondId").asText("");
        return new RecentValuation(v.id(), v.kind().name(), bondId, v.createdAt(), v.outputHash());
    }
}
