package com.nexus.scm.core;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

public final class JsonUtils {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonUtils() {}

    public static ObjectMapper mapper() {
        return MAPPER;
    }

    public static String toJson(Object value) {
        if (value == null) return "null";
        if (value instanceof String s) {
            try {
                MAPPER.readTree(s);
                return s;
            } catch (Exception ignored) {
                // fall through and quote as JSON string
            }
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize JSON", e);
        }
    }

    public static List<String> readStringList(Object raw) {
        if (raw == null) return List.of();
        if (raw instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        String text = String.valueOf(raw);
        if (text.isBlank()) return List.of();
        try {
            return MAPPER.readValue(text, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> readMapList(Object raw) {
        if (raw == null) return List.of();
        if (raw instanceof List<?> list) {
            return list.stream()
                    .filter(Map.class::isInstance)
                    .map(m -> (Map<String, Object>) m)
                    .toList();
        }
        String text = String.valueOf(raw);
        if (text.isBlank()) return List.of();
        try {
            return MAPPER.readValue(text, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> readMap(Object raw) {
        if (raw == null) return Map.of();
        if (raw instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        String text = String.valueOf(raw);
        if (text.isBlank()) return Map.of();
        try {
            return MAPPER.readValue(text, new TypeReference<>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    public static String readPgJsonString(Object raw) {
        if (raw == null) return null;
        return String.valueOf(raw);
    }

    public static String str(Map<String, Object> map, String key, String fallback) {
        Object val = map.get(key);
        if (val == null) return fallback;
        String s = String.valueOf(val).trim();
        return s.isEmpty() ? fallback : s;
    }

    public static int intVal(Map<String, Object> map, String key, int fallback) {
        Object val = map.get(key);
        if (val == null) return fallback;
        if (val instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static double doubleVal(Map<String, Object> map, String key, double fallback) {
        Object val = map.get(key);
        if (val == null) return fallback;
        if (val instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean boolVal(Map<String, Object> map, String key, boolean fallback) {
        Object val = map.get(key);
        if (val == null) return fallback;
        if (val instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(val));
    }
}
