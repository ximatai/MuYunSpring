package net.ximatai.muyun.spring.ability.reference;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Executes a fully resolved typed reference path for static and dynamic records alike. */
public final class ReferenceLoadReader {
    private ReferenceLoadReader() {
    }

    public static Object read(ReferenceLoadPath path,
                              List<String> sourceIds,
                              Function<ReferenceTarget, ReferenceAbility<?>> abilities) {
        if (sourceIds == null || sourceIds.isEmpty()) {
            return null;
        }
        if (sourceIds.size() != 1) {
            throw new IllegalArgumentException("ReferenceLoad path requires exactly one source id: "
                    + path.sourceField());
        }
        return readAll(path, sourceIds, abilities).get(sourceIds.getFirst());
    }

    /**
     * Resolves one typed path for a batch of source records. Each source id represents one
     * cardinality-ONE path; callers keep the resulting value associated with that source id.
     */
    public static Map<String, Object> readAll(ReferenceLoadPath path,
                                              List<String> sourceIds,
                                              Function<ReferenceTarget, ReferenceAbility<?>> abilities) {
        return readAll(path, sourceIds, abilities, ReferenceReadObserver.NONE);
    }

    public static Map<String, Object> readAll(ReferenceLoadPath path,
                                              List<String> sourceIds,
                                              Function<ReferenceTarget, ReferenceAbility<?>> abilities,
                                              ReferenceReadObserver observer) {
        Map<String, Object> result = new LinkedHashMap<>();
        readResolvedAll(path, sourceIds, abilities, observer).forEach((id, value) -> result.put(id, value == null ? null : value.value()));
        return result;
    }

    /** The same batched read with its actual terminal identity, for authorized presentation adapters. */
    public static Map<String, ResolvedValue> readResolvedAll(ReferenceLoadPath path,
            List<String> sourceIds, Function<ReferenceTarget, ReferenceAbility<?>> abilities,
            ReferenceReadObserver observer) {
        return readResolvedAll(path, sourceIds, abilities, observer, null);
    }

    static Map<String, ResolvedValue> readResolvedAll(ReferenceLoadPath path, List<String> sourceIds,
            Function<ReferenceTarget, ReferenceAbility<?>> abilities, ReferenceReadObserver observer,
            ReferenceProjectionScope scope) {
        if (sourceIds == null || sourceIds.isEmpty()) {
            return Map.of();
        }
        ReferenceReadObserver readObserver = observer == null ? ReferenceReadObserver.NONE : observer;
        Map<String, String> currentIds = new LinkedHashMap<>();
        sourceIds.stream().filter(Objects::nonNull).filter(id -> !id.isBlank())
                .forEach(id -> currentIds.putIfAbsent(id, id));
        ReferenceTarget current = path.sourceTarget();
        for (int hopIndex = 0; hopIndex < path.hops().size(); hopIndex++) {
            ReferenceLoadPath.Hop hop = path.hops().get(hopIndex);
            if (hop.viaField() == null) {
                throw new IllegalArgumentException("ReferenceLoad path hop must resolve via field: " + current);
            }
            List<String> ids = currentIds.values().stream().distinct().toList();
            readObserver.onProjection(new ReferenceReadObserver.ProjectionRequest(current, List.of(hop.viaField()),
                    ids.size(), ReferenceReadObserver.Kind.PATH, path.sourceField(), path.outputField(), hopIndex));
            var values = project(require(abilities, current), ids, hop.viaField(), scope);
            currentIds.replaceAll((sourceId, currentId) -> nextId(values, currentId, hop.viaField()));
            currentIds.entrySet().removeIf(entry -> entry.getValue() == null);
            if (currentIds.isEmpty()) {
                return Map.of();
            }
            current = hop.target();
            if (scope != null) scope = scope.next(hop);
        }
        List<String> terminalIds = currentIds.values().stream().distinct().toList();
        readObserver.onProjection(new ReferenceReadObserver.ProjectionRequest(current, List.of(path.terminalField()),
                terminalIds.size(), ReferenceReadObserver.Kind.PATH, path.sourceField(), path.outputField(),
                path.hops().size()));
        var values = project(require(abilities, current), terminalIds, path.terminalField(), scope);
        Map<String, ResolvedValue> result = new LinkedHashMap<>();
        ReferenceTarget terminal = current;
        currentIds.forEach((sourceId, terminalId) -> {
            // An inaccessible terminal has no presentation identity, even if the last hop was visible.
            result.put(sourceId, values.containsKey(terminalId) ? new ResolvedValue(terminal, terminalId,
                    path.terminalField(), values.get(terminalId).get(path.terminalField())) : null);
        });
        return result;
    }

    private static Map<String, Map<String, Object>> project(ReferenceAbility<?> ability, List<String> ids,
                                                             String field, ReferenceProjectionScope scope) {
        return scope == null ? ability.projections(ids, List.of(field))
                : ability.declaredProjections(ids, List.of(field), scope);
    }

    public record ResolvedValue(ReferenceTarget target, String recordId, String field, Object value) { }

    private static String nextId(Map<String, Map<String, Object>> values, String currentId, String viaField) {
        Object value = values.getOrDefault(currentId, Map.of()).get(viaField);
        if (value == null) {
            return null;
        }
        String id = String.valueOf(value);
        return id.isBlank() ? null : id;
    }

    private static ReferenceAbility<?> require(Function<ReferenceTarget, ReferenceAbility<?>> abilities,
                                               ReferenceTarget target) {
        ReferenceAbility<?> ability = abilities.apply(target);
        if (ability == null) {
            throw new IllegalArgumentException("ReferenceLoad target is unavailable: " + target.qualifiedName());
        }
        return ability;
    }
}
