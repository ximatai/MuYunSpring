package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.spring.web.WebQueryRequest;

import java.util.function.Supplier;

/**
 * Server-only restriction for a single invocation of the published list pipeline. Never
 * expose permission predicates as client filters or apply them to unrelated nested queries.
 */
public final class ListQueryRestriction {
    private record Filter(WebQueryRequest request, Criteria criteria) {}
    private static final ThreadLocal<Filter> CURRENT = new ThreadLocal<>();

    private ListQueryRestriction() {}

    static <T> T within(WebQueryRequest request, Criteria criteria, Supplier<T> read) {
        if (criteria == null || criteria.isEmpty()) return read.get();
        Filter previous = CURRENT.get();
        CURRENT.set(new Filter(request, criteria));
        try {
            return read.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public static Criteria apply(WebQueryRequest request, Criteria base) {
        Filter filter = CURRENT.get();
        if (filter == null || filter.request() != request) return base;
        Criteria restricted = Criteria.copyOf(filter.criteria());
        if (base == null || base.isEmpty()) return restricted;
        return Criteria.of().andGroup(base.getRoot()).andGroup(restricted.getRoot());
    }
}
