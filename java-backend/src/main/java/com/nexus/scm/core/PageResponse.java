package com.nexus.scm.core;

import java.util.List;

public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean last
) {
    public static <T> PageResponse<T> of(List<T> items, int pageParam, int sizeParam) {
        int page = Math.max(0, pageParam);
        int size = Math.min(Math.max(1, sizeParam), 200);
        long total = items.size();
        int totalPages = Math.max(1, (int) Math.ceil((double) total / size));
        int from = Math.min(page * size, items.size());
        int to = Math.min(from + size, items.size());
        return new PageResponse<>(items.subList(from, to), page, size, total, totalPages, page >= totalPages - 1);
    }
}
