package net.ximatai.muyun.spring.ability.reference;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Source-independent batch executor for declared scalar reference read facts.
 *
 * <p>The caller supplies record access because static entities and dynamic records
 * store their values differently.  The execution contract is deliberately kept in
 * the ability layer: HTTP list projection and domain read facades must share the
 * same reference values without depending on each other.</p>
 */
public final class ReferenceReadPipeline<T> {
    private final List<ReferencePlan> plans;
    private final List<ReferenceLoadPath> paths;
    private final Function<T, Map<String, Object>> values;
    private final BiConsumer<T, Map<String, Object>> writes;
    private final Function<ReferenceTarget, ReferenceAbility<?>> abilities;
    private final ReferenceReadObserver observer;

    public ReferenceReadPipeline(List<ReferencePlan> plans,
                                 List<ReferenceLoadPath> paths,
                                 Function<T, Map<String, Object>> values,
                                 BiConsumer<T, Map<String, Object>> writes,
                                 Function<ReferenceTarget, ReferenceAbility<?>> abilities) {
        this(plans, paths, values, writes, abilities, ReferenceReadObserver.NONE);
    }

    public ReferenceReadPipeline(List<ReferencePlan> plans,
                                 List<ReferenceLoadPath> paths,
                                 Function<T, Map<String, Object>> values,
                                 BiConsumer<T, Map<String, Object>> writes,
                                 Function<ReferenceTarget, ReferenceAbility<?>> abilities,
                                 ReferenceReadObserver observer) {
        this.plans = plans == null ? List.of() : List.copyOf(plans);
        this.paths = paths == null ? List.of() : List.copyOf(paths);
        this.values = values;
        this.writes = writes;
        this.abilities = abilities;
        this.observer = observer == null ? ReferenceReadObserver.NONE : observer;
    }

    public void populate(Collection<T> sourceRecords) {
        List<T> records = sourceRecords == null ? List.of() : sourceRecords.stream().filter(java.util.Objects::nonNull).toList();
        if (records.isEmpty()) return;
        populate(records, List.of());
    }

    public void populate(List<T> records, List<ReferenceSummaryPlan> summaries) {
        if (records == null || records.isEmpty()) return;
        populateDirect(records, summaries);
        populatePaths(records);
    }

    private void populateDirect(List<T> records, List<ReferenceSummaryPlan> summaries) {
        var requests = new LinkedHashMap<ReferenceProjectionScope, TargetRequest>();
        var bySource = summaries.stream().collect(java.util.stream.Collectors.groupingBy(ReferenceSummaryPlan::sourceField));
        for (var plan : plans) {
            var structured = bySource.getOrDefault(plan.sourceField(), List.of());
            if (plan.projections().isEmpty() && structured.isEmpty()) continue;
            var fields = new LinkedHashSet<String>();
            plan.projections().stream().map(ReferenceProjection::targetField).forEach(fields::add);
            structured.forEach(summary -> summary.fields().stream().filter(field -> !"id".equals(field)).forEach(fields::add));
            for (T record : records) {
                var request = requests.computeIfAbsent(ReferenceProjectionScope.of(plan, record), ignored -> new TargetRequest());
                request.fields.addAll(fields);
                request.ids.addAll(ids(plan, record));
            }
        }
        if (requests.isEmpty()) return;
        requests.forEach((scope, request) -> {
            if (request.ids.isEmpty() || request.fields.isEmpty()) return;
            List<String> ids = List.copyOf(request.ids);
            List<String> fields = List.copyOf(request.fields);
            observer.onProjection(new ReferenceReadObserver.ProjectionRequest(scope.target(), fields, ids.size(),
                    ReferenceReadObserver.Kind.DIRECT, null, null, 0));
            request.loaded = require(scope.target()).declaredProjections(ids, fields, scope);
        });
        for (T record : records) {
            Map<String, Object> output = new LinkedHashMap<>();
            for (ReferencePlan plan : plans) {
                var structured = bySource.getOrDefault(plan.sourceField(), List.of());
                if (plan.projections().isEmpty() && structured.isEmpty()) continue;
                var loaded = requests.get(ReferenceProjectionScope.of(plan, record)).loaded;
                var sourceIds = ids(plan, record);
                boolean many = plan.cardinality() == ReferenceCardinality.MANY;
                for (var projection : plan.projections()) {
                    var delivered = (many ? sourceIds.stream() : sourceIds.stream().limit(1))
                            .filter(loaded::containsKey).map(id -> new ReferenceLoadReader.ResolvedValue(
                                    plan.target(), id, projection.targetField(), loaded.get(id).get(projection.targetField())))
                            .toList();
                    output.put(projection.outputField(), projectedValue(delivered, many));
                    capture(ReferenceTextReadListener.Projection.fromResolved(record, plan.sourceField(), sourceIds,
                            projection.outputField(), many, delivered));
                }
                for (var summary : structured) {
                    output.put(summary.outputField(), summary(record, summary, sourceIds, loaded));
                }
            }
            if (!output.isEmpty()) writes.accept(record, output);
        }
    }

