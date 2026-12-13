package com.carepath.service;

import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * Caps un-paged lists (STF-R25). Queries fetch {@link #MAX} + 1 rows so an
 * overflow is visible, and {@link #enforce} fails loudly rather than silently
 * truncating: a list that outgrows the cap needs paging, not a quietly
 * incomplete answer.
 */
public final class ListCap {

    public static final int MAX = 500;

    private ListCap() {
    }

    /** The first page, one row larger than the cap. */
    public static Pageable limit() {
        return PageRequest.of(0, MAX + 1);
    }

    /** Returns {@code rows} unchanged, or throws if they exceed the cap. */
    public static <T> List<T> enforce(String listName, List<T> rows) {
        if (rows.size() > MAX) {
            throw new ListCapExceededException(listName, MAX);
        }
        return rows;
    }
}
