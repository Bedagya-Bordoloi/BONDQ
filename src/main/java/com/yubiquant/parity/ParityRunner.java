package com.yubiquant.parity;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValuationCase;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares the engine with tests/parity/quantlib_reference.csv (written by reference/quantlib_reference.py).
 * Each row's {@code conventions} column carries the full term sheet as key=value pairs, so the CSV is
 * self-contained. Tolerances: price 1e-6, accrued 1e-8, durations 1e-6, convexity 1e-4 (per 100 face).
 * Rows listed in known_differences.md (same directory) are reported separately, never silently skipped.
 */
public final class ParityRunner {
    public static final double PRICE_TOL = 1e-6;
    public static final double ACCRUED_TOL = 1e-8;
    public static final double DURATION_TOL = 1e-6;
    public static final double CONVEXITY_TOL = 1e-4;

    public record Mismatch(String bondId, String field, double expected, double actual) {}

    public record Result(int total, int passed, int knownDifferences, int unexpected, List<Mismatch> mismatches,
                         Map<String, Double> maxAbsDiff) {
        public String summary() {
            StringBuilder sb = new StringBuilder("parity: " + passed + "/" + total + " within tolerance; known differences "
                    + knownDifferences + "; unexpected " + unexpected + "; max |diff| " + new java.util.TreeMap<>(maxAbsDiff));
            mismatches.stream().limit(10).forEach(m -> sb.append("\n  ").append(m));
            return sb.toString();
        }
    }

    private ParityRunner() {}

    public static Result run(Path csv, Path unusedBondsJson, InvariantChecks checks) throws IOException {
        Set<String> known = knownDifferences(csv.resolveSibling("known_differences.md"));
        List<String> lines = Files.readAllLines(csv);
        String[] header = lines.get(0).split(",", -1);
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.length; i++) col.put(header[i].trim(), i);
        int total = 0;
        int passed = 0;
        int knownCount = 0;
        int unexpected = 0;
        List<Mismatch> mismatches = new ArrayList<>();
        Map<String, Double> maxDiff = new HashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) continue;
            String[] f = line.split(",", -1);
            String id = f[col.get("bondId")];
            total++;
            String status = col.containsKey("status") ? f[col.get("status")] : "OK";
            List<Mismatch> rowMismatches = new ArrayList<>();
            if (!"OK".equals(status)) {
                rowMismatches.add(new Mismatch(id, "status=" + status, Double.NaN, Double.NaN));
            } else {
                try {
                    BondTerms t = parseTerms(id, f[col.get("conventions")]);
                    LocalDate settle = LocalDate.parse(f[col.get("settlement")]);
                    double y = Double.parseDouble(f[col.get("yield")]);
                    PricingContext ctx = checks.context(new ValuationCase(t, settle, y));
                    PriceResult p = PriceFromYield.price(ctx, y, Compounding.PERIODIC, null);
                    RiskBundle rb = RiskCalculator.compute(ctx, y, Compounding.PERIODIC, null, null);
                    double cleanRaw = p.dirtyUnrounded() - ctx.accrued().doubleValue();
                    double[][] pairs = {{d(f, col, "expectedClean"), cleanRaw}, {d(f, col, "expectedAccrued"), ctx.accrued().doubleValue()},
                            {d(f, col, "expectedMacaulay"), rb.macaulayDuration()}, {d(f, col, "expectedConvexity"), rb.convexity()}};
                    String[] names = {"clean", "accrued", "macaulay", "convexity"};
                    for (int k = 0; k < names.length; k++) {
                        maxDiff.merge(names[k], Math.abs(pairs[k][0] - pairs[k][1]), Math::max);
                    }
                    cmp(rowMismatches, id, "clean", d(f, col, "expectedClean"), cleanRaw, PRICE_TOL);
                    cmp(rowMismatches, id, "dirty", d(f, col, "expectedDirty"), p.dirtyUnrounded(), PRICE_TOL);
                    cmp(rowMismatches, id, "accrued", d(f, col, "expectedAccrued"), ctx.accrued().doubleValue(), ACCRUED_TOL);
                    cmp(rowMismatches, id, "macaulay", d(f, col, "expectedMacaulay"), rb.macaulayDuration(), DURATION_TOL);
                    cmp(rowMismatches, id, "modified", d(f, col, "expectedModified"), rb.modifiedDuration(), DURATION_TOL);
                    cmp(rowMismatches, id, "convexity", d(f, col, "expectedConvexity"), rb.convexity(), CONVEXITY_TOL);
                } catch (EngineException e) {
                    rowMismatches.add(new Mismatch(id, "engine error " + e.code() + ": " + e.getMessage(), Double.NaN, Double.NaN));
                }
            }
            if (rowMismatches.isEmpty()) {
                passed++;
            } else if (known.contains(id)) {
                knownCount++;
            } else {
                unexpected++;
                mismatches.addAll(rowMismatches);
            }
        }
        return new Result(total, passed, knownCount, unexpected, mismatches, maxDiff);
    }

    private static double d(String[] f, Map<String, Integer> col, String name) {
        return Double.parseDouble(f[col.get(name)]);
    }

    private static void cmp(List<Mismatch> out, String id, String field, double expected, double actual, double tol) {
        if (!(Math.abs(expected - actual) <= tol)) {
            out.add(new Mismatch(id, field, expected, actual));
        }
    }

    /** Bond ids in lines of the form "- `SYN-12`: explanation". */
    static Set<String> knownDifferences(Path md) throws IOException {
        Set<String> ids = new HashSet<>();
        if (!Files.exists(md)) return ids;
        for (String line : Files.readAllLines(md)) {
            String s = line.trim();
            if (s.startsWith("- `")) {
                int end = s.indexOf('`', 3);
                if (end > 3) ids.add(s.substring(3, end));
            }
        }
        return ids;
    }

    /** Parses "type=FIXED;coupon=0.05;freq=2;issue=...;maturity=...;dc=...;bdc=...;eom=true;first=;lastReg=". */
    public static BondTerms parseTerms(String id, String conventions) {
        Map<String, String> kv = new HashMap<>();
        for (String part : conventions.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) kv.put(part.substring(0, eq), part.substring(eq + 1));
        }
        return new BondTerms(id, BondType.valueOf(kv.get("type")), BigDecimal.valueOf(100), Double.parseDouble(kv.get("coupon")),
                Integer.parseInt(kv.get("freq")), LocalDate.parse(kv.get("issue")), LocalDate.parse(kv.get("maturity")),
                DayCountConvention.valueOf(kv.get("dc")), BusinessDayConvention.valueOf(kv.get("bdc")), kv.getOrDefault("cal", "WEEKEND"),
                Boolean.parseBoolean(kv.get("eom")), false, optDate(kv.get("first")), optDate(kv.get("lastReg")), 0, 0.0, null);
    }

    private static LocalDate optDate(String s) {
        return s == null || s.isEmpty() ? null : LocalDate.parse(s);
    }
}