    private Object summary(T record, ReferenceSummaryPlan summary, List<String> ids,
                           Map<String, Map<String, Object>> loaded) {
        boolean many = summary.cardinality() == ReferenceCardinality.MANY;
        boolean idOnly = summary.fields().stream().allMatch("id"::equals);
        var items = new ArrayList<Map<String, Object>>();
        for (String id : ids) {
            // An id-only summary is a projection of the source itself and needs no target read.
            if (!idOnly && !loaded.containsKey(id)) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            for (String field : summary.fields()) {
                if ("id".equals(field)) continue;
                Object value = loaded.get(id).get(field);
                item.put(field, value);
                if (value instanceof String text) {
                    capture(new ReferenceTextReadListener.Projection(record, summary.sourceField(), ids,
                            field, summary.outputField(), id, false,
                            List.of(new ReferenceTextReadListener.Text(summary.target(), id, field, text))));
                }
            }
            if (!many) return Collections.unmodifiableMap(item);
            items.add(Collections.unmodifiableMap(item));
        }
        return many ? List.copyOf(items) : null;
    }

    /** Page-only paths share the declared reader without adding other projections to the page. */
    public void populatePaths(List<T> records) {
        if (paths.isEmpty()) return;
        Map<String, ReferencePlan> sources = plans.stream().collect(java.util.stream.Collectors.toMap(
                ReferencePlan::sourceField, Function.identity(), (left, ignored) -> left));
        for (ReferenceLoadPath path : paths) {
            ReferencePlan source = sources.get(path.sourceField());
            if (source == null) throw new IllegalArgumentException("ReferenceLoad source is unavailable: " + path.sourceField());
            var batches = records.stream().collect(java.util.stream.Collectors.groupingBy(
                    record -> ReferenceProjectionScope.of(source, record), LinkedHashMap::new, java.util.stream.Collectors.toList()));
            batches.forEach((scope, batch) -> populatePath(batch, source, path, scope));
        }
    }

    private void populatePath(List<T> records, ReferencePlan source, ReferenceLoadPath path, ReferenceProjectionScope scope) {
        var idsByRecord = records.stream().map(record -> ids(source, record)).toList();
        var ids = idsByRecord.stream().flatMap(List::stream).distinct().toList();
        var loaded = ReferenceLoadReader.readResolvedAll(path, ids, this::require, observer, scope);
        boolean many = source.cardinality() == ReferenceCardinality.MANY && path.hops().isEmpty();
        for (int index = 0; index < records.size(); index++) {
            var sourceIds = idsByRecord.get(index);
            var delivered = (many ? sourceIds.stream() : sourceIds.stream().limit(1))
                    .map(loaded::get).filter(java.util.Objects::nonNull).toList();
            writes.accept(records.get(index), Collections.singletonMap(path.outputField(), projectedValue(delivered, many)));
            capture(ReferenceTextReadListener.Projection.fromResolved(records.get(index), source.sourceField(),
                    sourceIds, path.outputField(), many, delivered));
        }
    }

    private static Object projectedValue(List<ReferenceLoadReader.ResolvedValue> delivered, boolean many) {
        return many ? delivered.stream().map(ReferenceLoadReader.ResolvedValue::value)
                .filter(java.util.Objects::nonNull).toList() : delivered.isEmpty() ? null : delivered.getFirst().value();
    }

    private static void capture(ReferenceTextReadListener.Projection projection) {
        if (projection != null) net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener()
                .onProjection(projection);
    }

    private Object value(T record, String field) {
        return values.apply(record).get(field);
    }

    private List<String> ids(ReferencePlan plan, T record) {
        Object source = value(record, plan.sourceField());
        if (source instanceof Collection<?> collection) {
            return collection.stream().filter(java.util.Objects::nonNull).map(String::valueOf)
                    .filter(value -> !value.isBlank()).distinct().toList();
        }
        return plan.normalizeValues(source);
    }

    private ReferenceAbility<?> require(ReferenceTarget target) {
        ReferenceAbility<?> ability = abilities.apply(target);
        if (ability == null) throw new IllegalArgumentException("Reference target is unavailable: " + target.qualifiedName());
        return ability;
    }

    private static final class TargetRequest {
        private Map<String, Map<String, Object>> loaded = Map.of();
        private final LinkedHashSet<String> ids = new LinkedHashSet<>();
        private final LinkedHashSet<String> fields = new LinkedHashSet<>();
    }
}
