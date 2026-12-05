package com.yubiquant.engine.demand;

/** One order-book observation: quantity demanded at a price (per 100 face). */
public record DemandRow(double price, double quantity) {
}
