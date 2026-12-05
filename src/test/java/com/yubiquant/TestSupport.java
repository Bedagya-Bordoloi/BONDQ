package com.yubiquant;

import com.yubiquant.application.AuditService;
import com.yubiquant.application.BatchPricingService;
import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.Canonicaliser;
import com.yubiquant.application.CurveService;
import com.yubiquant.application.ReplayService;
import com.yubiquant.application.ScheduleCache;
import com.yubiquant.application.ValuationService;
import com.yubiquant.application.BondqProperties;
import com.yubiquant.datagen.SyntheticBondGenerator;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValuationCase;
import com.yubiquant.infrastructure.memory.InMemoryCurveStore;
import com.yubiquant.infrastructure.memory.InMemoryValuationStore;

import java.nio.file.Path;
import java.util.List;

/** Shared fixtures; builds the service graph by hand so non-web tests need no Spring context. */
public final class TestSupport {
    public static final CalendarRegistry CALENDARS = new CalendarRegistry();
    public static final long SEED = SyntheticBondGenerator.DEFAULT_SEED;

    private TestSupport() {}

    public static InvariantChecks checks() {
        return new InvariantChecks(CALENDARS::get);
    }

    public static List<ValuationCase> cases(long seed, int n) {
        return new SyntheticBondGenerator(seed).generate(n);
    }

    public static Path repoRoot() {
        return Path.of(System.getProperty("yubiquant.repo.root", "."));
    }

    public record Services(Canonicaliser canon, InMemoryValuationStore store, ValuationService valuations,
                           BatchPricingService batch, ReplayService replay, CurveService curves) {}

    public static Services services() {
        Canonicaliser canon = new Canonicaliser();
        InMemoryValuationStore store = new InMemoryValuationStore();
        AuditService audit = new AuditService(store, canon);
        CurveService curves = new CurveService(new InMemoryCurveStore());
        ValuationService valuations = new ValuationService(CALENDARS, new ScheduleCache(CALENDARS, 10_000), audit, curves);
        BondqProperties props = new BondqProperties(false, SEED, "datasets", ".", new BondqProperties.Batch(10_000, 60),
                new BondqProperties.ScheduleCache(10_000), new BondqProperties.Demand(0.6));
        BatchPricingService batch = new BatchPricingService(valuations, canon, props);
        return new Services(canon, store, valuations, batch, new ReplayService(audit, valuations, canon), curves);
    }
}
