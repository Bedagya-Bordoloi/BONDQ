package com.yubiquant.application.marketdata;

import com.sun.net.httpserver.HttpServer;
import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class AutomatedIngestionTest {

    @TempDir
    Path tempDir;

    @Test
    void holidayCalendarAndBackfillAndMonitoringWork() {
        var canonical = new CanonicalMarketDataService(
                new NseMarketDataProvider("datasets/nse", true),
                null, null);
        var orch = new AutomatedIngestionOrchestrator(canonical, "datasets/nse");

        assertThat(orch.isIndianTradingDay(LocalDate.of(2026, 12, 4))).isTrue();
        assertThat(orch.isIndianTradingDay(LocalDate.of(2026, 12, 5))).isFalse(); // Saturday
        assertThat(orch.isIndianTradingDay(LocalDate.of(2026, 12, 25))).isFalse(); // Christmas holiday

        var backfill = orch.backfillDateRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 6), false);
        assertThat(backfill.tradingDaysChecked()).isEqualTo(2);
        assertThat(backfill.holidaysSkipped()).isEqualTo(2);
        assertThat(backfill.ingestionRun().status()).isEqualTo("SUCCESS");

        var status = orch.ingestionStatusSummary();
        assertThat(status.get("parserVersion")).isEqualTo(AutomatedIngestionOrchestrator.PARSER_VERSION);
        assertThat(status.get("latestMarketDate")).isEqualTo("2026-12-04");
        assertThat((Integer) status.get("stagedFilesCount")).isGreaterThanOrEqualTo(7);
    }

    @Test
    void downloadValidationRejectsHtmlCorruptZipAndRetriesTransient503() throws Exception {
        var canonical = new CanonicalMarketDataService(
                new NseMarketDataProvider(tempDir.toString(), false),
                null, null);
        var orch = new AutomatedIngestionOrchestrator(canonical, tempDir.toString());

        ByteArrayOutputStream zipBuf = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(zipBuf)) {
            zos.putNextEntry(new ZipEntry("trd0412_sett.csv"));
            zos.write("Trade date,Sectype,Security\n04-Dec-2026,GS,CG2036\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        byte[] validZip = zipBuf.toByteArray();

        AtomicInteger calls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/html-block", ex -> {
            byte[] b = "<html><body>Access Denied</body></html>".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.createContext("/corrupt-zip", ex -> {
            byte[] b = "NOT_A_ZIP_ARCHIVE_DATA_12345".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/zip");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.createContext("/flaky-zip", ex -> {
            int c = calls.incrementAndGet();
            if (c == 1) {
                ex.sendResponseHeaders(503, -1);
                ex.close();
                return;
            }
            ex.getResponseHeaders().add("Content-Type", "application/zip");
            ex.sendResponseHeaders(200, validZip.length);
            ex.getResponseBody().write(validZip);
            ex.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            var htmlRes = orch.downloadAndValidate(URI.create("http://127.0.0.1:" + port + "/html-block"), "a.zip", true, 10, 0);
            assertThat(htmlRes.success()).isFalse();
            assertThat(htmlRes.error()).contains("HTML");

            var corruptRes = orch.downloadAndValidate(URI.create("http://127.0.0.1:" + port + "/corrupt-zip"), "b.zip", true, 10, 0);
            assertThat(corruptRes.success()).isFalse();
            assertThat(corruptRes.error()).contains("Integrity");

            var okRes = orch.downloadAndValidate(URI.create("http://127.0.0.1:" + port + "/flaky-zip"), "dly04122026.zip", true, 10, 2);
            assertThat(okRes.success()).isTrue();
            assertThat(okRes.attempts()).isEqualTo(2);
            assertThat(okRes.sha256()).hasSize(64);
        } finally {
            server.stop(0);
        }
    }
}
