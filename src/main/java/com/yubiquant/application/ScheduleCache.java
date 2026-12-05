package com.yubiquant.application;

import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.TermsHasher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * termsHash -> immutable cash-flow list (flat projection for floaters). Size-capped with clear-on-overflow:
 * simple, lock-free, and correct because entries are pure functions of their key. Values are immutable
 * (List.copyOf of records), so sharing across threads is safe. Measured in benchmarks (ScheduleBenchmark).
 */
@Component
public class ScheduleCache {
    private final ConcurrentHashMap<String, List<CashFlow>> cache = new ConcurrentHashMap<>();
    private final CalendarRegistry calendars;
    private final int maxEntries;
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private volatile boolean enabled = true;

    @Autowired
    public ScheduleCache(CalendarRegistry calendars, BondqProperties props) {
        this(calendars, props.scheduleCache().maxEntries());
    }

    public ScheduleCache(CalendarRegistry calendars, int maxEntries) {
        this.calendars = calendars;
        this.maxEntries = maxEntries;
    }

    public List<CashFlow> flows(Bond bond) {
        if (!enabled) {
            return CashFlowGenerator.generate(bond, calendars.get(bond.terms().calendar()));
        }
        String key = TermsHasher.hash(bond.terms());
        List<CashFlow> cached = cache.get(key);
        if (cached != null) {
            hits.increment();
            return cached;
        }
        misses.increment();
        List<CashFlow> flows = CashFlowGenerator.generate(bond, calendars.get(bond.terms().calendar()));
        if (cache.size() >= maxEntries) {
            cache.clear();
        }
        cache.putIfAbsent(key, flows);
        return flows;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        cache.clear();
    }

    public long hits() { return hits.sum(); }
    public long misses() { return misses.sum(); }
    public int size() { return cache.size(); }
}
