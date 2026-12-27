package net.ximatai.muyun.spring.ability.reference;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.DataScopeAbility;
import net.ximatai.muyun.spring.ability.PageRequests;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.ability.security.FieldProtectionAbility;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.model.constraint.StaticTenantUniqueConstraints;
import net.ximatai.muyun.spring.common.model.title.TitleFieldResolver;
import net.ximatai.muyun.spring.common.model.capability.TitledCapable;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.security.FieldOutputContext;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public interface ReferenceAbility<T extends EntityContract & TitledCapable> extends CrudAbility<T> {
    default ReferenceTarget referenceTarget() {
        return ReferenceTargets.fromModuleAlias(getModuleAlias());
    }

    /** Protected values are never public candidate context, even if a human output policy permits them. */
    default boolean isReferenceFieldProtected(String fieldName) {
        var plan = this instanceof FieldProtectionAbility<?> protection ? protection.fieldProtectionPlan()
                : net.ximatai.muyun.spring.ability.security.StaticFieldProtectionResolver.resolve(modelClass());
        return plan.fields().stream().anyMatch(field -> field.fieldName().equals(fieldName));
    }

    default void clearReferenceReferrers(String id) {
        ReferenceDependencyRegistry.clearReferrers(referenceTarget(), id);
    }

    default String title(String id) {
        T entity = selectReferenceRaw(id);
        return entity == null ? null : referenceTitleForOutput(entity);
    }

    default Map<String, String> titles(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        LinkedHashSet<String> normalizedIds = new LinkedHashSet<>(ids);
        List<T> entities = getDao().query(
                activeCriteria(Criteria.of().in(StandardEntitySchema.ID_FIELD, List.copyOf(normalizedIds))),
                PageRequests.all()
        ).stream().peek(this::restoreReferenceProtectedFields).toList();
        Map<String, String> loadedTitles = new LinkedHashMap<>();
        for (T entity : entities) {
            loadedTitles.put(entity.getId(), referenceTitleForOutput(entity));
        }
        Map<String, String> titles = new LinkedHashMap<>();
        for (String id : normalizedIds) {
            if (loadedTitles.containsKey(id)) {
                titles.put(id, loadedTitles.get(id));
            }
        }
        return titles;
    }

    default Map<String, Map<String, Object>> projections(Collection<String> ids, Collection<String> fieldNames) {
        if (ids == null || ids.isEmpty() || fieldNames == null || fieldNames.isEmpty()) {
            return Map.of();
        }
        LinkedHashSet<String> normalizedIds = new LinkedHashSet<>(ids);
        List<T> entities = referenceOptionPage(Criteria.of().in(StandardEntitySchema.ID_FIELD,
                List.copyOf(normalizedIds)), PageRequests.all()).getRecords();
        return project(entities, normalizedIds, fieldNames);
    }

    /** Only for persisted IDs and fields supplied by a declared source projection.
     * Candidate search, translation and selection continue to use the target's REFERENCE scope. */
    default Map<String, Map<String, Object>> declaredProjections(Collection<String> ids, Collection<String> fieldNames,
                                                                  ReferenceProjectionScope scope) {
        if (ids == null || ids.isEmpty() || fieldNames == null || fieldNames.isEmpty()) return Map.of();
        var normalized = new LinkedHashSet<>(ids);
        var criteria = Criteria.of().in(StandardEntitySchema.ID_FIELD, List.copyOf(normalized));
        if (scope.tenantScope() == ReferenceTenantScope.SAME_TENANT) {
            if (scope.sourceTenant() == null) criteria.isNull(StandardEntitySchema.TENANT_ID_FIELD);
            else criteria.eq(StandardEntitySchema.TENANT_ID_FIELD, scope.sourceTenant());
        }
        if (scope.requireEnabled()) {
            if (!supportsEnabledState()) return Map.of();
            criteria.eq(PlatformAbilityFields.ENABLED_FIELD, Boolean.TRUE);
        }
        var records = listRaw(criteria, PageRequests.all());
        // Keep the lifecycle identity of the same rows used for translated reference output.
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onRecords(this, records);
        records.forEach(this::restoreReferenceProtectedFields);
        return project(records, normalized, fieldNames);
    }

    private Map<String, Map<String, Object>> project(List<T> entities, Collection<String> normalizedIds,
                                                      Collection<String> fieldNames) {
        var normalizedFields = new LinkedHashSet<>(fieldNames);
        Map<String, Map<String, Object>> loaded = new LinkedHashMap<>();
        for (T entity : entities) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (String fieldName : normalizedFields) {
                values.put(fieldName, referenceProjectionValue(fieldName, readReferenceField(entity, fieldName)));
            }
            loaded.put(entity.getId(), Collections.unmodifiableMap(new LinkedHashMap<>(values)));
        }
        Map<String, Map<String, Object>> ordered = new LinkedHashMap<>();
        for (String id : normalizedIds) {
            if (loaded.containsKey(id)) {
                ordered.put(id, loaded.get(id));
            }
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(ordered));
    }

    /** Whether the target owns the standard enabled-state contract. */
    default boolean supportsEnabledState() {
        return modelClass() != null
                && net.ximatai.muyun.spring.common.model.capability.EnabledCapable.class.isAssignableFrom(modelClass());
    }

    /** Internal integrity facts: active/tenant scoped, without output masking or candidate data permissions. */
    default Map<String, Map<String, Object>> referenceFacts(Collection<String> ids, Collection<String> fieldNames) {
        if (ids == null || ids.isEmpty()) return Map.of();
        Map<String, Map<String, Object>> facts = new LinkedHashMap<>();
        for (T record : listRaw(Criteria.of().in(StandardEntitySchema.ID_FIELD, List.copyOf(ids)), PageRequests.all())) {
            restoreReferenceProtectedFields(record);
            Map<String, Object> values = new LinkedHashMap<>();
            for (String field : fieldNames) values.put(field, readReferenceField(record, field));
            facts.put(record.getId(), Collections.unmodifiableMap(values));
        }
        return Collections.unmodifiableMap(facts);
    }

    default Object readReferenceField(T record, String field) {
        return ReferenceFieldResolver.read(record, field);
    }

    default T selectReferenceRaw(String id) {
        T entity = selectActiveRaw(id);
        restoreReferenceProtectedFields(entity);
        return entity;
    }

    default PageResult<ReferenceOption> referenceOptions(Criteria criteria, PageRequest pageRequest) {
        PageResult<T> page = referenceOptionPage(criteria, pageRequest);
        return PageResult.of(
                page.getRecords().stream()
                        .map(entity -> new ReferenceOption(entity.getId(), referenceTitleForOutput(entity)))
                        .toList(),
                page.getTotal(),
                pageRequest
        );
    }

    /**
     * Reads picker candidates through a declared reference contract instead of assuming that
     * every target stores its business key in {@code id} and its label in {@code title}.
     */
    default PageResult<ReferenceOption> referenceOptions(ReferencePlan plan,
                                                          Criteria criteria,
                                                          PageRequest pageRequest) {
        requireReferencePlan(plan);
        PageResult<T> page = referenceOptionPage(criteria, pageRequest);
        return PageResult.of(
                page.getRecords().stream().map(entity -> referenceOption(entity, plan)).toList(),
                page.getTotal(), pageRequest
        );
    }

    /** Describes a field that may be used to match a picker/import candidate. */
    default ReferenceCandidateKey referenceCandidateKey(String fieldName) {
        String normalized = fieldName == null || fieldName.isBlank() ? StandardEntitySchema.ID_FIELD : fieldName.trim();
        if (StandardEntitySchema.ID_FIELD.equals(normalized)) {
            return new ReferenceCandidateKey(normalized, true, true);
        }
        Class<?> type = modelClass();
        if (type == null) {
            return new ReferenceCandidateKey(normalized, false, false);
        }
        boolean readable = ReferenceFieldResolver.isReadable(type, normalized);
        boolean unique = readable && StaticTenantUniqueConstraints.resolve(type).stream()
                .anyMatch(constraint -> constraint.conditions().isEmpty() && constraint.fieldNames().equals(List.of(normalized)));
        return new ReferenceCandidateKey(normalized, readable, unique);
    }

    /** Lists target fields that may be used to match a picker/import candidate. */
    default List<ReferenceCandidateKey> referenceCandidateKeys() {
        LinkedHashSet<String> fieldNames = new LinkedHashSet<>();
        fieldNames.add(StandardEntitySchema.ID_FIELD);
        Class<?> type = modelClass();
        if (type != null) {
            StaticTenantUniqueConstraints.resolve(type).stream()
                    .filter(constraint -> constraint.conditions().isEmpty())
                    .map(constraint -> constraint.fieldNames())
                    .filter(constraintFields -> constraintFields.size() == 1)
                    .map(List::getFirst)
                    .forEach(fieldNames::add);
        }
        return fieldNames.stream()
                .map(this::referenceCandidateKey)
                .filter(ReferenceCandidateKey::usable)
                .toList();
    }

    /**
     * Lists readable target fields that may provide a reference label.  The declared title field,
     * or the conventional {@code title} field when available, is marked as the default.
     */
    default List<ReferenceCandidateField> referenceCandidateLabels() {
        Class<?> type = modelClass();
        if (type == null) {
            return List.of();
        }
        String titleField = TitleFieldResolver.resolveFieldName(type)
                .orElse(PlatformAbilityFields.TITLE_FIELD);
        return ReferenceFieldResolver.readableFieldNames(type).stream()
                .map(fieldName -> new ReferenceCandidateField(fieldName, titleField.equals(fieldName)))
                .toList();
    }

    @SuppressWarnings("unchecked")
    private PageResult<T> referenceOptionPage(Criteria criteria, PageRequest pageRequest) {
        if (this instanceof DataScopeAbility<?> dataScopeAbility) {
            return ((DataScopeAbility<T>) dataScopeAbility)
                    .pageQueryForAction(PlatformAction.REFERENCE, criteria, pageRequest);
        }
        return pageQuery(criteria, pageRequest);
    }

    default String referenceTitle(T entity) {
        String title = TitleFieldResolver.readAsString(entity);
        if (title != null) {
            return title;
        }
        title = entity.getTitle();
        if (title != null) {
            return title;
        }
        throw new PlatformException("reference entity requires @TitleField or non-null TitledCapable title: "
                + entity.getClass().getName());
    }

    private String referenceTitleForOutput(T entity) {
        String title = referenceTitle(entity);
        String titleFieldName = TitleFieldResolver.resolveFieldName(modelClass()).orElse(PlatformAbilityFields.TITLE_FIELD);
        Object rendered = referenceProjectionValue(titleFieldName, title);
        return rendered == null ? null : String.valueOf(rendered);
    }

    private ReferenceOption referenceOption(T entity, ReferencePlan plan) {
        return new ReferenceOption(entity.getId(), referenceLabelForOutput(entity, plan.targetLabelField()));
    }

    /** Render any authorized picker row through the same declared label and field protection. */
    default String referenceLabelForOutput(T entity, String field) {
        if (field == null) return referenceTitleForOutput(entity);
        Object value = referenceProjectionValue(field, referenceFieldValue(entity, field));
        return value == null ? null : String.valueOf(value);
    }

    private Object referenceFieldValue(T entity, String fieldName) {
        if (StandardEntitySchema.ID_FIELD.equals(fieldName)) return entity.getId();
        return ReferenceFieldResolver.read(entity, fieldName);
    }

    private void requireReferencePlan(ReferencePlan plan) {
        if (plan == null) throw new PlatformException("reference plan must not be null");
        Class<?> type = modelClass();
        if (type == null) return;
        if (!StandardEntitySchema.ID_FIELD.equals(plan.targetKeyField())) {
            ReferenceCandidateKey candidateKey = referenceCandidateKey(plan.targetKeyField());
            if (!candidateKey.readable()) {
                throw new PlatformException("reference target key field is unavailable: "
                        + plan.target().qualifiedName() + "." + plan.targetKeyField());
            }
            if (!candidateKey.unique()) {
                throw new PlatformException("reference target key field is not uniquely declared: "
                        + plan.target().qualifiedName() + "." + plan.targetKeyField());
            }
        }
        if (plan.targetLabelField() != null) {
            ReferenceFieldResolver.requireReadable(type, plan.targetLabelField());
        }
    }

    @SuppressWarnings("unchecked")
    default Object referenceProjectionValue(String fieldName, Object value) {
        if (this instanceof FieldProtectionAbility<?> fieldProtectionAbility) {
            return ((FieldProtectionAbility<T>) fieldProtectionAbility)
                    .maskProtectedValue(fieldName, value, FieldOutputContext.REFERENCE);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    default void restoreReferenceProtectedFields(T entity) {
        if (entity != null && this instanceof FieldProtectionAbility<?> fieldProtectionAbility) {
            ((FieldProtectionAbility<T>) fieldProtectionAbility).restoreProtectedFieldsFromStorage(entity);
        }
    }
}
