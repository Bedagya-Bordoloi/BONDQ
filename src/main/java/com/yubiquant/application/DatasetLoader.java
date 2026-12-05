package com.yubiquant.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.validation.ValuationCase;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reads the committed datasets (datasets/*.json, *.csv). */
@Component
public class DatasetLoader {
    private final Canonicaliser canon;

    public DatasetLoader(Canonicaliser canon) {
        this.canon = canon;
    }

    public List<ValuationCase> cases(Path file) {
        try {
            return canon.mapper().readValue(file.toFile(), new TypeReference<List<ValuationCase>>() {});
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    public List<CurveUploadRequest> curves(Path file) {
        try {
            return canon.mapper().readValue(file.toFile(), new TypeReference<List<CurveUploadRequest>>() {});
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    public List<DemandRow> orderBook(Path csv) {
        try {
            List<DemandRow> rows = new ArrayList<>();
            for (String line : Files.readAllLines(csv)) {
                if (line.isBlank() || line.startsWith("price")) continue;
                String[] f = line.split(",");
                rows.add(new DemandRow(Double.parseDouble(f[0]), Double.parseDouble(f[1])));
            }
            return rows;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + csv, e);
        }
    }

    public static List<PriceRequest> toPriceRequests(List<ValuationCase> cases) {
        return cases.stream().map(c -> new PriceRequest(c.terms(), c.settlement(), c.yield(), Compounding.PERIODIC)).toList();
    }
}
