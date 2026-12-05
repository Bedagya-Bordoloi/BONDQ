package com.yubiquant.application.marketdata.eod;

import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.MarketInstrument;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Phase 1 NSE EOD Market Data Provider reading verified NSE WDM archives ({@code .zip})
 * and Corporate Bond NTRP/CBM CSV datasets ({@code .csv}) from {@code datasets/nse/}.
 */
@Component
public class NseMarketDataProvider {

    private final Path nseDir;
    private final boolean enabled;

    public NseMarketDataProvider(
            @Value("${yubiquant.marketdata.eod.nse-dir:datasets/nse}") String nseDir,
            @Value("${yubiquant.marketdata.eod.enabled:true}") boolean enabled) {
        this.nseDir = Path.of(nseDir);
        this.enabled = enabled;
    }

    public String providerId() {
        return "NSE_WDM_EOD";
    }

    public boolean isEnabled() {
        return enabled;
    }

    public record EodIngestionBatch(
            List<MarketInstrument> instruments,
            List<NseCorporateBondCsvParser.InstrumentSnapshot> instrumentSnapshots,
            List<NseCorporateBondCsvParser.ReconciliationSummary> reconciliations,
            List<CanonicalMarketObservation> observations,
            List<Path> processedFiles,
            int rawLinesParsed
    ) {}

    public EodIngestionBatch fetchAvailableEod() throws IOException {
        if (!enabled || !Files.isDirectory(nseDir)) {
            return new EodIngestionBatch(List.of(), List.of(), List.of(), List.of(), List.of(), 0);
        }
        List<Path> zipFiles;
        List<Path> csvFiles;
        try (Stream<Path> s = Files.list(nseDir)) {
            List<Path> all = s.sorted().toList();
            zipFiles = all.stream().filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")).toList();
            csvFiles = all.stream().filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv")).toList();
        }

        List<MarketInstrument> allInstruments = new ArrayList<>();
        List<NseCorporateBondCsvParser.InstrumentSnapshot> allSnapshots = new ArrayList<>();
        List<NseCorporateBondCsvParser.ReconciliationSummary> reconciliations = new ArrayList<>();
        List<CanonicalMarketObservation> allObs = new ArrayList<>();
        List<Path> processedFiles = new ArrayList<>();
        int totalLines = 0;

        // Pass 1: parse wdmlist_*.zip to build WDM ISIN instrument master
        for (Path p : zipFiles) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("wdmlist")) {
                var parsed = NseWdmZipParser.parseWdmListZip(p);
                allInstruments.addAll(parsed.instruments());
                allObs.addAll(parsed.observations());
                totalLines += parsed.rawLinesParsed();
                processedFiles.add(p);
            }
        }
        // Pass 2: parse dly*.zip daily WDM trades (both 03-Dec and 04-Dec, etc.)
        for (Path p : zipFiles) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("dly")) {
                var parsed = NseWdmZipParser.parseDailyTradesZip(p, allInstruments);
                allObs.addAll(parsed.observations());
                totalLines += parsed.rawLinesParsed();
                processedFiles.add(p);
            }
        }

        // Pass 3: parse Corporate_bond_report_*.csv sorted chronologically
        List<NseCorporateBondCsvParser.ParsedCorpBatch> corpReports = new ArrayList<>();
        for (Path p : csvFiles) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("corporate_bond_report")) {
                var parsed = NseCorporateBondCsvParser.parseCorporateBondReport(p);
                corpReports.add(parsed);
                allInstruments.addAll(parsed.instruments());
                allSnapshots.addAll(parsed.snapshots());
                allObs.addAll(parsed.observations());
                totalLines += parsed.rawLinesParsed();
                processedFiles.add(p);
            }
        }
        corpReports.sort(Comparator.comparing(b -> b.reportDate() != null ? b.reportDate() : LocalDate.MIN));

        // Pass 4: parse cbm_trd*.csv daily corporate bond trades
        List<NseCorporateBondCsvParser.ParsedCorpBatch> corpTrades = new ArrayList<>();
        for (Path p : csvFiles) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("cbm_trd")) {
                var parsed = NseCorporateBondCsvParser.parseCorporateBondTrades(p);
                corpTrades.add(parsed);
                allObs.addAll(parsed.observations());
                totalLines += parsed.rawLinesParsed();
                processedFiles.add(p);
            }
        }

        // Pass 5: Date-to-date reconciliation between consecutive corporate bond reports
        for (int i = 1; i < corpReports.size(); i++) {
            var prev = corpReports.get(i - 1);
            var curr = corpReports.get(i);
            LocalDate toDate = curr.reportDate();
            List<CanonicalMarketObservation> tradesForDate = corpTrades.stream()
                    .filter(t -> toDate != null && toDate.equals(t.reportDate()))
                    .flatMap(t -> t.observations().stream())
                    .toList();
            reconciliations.add(NseCorporateBondCsvParser.reconcile(
                    NseCorporateBondCsvParser.PROVIDER_ID,
                    prev.reportDate(), prev.instruments(),
                    curr.reportDate(), curr.instruments(),
                    tradesForDate
            ));
        }

        return new EodIngestionBatch(allInstruments, allSnapshots, reconciliations, allObs, processedFiles, totalLines);
    }
}
