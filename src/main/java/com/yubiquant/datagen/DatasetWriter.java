package com.yubiquant.datagen;

import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValuationCase;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes the committed datasets. Dependency-free (hand-rolled JSON) so it runs with plain javac:
 * {@code java com.yubiquant.datagen.DatasetWriter <repoRoot> [seed]}.
 * Outputs: datasets/sample_bonds.json (200 cases, 2 deliberately invalid), datasets/sample_curves.json,
 * datasets/sample_orderbook.csv, tests/parity/parity_bonds.json (500 parity-mode cases).
 */
public final class DatasetWriter {
    private DatasetWriter() {}

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        long seed = args.length > 1 ? Long.parseLong(args[1]) : SyntheticBondGenerator.DEFAULT_SEED;
        write(root.resolve("datasets/sample_bonds.json"), casesJson(new SyntheticBondGenerator(seed).generateWithInvalid(200, 2)));
        write(root.resolve("tests/parity/parity_bonds.json"), casesJson(new SyntheticBondGenerator(seed, true).generate(500)));
        write(root.resolve("datasets/sample_curves.json"), curvesJson(sampleCurves()));
        InvariantChecks.DemandSample book = new OrderBookGenerator(seed, 0.02).next();
        StringBuilder csv = new StringBuilder("price,quantity\n");
        for (DemandRow row : book.rows()) {
            csv.append(String.format(Locale.ROOT, "%.6f,%.6f%n", row.price(), row.quantity()));
        }
        write(root.resolve("datasets/sample_orderbook.csv"), csv.toString());
        write(root.resolve("datasets/generator/orderbook_truth.json"), String.format(Locale.ROOT,
                "{\"seed\":%d,\"sigma\":0.02,\"trueElasticity\":%.12f,\"rows\":%d}%n", seed, book.trueElasticity(), book.rows().size()));
        System.out.println("datasets written under " + root.toAbsolutePath() + " with seed " + seed);
    }

    public record NamedCurve(LocalDate asOf, String source, List<CurvePoint> points) {}

    /** Three snapshots: upward sloping, flat-ish, and an inverted-DF curve that must be REJECTED (I13 demo). */
    public static List<NamedCurve> sampleCurves() {
        int[] tenors = {1, 30, 91, 182, 365, 730, 1095, 1825, 2555, 3650, 5475, 7300, 10950, 14600};
        List<NamedCurve> out = new ArrayList<>();
        out.add(curve(LocalDate.of(2026, 12, 1), "SAMPLE-UPWARD", tenors, 0.0650, 0.0120));
        out.add(curve(LocalDate.of(2026, 12, 1), "SAMPLE-FLAT", tenors, 0.0700, 0.0010));
        List<CurvePoint> bad = List.of(new CurvePoint(30, 0.09), new CurvePoint(365, 0.09), new CurvePoint(730, 0.04), new CurvePoint(3650, 0.05));
        out.add(new NamedCurve(LocalDate.of(2026, 12, 1), "SAMPLE-REJECTED-INVERTED-DF", bad));
        return out;
    }

    private static NamedCurve curve(LocalDate asOf, String src, int[] tenors, double shortRate, double slope) {
        List<CurvePoint> pts = new ArrayList<>();
        for (int d : tenors) {
            double t = d / 365.0;
            double z = shortRate + slope * (1 - Math.exp(-t / 5.0));
            pts.add(new CurvePoint(d, Math.round(z * 1e8) / 1e8));
        }
        return new NamedCurve(asOf, src, pts);
    }

    static String casesJson(List<ValuationCase> cases) {
        StringBuilder sb = new StringBuilder("[\n");
        for (int i = 0; i < cases.size(); i++) {
            ValuationCase c = cases.get(i);
            sb.append("  {\"terms\":").append(termsJson(c.terms()))
                    .append(",\"settlement\":\"").append(c.settlement()).append("\"")
                    .append(",\"yield\":").append(c.yield()).append("}")
                    .append(i + 1 < cases.size() ? ",\n" : "\n");
        }
        return sb.append("]\n").toString();
    }

    static String termsJson(BondTerms t) {
        return "{\"bondId\":\"" + t.bondId() + "\",\"type\":\"" + t.type() + "\",\"faceValue\":" + t.faceValue().toPlainString()
                + ",\"couponRate\":" + t.couponRate() + ",\"frequency\":" + t.frequency()
                + ",\"issueDate\":\"" + t.issueDate() + "\",\"maturityDate\":\"" + t.maturityDate() + "\""
                + ",\"dayCount\":\"" + t.dayCount() + "\",\"businessDayConvention\":\"" + t.businessDayConvention() + "\""
                + ",\"calendar\":\"" + t.calendar() + "\",\"eomRule\":" + t.eomRule() + ",\"adjustAccrual\":" + t.adjustAccrual()
                + ",\"firstCouponDate\":" + date(t.firstCouponDate()) + ",\"lastRegularDate\":" + date(t.lastRegularDate())
                + ",\"exCouponDays\":" + t.exCouponDays() + ",\"floatingSpread\":" + t.floatingSpread()
                + ",\"lastResetRate\":" + (t.lastResetRate() == null ? "null" : t.lastResetRate().toString()) + "}";
    }

    private static String date(LocalDate d) {
        return d == null ? "null" : "\"" + d + "\"";
    }

    static String curvesJson(List<NamedCurve> curves) {
        StringBuilder sb = new StringBuilder("[\n");
        for (int i = 0; i < curves.size(); i++) {
            NamedCurve c = curves.get(i);
            sb.append("  {\"asOf\":\"").append(c.asOf()).append("\",\"source\":\"").append(c.source())
                    .append("\",\"compounding\":\"CONTINUOUS\",\"points\":[");
            for (int j = 0; j < c.points().size(); j++) {
                CurvePoint p = c.points().get(j);
                sb.append("{\"tenorDays\":").append(p.tenorDays()).append(",\"zeroRate\":").append(p.zeroRate()).append("}")
                        .append(j + 1 < c.points().size() ? "," : "");
            }
            sb.append("]}").append(i + 1 < curves.size() ? ",\n" : "\n");
        }
        return sb.append("]\n").toString();
    }

    private static void write(Path p, String content) throws IOException {
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }
}
