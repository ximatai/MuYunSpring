package net.ximatai.muyun.spring.dynamic.runtime;

import net.ximatai.muyun.spring.common.i18n.TextReference;
import net.ximatai.muyun.spring.common.exception.PlatformErrors;
import net.ximatai.muyun.spring.ability.reference.PlatformAuditReferences;
import net.ximatai.muyun.spring.ability.BaseDao;
import net.ximatai.muyun.spring.ability.PlatformAbilityRuntime;
import net.ximatai.muyun.spring.ability.child.ChildPlan;
import net.ximatai.muyun.spring.ability.CacheAbility;
import net.ximatai.muyun.spring.ability.child.ChildAbility;
import net.ximatai.muyun.spring.ability.child.ChildRelation;
import net.ximatai.muyun.spring.ability.child.ChildrenAbility;
import net.ximatai.muyun.spring.ability.CrudAbility;
import net.ximatai.muyun.spring.ability.reference.ReferenceCardinality;
import net.ximatai.muyun.spring.ability.reference.ReferenceOption;
import net.ximatai.muyun.spring.ability.reference.ReferencePlan;
import net.ximatai.muyun.spring.ability.reference.ReferenceLoadPath;
import net.ximatai.muyun.spring.ability.reference.ReferenceReadPipeline;
import net.ximatai.muyun.spring.ability.reference.ReferenceTarget;
import net.ximatai.muyun.spring.ability.reference.ReferenceTargetProvider;
import net.ximatai.muyun.spring.ability.reference.ReferencerAbility;
import net.ximatai.muyun.spring.ability.discriminator.DiscriminatedValueCasePlan;
import net.ximatai.muyun.spring.ability.discriminator.DiscriminatedValuePlan;
import net.ximatai.muyun.spring.ability.discriminator.DiscriminatedValueSource;
import net.ximatai.muyun.spring.ability.security.FieldCryptoProvider;
import net.ximatai.muyun.spring.ability.security.FieldProtectionAbility;
import net.ximatai.muyun.spring.ability.security.FieldProtectionPlan;
import net.ximatai.muyun.spring.ability.security.FieldSigner;
import net.ximatai.muyun.spring.ability.security.ProtectedFieldAccessor;
import net.ximatai.muyun.spring.ability.RecycleBinAbility;
import net.ximatai.muyun.spring.ability.TenantUniqueConstraintProvider;
import net.ximatai.muyun.spring.ability.SortAbility;
import net.ximatai.muyun.spring.ability.SortPartition;
import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.AggregateQuery;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.common.exception.PlatformException;
import net.ximatai.muyun.spring.common.formula.FormulaRuntimeReport;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.schema.PlatformAbilityFields;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.time.BusinessTimeContext;
import net.ximatai.muyun.spring.common.time.PlatformTimeService;
import net.ximatai.muyun.spring.dynamic.metadata.EntityActionDefinition;
import net.ximatai.muyun.spring.common.platform.EntityCapability;
import net.ximatai.muyun.spring.common.security.FieldOutputContext;
import net.ximatai.muyun.spring.dynamic.metadata.EntityDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferenceLoadDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityReferencedByDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityRelationDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.EntityStandardActionCatalog;
import net.ximatai.muyun.spring.dynamic.metadata.FieldDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinition;
import net.ximatai.muyun.spring.dynamic.metadata.ModuleDefinitionException;
import net.ximatai.muyun.spring.dynamic.capability.CapabilityModuleRegistry;

import java.util.Collection;
import java.util.ArrayList;
import net.ximatai.muyun.spring.ability.FieldWriteRulesProvider;
import net.ximatai.muyun.spring.common.model.constraint.FieldWriteRules;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

