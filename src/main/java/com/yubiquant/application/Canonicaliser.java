package com.yubiquant.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamWriteFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.yubiquant.engine.EngineInfo;
import org.springframework.stereotype.Component;

/**
 * Canonical JSON: keys sorted, nulls omitted, BigDecimal as plain strings with their fixed (policy) scale,
 * dates ISO-8601, Instants UTC, no whitespace, no locale. Built independently of Spring's ObjectMapper so a
 * configuration change in the web layer can never alter a hash.
 */
@Component
public class Canonicaliser {
    private final ObjectMapper mapper = build();

    private static ObjectMapper build() {
        ObjectMapper m = JsonMapper.builder()
            .findAndAddModules()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(SerializationFeature.INDENT_OUTPUT)
            .enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
        m.setSerializationInclusion(JsonInclude.Include.NON_NULL);
        return m;
    }

    public String canonical(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot canonicalise " + value.getClass().getSimpleName(), e);
        }
    }

    public <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored canonical JSON is unreadable as " + type.getSimpleName(), e);
        }
    }

    public JsonNode tree(String json) {
        try {
            return mapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("invalid stored JSON", e);
        }
    }

    public String hash(String canonicalJson) {
        return EngineInfo.sha256Hex(canonicalJson);
    }

    public ObjectMapper mapper() {
        return mapper;
    }
}
