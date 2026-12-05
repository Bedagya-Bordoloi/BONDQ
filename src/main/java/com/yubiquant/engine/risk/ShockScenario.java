package com.yubiquant.engine.risk;

/** One parallel yield shock: full reprice vs. duration-convexity estimate and their difference. */
public record ShockScenario(int shockBp, double fullPrice, double estimatedPrice, double error) {
}