public class DynamicEntityService implements
        net.ximatai.muyun.spring.ability.ApprovalAbility<DynamicRecord>,
        FieldWriteRulesProvider<DynamicRecord>,
        RecycleBinAbility<DynamicRecord>,
        ChildAbility<DynamicRecord>,
        ChildrenAbility<DynamicRecord>,
        ReferencerAbility<DynamicRecord>,
        CacheAbility<DynamicRecord>,
        FieldProtectionAbility<DynamicRecord>,
        TenantUniqueConstraintProvider<DynamicRecord>,
        ReferenceTargetProvider {
    private final Map<String, FieldWriteRules> writeRules;
    private final DynamicRecordDao dao;
    private final String moduleAlias;
    private final DynamicRecordLifecycle lifecycle;
    private final ModuleDefinition module;
    private final Function<String, DynamicEntityService> relationServiceResolver;
    private final Function<ReferenceTarget, DynamicEntityService> referenceServiceResolver;
    private final String cacheNamespace;
    private final DynamicFieldValueValidator fieldValueValidator;
    private final FieldCryptoProvider fieldCryptoProvider;
    private final FieldSigner fieldSigner;
    private final FieldProtectionPlan<DynamicRecord> fieldProtectionPlan;
    private final PlatformTimeService timeService;
    private final DynamicOptionLoadPopulator optionLoadPopulator;
    private final DynamicEntityCapabilityRuntimeBundle capabilityRuntimes;

    DynamicEntityService(DynamicRecordDao dao, String moduleAlias) {
        this(dao, moduleAlias, DynamicRecordLifecycle.NONE, null, unsupportedRelationResolver(),
                unsupportedReferenceResolver(moduleAlias), null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, PlatformAbilityRuntime.timeService());
    }

    static DynamicEntityService withLifecycle(DynamicRecordDao dao,
                                              String moduleAlias,
                                              DynamicRecordLifecycle lifecycle) {
        return new DynamicEntityService(dao, moduleAlias, lifecycle, null, unsupportedRelationResolver(),
                unsupportedReferenceResolver(moduleAlias), null, DynamicFieldValueValidator.NONE,
                FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE, PlatformAbilityRuntime.timeService());
    }

    static DynamicEntityService withModule(DynamicRecordDao dao,
                                           String moduleAlias,
                                           DynamicRecordLifecycle lifecycle,
                                           ModuleDefinition module,
                                           Function<String, DynamicEntityService> relationServiceResolver) {
        return new DynamicEntityService(dao, moduleAlias, lifecycle, module, relationServiceResolver,
                sameModuleReferenceResolver(moduleAlias, relationServiceResolver), null,
                DynamicFieldValueValidator.NONE, FieldCryptoProvider.UNAVAILABLE, FieldSigner.UNAVAILABLE,
                PlatformAbilityRuntime.timeService());
    }

    DynamicEntityService(DynamicRecordDao dao,
                                String moduleAlias,
                                DynamicRecordLifecycle lifecycle,
                                ModuleDefinition module,
                                Function<String, DynamicEntityService> relationServiceResolver,
                                Function<ReferenceTarget, DynamicEntityService> referenceServiceResolver,
                                String cacheNamespacePrefix,
                                DynamicFieldValueValidator fieldValueValidator,
                                FieldCryptoProvider fieldCryptoProvider,
                                FieldSigner fieldSigner,
                                PlatformTimeService timeService) {
        this(dao, moduleAlias, lifecycle, module, relationServiceResolver, referenceServiceResolver, cacheNamespacePrefix,
                fieldValueValidator, fieldCryptoProvider, fieldSigner, timeService, DynamicOptionLoadPopulator.NONE);
    }

    DynamicEntityService(DynamicRecordDao dao,
                         String moduleAlias,
                         DynamicRecordLifecycle lifecycle,
                         ModuleDefinition module,
                         Function<String, DynamicEntityService> relationServiceResolver,
                         Function<ReferenceTarget, DynamicEntityService> referenceServiceResolver,
                         String cacheNamespacePrefix,
                         DynamicFieldValueValidator fieldValueValidator,
                         FieldCryptoProvider fieldCryptoProvider,
                         FieldSigner fieldSigner,
                         PlatformTimeService timeService,
                         DynamicOptionLoadPopulator optionLoadPopulator) {
        this.dao = Objects.requireNonNull(dao, "dao must not be null");
        Map<String, FieldWriteRules> rules = new LinkedHashMap<>();
        dao.getEntity().fields().forEach(field -> {
            if (!field.resolvedWriteRules().equals(FieldWriteRules.NONE)) {
                rules.put(field.code(), field.resolvedWriteRules());
            }
        });
        this.writeRules = Collections.unmodifiableMap(rules);
        this.moduleAlias = requireModuleAlias(moduleAlias);
        this.lifecycle = lifecycle == null ? DynamicRecordLifecycle.NONE : lifecycle;
        this.module = module;
        this.relationServiceResolver = Objects.requireNonNull(relationServiceResolver, "relationServiceResolver must not be null");
        this.referenceServiceResolver = Objects.requireNonNull(referenceServiceResolver,
                "referenceServiceResolver must not be null");
        this.cacheNamespace = resolveCacheNamespace(cacheNamespacePrefix);
        this.fieldValueValidator = Objects.requireNonNull(fieldValueValidator, "fieldValueValidator must not be null");
        this.fieldCryptoProvider = fieldCryptoProvider == null ? FieldCryptoProvider.UNAVAILABLE : fieldCryptoProvider;
        this.fieldSigner = fieldSigner == null ? FieldSigner.UNAVAILABLE : fieldSigner;
        this.timeService = java.util.Objects.requireNonNull(timeService, "timeService");
        this.optionLoadPopulator = optionLoadPopulator == null ? DynamicOptionLoadPopulator.NONE : optionLoadPopulator;
        this.fieldProtectionPlan = new FieldProtectionPlan<DynamicRecord>(dao.getEntity().fields().stream()
                .filter(field -> field.protection().enabled())
                .map(field -> (ProtectedFieldAccessor<DynamicRecord>) new DynamicProtectedFieldAccessor(field))
                .toList());
        this.capabilityRuntimes = DynamicEntityCapabilityRuntimeBundle.create(this, this.moduleAlias,
                dao.getEntity(), module);
    }

    @Override
    public boolean supportsApproval() {
        return dao.getEntity().supports(EntityCapability.APPROVAL);
    }

    @Override
    public DynamicRecord copyForApprovalMutation(DynamicRecord record) {
        DynamicRecord draft = record.copy();
        record.getChildren().keySet().forEach(key -> draft.setChildren(key, null));
        return draft;
    }

    private static Function<String, DynamicEntityService> unsupportedRelationResolver() {
        return entityAlias -> {
            throw new IllegalStateException("dynamic relation service resolver is not configured");
        };
    }

    private static Function<ReferenceTarget, DynamicEntityService> unsupportedReferenceResolver(String moduleAlias) {
        return target -> {
            if (!Objects.equals(requireModuleAlias(moduleAlias), target.moduleAlias())) {
                throw new IllegalArgumentException(
                        "cross module dynamic reference is not supported: " + target.qualifiedName());
            }
            throw new IllegalStateException("dynamic reference service resolver is not configured");
        };
    }

    private static Function<ReferenceTarget, DynamicEntityService> sameModuleReferenceResolver(
            String moduleAlias,
            Function<String, DynamicEntityService> relationServiceResolver) {
        return target -> {
            if (!Objects.equals(requireModuleAlias(moduleAlias), target.moduleAlias())) {
                throw new IllegalArgumentException(
                        "cross module dynamic reference is not supported: " + target.qualifiedName());
            }
            return relationServiceResolver.apply(target.entityAlias());
        };
    }

    @Override
    public BaseDao<DynamicRecord, String> getDao() {
        return dao;
    }

    DynamicRecordDao dynamicDao() {
        return dao;
    }

    @Override
    public boolean organizationBound() {
        return dao.getEntity().supports(EntityCapability.ORGANIZATION_BOUND);
    }

    @Override
    public String getModuleAlias() {
        return moduleAlias;
    }

    @Override
    public ReferenceTarget referenceTarget() {
        return ReferenceTarget.of(moduleAlias, dao.getEntity().alias());
    }

    /** Exposes the dynamic entity through the shared reference-read contract. */
    public net.ximatai.muyun.spring.ability.reference.ReferenceAbility<?> referenceAbility() {
        return capabilityRuntimes.reference();
    }

    public DynamicActionAvailability actionAvailability(String actionCode, DynamicRecord record) {
        if (record != null) {
            requireSameEntity(record);
        }
        EntityActionDefinition action = actionDefinition(actionCode);
        if (!action.enabled()) {
            return DynamicActionAvailability.unavailable(action.actionCode(), disabledActionMessage(action));
        }
        DynamicRecord existing = record != null && record.getId() != null && !record.getId().isBlank()
                && (action.hasAvailabilityCondition() || supportsApproval()
                    && net.ximatai.muyun.spring.common.platform.PlatformAction.UPDATE.matches(action.actionCode()))
                ? activeRaw(record.getId()) : null;
        var approval = ordinaryApprovalRecordActionAvailability(action.actionCode(), existing);
        if (approval.isPresent() && !approval.get().available())
            return DynamicActionAvailability.unavailable(action.actionCode(), approval.get().reason(), approval.get().reasonSource());
        if (!action.hasAvailabilityCondition()) {
            return DynamicActionAvailability.available(action.actionCode());
        }
        return new DynamicActionAvailabilityRuntime(dao.getEntity(), module).evaluate(action, record, existing);
    }

    /** Uses an already-scoped persisted record and deliberately avoids another activeRaw lookup. */
    DynamicActionAvailability actionAvailabilityPersisted(String actionCode, DynamicRecord record) {
        if (record != null) {
            requireSameEntity(record);
        }
        EntityActionDefinition action = actionDefinition(actionCode);
        if (!action.enabled()) {
            return DynamicActionAvailability.unavailable(action.actionCode(), disabledActionMessage(action));
        }
        var approval = ordinaryApprovalRecordActionAvailability(action.actionCode(), record);
        if (approval.isPresent() && !approval.get().available())
            return DynamicActionAvailability.unavailable(action.actionCode(), approval.get().reason(), approval.get().reasonSource());
        if (!action.hasAvailabilityCondition()) {
            return DynamicActionAvailability.available(action.actionCode());
        }
        return new DynamicActionAvailabilityRuntime(dao.getEntity(), module).evaluate(action, record, record);
    }

    @Override
    public String cacheNamespace() {
        return cacheNamespace;
    }

    @Override
    public FieldProtectionPlan<DynamicRecord> fieldProtectionPlan() {
        return fieldProtectionPlan;
    }

    @Override
    public FieldCryptoProvider fieldCryptoProvider() {
        return fieldCryptoProvider;
    }

    @Override
    public FieldSigner fieldSigner() {
        return fieldSigner;
    }

    @Override
    public DynamicRecord copyForCache(DynamicRecord entity) {
        return entity == null ? null : entity.copy();
    }

    @Override
    public List<net.ximatai.muyun.spring.common.model.constraint.TenantUniqueConstraintDefinition> tenantUniqueConstraints() {
        return dao.getEntity().resolvedTenantUniqueConstraints();
    }

    @Override
    public Object tenantUniqueConstraintValue(DynamicRecord entity, String fieldName) {
        return entity == null ? null : entity.getValue(fieldName);
    }

    @Override
    public Map<String, FieldWriteRules> fieldWriteRules() {
        return writeRules;
    }

    @Override
    public boolean hasFieldWriteValue(DynamicRecord record, String field) {
        return record.hasMutationValue(field);
    }

    @Override
    public Object fieldWriteValue(DynamicRecord record, String field) {
        return record.getValue(field);
    }

    @Override
    public Object storedFieldWriteValue(DynamicRecord stored, String field) {
        boolean protectedField = fieldProtectionPlan.fields().stream().anyMatch(accessor ->
                accessor.fieldName().equals(field) && accessor.protection().hasStorageProtection());
        if (!protectedField) return stored.getValue(field);
        return readProtectedFieldFromStorage(stored, field);
    }

    @Override
    public void fieldWriteValue(DynamicRecord record, String field, Object value) {
        record.putGeneratedValue(field, value);
    }

    @Override
    public void beforeInsert(DynamicRecord record) {
        rejectWriteProtectedFields(record);
        record.applyDefaultsForInsert();
        prepareDynamicAbilityDefaults(record);
        lifecycle.beforeInsert(record);
        record.formulaReport(capabilityRuntimes.formula().beforeInsert(record));
        normalizeDiscriminatedValues(record, null);
        DynamicMutationContext.current().ifPresent(context -> context.prepareValues(record));
        validateChildPayload(record);
        record.validateCompanionsForInsert();
        validateFieldValues(record);
        validateReferenceValues(record);
        validateTreePlacement(record);
    }

    @Override
    public void beforeUpdate(DynamicRecord record) {
        beforeUpdate(record, record == null ? null : activeRaw(record.getId()));
    }

    /**
     * Reuses the mutation snapshot supplied by {@link net.ximatai.muyun.spring.ability.CrudAbility}
     * so formula evaluation, discriminated values and reference validation observe one persisted
     * state throughout an update.
     */
    @Override
    public void beforeUpdate(DynamicRecord record, DynamicRecord existing) {
        rejectWriteProtectedFields(record);
        if (organizationBound() && existing != null && record.getAuthOrganizationId() == null
                && !record.isExplicitlySet(PlatformAbilityFields.AUTH_ORGANIZATION_FIELD)) {
            record.setAuthOrganizationId(existing.getAuthOrganizationId());
        }
        lifecycle.beforeUpdate(record);
        DynamicFormulaRuntime formulaRuntime = capabilityRuntimes.formula();
        if (formulaRuntime.hasBeforeUpdateRules(record)) {
            FormulaRuntimeReport report = formulaRuntime.beforeUpdate(
                    record,
                    existing,
                    existingChildrenForFormula(record)
            );
            record.formulaReport(report);
        } else {
            record.formulaReport(new FormulaRuntimeReport());
        }
        normalizeDiscriminatedValues(record, existing);
        DynamicMutationContext.current().ifPresent(context -> context.prepareValues(record));
        validateChildPayload(record);
        record.validateCompanionsForUpdate();
        validateFieldValues(record);
        validateReferenceValues(record, existing);
        validateTreePlacement(record);
    }

    @Override
    public DynamicRecord selectExistingForScopedMutation(DynamicRecord record) {
        return record == null || record.getId() == null || record.getId().isBlank()
                ? null
                : activeRaw(record.getId());
    }

    @Override
    public void beforeDelete(String id) {
        lifecycle.beforeDelete(id);
    }

    @Override
    public void beforeRestore(String id) {
        DynamicRecord record = selectIgnoreSoftDelete(id);
        if (record != null) {
            validateReferenceValues(record, false);
        }
    }

    public DynamicFormulaPreviewResult previewFormula(DynamicRecord record) {
        DynamicRecord working = record == null ? new DynamicRecord(dao.getEntity()) : record.copy();
        if (working.getId() == null || working.getId().isBlank()) {
            return capabilityRuntimes.formula().preview(working, null, Map.of());
        }
        DynamicRecord existing = activeRaw(working.getId());
        if (existing == null) {
            throw new IllegalArgumentException("dynamic record not found: " + working.getId());
        }
        return capabilityRuntimes.formula().preview(working, existing, existingChildrenForFormula(working));
    }

    @Override
    public void afterSelect(DynamicRecord record) {
        lifecycle.afterSelect(record);
        optionLoadPopulator.populate(dao.getEntity(), record == null ? List.of() : List.of(record));
    }

    @Override
    public void afterReferenceSelect(DynamicRecord record) {
        populateReferenceReadFields(record == null ? List.of() : List.of(record));
    }

    @Override
    public void afterChanged(DynamicRecord record) {
        if (dao.getEntity().supports(EntityCapability.REFERENCE) && record != null && record.getId() != null) {
            capabilityRuntimes.reference().clearReferenceReferrers(record.getId());
        }
    }

    @Override
    public Integer expectedVersionForUpdate(DynamicRecord record) {
        if (record.getVersion() != null) {
            return record.getVersion();
        }
        DynamicRecord current = activeRaw(record.getId());
        if (current == null) {
            throw new IllegalArgumentException("dynamic record not found: " + record.getId());
        }
        return current.getVersion();
    }

    private void prepareDynamicAbilityDefaults(DynamicRecord record) {
        if (dao.getEntity().supports(EntityCapability.TREE)
                && (record.parentId() == null || record.parentId().isBlank())) {
            record.parentId(DynamicTreeRuntime.ROOT_ID);
        }
        if (dao.getEntity().supports(EntityCapability.ENABLE)) {
            CapabilityModuleRegistry.defaultRegistry().require(EntityCapability.ENABLE,
                            net.ximatai.muyun.spring.dynamic.capability.EnableCapabilityModule.class).definition()
                    .applyCreateDefault(record.enabled(), record::enabled);
        }
        if (dao.getEntity().supports(EntityCapability.SORT) && record.sortOrder() == null) {
            record.sortOrder(nextSortOrder(record));
        }
    }

    private int nextSortOrder(DynamicRecord record) {
        Criteria scope = sortCriteria(record);
        int maxOrder = sortedList(scope).stream()
                .map(DynamicRecord::sortOrder)
                .filter(Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(0);
        if (maxOrder > Integer.MAX_VALUE - SortAbility.SORT_STEP) {
            List<String> orderedIds = sortedList(scope).stream()
                    .map(DynamicRecord::getId)
                    .toList();
            if (!orderedIds.isEmpty()) {
                reorder(orderedIds);
                maxOrder = sortedList(scope).stream()
                        .map(DynamicRecord::sortOrder)
                        .filter(Objects::nonNull)
                        .max(Integer::compareTo)
                        .orElse(0);
            }
        }
        if (maxOrder > Integer.MAX_VALUE - SortAbility.SORT_STEP) {
            throw PlatformErrors.badRequestText(TextReference.code(
                    "platform.rejection.dynamic-entity.cannot-allocate-dynamic-sort-order-sort-scope-is-too-large",
                    "Cannot allocate dynamic sort order; sort scope is too large"));
        }
        return maxOrder + SortAbility.SORT_STEP;
    }

    public int enable(String id) {
        return enable(id, null);
    }

    public int enable(String id, Integer expectedVersion) {
        capabilityRuntimes.require(EntityCapability.ENABLE);
        return updateEnabled(id, Boolean.TRUE, expectedVersion);
    }

    public int disable(String id) {
        return disable(id, null);
    }

    public int disable(String id, Integer expectedVersion) {
        capabilityRuntimes.require(EntityCapability.ENABLE);
        return updateEnabled(id, Boolean.FALSE, expectedVersion);
    }

    public boolean isEnabled(String id) {
        capabilityRuntimes.require(EntityCapability.ENABLE);
        DynamicRecord entity = selectActiveRaw(id);
        return entity != null && Boolean.TRUE.equals(entity.enabled());
    }

    public Criteria enabledCriteria(Criteria criteria) {
        capabilityRuntimes.require(EntityCapability.ENABLE);
        Criteria scoped = Criteria.of();
        if (criteria != null && !criteria.isEmpty()) {
            scoped.andGroup(criteria.getRoot());
        }
        scoped.eq(PlatformAbilityFields.ENABLED_FIELD, Boolean.TRUE);
        return scoped;
    }

    public Criteria queryCriteria(Collection<DynamicQueryCondition> conditions) {
        return new DynamicQueryCriteriaBuilder(dao.getEntity(), timeService, BusinessTimeContext.empty()).build(conditions);
    }

    @Override
    public void beforeRecycleBinQuery() {
        capabilityRuntimes.require(EntityCapability.RECYCLE_BIN);
    }

    @Override
    public boolean isRecycleBinPurgeEnabled() {
        return dao.getEntity().capabilities().contains(EntityCapability.RECYCLE_BIN);
    }

    @Override
    public void beforeRecycleBinPurge(String id) {
        capabilityRuntimes.require(EntityCapability.RECYCLE_BIN);
    }

    @Override
    public PageResult<DynamicRecord> pageRecycleBin(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        beforeRecycleBinQuery();
        PageResult<DynamicRecord> page = getDao().pageQuery(recycleBinReadCriteria(criteria), pageRequest, sorts);
        applyReadPipeline(page.getRecords());
        return page;
    }

    @Override
    public PageResult<DynamicRecord> pageQuery(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        PageResult<DynamicRecord> page = getDao().pageQuery(activeCriteria(criteria), pageRequest, sorts);
        List<DynamicRecord> records = page.getRecords();
        applyReadPipeline(records);
        return PageResult.of(records, page.getTotal(), pageRequest);
    }

    /** Aggregate active rows through the entity's metadata-aware single-table DAO. */
    public List<Map<String, Object>> aggregate(Criteria criteria, AggregateQuery query) {
        return dao.aggregate(activeCriteria(criteria), query);
    }

    @Override
    public List<DynamicRecord> list(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        List<DynamicRecord> records = getDao().query(activeCriteria(criteria), pageRequest, sorts);
        applyReadPipeline(records);
        return records;
    }

    @Override
    public List<DynamicRecord> list(Criteria criteria, Sort... sorts) {
        List<DynamicRecord> records = getDao().list(activeCriteria(criteria), sorts);
        applyReadPipeline(records);
        return records;
    }

    public List<DynamicRecord> sortedList(Criteria criteria) {
        capabilityRuntimes.require(EntityCapability.SORT);
        List<DynamicRecord> records;
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            records = capabilityRuntimes.tree().sortedList(criteria).stream().map(DynamicTreeRecord::record).toList();
        } else {
            records = capabilityRuntimes.sort().sortedList(criteria).stream().map(DynamicSortRecord::record).toList();
        }
        applyReadPipeline(records);
        return records;
    }

    public void reorder(List<String> orderedIds) {
        capabilityRuntimes.require(EntityCapability.SORT);
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            capabilityRuntimes.tree().reorder(orderedIds);
            return;
        }
        capabilityRuntimes.sort().reorder(orderedIds);
    }

    public void moveBefore(String id, String beforeId) {
        capabilityRuntimes.require(EntityCapability.SORT);
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            capabilityRuntimes.tree().moveBefore(id, beforeId);
            return;
        }
        capabilityRuntimes.sort().moveBefore(id, beforeId);
    }

    public void moveAfter(String id, String afterId) {
        capabilityRuntimes.require(EntityCapability.SORT);
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            capabilityRuntimes.tree().moveAfter(id, afterId);
            return;
        }
        capabilityRuntimes.sort().moveAfter(id, afterId);
    }

    public void moveInTree(String id, String previousId, String nextId, String parentId) {
        capabilityRuntimes.tree().moveInTree(id, previousId, nextId, parentId);
    }

    public void moveInTree(Criteria scopeCriteria, String id, String previousId, String nextId, String parentId) {
        capabilityRuntimes.tree().moveInTree(scopeCriteria, id, previousId, nextId, parentId);
    }

    public List<DynamicRecord> children(String parentId) {
        return capabilityRuntimes.tree().children(parentId).stream()
                .map(DynamicTreeRecord::record)
                .peek(this::applyReadPipeline)
                .toList();
    }

    public List<DynamicRecord> children(Criteria scopeCriteria, String parentId) {
        return capabilityRuntimes.tree().children(scopeCriteria, parentId).stream()
                .map(DynamicTreeRecord::record)
                .peek(this::applyReadPipeline)
                .toList();
    }

    @Override
    public List<DynamicRecord> selectChildRows(Criteria criteria) {
        return dao.getEntity().supports(EntityCapability.SORT)
                ? sortedList(criteria) : ChildAbility.super.selectChildRows(criteria);
    }

    @Override
    public List<DynamicRecord> selectChildRows(Criteria criteria, PageRequest page) {
        return dao.getEntity().supports(EntityCapability.SORT)
                ? list(criteria, page, Sort.asc(PlatformAbilityFields.SORT_FIELD), Sort.asc("id"))
                : ChildAbility.super.selectChildRows(criteria, page);
    }

    @Override
    public List<DynamicRecord> selectDeletedChildRows(Criteria criteria) {
        List<DynamicRecord> records = ChildAbility.super.selectDeletedChildRows(criteria);
        populateReferenceReadFields(records);
        optionLoadPopulator.populate(dao.getEntity(), records);
        return records;
    }

    public List<String> ancestorIds(String id) {
        return capabilityRuntimes.tree().ancestorIds(id);
    }

    public List<String> ancestorIdsAndSelf(String id) {
        return capabilityRuntimes.tree().ancestorIdsAndSelf(id);
    }

    public List<String> descendantIds(String id) {
        return capabilityRuntimes.tree().descendantIds(id);
    }

    public void validateTreePlacement(DynamicRecord record) {
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            capabilityRuntimes.tree().validateTreePlacement(new DynamicTreeRecord(record));
        }
    }

    private Criteria sortCriteria(DynamicRecord record) {
        Criteria scope;
        if (dao.getEntity().supports(EntityCapability.TREE)) {
            scope = Criteria.of().eq(PlatformAbilityFields.TREE_PARENT_FIELD, record.parentId());
        } else {
            scope = Criteria.of();
        }
        for (String fieldName : dao.getEntity().sortPartitionFields()) {
            scope.eqNullable(fieldName, record.getValue(fieldName));
        }
        return scope;
    }

    void validateTreeMoveBusinessPartition(DynamicRecord moving, DynamicRecord targetParent) {
        validateBusinessSortPartition(moving, targetParent);
    }

    public SortPartition<DynamicRecord> sortPartition() {
        return new SortPartition<>() {
            @Override
            public Criteria criteriaFor(DynamicRecord record) {
                return sortCriteria(record);
            }

            @Override
            public void requireSamePartition(DynamicRecord left, DynamicRecord right) {
                if (dao.getEntity().supports(EntityCapability.TREE)
                        && !SortAbility.sameValue(left.parentId(), right.parentId())) {
                    throw PlatformErrors.badRequestText(TextReference.code(
                            "platform.rejection.dynamic-entity.tree-sort-can-only-move-records-within-the-same-parent",
                            "Tree sort can only move records within the same parent"));
                }
                validateBusinessSortPartition(left, right);
            }
        };
    }

    private void validateBusinessSortPartition(DynamicRecord left, DynamicRecord right) {
        for (String fieldName : dao.getEntity().sortPartitionFields()) {
            if (!SortAbility.sameValue(left.getValue(fieldName), right.getValue(fieldName))) {
                throw PlatformErrors.badRequestText(TextReference.code(
                        "platform.rejection.dynamic-entity.sort-can-only-move-records-within-the-same-partition",
                        "Sort can only move records within the same partition: {value1}"), Map.of("value1", String.valueOf(fieldName)));
            }
        }
    }

    public String title(String id) {
        return capabilityRuntimes.reference().title(id);
    }

    public String referenceTitle(DynamicRecord entity) {
        capabilityRuntimes.require(EntityCapability.REFERENCE);
        if (entity == null) {
            return null;
        }
        return referenceLabel(entity, null);
    }

    public Map<String, String> titles(Collection<String> ids) {
        return capabilityRuntimes.reference().titles(ids);
    }

    public Map<String, Map<String, Object>> projections(Collection<String> ids, Collection<String> fieldNames) {
        capabilityRuntimes.require(EntityCapability.REFERENCE);
        if (ids == null || ids.isEmpty() || fieldNames == null || fieldNames.isEmpty()) {
            return Map.of();
        }
        LinkedHashSet<String> normalizedIds = new LinkedHashSet<>(ids);
        LinkedHashSet<String> normalizedFields = new LinkedHashSet<>(fieldNames);
        List<DynamicRecord> records = list(
                Criteria.of().in(StandardEntitySchema.ID_FIELD, List.copyOf(normalizedIds)),
                new PageRequest(0, Integer.MAX_VALUE)
        );
        Map<String, Map<String, Object>> loaded = new LinkedHashMap<>();
        for (DynamicRecord record : records) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (String fieldName : normalizedFields) {
                values.put(fieldName, maskProtectedValue(fieldName, record.getValue(fieldName), FieldOutputContext.REFERENCE));
            }
            loaded.put(record.getId(), Collections.unmodifiableMap(new LinkedHashMap<>(values)));
        }
        Map<String, Map<String, Object>> ordered = new LinkedHashMap<>();
        for (String id : normalizedIds) {
            if (loaded.containsKey(id)) {
                ordered.put(id, loaded.get(id));
            }
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(ordered));
    }

    public PageResult<ReferenceOption> referenceOptions(Criteria criteria, PageRequest pageRequest) {
        return capabilityRuntimes.reference().referenceOptions(criteria, pageRequest);
    }

    PageResult<ReferenceOption> referenceOptions(ReferencePlan plan, Criteria criteria, PageRequest pageRequest) {
        requireReferenceTargetFields(plan);
        PageResult<DynamicRecord> page = pageQuery(criteria, pageRequest);
        List<ReferenceOption> options = page.getRecords().stream()
                .map(record -> new ReferenceOption(record.getId(), referenceLabel(record, plan.targetLabelField())))
                .toList();
        return PageResult.of(options, page.getTotal(), pageRequest);
    }

    public DynamicReferenceResolveResponse resolveReference(String sourceField,
                                                            DynamicReferenceResolveRequest request) {
        return resolveReference(sourceField, request, java.util.function.UnaryOperator.identity());
    }

    public DynamicReferenceResolveResponse resolveReference(String sourceField, DynamicReferenceResolveRequest request,
            java.util.function.UnaryOperator<Criteria> userLabelCriteria) {
        EntityReferenceDefinition reference = referenceDefinition(sourceField);
        ReferencePlan plan = reference.plan();
        DynamicReferenceResolver resolver;
        try {
            resolver = new DynamicReferenceResolver(this, plan, referenceService(plan.target()), reference.affects());
        } catch (ModuleDefinitionException dynamicTargetUnavailable) {
            var staticTarget = PlatformAbilityRuntime.referenceTargetResolver().resolve(plan.target());
            if (staticTarget.isEmpty()) {
                throw dynamicTargetUnavailable;
            }
            resolver = new DynamicReferenceResolver(this, plan, staticTarget.get(), reference.affects());
        }
        return resolver.resolve(request, userLabelCriteria);
    }

    @Override
    public List<ChildRelation<? extends EntityContract, DynamicRecord>> childRelations() {
        if (module == null) {
            return List.of();
        }
        List<ChildRelation<? extends EntityContract, DynamicRecord>> relations = new ArrayList<>();
        for (EntityRelationDefinition relation : module.relations()) {
            if (dao.getEntity().alias().equals(relation.parentEntityAlias())) {
                relations.add(toChildRelation(relation));
            }
        }
        return List.copyOf(relations);
    }

    @Override
    public boolean usesAutomaticChildRelations() {
        return false;
    }

    @Override
    public Map<ReferenceTarget, Set<String>> collectReferenceIdsByTarget(DynamicRecord record) {
        if (record == null || module == null) {
            return Map.of();
        }
        requireSameEntity(record);
        Map<ReferenceTarget, Set<String>> ids = new LinkedHashMap<>();
        for (ReferencePlan plan : referencePlans()) {
            Object value = record.getValue(plan.sourceField());
            List<String> values = plan.normalizeValues(value);
            if (!values.isEmpty()) {
                ids.computeIfAbsent(plan.target(), ignored -> new LinkedHashSet<>()).addAll(values);
            }
        }
        Map<ReferenceTarget, Set<String>> copy = new LinkedHashMap<>();
        ids.forEach((target, values) -> copy.put(target, Collections.unmodifiableSet(new LinkedHashSet<>(values))));
        return Collections.unmodifiableMap(copy);
    }

    private void populateReferenceTitles(DynamicRecord record) {
        populateDeclaredReferenceProjections(record == null ? List.of() : List.of(record));
    }

    private void applyReadPipeline(DynamicRecord record) {
        restoreProtectedFieldsFromStorage(record);
        populateReferenceReadFields(record == null ? List.of() : List.of(record));
        optionLoadPopulator.populate(dao.getEntity(), record == null ? List.of() : List.of(record));
    }

    private void applyReadPipeline(List<DynamicRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        records.forEach(this::restoreProtectedFieldsFromStorage);
        populateReferenceReadFields(records);
        optionLoadPopulator.populate(dao.getEntity(), records);
    }

    private void populateReferenceReadFields(List<DynamicRecord> records) {
        net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTextReadListener().onRecords(this, records);
        populateDeclaredReferenceProjections(records);
        populateReferencedBys(records);
    }

    /** Uses the same target-grouped executor as static records; storage is the only source-specific concern. */
    private void populateDeclaredReferenceProjections(List<DynamicRecord> records) {
        if (records == null || records.isEmpty() || module == null) return;
        List<ReferenceLoadPath> paths = referenceLoadDefinitions().stream()
                .map(definition -> definition.path(referenceDefinition(definition.sourceField()).target()))
                .toList();
        new ReferenceReadPipeline<DynamicRecord>(java.util.stream.Stream.concat(referencePlans().stream(),
                PlatformAuditReferences.availablePlans().stream()).toList(), paths,
                record -> {
                    Map<String, Object> values = new LinkedHashMap<>(record.getValues());
                    values.putAll(PlatformAuditReferences.values(record));
                    return values;
                },
                (record, output) -> output.forEach(record::putVirtualValue),
                this::referenceAbility,
                net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceReadObserver())
                .populate(records);
    }

    private void populateReferencedBys(List<DynamicRecord> records) {
        for (EntityReferencedByDefinition definition : referencedByDefinitions()) {
            DynamicEntityService source = relationServiceResolver.apply(definition.sourceEntityAlias());
            List<String> targetIds = records.stream().map(DynamicRecord::getId)
                    .filter(id -> id != null && !id.isBlank()).distinct().toList();
            Map<String, List<DynamicRecord>> rowsByTarget = new LinkedHashMap<>();
            if (!targetIds.isEmpty()) {
                for (DynamicRecord row : source.list(Criteria.of().in(definition.sourceField(), targetIds))) {
                    Object targetId = row.getValue(definition.sourceField());
                    if (targetId != null) rowsByTarget.computeIfAbsent(String.valueOf(targetId), ignored -> new ArrayList<>()).add(row);
                }
            }
            for (DynamicRecord record : records) {
                record.putVirtualValue(definition.outputField(), List.copyOf(
                        rowsByTarget.getOrDefault(record.getId(), List.of())));
            }
        }
    }

    private List<ReferencePlan> referencePlans() {
        if (module == null) {
            return List.of();
        }
        return module.references().stream()
                .filter(reference -> dao.getEntity().alias().equals(reference.sourceEntityAlias()))
                .map(EntityReferenceDefinition::plan)
                .toList();
    }

    /**
     * Adds read-side companions required to render the requested reference fields without a
     * client-side resolve round-trip.  The rule mirrors static list projection semantics.
     */
    List<String> expansionOutputFields(java.util.Collection<String> requestedFields) {
        LinkedHashSet<String> fields = new LinkedHashSet<>();
        if (requestedFields != null) {
            requestedFields.stream().filter(name -> name != null && !name.isBlank()).map(String::trim)
                    .forEach(fields::add);
        }
        java.util.stream.Stream.concat(referencePlans().stream(),
                PlatformAuditReferences.plans().stream()).forEach(plan -> {
            if (fields.contains(plan.sourceField())) {
                plan.projections().forEach(projection -> fields.add(projection.outputField()));
            }
        });
        referenceLoadDefinitions().forEach(load -> {
            if (fields.contains(load.sourceField())) {
                fields.add(load.outputField());
            }
        });
        return List.copyOf(fields);
    }

    private List<EntityReferenceLoadDefinition> referenceLoadDefinitions() {
        if (module == null) {
            return List.of();
        }
        return module.referenceLoads().stream()
                .filter(load -> dao.getEntity().alias().equals(load.sourceEntityAlias()))
                .toList();
    }

    private List<EntityReferencedByDefinition> referencedByDefinitions() {
        if (module == null) {
            return List.of();
        }
        return module.referencedBys().stream()
                .filter(definition -> dao.getEntity().alias().equals(definition.targetEntityAlias()))
                .toList();
    }

    ReferencePlan referencePlan(String sourceField) {
        return referenceDefinition(sourceField).plan();
    }

    private EntityReferenceDefinition referenceDefinition(String sourceField) {
        if (sourceField == null || sourceField.isBlank()) {
            throw new ModuleDefinitionException("reference sourceField must not be blank");
        }
        if (module == null) {
            throw new ModuleDefinitionException("unknown dynamic reference: "
                    + moduleAlias + "." + dao.getEntity().alias() + "." + sourceField);
        }
        return module.references().stream()
                .filter(reference -> dao.getEntity().alias().equals(reference.sourceEntityAlias()))
                .filter(reference -> sourceField.equals(reference.sourceField()))
                .findFirst()
                .orElseThrow(() -> new ModuleDefinitionException("unknown dynamic reference: "
                        + moduleAlias + "." + dao.getEntity().alias() + "." + sourceField));
    }

    void requireSameEntityAliasForReference(ReferencePlan plan) {
        if (plan == null) {
            throw new IllegalArgumentException("reference plan must not be null");
        }
        referencePlan(plan.sourceField());
    }

    DynamicEntityService referenceService(ReferenceTarget target) {
        return referenceServiceResolver.apply(target);
    }

    /** Supplies dynamic plans first and falls back to the platform's static/dynamic target registry. */
    net.ximatai.muyun.spring.ability.reference.ReferenceTargetResolver referenceTargetResolver() {
        return new net.ximatai.muyun.spring.ability.reference.ReferenceTargetResolver() {
            @Override
            public java.util.Optional<net.ximatai.muyun.spring.ability.reference.ReferenceAbility<?>> resolve(
                    ReferenceTarget target) {
                try {
                    return java.util.Optional.of(referenceAbility(target));
                } catch (RuntimeException ignored) {
                    return net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTargetResolver().resolve(target);
                }
            }

            @Override
            public java.util.Optional<ReferencePlan> referencePlan(ReferenceTarget sourceTarget, String sourceField) {
                try {
                    return java.util.Optional.of(referenceService(sourceTarget).referencePlan(sourceField));
                } catch (RuntimeException ignored) {
                    return net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTargetResolver()
                            .referencePlan(sourceTarget, sourceField);
                }
            }

            @Override
            public java.util.Optional<net.ximatai.muyun.spring.common.formula.FormulaValueType> formulaFieldType(
                    ReferenceTarget target, String fieldName) {
                try {
                    return referenceService(target).dao.getEntity().fields().stream()
                            .filter(field -> fieldName.equals(field.fieldName()))
                            .filter(field -> !field.protection().hasStorageProtection()
                                    && field.type() != net.ximatai.muyun.spring.dynamic.metadata.FieldType.JSON)
                            .map(field -> switch (field.type()) {
                                case STRING -> net.ximatai.muyun.spring.common.formula.FormulaValueType.STRING;
                                case TEXT, RICH_TEXT -> net.ximatai.muyun.spring.common.formula.FormulaValueType.TEXT;
                                case INTEGER -> net.ximatai.muyun.spring.common.formula.FormulaValueType.INTEGER;
                                case LONG -> net.ximatai.muyun.spring.common.formula.FormulaValueType.LONG;
                                case BOOLEAN -> net.ximatai.muyun.spring.common.formula.FormulaValueType.BOOLEAN;
                                case TIMESTAMP, ZONED_TIMESTAMP -> net.ximatai.muyun.spring.common.formula.FormulaValueType.TIMESTAMP;
                                case DATE -> net.ximatai.muyun.spring.common.formula.FormulaValueType.DATE;
                                case DECIMAL -> net.ximatai.muyun.spring.common.formula.FormulaValueType.DECIMAL;
                                case JSON -> net.ximatai.muyun.spring.common.formula.FormulaValueType.JSON;
                            }).findFirst();
                } catch (RuntimeException ignored) {
                    return net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTargetResolver()
                            .formulaFieldType(target, fieldName);
                }
            }
        };
    }

    private net.ximatai.muyun.spring.ability.reference.ReferenceAbility<?> referenceAbility(ReferenceTarget target) {
        java.util.Optional<net.ximatai.muyun.spring.ability.reference.ReferenceAbility<?>> registered =
                net.ximatai.muyun.spring.ability.PlatformAbilityRuntime.referenceTargetResolver().resolve(target);
        if (registered.isPresent()) {
            return registered.get();
        }
        try {
            return referenceService(target).referenceAbility();
        } catch (RuntimeException dynamicResolutionFailure) {
            throw dynamicResolutionFailure;
        }
    }

    private Object referenceProjectionValue(List<String> ids,
                                            Map<String, Map<String, Object>> loaded,
                                            ReferencePlan plan,
                                            String sourceField) {
        if (plan.cardinality() == ReferenceCardinality.MANY) {
            return ids.stream()
                    .map(id -> fieldValue(loaded, id, sourceField))
                    .filter(Objects::nonNull)
                    .toList();
        }
        return fieldValue(loaded, ids.getFirst(), sourceField);
    }

    private Object fieldValue(Map<String, Map<String, Object>> loaded, String id, String sourceField) {
        Map<String, Object> fields = loaded.get(id);
        return fields == null ? null : fields.get(sourceField);
    }

    DynamicRecord activeRaw(String id) {
        return getDao().query(activeCriteria(Criteria.of().eq(StandardEntitySchema.ID_FIELD, id)), new PageRequest(0, 1))
                .stream()
                .findFirst()
                .orElse(null);
    }

    private EntityActionDefinition actionDefinition(String actionCode) {
        if (actionCode == null || actionCode.isBlank()) {
            throw new IllegalArgumentException("dynamic action code must not be blank");
        }
        EntityDefinition entity = dao.getEntity();
        EntityActionDefinition configured = configuredAction(actionCode);
        if (configured != null) {
            return configured;
        }
        if (!EntityStandardActionCatalog.supportsStandardAction(entity, actionCode)) {
            throw new IllegalArgumentException("unknown dynamic action: " + moduleAlias + "." + entity.alias() + "." + actionCode);
        }
        return EntityStandardActionCatalog.from(entity).stream()
                .filter(action -> action.actionCode().equals(actionCode))
                .findFirst()
                .orElseThrow();
    }

    private String disabledActionMessage(EntityActionDefinition action) {
        return action.unavailableMessage() == null ? "action is disabled" : action.unavailableMessage();
    }

    private EntityActionDefinition configuredAction(String actionCode) {
        if (module == null) {
            return null;
        }
        return module.actions().stream()
                .filter(action -> dao.getEntity().alias().equals(action.entityAlias()))
                .filter(action -> action.actionCode().equals(actionCode))
                .findFirst()
                .orElse(null);
    }

    private Map<String, List<DynamicRecord>> existingChildrenForFormula(DynamicRecord record) {
        if (module == null || record == null || record.getId() == null || record.getId().isBlank()) {
            return Map.of();
        }
        Map<String, List<DynamicRecord>> values = new LinkedHashMap<>();
        for (EntityRelationDefinition relation : module.relations()) {
            if (!dao.getEntity().alias().equals(relation.parentEntityAlias())) {
                continue;
            }
            DynamicEntityService childService = relationServiceResolver.apply(relation.childEntityAlias());
            values.put(relation.code(), childService.selectChildRows(
                    Criteria.of().eq(relation.childForeignKeyField(), record.getId())
            ));
        }
        return values;
    }

    private int updateEnabled(String id, Boolean enabled, Integer expectedVersion) {
        DynamicRecord entity = selectActiveRaw(id);
        if (entity == null) {
            return 0;
        }
        entity.enabled(enabled);
        if (expectedVersion != null) {
            entity.setVersion(expectedVersion);
        }
        return update(entity);
    }

    private ChildRelation<DynamicRecord, DynamicRecord> toChildRelation(EntityRelationDefinition relation) {
        ChildPlan plan = relation.plan(module == null ? null : module.moduleAlias(),
                module == null ? List.of() : module.references());
        DynamicEntityService childService = relationServiceResolver.apply(plan.childEntityAlias());
        ChildRelation<DynamicRecord, DynamicRecord> childRelation = new ChildRelation<>(
                plan.relationCode(), childService,
                (child, parentId) -> child.bindAggregateParent(plan.childForeignKeyField(), parentId),
                plan.childForeignKeyField(),
                parent -> parent.getChildren(plan.relationCode()),
                child -> {
                    Object value = child.getValue(plan.childForeignKeyField());
                    return value == null ? null : String.valueOf(value);
                }
        );
        if (plan.autoPopulate()) {
            childRelation.autoPopulate((parent, children) -> parent.setChildren(plan.relationCode(), children));
        }
        if (plan.cascadeOnParentUnavailable()) {
            childRelation.cascadeOnParentUnavailable();
        }
        return childRelation;
    }


    private void validateChildPayload(DynamicRecord record) {
        requireSameEntity(record);
        if (module == null || record.getChildren().isEmpty()) {
            return;
        }
        Map<String, EntityRelationDefinition> relations = new LinkedHashMap<>();
        for (EntityRelationDefinition relation : module.relations()) {
            if (dao.getEntity().alias().equals(relation.parentEntityAlias())) {
                relations.put(relation.code(), relation);
            }
        }
        for (Map.Entry<String, List<DynamicRecord>> entry : record.getChildren().entrySet()) {
            EntityRelationDefinition relation = relations.get(entry.getKey());
            if (relation == null) {
                throw new IllegalArgumentException("unknown dynamic child relation: " + entry.getKey());
            }
            List<DynamicRecord> children = entry.getValue();
            if (children == null) {
                continue;
            }
            for (DynamicRecord child : children) {
                if (!relation.childEntityAlias().equals(child.getEntity().alias())) {
                    throw new IllegalArgumentException("dynamic child entity mismatch: " + child.getEntity().alias());
                }
            }
        }
    }

    private void validateFieldValues(DynamicRecord record) {
        requireSameEntity(record);
        for (FieldDefinition field : dao.getEntity().fields()) {
            if (record.getValues().containsKey(field.code())) {
                fieldValueValidator.validate(moduleAlias, dao.getEntity(), field, record.getValue(field.code()));
            }
        }
    }

    private void validateReferenceValues(DynamicRecord record) {
        validateReferenceValues(record, null, true);
    }

    private void validateReferenceValues(DynamicRecord record, boolean explicitFieldsOnly) {
        validateReferenceValues(record, null, explicitFieldsOnly);
    }

    private void validateReferenceValues(DynamicRecord record,
                                         DynamicRecord existing) {
        validateReferenceValues(record, existing, true);
    }

    /** Applies the same plan emitted by static {@code @DiscriminatedValue} declarations. */
    private void normalizeDiscriminatedValues(DynamicRecord record, DynamicRecord existing) {
        for (DiscriminatedValuePlan plan : discriminatedValuePlans()) {
            Object discriminator = isDiscriminatedValueExplicit(record, plan.discriminatorField()) || existing == null
                    ? discriminatedValue(record, plan.discriminatorField())
                    : discriminatedValue(existing, plan.discriminatorField());
            DiscriminatedValueCasePlan branch = plan.caseFor(discriminator);
            if (branch == null) {
                throw new IllegalArgumentException("dynamic discriminator value has no declared branch: " + plan.valueField());
            }
            if (branch.source() == DiscriminatedValueSource.FIXED) {
                record.setValue(plan.valueField(), branch.fixedValue());
            } else if (branch.source() == DiscriminatedValueSource.FIELD) {
                Object source = isDiscriminatedValueExplicit(record, branch.sourceField()) || existing == null
                        ? discriminatedValue(record, branch.sourceField())
                        : discriminatedValue(existing, branch.sourceField());
                if (source == null || String.valueOf(source).isBlank()) {
                    throw new IllegalArgumentException("dynamic discriminator source field is required: " + branch.sourceField());
                }
                record.setValue(plan.valueField(), source);
            } else {
                validateDiscriminatedReference(record, existing, plan.valueField(), branch.reference());
            }
        }
    }

    private Object discriminatedValue(DynamicRecord record, String fieldName) {
        if (StandardEntitySchema.TENANT_ID_FIELD.equals(fieldName)) {
            return record.getTenantId();
        }
        return record.getValue(fieldName);
    }

    private boolean isDiscriminatedValueExplicit(DynamicRecord record, String fieldName) {
        return StandardEntitySchema.TENANT_ID_FIELD.equals(fieldName)
                ? record.getTenantId() != null
                : record.isExplicitlySet(fieldName);
    }

    private List<DiscriminatedValuePlan> discriminatedValuePlans() {
        if (module == null) return List.of();
        return module.discriminatedValues().stream()
                .filter(value -> dao.getEntity().alias().equals(value.sourceEntityAlias()))
                .map(net.ximatai.muyun.spring.dynamic.metadata.EntityDiscriminatedValueDefinition::plan)
                .toList();
    }

    private void validateDiscriminatedReference(DynamicRecord record, DynamicRecord existing, String valueField, ReferencePlan plan) {
        Object value = isDiscriminatedValueExplicit(record, valueField) || existing == null
                ? discriminatedValue(record, valueField) : discriminatedValue(existing, valueField);
        List<String> ids = plan.normalizeValues(value);
        if (ids.isEmpty()) throw new IllegalArgumentException("dynamic discriminator reference value is required: " + valueField);
        net.ximatai.muyun.spring.ability.reference.ReferenceWriteValidator.validate(plan, ids, List.of(),
                record.getTenantId(), field -> isDiscriminatedValueExplicit(record, field) || existing == null
                        ? discriminatedValue(record, field) : discriminatedValue(existing, field),
                null, referenceAbility(plan.target()));
    }

    private void validateReferenceValues(DynamicRecord record,
                                         DynamicRecord existing,
                                         boolean explicitFieldsOnly) {
        requireSameEntity(record);
        if (module == null) {
            return;
        }
        Map<String, FieldDefinition> fields = dao.getEntity().fields().stream()
                .collect(java.util.stream.Collectors.toMap(FieldDefinition::fieldName, Function.identity()));
        for (ReferencePlan plan : referencePlans()) {
            if (explicitFieldsOnly && !plan.integrity().requireEnabled() && !record.isExplicitlySet(plan.sourceField())
                    && plan.candidateDependencies().stream().noneMatch(d -> record.isExplicitlySet(d.sourceField()))) {
                continue;
            }
            FieldDefinition field = fields.get(plan.sourceField());
            List<String> ids = plan.normalizeValues(record.isExplicitlySet(plan.sourceField()) || existing == null
                    ? record.getValue(plan.sourceField()) : existing.getValue(plan.sourceField()));
            if (field != null && field.isRequired() && ids.isEmpty()) {
                throw new IllegalArgumentException("required dynamic reference field must not be blank: " + plan.sourceField());
            }
            List<String> persistedIds = existing == null
                    ? List.of()
                    : plan.normalizeValues(existing.getValue(plan.sourceField()));
            net.ximatai.muyun.spring.ability.reference.ReferenceWriteValidator.validate(plan, ids, persistedIds,
                    record.getTenantId(), fieldName -> isDiscriminatedValueExplicit(record, fieldName) || existing == null
                            ? discriminatedValue(record, fieldName) : discriminatedValue(existing, fieldName),
                    existing == null ? null : fieldName -> discriminatedValue(existing, fieldName),
                    referenceAbility(plan.target()));
        }
    }

    private void rejectWriteProtectedFields(DynamicRecord record) {
        requireSameEntity(record);
        for (FieldDefinition field : dao.getEntity().fields()) {
            if (field.behavior().writeProtected() && record.isExplicitlySet(field.code())) {
                throw new IllegalArgumentException("dynamic field is write protected: " + field.code());
            }
        }
    }

    private void requireSameEntity(DynamicRecord record) {
        if (!dao.getEntity().alias().equals(record.getEntity().alias())) {
            throw new IllegalArgumentException("dynamic record entity mismatch: " + record.getEntity().alias());
        }
    }

    String referenceLabel(DynamicRecord record, String field) {
        Object value = field == null ? record.title() : referenceFieldValue(record, field);
        Object rendered = maskProtectedValue(field == null ? PlatformAbilityFields.TITLE_FIELD : field,
                value, FieldOutputContext.REFERENCE);
        return rendered == null ? null : String.valueOf(rendered);
    }

    private Object referenceFieldValue(DynamicRecord record, String fieldName) {
        return StandardEntitySchema.ID_FIELD.equals(fieldName) ? record.getId() : record.getValue(fieldName);
    }

    private void requireReferenceTargetFields(ReferencePlan plan) {
        if (plan == null) throw new PlatformException("reference plan must not be null");
        requireDynamicReferenceField(plan.targetKeyField(), plan, "target key");
        if (plan.targetLabelField() != null) {
            requireDynamicReferenceField(plan.targetLabelField(), plan, "target label");
        }
    }

    private void requireDynamicReferenceField(String fieldName, ReferencePlan plan, String purpose) {
        if (StandardEntitySchema.ID_FIELD.equals(fieldName)) return;
        boolean known = dao.getEntity().fields().stream().anyMatch(field -> fieldName.equals(field.fieldName()));
        if (!known) {
            throw new PlatformException("reference " + purpose + " field is unavailable: "
                    + plan.target().qualifiedName() + "." + fieldName);
        }
    }

    private static String requireModuleAlias(String value) {
        Objects.requireNonNull(value, "moduleAlias must not be null");
        if (!value.contains(".")) {
            throw new IllegalArgumentException("dynamic moduleAlias must be a platform module alias: " + value);
        }
        return value;
    }

    private String resolveCacheNamespace(String cacheNamespacePrefix) {
        String suffix = moduleAlias + "." + dao.getEntity().alias();
        if (cacheNamespacePrefix != null && !cacheNamespacePrefix.isBlank()) {
            return cacheNamespacePrefix + "::" + suffix;
        }
        return suffix + "::" + System.identityHashCode(dao);
    }
}
