package com.yubiquant.engine.trace;

import java.util.ArrayList;
import java.util.List;

/**
 * Append-only record of the steps of one calculation. Single-threaded by construction: one trace per
 * request, never shared. {@link #steps()} returns an immutable snapshot.
 */
public final class CalculationTrace {
    private final List<TraceStep> steps = new ArrayList<>();

    public CalculationTrace add(String step, String detail) {
        steps.add(new TraceStep(steps.size() + 1, step, detail));
        return this;
    }

    public List<TraceStep> steps() {
        return List.copyOf(steps);
    }

    public List<TraceStep> getSteps() {
        return steps();
    }

    public void setSteps(List<TraceStep> incoming) {
        if (incoming != null) {
            steps.clear();
            steps.addAll(incoming);
        }
    }

    /** Null-safe append used by engine code that accepts an optional trace. */
    public static void add(CalculationTrace trace, String step, String detail) {
        if (trace != null) {
            trace.add(step, detail);
        }
    }
}
