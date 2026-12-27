package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.database.core.orm.CompiledCriteria;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.AggregateQuery;
import net.ximatai.muyun.database.core.orm.AggregateSelection;
import net.ximatai.muyun.database.core.orm.AggregateOperation;
import net.ximatai.muyun.database.core.orm.CriteriaSqlCompiler;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.database.core.orm.SortDirection;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class RelationProjectionQueryExecutor {
    private final NamedParameterJdbcOperations jdbcOperations;
    private final CriteriaSqlCompiler criteriaSqlCompiler = new CriteriaSqlCompiler();

    public RelationProjectionQueryExecutor(NamedParameterJdbcOperations jdbcOperations) {
        this.jdbcOperations = jdbcOperations;
    }

    public PageResult<Map<String, Object>> page(RelationProjectionSqlPlan plan,
                                                Criteria criteria,
                                                PageRequest pageRequest,
                                                Sort... sorts) {
        return page(plan, criteria, pageRequest, java.util.Set.of(), sorts);
    }

    public PageResult<Map<String, Object>> page(RelationProjectionSqlPlan plan,
                                                Criteria criteria,
                                                PageRequest pageRequest,
                                                java.util.Set<String> additionalResponseFields,
                                                Sort... sorts) {
        if (plan == null || !plan.hasRelationProjection()) {
            throw new IllegalArgumentException("projection SQL plan must contain relation projections");
        }
        return preparedPage(plan, criteria, pageRequest, additionalResponseFields, sorts);
    }

    /** A single record needs no page count. An ambiguous join must not select an arbitrary identity. */
    List<Map<String, Object>> detail(RelationProjectionSqlPlan plan, Criteria criteria) {
        if (plan.responseFields().isEmpty() || !plan.hasRelationProjection()) return List.of();
        CompiledCriteria compiled = compileCriteria(plan, criteria);
        LinkedHashMap<String, Object> params = jdbcParameters(plan.baseParams());
        params.putAll(jdbcParameters(compiled.getParams()));
        String sql = "select " + responseSelect(plan, java.util.Set.of()) + " from (" + plan.baseSql() + ") q"
                + where(compiled) + " limit 2";
        var rows = jdbcOperations.queryForList(sql, params);
        return rows.size() == 1 ? rows : List.of();
    }

    /** Executes a bounded identity page without exposing internal query or sort columns. */
    public PageResult<String> pageIdentities(RelationProjectionSqlPlan plan, Criteria criteria,
                                              PageRequest pageRequest, Sort... sorts) {
        if (plan == null || !plan.queryableFields().contains("id"))
            throw new IllegalArgumentException("identity query requires a projected id");
        var identityPlan = new RelationProjectionSqlPlan(plan.baseSql(), plan.baseParams(), plan.queryableFields(),
                plan.sortableFields(), java.util.Set.of("id"), plan.relationOutputFields(), plan.databaseType(),
                plan.projectionGraph(), plan.scopePredicateFields());
        var result = preparedPage(identityPlan, criteria, pageRequest, java.util.Set.of(), sorts);
        return PageResult.of(result.getRecords().stream().map(row -> String.valueOf(value(row, "id"))).toList(),
                result.getTotal(), PageRequest.of(result.getPageNum(), result.getPageSize()));
    }

    private PageResult<Map<String, Object>> preparedPage(RelationProjectionSqlPlan plan, Criteria criteria,
            PageRequest pageRequest, java.util.Set<String> additionalResponseFields, Sort... sorts) {
        PageRequest page = pageRequest == null ? PageRequest.of(1, 20) : pageRequest;
        CompiledCriteria compiled = compileCriteria(plan, criteria);
        LinkedHashMap<String, Object> params = jdbcParameters(plan.baseParams());
        params.putAll(jdbcParameters(compiled.getParams()));
        String where = where(compiled);
        String orderBy = orderBy(plan, sorts);
        String dataSql = "select " + responseSelect(plan, additionalResponseFields) + " from (" + plan.baseSql() + ") q"
                + where
                + orderBy
                + " limit :__limit offset :__offset";
        params.put("__limit", page.getLimit());
        params.put("__offset", page.getOffset());
        List<Map<String, Object>> records = jdbcOperations.queryForList(dataSql, params);

        LinkedHashMap<String, Object> countParams = jdbcParameters(plan.baseParams());
        countParams.putAll(jdbcParameters(compiled.getParams()));
        Long total = jdbcOperations.queryForObject(
                "select count(*) from (" + plan.baseSql() + ") q" + where,
                countParams,
                Long.class
        );
        return PageResult.of(records, total == null ? 0 : total, page);
    }

    /** Aggregates a prepared static list source after its effective list scope has been applied. */
    public List<Map<String, Object>> aggregate(RelationProjectionSqlPlan plan, Criteria criteria,
                                               AggregateQuery aggregateQuery) {
        if (plan == null) throw new IllegalArgumentException("projection SQL plan must not be null");
        if (aggregateQuery == null) throw new IllegalArgumentException("aggregate query must not be null");
        CompiledCriteria compiled = compileCriteria(plan, criteria);
        LinkedHashMap<String, Object> params = jdbcParameters(plan.baseParams());
        params.putAll(jdbcParameters(compiled.getParams()));
        List<String> groups = aggregateQuery.groupByFields();
        List<String> select = new java.util.ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            select.add(aggregateField(plan, groups.get(i)) + " AS g" + i);
        }
        for (int i = 0; i < aggregateQuery.selections().size(); i++) {
            AggregateSelection item = aggregateQuery.selections().get(i);
            String expression = item.operation() == AggregateOperation.COUNT ? "COUNT(*)"
                    : item.operation().name() + "(" + aggregateField(plan, item.field()) + ")";
            select.add(expression + " AS a" + i);
        }
        StringBuilder sql = new StringBuilder("select ").append(String.join(", ", select))
                .append(" from (").append(plan.baseSql()).append(") q").append(where(compiled));
        if (!groups.isEmpty()) sql.append(" group by ").append(groups.stream()
                .map(field -> aggregateField(plan, field)).collect(java.util.stream.Collectors.joining(", ")));
        return jdbcOperations.queryForList(sql.toString(), params).stream()
                .map(row -> aggregateRow(row, aggregateQuery)).toList();
    }

    private String aggregateField(RelationProjectionSqlPlan plan, String field) {
        if (field == null || !plan.queryableFields().contains(field)) {
            throw new IllegalArgumentException("projection aggregate field is not projected: " + field);
        }
        return RelationProjectionQueryPlanner.quote(field, plan.databaseType());
    }

    private static Map<String, Object> aggregateRow(Map<String, Object> row, AggregateQuery query) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < query.groupByFields().size(); i++) result.put(query.groupByFields().get(i), value(row, "g" + i));
        for (int i = 0; i < query.selections().size(); i++) result.put(query.selections().get(i).key(), value(row, "a" + i));
        return result;
    }

    private static Object value(Map<String, Object> row, String alias) {
        if (row.containsKey(alias)) return row.get(alias);
        return row.entrySet().stream().filter(entry -> alias.equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    private CompiledCriteria compileCriteria(RelationProjectionSqlPlan plan, Criteria criteria) {
        Criteria actual = criteria == null ? Criteria.of() : criteria;
        return criteriaSqlCompiler.compile(actual, fieldName -> {
            if (!plan.queryableFields().contains(fieldName) && !plan.scopePredicateFields().contains(fieldName)) {
                throw new IllegalArgumentException("projection query field is not projected: " + fieldName);
            }
            return fieldName;
        }, plan.databaseType());
    }

    private String where(CompiledCriteria criteria) {
        if (criteria == null || criteria.getSql() == null || criteria.getSql().isBlank()) {
            return "";
        }
        return " where " + criteria.getSql();
    }

    private String orderBy(RelationProjectionSqlPlan plan, Sort... sorts) {
        if (sorts == null || sorts.length == 0) {
            return "";
        }
        return " order by " + java.util.Arrays.stream(sorts)
                .map(sort -> {
                    if (!plan.sortableFields().contains(sort.getField())) {
                        throw new IllegalArgumentException("projection sort field is not projected: " + sort.getField());
                    }
                    return RelationProjectionQueryPlanner.quote(sort.getField(), plan.databaseType())
                            + " " + (sort.getDirection() == SortDirection.DESC ? "desc" : "asc");
                })
                .collect(java.util.stream.Collectors.joining(", "));
    }

    private String responseSelect(RelationProjectionSqlPlan plan, java.util.Set<String> additionalResponseFields) {
        java.util.LinkedHashSet<String> fields = new java.util.LinkedHashSet<>(plan.responseFields());
        if (additionalResponseFields != null) {
            additionalResponseFields.stream()
                    .filter(plan.queryableFields()::contains)
                    .forEach(fields::add);
        }
        if (fields.isEmpty()) {
            return "*";
        }
        return fields.stream()
                .map(field -> RelationProjectionQueryPlanner.quote(field, plan.databaseType()))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /**
     * Spring's named-parameter binder delegates an {@link Instant} to PostgreSQL via
     * {@code PreparedStatement#setObject}, which the driver cannot type for a timestamp column.
     * Projection reads use this executor instead of the ORM's typed binder, so adapt values at
     * that boundary while preserving collection expansion for IN-style criteria.
     */
    private static LinkedHashMap<String, Object> jdbcParameters(Map<String, Object> source) {
        LinkedHashMap<String, Object> normalized = new LinkedHashMap<>();
        if (source == null || source.isEmpty()) return normalized;
        source.forEach((key, value) -> normalized.put(key, jdbcValue(value)));
        return normalized;
    }

    private static Object jdbcValue(Object value) {
        if (value instanceof Instant instant) return Timestamp.from(instant);
        if (value instanceof Collection<?> values) return values.stream()
                .map(RelationProjectionQueryExecutor::jdbcValue)
                .toList();
        return value;
    }
}
