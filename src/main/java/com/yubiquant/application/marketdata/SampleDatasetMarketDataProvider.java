package com.yubiquant.application.marketdata;

import com.yubiquant.engine.marketdata.DataProvenance;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketQuote;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic fallback market-data provider backed by the curated INR reference book.
 * Always stamps quotes as {@link DataQualityStatus#FALLBACK} — never {@link DataQualityStatus#LIVE}.
 */
@Component
public class SampleDatasetMarketDataProvider implements MarketDataProvider {

    private final AtomicLong seq = new AtomicLong(1);

    private static final Map<String, FallbackSeed> SEEDS = Map.ofEntries(
            Map.entry("IN0020250010", new FallbackSeed("100.42", "0.0704", "0", "SOV")),
            Map.entry("IN0020230085", new FallbackSeed("99.85", "0.0718", "0", "SOV")),
            Map.entry("IN0020240051", new FallbackSeed("101.10", "0.0685", "0", "SOV")),
            Map.entry("INE001A08011", new FallbackSeed("100.75", "0.0772", "68", "AAA")),
            Map.entry("INE020B08AA1", new FallbackSeed("101.20", "0.0785", "81", "AAA")),
            Map.entry("INE134E08LL2", new FallbackSeed("99.60", "0.0815", "110", "AA+")),
            Map.entry("INE261F08DS4", new FallbackSeed("100.15", "0.0762", "58", "AAA")),
            Map.entry("INE756I08252", new FallbackSeed("98.90", "0.0865", "160", "AA")),
            Map.entry("IN002026TB91", new FallbackSeed("98.38", "0.0660", "0", "SOV")),
            Map.entry("INE090A08TN1", new FallbackSeed("99.45", "0.0835", "130", "AA+"))
    );

    private record FallbackSeed(String cleanPrice, String yield, String spreadBps, String rating) {}

    @Override
    public String providerId() {
        return "SAMPLE_INR_FALLBACK";
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public List<MarketQuote> fetchQuotes(List<String> instrumentIds) {
        Instant now = Instant.now();
        List<String> target = (instrumentIds == null || instrumentIds.isEmpty())
                ? List.copyOf(SEEDS.keySet())
                : instrumentIds;
        return target.stream()
                .filter(SEEDS::containsKey)
                .map(id -> {
                    FallbackSeed s = SEEDS.get(id);
                    String raw = id + "|" + s.cleanPrice() + "|" + s.yield() + "|" + s.spreadBps();
                    DataProvenance prov = RbiFbilHttpMarketDataProvider.buildProvenance(
                            "SAMPLE_INR_BOOK_V1",
                            providerId(),
                            id,
                            now,
                            DataQualityStatus.FALLBACK,
                            raw,
                            seq.getAndIncrement()
                    );
                    return new MarketQuote(
                            id,
                            new BigDecimal(s.cleanPrice()),
                            null,
                            new BigDecimal(s.yield()),
                            new BigDecimal(s.spreadBps()),
                            s.rating(),
                            prov
                    );
                })
                .toList();
    }
}
