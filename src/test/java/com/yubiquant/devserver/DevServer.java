package com.yubiquant.devserver;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yubiquant.application.dashboard.DashboardAssembler;
import com.yubiquant.application.dashboard.DashboardView.RecentValuation;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.FileBackedCalendar;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.risk.ShockScenario;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.function.Function;

import static com.yubiquant.engine.pricing.NumericPolicy.round;

/**
 * Dependency-free preview server for the dashboard (`make dashboard-dev`): JDK HttpServer + the real engine and
 * DashboardAssembler, mirroring the JSON shapes of the Spring endpoints the page uses. It exists so the UI can be
 * developed and browser-tested without Maven Central. Production serving is Spring Boot (`make serve`), which
 * serves the same static files at / and the full API.
 */
public final class DevServer {
    private record Stored(UUID id, String kind, String bondId, Instant at, Map<String, Object> input, String outputHash) {}

    private final Path staticRoot;
    private final Function<String, HolidayCalendar> calendars;
    private final DashboardAssembler assembler;
    private final Map<UUID, Stored> audit = new ConcurrentHashMap<>();
    private final List<Stored> order = new ArrayList<>();

    DevServer(Path repoRoot) throws IOException {
        this.staticRoot = repoRoot.resolve("src/main/resources/static").toAbsolutePath().normalize();
        HolidayCalendar nse = FileBackedCalendar.parse("NSE", Files.readAllLines(repoRoot.resolve("src/main/resources/calendars/NSE.txt")));
        this.calendars = id -> {
            if (id == null || "WEEKEND".equals(id)) return WeekendOnlyCalendar.INSTANCE;
            if ("NSE".equals(id)) return nse;
            throw new EngineException.InvalidTermsException("unknown calendar '" + id + "'");
        };
        this.assembler = new DashboardAssembler(calendars);
    }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        Path root = Path.of(args.length > 1 ? args[1] : ".");
        DevServer dev = new DevServer(root);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", dev::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("BONDQ dashboard dev server on http://127.0.0.1:" + port + "/ (engine " + EngineInfo.ENGINE_VERSION + ")");
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        try {
            if (path.equals("/actuator/health")) {
                json(ex, 200, Map.of("status", "UP"));
            } else if ((path.equals("/v1/dashboard/summary") || path.equals("/v1/dashboard/scenarios")) && method.equals("GET")) {
                String q = ex.getRequestURI().getQuery();
                LocalDate asOf = q != null && q.startsWith("asOf=") && q.length() > 5 ? LocalDate.parse(q.substring(5)) : LocalDate.now(ZoneId.of("Asia/Kolkata"));
                if (path.endsWith("/scenarios")) json(ex, 200, assembler.scenarios(asOf));
                else json(ex, 200, assembler.assemble(asOf, recent()));
            } else if (path.startsWith("/v1/") && method.equals("POST")) {
                post(ex, path);
            } else if (path.startsWith("/v1/") || path.startsWith("/actuator")) {
                problem(ex, ErrorCode.NOT_FOUND, 404, "no route " + method + " " + path);
            } else {
                staticFile(ex, path);
            }
        } catch (EngineException e) {
            problem(ex, e.code(), status(e.code()), e.getMessage());
        } catch (IllegalArgumentException | ClassCastException | NullPointerException | java.time.format.DateTimeParseException e) {
            problem(ex, ErrorCode.VALIDATION_FAILED, 400, "malformed request: " + e.getMessage());
        } catch (RuntimeException e) {
            problem(ex, ErrorCode.INVARIANT_VIOLATION, 500, "internal error: " + e);
        }
    }

    @SuppressWarnings("unchecked")
    private void post(HttpExchange ex, String path) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (path.startsWith("/v1/valuations/") && path.endsWith("/replay")) {
            UUID id = UUID.fromString(path.substring("/v1/valuations/".length(), path.length() - "/replay".length()));
            Stored s = audit.get(id);
            if (s == null) {
                problem(ex, ErrorCode.NOT_FOUND, 404, "valuation " + id + " not found");
                return;
            }
            String recomputed = hash(compute(s.kind(), s.input()));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("valuationId", id);
            r.put("match", recomputed.equals(s.outputHash()));
            r.put("storedOutputHash", s.outputHash());
            r.put("recomputedOutputHash", recomputed);
            json(ex, recomputed.equals(s.outputHash()) ? 200 : 409, r);
            return;
        }
        Map<String, Object> in = (Map<String, Object>) MiniJson.read(body.isBlank() ? "{}" : body);
        String kind = switch (path) {
            case "/v1/bonds/price" -> "PRICE";
            case "/v1/bonds/yield" -> "YIELD";
            case "/v1/bonds/risk" -> "RISK";
            case "/v1/bonds/cashflows" -> "CASHFLOWS";
            default -> null;
        };
        if (kind == null) {
            problem(ex, ErrorCode.NOT_FOUND, 404, "no route POST " + path);
            return;
        }
        List<Map<String, String>> violations = new ArrayList<>();
        if (in.get("terms") == null) violations.add(Map.of("field", "terms", "message", "must not be null"));
        if (!kind.equals("CASHFLOWS") && in.get("settlementDate") == null) violations.add(Map.of("field", "settlementDate", "message", "must not be null"));
        if ((kind.equals("PRICE") || kind.equals("RISK")) && in.get("yield") == null) violations.add(Map.of("field", "yield", "message", "must not be null"));
        if (kind.equals("YIELD") && (in.get("cleanPrice") == null) == (in.get("dirtyPrice") == null)) {
            violations.add(Map.of("field", "exactlyOnePrice", "message", "exactly one of cleanPrice or dirtyPrice is required"));
        }
        if (!violations.isEmpty()) {
            Map<String, Object> pd = problemBody(ErrorCode.VALIDATION_FAILED, 400, "request validation failed", path);
            pd.put("violations", violations);
            json(ex, 400, pd);
            return;
        }
        Map<String, Object> out = compute(kind, in);
        if (kind.equals("CASHFLOWS")) {
            json(ex, 200, out);
            return;
        }
        UUID id = UUID.randomUUID();
        Stored s = new Stored(id, kind, String.valueOf(((Map<String, Object>) in.get("terms")).getOrDefault("bondId", "")), Instant.now(), in, hash(out));
        audit.put(id, s);
        synchronized (order) {
            order.add(s);
        }
        Map<String, Object> withId = new LinkedHashMap<>();
        withId.put("valuationId", id);
        withId.putAll(out);
        json(ex, 200, withId);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> compute(String kind, Map<String, Object> in) {
        BondTerms t = terms((Map<String, Object>) in.get("terms"));
        Bond bond = Bond.of(t);
        List<CashFlow> flows = CashFlowGenerator.generate(bond, calendars.apply(t.calendar()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bondId", t.bondId());
        if (kind.equals("CASHFLOWS")) {
            List<Map<String, Object>> cf = new ArrayList<>();
            for (CashFlow c : flows) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("accrualStart", c.accrualStart());
                m.put("accrualEnd", c.accrualEnd());
                m.put("paymentDate", c.paymentDate());
                m.put("amount", round(c.amount(), NumericPolicy.PRICE_SCALE));
                m.put("type", c.type());
                m.put("isStub", c.stub());
                cf.add(m);
            }
            out.put("count", cf.size());
            out.put("cashFlows", cf);
            return out;
        }
        LocalDate settle = LocalDate.parse((String) in.get("settlementDate"));
        Compounding comp = in.get("compounding") == null ? Compounding.PERIODIC : Compounding.valueOf((String) in.get("compounding"));
        PricingContext ctx = PricingContext.build(t, flows, settle);
        switch (kind) {
            case "PRICE" -> {
                double y = ((Number) in.get("yield")).doubleValue();
                PriceResult p = PriceFromYield.price(ctx, y, comp, null);
                out.put("dirtyPrice", p.dirty());
                out.put("cleanPrice", p.clean());
                out.put("accruedInterest", p.accrued());
                out.put("yield", round(y, NumericPolicy.YIELD_SCALE));
            }
            case "YIELD" -> {
                boolean clean = in.get("cleanPrice") != null;
                BigDecimal px = new BigDecimal(((Number) in.get(clean ? "cleanPrice" : "dirtyPrice")).toString());
                YieldSolver.YieldResult r = YieldSolver.solve(ctx, px, clean ? YieldSolver.PriceType.CLEAN : YieldSolver.PriceType.DIRTY, comp, null);
                out.put("yield", round(r.yield(), NumericPolicy.YIELD_SCALE));
                out.put("iterations", r.iterations());
                out.put("targetDirtyPrice", round(r.targetDirty(), NumericPolicy.PRICE_SCALE));
            }
            case "RISK" -> {
                double y = ((Number) in.get("yield")).doubleValue();
                BigDecimal notional = in.get("notional") == null ? t.faceValue() : new BigDecimal(in.get("notional").toString());
                RiskBundle rb = RiskCalculator.compute(ctx, y, comp, notional, null);
                int s = NumericPolicy.RISK_SCALE;
                out.put("yield", round(y, NumericPolicy.YIELD_SCALE));
                out.put("dirtyPrice", round(rb.dirtyPrice(), NumericPolicy.PRICE_SCALE));
                out.put("macaulayDuration", round(rb.macaulayDuration(), s));
                out.put("modifiedDuration", round(rb.modifiedDuration(), s));
                out.put("convexity", round(rb.convexity(), s));
                out.put("dv01", round(rb.dv01(), s));
                out.put("dv01Notional", round(rb.dv01Notional(), s));
                out.put("dv01FiniteDifference", round(rb.dv01FiniteDifference(), s));
                out.put("yieldElasticityOfPrice", round(rb.yieldElasticityOfPrice(), NumericPolicy.ELASTICITY_SCALE));
                List<Map<String, Object>> shocks = new ArrayList<>();
                for (ShockScenario sc : rb.shockTable().scenarios()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("shockBp", sc.shockBp());
                    m.put("fullRepricePrice", round(sc.fullPrice(), s));
                    m.put("durationConvexityEstimate", round(sc.estimatedPrice(), s));
                    m.put("error", round(sc.error(), s));
                    shocks.add(m);
                }
                out.put("shockTable", shocks);
            }
            default -> throw new IllegalArgumentException("unknown kind " + kind);
        }
        out.put("compounding", comp);
        out.put("engineVersion", EngineInfo.ENGINE_VERSION);
        return out;
    }

    private static BondTerms terms(Map<String, Object> m) {
        if (m == null) throw new IllegalArgumentException("terms missing");
        return new BondTerms((String) m.get("bondId"), m.get("type") == null ? null : BondType.valueOf((String) m.get("type")),
                m.get("faceValue") == null ? null : new BigDecimal(m.get("faceValue").toString()), num(m, "couponRate"),
                (int) num(m, "frequency"), date(m, "issueDate"), date(m, "maturityDate"),
                m.get("dayCount") == null ? null : DayCountConvention.valueOf((String) m.get("dayCount")),
                m.get("businessDayConvention") == null ? null : BusinessDayConvention.valueOf((String) m.get("businessDayConvention")),
                (String) m.get("calendar"), Boolean.TRUE.equals(m.get("eomRule")), Boolean.TRUE.equals(m.get("adjustAccrual")),
                date(m, "firstCouponDate"), date(m, "lastRegularDate"), (int) num(m, "exCouponDays"), num(m, "floatingSpread"),
                m.get("lastResetRate") == null ? null : num(m, "lastResetRate"));
    }

    private static double num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? 0.0 : ((Number) v).doubleValue();
    }

    private static LocalDate date(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null || v.toString().isEmpty() ? null : LocalDate.parse(v.toString());
    }

    private List<RecentValuation> recent() {
        List<RecentValuation> out = new ArrayList<>();
        synchronized (order) {
            for (int i = order.size() - 1; i >= 0 && out.size() < 8; i--) {
                Stored s = order.get(i);
                out.add(new RecentValuation(s.id(), s.kind(), s.bondId(), s.at(), s.outputHash()));
            }
        }
        return out;
    }

    private static String hash(Map<String, Object> out) {
        return EngineInfo.sha256Hex(MiniJson.write(out));
    }

    private static int status(ErrorCode c) {
        return switch (c) {
            case STALE_SNAPSHOT, REPLAY_MISMATCH -> 409;
            case BATCH_TOO_LARGE -> 413;
            case VALIDATION_FAILED -> 400;
            case NOT_FOUND -> 404;
            case TIMEOUT -> 504;
            case INVARIANT_VIOLATION -> 500;
            default -> 422;
        };
    }

    private static Map<String, Object> problemBody(ErrorCode code, int status, String detail, String instance) {
        Map<String, Object> pd = new LinkedHashMap<>();
        pd.put("type", "https://yubiquant.dev/errors/" + code.name().toLowerCase().replace('_', '-'));
        pd.put("title", code.name());
        pd.put("status", status);
        pd.put("detail", detail);
        pd.put("instance", instance);
        pd.put("code", code.name());
        return pd;
    }

    private static void problem(HttpExchange ex, ErrorCode code, int status, String detail) throws IOException {
        json(ex, status, problemBody(code, status, detail, ex.getRequestURI().getPath()), "application/problem+json");
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        json(ex, status, body, "application/json");
    }

    private static void json(HttpExchange ex, int status, Object body, String type) throws IOException {
        send(ex, status, type, MiniJson.write(body).getBytes(StandardCharsets.UTF_8));
    }

    private void staticFile(HttpExchange ex, String path) throws IOException {
        String rel = path.equals("/") ? "index.html" : path.substring(1);
        Path f = staticRoot.resolve(rel).normalize();
        if (!f.startsWith(staticRoot) || !Files.isRegularFile(f)) {
            send(ex, 404, "text/plain", ("not found: " + path + (path.contains("swagger") ? " (Swagger UI is served by Spring Boot: make serve)" : ""))
                    .getBytes(StandardCharsets.UTF_8));
            return;
        }
        String n = f.getFileName().toString();
        String type = n.endsWith(".html") ? "text/html; charset=utf-8" : n.endsWith(".css") ? "text/css" : n.endsWith(".js") ? "text/javascript" : "application/octet-stream";
        send(ex, 200, type, Files.readAllBytes(f));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] bytes) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
