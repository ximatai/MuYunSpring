package net.ximatai.muyun.spring.platform.web;

import net.ximatai.muyun.spring.ability.reference.PlatformStandardReferences;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.reference.ReferenceLoadPath;
import net.ximatai.muyun.spring.ability.reference.ReferencePlan;
import net.ximatai.muyun.spring.ability.reference.ReferenceReadPipeline;
import net.ximatai.muyun.spring.ability.reference.ReferenceSummaryPlan;
import net.ximatai.muyun.spring.ability.reference.StaticReferenceResolver;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;

import java.util.Collections;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Enriches static list output through the source-independent reference contract.
 *
 * <p>SQL joins remain an optimization for static-to-static projections. This
 * post-processor is the semantic fallback for every target that can be resolved
 * through {@link net.ximatai.muyun.spring.ability.reference.ReferenceTargetResolver},
 * including dynamic entities.</p>
 */
final class ReferenceReadProjectionPostProcessor {
    private ReferenceReadProjectionPostProcessor() {
    }

    static List<Map<String, Object>> apply(Class<?> modelClass, List<Map<String, Object>> records) {
        return apply(modelClass, records, null);
    }

    static List<Map<String, Object>> apply(Class<?> modelClass,
                                            List<Map<String, Object>> records,
                                            Collection<String> outputFields) {
        return apply(modelClass, records, outputFields, ignored -> {});
    }

    static List<Map<String, Object>> apply(Class<?> modelClass, List<Map<String, Object>> records,
            Collection<String> outputFields, java.util.function.Consumer<List<Map<String, Object>>> beforeRestriction) {
        if (records == null || records.isEmpty()) {
            return records == null ? List.of() : records;
        }
        if (modelClass == null) {
            return restrict(records, outputFields, beforeRestriction);
        }
        List<ReferencePlan> plans = PlatformStandardReferences.withStaticPlans(modelClass).stream()
                .map(plan -> forOutputFields(plan, outputFields))
                .toList();
        List<ReferenceLoadPath> loadPaths = StaticReferenceResolver.loadPaths(modelClass).stream()
                .filter(path -> outputFields == null || outputFields.contains(path.outputField()))
                .toList();
        List<ReferenceSummaryPlan> summaryPlans = StaticReferenceResolver.summaryPlans(modelClass).stream()
                .filter(summary -> outputFields == null || outputFields.contains(summary.outputField()))
                .toList();
        if (plans.stream().allMatch(plan -> plan.projections().isEmpty()) && loadPaths.isEmpty() && summaryPlans.isEmpty()) {
            return restrict(records, outputFields, beforeRestriction);
        }
        List<Map<String, Object>> output = records.stream()
                .<Map<String, Object>>map(record -> {
                    var copy = new LinkedHashMap<String, Object>(record);
                    PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(record, copy);
                    return copy;
                })
                .toList();
        new ReferenceReadPipeline<Map<String, Object>>(plans, loadPaths, record -> record, Map::putAll,
                target -> PlatformAbilityRuntime.referenceTargetResolver().resolve(target).orElseThrow(
                        () -> new PlatformException("reference target is not registered: " + target.qualifiedName())),
                PlatformAbilityRuntime.referenceReadObserver()).populate(output, summaryPlans);
        return restrict(output, outputFields, beforeRestriction);
    }

    private static List<Map<String, Object>> restrict(List<Map<String, Object>> records, Collection<String> outputFields,
            java.util.function.Consumer<List<Map<String, Object>>> beforeRestriction) {
        // Sources still include internal reference IDs here; the consumer only captures read metadata.
        beforeRestriction.accept(records);
        return records.stream().map(record -> {
            var output = Collections.unmodifiableMap(restrictOutput(record, outputFields));
            PlatformAbilityRuntime.referenceTextReadListener().onOwnerCopy(record, output);
            return output;
        }).toList();
    }

    private static ReferencePlan forOutputFields(ReferencePlan plan, Collection<String> outputFields) {
        if (outputFields == null) return plan;
        var projections = plan.projections().stream()
                .filter(projection -> outputFields.contains(projection.outputField())).toList();
        if (projections.size() == plan.projections().size()) return plan;
        // Keep source metadata for dotted paths and summaries even if no scalar title is requested.
        return new ReferencePlan(plan.sourceField(), plan.target(), plan.cardinality(), projections, plan.integrity(),
                plan.tenantScope(), plan.candidateDependencies(), plan.selectionProjections(),
                plan.targetKeyField(), plan.targetLabelField(), plan.candidateSubtitleProjection());
    }

    private static Map<String, Object> restrictOutput(Map<String, Object> record, Collection<String> outputFields) {
        if (outputFields == null) {
            return record;
        }
        Set<String> fields = new LinkedHashSet<>();
        fields.add(StandardEntitySchema.ID_FIELD);
        fields.add(StandardEntitySchema.VERSION_FIELD);
        fields.add(StandardEntitySchema.DELETED_AT_FIELD);
        fields.addAll(outputFields);
        LinkedHashMap<String, Object> result = new LinkedHashMap<>();
        fields.forEach(field -> {
            if (record.containsKey(field)) {
                result.put(field, record.get(field));
            }
        });
        return result;
    }
}
