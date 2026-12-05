package com.yubiquant.parity;

import com.yubiquant.TestSupport;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * QuantLib parity over the 500 committed reference rows. Fails loudly when the CSV is missing (never passes
 * vacuously). Rows listed in tests/parity/known_differences.md are reported, not silently skipped.
 */
class ParityTest {
    @Test
    void engineMatchesQuantLibWithinTolerance() throws Exception {
        Path csv = TestSupport.repoRoot().resolve("tests/parity/quantlib_reference.csv");
        assertThat(Files.exists(csv)).as("reference CSV missing: run `python reference/quantlib_reference.py`").isTrue();
        ParityRunner.Result r = ParityRunner.run(csv, csv.resolveSibling("parity_bonds.json"), TestSupport.checks());
        System.out.println(r.summary());
        assertThat(r.total()).isEqualTo(500);
        assertThat(r.unexpected()).as(r.summary()).isZero();
        assertThat(r.passed() + r.knownDifferences()).isEqualTo(r.total());
    }
}
