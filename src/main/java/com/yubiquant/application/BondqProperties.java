package com.yubiquant.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Externalised configuration (application.yml, prefix "yubiquant"). */
@ConfigurationProperties(prefix = "yubiquant")
public record BondqProperties(boolean evaluation, long seed, String datasetsDir, String repoRoot, Batch batch,
                                  ScheduleCache scheduleCache, Demand demand) {

    public BondqProperties {
        seed = seed == 0 ? 20261206L : seed;
        datasetsDir = datasetsDir == null ? "datasets" : datasetsDir;
        repoRoot = repoRoot == null ? "." : repoRoot;
        batch = batch == null ? new Batch(10_000, 60) : batch;
        scheduleCache = scheduleCache == null ? new ScheduleCache(10_000) : scheduleCache;
        demand = demand == null ? new Demand(0.6) : demand;
    }

    public record Batch(int cap, long timeoutSeconds) {}

    public record ScheduleCache(int maxEntries) {}

    public record Demand(double minRSquared) {}
}
