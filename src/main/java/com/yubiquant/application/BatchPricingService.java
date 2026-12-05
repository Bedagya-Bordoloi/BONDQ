package com.yubiquant.application;

import com.yubiquant.application.model.Requests.BatchPriceRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Responses.BatchItemResult;
import com.yubiquant.application.model.Responses.BatchResponse;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.trace.CalculationTrace;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Synchronous batch pricing. Fixed pool (core = max = cores), bounded ArrayBlockingQueue(2 x cap),
 * CallerRunsPolicy for back-pressure, named daemon threads. Each task is pure and writes nothing shared;
 * its result is placed at its input index (never in completion order), so output order and the output hash
 * are independent of thread count and scheduling (invariants I14, I20). A per-batch deadline turns unfinished
 * items into TIMEOUT results instead of failing the batch.
 */
@Service
public class BatchPricingService implements DisposableBean {
    private final ValuationService valuations;
    private final Canonicaliser canon;
    private final int cap;
    private final long timeoutSeconds;
    private final int threads;
    private final ThreadPoolExecutor executor;

    public BatchPricingService(ValuationService valuations, Canonicaliser canon, BondqProperties props) {
        this.valuations = valuations;
        this.canon = canon;
        this.cap = props.batch().cap();
        this.timeoutSeconds = props.batch().timeoutSeconds();
        this.threads = Runtime.getRuntime().availableProcessors();
        this.executor = newExecutor(threads, 2 * cap, "yq-batch-");
    }

    public static ThreadPoolExecutor newExecutor(int threads, int queueCapacity, String prefix) {
        AtomicInteger n = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity),
                r -> {
                    Thread t = new Thread(r, prefix + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                }, new ThreadPoolExecutor.CallerRunsPolicy());
    }

    public BatchResponse price(BatchPriceRequest request) {
        if (request.items().size() > cap) {
            throw new EngineException(ErrorCode.BATCH_TOO_LARGE, "batch of " + request.items().size() + " exceeds cap " + cap);
        }
        return run(request.items(), executor, threads, true, timeoutSeconds);
    }

    /** Determinism harness: threads == 0 means sequential in the caller thread. Never audited. */
    public BatchResponse priceWithThreads(List<PriceRequest> items, int threadCount) {
        if (threadCount == 0) {
            return run(items, null, 0, false, timeoutSeconds);
        }
        ThreadPoolExecutor pool = newExecutor(threadCount, Math.max(16, 2 * items.size()), "yq-det-" + threadCount + "-");
        try {
            return run(items, pool, threadCount, false, timeoutSeconds);
        } finally {
            pool.shutdownNow();
        }
    }

    BatchResponse run(List<PriceRequest> items, ExecutorService exec, int threadCount, boolean audit, long timeoutSec) {
        long start = System.nanoTime();
        int n = items.size();
        BatchItemResult[] results = new BatchItemResult[n];
        if (exec == null) {
            for (int i = 0; i < n; i++) {
                results[i] = priceOne(i, items.get(i), audit);
            }
        } else {
            List<Future<BatchItemResult>> futures = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                final int idx = i;
                futures.add(exec.submit(() -> priceOne(idx, items.get(idx), audit)));
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSec);
            for (int i = 0; i < n; i++) {
                Future<BatchItemResult> f = futures.get(i);
                try {
                    results[i] = f.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (TimeoutException e) {
                    f.cancel(true);
                    results[i] = failure(i, items.get(i), ErrorCode.TIMEOUT, "batch deadline of " + timeoutSec + "s exceeded");
                } catch (ExecutionException e) {
                    results[i] = failure(i, items.get(i), ErrorCode.INVARIANT_VIOLATION, String.valueOf(e.getCause()));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    results[i] = failure(i, items.get(i), ErrorCode.TIMEOUT, "interrupted");
                }
            }
        }
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        List<BatchItemResult> list = Arrays.asList(results);
        int ok = (int) list.stream().filter(r -> "OK".equals(r.status())).count();
        return new BatchResponse(n, ok, n - ok, elapsedMs, threadCount, outputHash(list), List.copyOf(list));
    }

    /** Hash over results in input order, without valuation ids or timings (which legitimately differ per run). */
    public String outputHash(List<BatchItemResult> results) {
        List<BatchItemResult> stripped = results.stream()
                .map(r -> new BatchItemResult(r.index(), r.bondId(), r.status(),
                        r.result() == null ? null : r.result().withValuationId(null), r.errorCode(), r.message()))
                .toList();
        return canon.hash(canon.canonical(stripped));
    }

    private BatchItemResult priceOne(int i, PriceRequest req, boolean audit) {
        try {
            PriceResponse p = audit ? valuations.price(req) : valuations.computePrice(req, new CalculationTrace());
            return new BatchItemResult(i, req.terms().bondId(), "OK", p, null, null);
        } catch (EngineException e) {
            return failure(i, req, e.code(), e.getMessage());
        }
    }

    private static BatchItemResult failure(int i, PriceRequest req, ErrorCode code, String message) {
        String id = req == null || req.terms() == null ? null : req.terms().bondId();
        return new BatchItemResult(i, id, "ERROR", null, code.name(), message);
    }

    public int threads() {
        return threads;
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
