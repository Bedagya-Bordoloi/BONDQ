package com.yubiquant.application;

import com.yubiquant.TestSupport;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Responses.BatchResponse;
import com.yubiquant.engine.validation.ValuationCase;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * I14 + I20: N generated bonds priced sequentially and with 1, 4, 16, 64 threads give identical output hashes and
 * input-ordered results. N = 2,000 by default, 10,000 under `make test-full` (yubiquant.determinism.bonds).
 */
class DeterminismTest {
    @Test
    void identicalHashesAndOrderAcrossThreadCounts() {
        int n = Integer.getInteger("yubiquant.determinism.bonds", 2000);
        List<ValuationCase> cases = TestSupport.cases(TestSupport.SEED + 1, n);
        List<PriceRequest> items = DatasetLoader.toPriceRequests(cases);
        BatchPricingService batch = TestSupport.services().batch();
        BatchResponse seq = batch.priceWithThreads(items, 0);
        assertThat(seq.succeeded()).isGreaterThan(n * 9 / 10);
        for (int threads : new int[]{1, 4, 16, 64}) {
            BatchResponse r = batch.priceWithThreads(items, threads);
            assertThat(r.outputHash()).as(threads + " threads").isEqualTo(seq.outputHash());
            for (int i = 0; i < n; i++) {
                assertThat(r.results().get(i).index()).isEqualTo(i);
                assertThat(r.results().get(i).bondId()).isEqualTo(items.get(i).terms().bondId());
            }
        }
    }

    @Test
    void timeoutBecomesPerItemErrorNotBatchFailure() {
        TestSupport.Services s = TestSupport.services();
        List<PriceRequest> items = DatasetLoader.toPriceRequests(TestSupport.cases(3, 50));
        BatchResponse r = s.batch().run(items, BatchPricingService.newExecutor(1, 100, "t-"), 1, false, 0);
        assertThat(r.count()).isEqualTo(50);
        assertThat(r.results()).allSatisfy(item -> assertThat(item.status()).isIn("OK", "ERROR"));
        assertThat(r.results().stream().filter(item -> "TIMEOUT".equals(item.errorCode())).count() + r.succeeded())
                .isGreaterThanOrEqualTo(1);
    }
}
