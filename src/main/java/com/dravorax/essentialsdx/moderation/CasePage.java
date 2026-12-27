package com.dravorax.essentialsdx.moderation;

import java.util.List;

/** One bounded SQL page; totals never require loading every case/evidence payload. */
public record CasePage<T>(List<T> entries, long total, int page, int pageSize) {
    public CasePage {
        if (total < 0 || page < 0 || pageSize < 1 || pageSize > 20 || entries.size() > pageSize)
            throw new IllegalArgumentException("Invalid case page");
        entries = List.copyOf(entries);
    }
    public long pages() { return total == 0 ? 1 : (total - 1) / pageSize + 1; }
    public boolean hasNext() { return (long) page + 1 < pages() && page < Integer.MAX_VALUE - 1; }
}
