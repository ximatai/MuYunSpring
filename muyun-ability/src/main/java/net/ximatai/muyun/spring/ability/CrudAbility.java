package net.ximatai.muyun.spring.ability;

import net.ximatai.muyun.database.core.orm.Criteria;
import net.ximatai.muyun.database.core.orm.PageRequest;
import net.ximatai.muyun.database.core.orm.PageResult;
import net.ximatai.muyun.database.core.orm.Sort;
import net.ximatai.muyun.spring.common.model.EntityLifecycle;
import net.ximatai.muyun.spring.common.model.contract.EntityContract;
import net.ximatai.muyun.spring.common.model.capability.EnabledCapable;
import net.ximatai.muyun.spring.common.model.capability.DataScopeCapable;
import net.ximatai.muyun.spring.common.model.capability.SortCapable;
import net.ximatai.muyun.spring.common.model.capability.TreeCapable;
import net.ximatai.muyun.spring.common.platform.DataScopeCriteriaResult;
import net.ximatai.muyun.spring.common.platform.PlatformAction;
import net.ximatai.muyun.spring.common.schema.StandardEntitySchema;
import net.ximatai.muyun.spring.common.tenant.TenantContext;
import net.ximatai.muyun.spring.ability.security.FieldProtectionAbility;
import net.ximatai.muyun.spring.ability.deletion.DeletionContext;
import net.ximatai.muyun.spring.ability.deletion.DeletionMode;
import net.ximatai.muyun.spring.ability.deletion.DeletionNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public interface CrudAbility<T extends EntityContract> {
    default boolean organizationBound() {
        return this instanceof OrganizationBoundAbility<?>;
    }

    /** Internal scope binding must identify the same service through both its proxy and lifecycle callbacks. */
    default MutationServiceIdentity mutationServiceIdentity() {
        return new MutationServiceIdentity(this);
    }

    BaseDao<T, String> getDao();

    String getModuleAlias();

    default Class<?> modelClass() {
        return null;
    }

    @PlatformOperation(PlatformAction.CREATE)
    default String insert(T entity) {
        return PlatformAbilityDispatcher.inMutationTransaction(() -> insertInTransaction(entity));
    }

    private String insertInTransaction(T entity) {
        PlatformAbilityDispatcher.requireMutationContext(this, entity);
        ApprovalMutationSupport.retain(this, entity, null);
        FieldWriteSupport.normalize(this, entity);
        normalizeBeforeMutation(entity);
        beforePrepareInsert(entity);
        EntityLifecycle.prepareInsert(entity, Instant.now());
        String organization = organizationBound()
                ? DataScopeOwnershipDefaults.prepareOrganization(this, (DataScopeCapable) entity) : null;
        prepareAbilityDefaults(entity);
        PlatformAbilityDispatcher.lockMutationParents(this, null, entity);
        beforeInsert(entity);
        PlatformManagedMutationGuard.beforeInsert(this, entity);
        prepareSortDefault(entity);
        validateTreePlacementIfNeeded(entity);
        PlatformAbilityDispatcher.beforeInsertSave(this, entity);
        String id;
        try {
            try (FieldProtectionAbility.FieldProtectionMutation ignored = PlatformAbilityDispatcher.beforePersist(this, entity)) {
                if (organizationBound()) DataScopeOwnershipDefaults.requireUnchanged(entity, organization);
                id = TenantUniqueConstraintSupport.persist(this, entity, () -> getDao().insert(entity));
            }
            PlatformAbilityDispatcher.afterInsert(this, id, entity);
            afterInsert(id, entity);
            afterChanged(entity);
            CacheInvalidationSupport.clearAfterChanged(this, entity);
            PlatformAbilityDispatcher.persisted(this, entity);
            return id;
        } catch (RuntimeException failure) {
            PlatformAbilityDispatcher.persistFailed(this, entity, failure);
            throw failure;
        }
    }

    default List<String> insertBatch(Collection<T> entities) {
        if (entities == null || entities.isEmpty()) {
            return List.of();
        }
        return PlatformAbilityDispatcher.inMutationTransaction(() -> {
            List<String> ids = new ArrayList<>();
            for (T entity : entities) {
                ids.add(insert(entity));
            }
            return ids;
        });
    }

    @PlatformOperation(PlatformAction.VIEW)
    default T select(String id) {
        if (this instanceof CacheAbility<?> cacheAbility) {
            @SuppressWarnings("unchecked")
            T cached = (T) cacheAbility.selectWithCache(id);
            return cached;
        }
        T entity = selectActiveRaw(id);
        if (entity == null) {
            return null;
        }
        PlatformAbilityDispatcher.afterSelect(this, entity);
        afterSelect(entity);
        return entity;
    }

    @PlatformOperation(PlatformAction.UPDATE)
    default int update(T entity) {
        return updateWithExisting(entity, null);
    }

    /**
     * Updates through a caller-provided active snapshot when an enclosing ability has already
     * loaded one. This keeps soft-delete restoration and write-time validation on the same record
     * state without creating a second persistence read. This is infrastructure coordination for
     * ability implementations, not an application-facing alternative to {@link #update(EntityContract)}.
     */
    default int updateWithExisting(T entity, T existingSnapshot) {
        return PlatformAbilityDispatcher.inMutationTransaction(() -> updateInTransaction(entity, existingSnapshot));
    }

    private int updateInTransaction(T entity, T existingSnapshot) {
        DataScopeCriteriaResult mutationScope = MutationScopeSupport.resolve(this, PlatformAction.UPDATE, entity == null ? null : entity.getId());
        return MutationScopeSupport.withTenantScope(mutationScope, () -> {
            T existing = existingSnapshot == null ? selectExistingForScopedMutation(entity) : existingSnapshot;
            if (existing == null && (TenantContext.currentTenantId().isPresent() || this instanceof SoftDeleteAbility<?>)) {
                return 0;
            }
            if (existing != null && !allowsTenantOwnershipChange(existing, entity)) {
                entity.setTenantId(existing.getTenantId());
            }
            PlatformAbilityDispatcher.requireMutationContext(this, existing == null ? entity : existing);
            if (this instanceof SoftDeleteAbility<?>) {
                entity.setDeleted(Boolean.FALSE);
                entity.setDeletedAt(null);
                entity.setDeletedBy(null);
            }
            String organization = organizationBound() && existing instanceof DataScopeCapable scoped
                    ? scoped.getAuthOrganizationId() : null;
            ApprovalMutationSupport.retain(this, entity, existing);
            ApprovalMutationSupport.requireEditable(this, entity, existing);
            FieldWriteSupport.normalize(this, entity);
            normalizeBeforeMutation(entity);
            PlatformAbilityDispatcher.lockMutationParents(this, existing, entity);
            Integer expectedVersion = expectedVersionForUpdate(entity, existing);
            EntityLifecycle.prepareUpdate(entity, Instant.now(), EntityLifecycle.nextVersion(expectedVersion));
            T platformManagedExisting = existing == null && this instanceof PlatformManagedProtectionAbility<?>
                    ? selectActiveRaw(entity.getId())
                    : existing;
            PlatformManagedMutationGuard.UpdateDecision<T> platformManagedDecision =
                    PlatformManagedMutationGuard.beforeUpdate(this, entity, platformManagedExisting);
            if (platformManagedDecision.lightweight()) {
                PlatformAbilityDispatcher.beforeUpdateSave(this, existing, platformManagedDecision.record());
                return updatePreparedRecord(platformManagedDecision.record(), existing, expectedVersion, false, organization);
            }
            beforeUpdate(entity, existing);
            validateTreePlacementIfNeeded(entity);
            PlatformAbilityDispatcher.beforeUpdateSave(this, existing, entity);
            return updatePreparedRecord(entity, existing, expectedVersion, true, organization);
        });
    }

    default int delete(String id) {
        return delete(id, null);
    }

    default int delete(T entity) {
        if (entity == null || entity.getId() == null || entity.getId().isBlank()) {
            return 0;
        }
        return delete(entity.getId(), entity.getVersion());
    }

    /**
     * Tenant ownership is immutable by default. A service may opt in only for an explicit,
     * validated business transition and should normally restrict it to the system context.
     */
    default boolean allowsTenantOwnershipChange(T existing, T incoming) {
        return false;
    }

    @PlatformOperation(PlatformAction.DELETE)
    default int delete(String id, Integer expectedVersion) {
        if (id == null || id.isBlank()) {
            return 0;
        }
        return delete(id, expectedVersion, PlatformAbilityDispatcher.rootDeletionContext(getModuleAlias(), id));
    }

    /**
     * Deletes one resource while preserving an explicit deletion-chain context.
     * Parent services use this overload for cascades; ordinary callers keep the
     * original API and receive a direct root context automatically.
     */
    default int delete(String id, Integer expectedVersion, DeletionContext deletionContext) {
        if (id == null || id.isBlank()) {
            return 0;
        }
        DataScopeCriteriaResult mutationScope = MutationScopeSupport.resolve(this, PlatformAction.DELETE, id);
        return PlatformAbilityDispatcher.inMutationTransaction(() -> {
            DeletionContext context = PlatformAbilityDispatcher.resolveDeletionContext(
                    getModuleAlias(), id, deletionContext);
            return MutationScopeSupport.withTenantScope(mutationScope, () -> {
            T entity = selectActiveRaw(id);
            PlatformAbilityDispatcher.requireMutationContext(this, entity);
            PlatformAbilityDispatcher.lockMutationParents(this, entity, null);
            PlatformAbilityDispatcher.validateRecordDeletion(this, entity);
            beforeDelete(id, context);
            if (entity == null) {
                return 0;
            }
            PlatformManagedMutationGuard.beforeDelete(this, entity);
            Integer effectiveExpectedVersion = expectedVersion == null ? entity.getVersion() : expectedVersion;
            if (expectedVersion != null && !expectedVersion.equals(entity.getVersion())) {
                throw new OptimisticLockException("record version conflict: " + id);
            }
            DeletionNode node = PlatformAbilityDispatcher.deletionStarted(this, entity, context, DeletionMode.HARD);
            try {
                PlatformAbilityDispatcher.beforeTargetUnavailable(this, entity, context, node, DeletionMode.HARD);
                int deleted = getDao().deleteByIdAndVersion(id, effectiveExpectedVersion);
                if (deleted <= 0) {
                    throw new OptimisticLockException("record version conflict: " + id);
                }
                PlatformAbilityDispatcher.afterDelete(this, id, entity, deleted, context, node);
                afterDelete(id, entity, deleted);
                afterChanged(entity);
                CacheInvalidationSupport.clearAfterChanged(this, entity);
                PlatformAbilityDispatcher.deletionSucceeded(this, entity, context, node, DeletionMode.HARD);
                return deleted;
            } catch (RuntimeException exception) {
                PlatformAbilityDispatcher.deletionFailed(this, entity, context, node, DeletionMode.HARD, exception);
                throw exception;
            }
            });
        });
    }

    default int deleteBatch(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        DataScopeCriteriaResult mutationScope = MutationScopeSupport.resolve(this, PlatformAction.DELETE, ids);
        return PlatformAbilityDispatcher.inMutationTransaction(() ->
                MutationScopeSupport.withTenantScope(mutationScope, () -> {
                    int count = 0;
                    for (String id : ids) {
                        count += delete(id);
                    }
                    return count;
                }));
    }

    default int deleteBatch(Collection<String> ids, DeletionContext deletionContext) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        return PlatformAbilityDispatcher.inMutationTransaction(() -> {
            int count = 0;
            for (String id : ids) {
                count += delete(id, null, deletionContext);
            }
            return count;
        });
    }

    @PlatformOperation(PlatformAction.QUERY)
    default PageResult<T> pageQuery(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        PageResult<T> result = getDao().pageQuery(activeCriteria(criteria), pageRequest, sorts);
        populateDeclaredReferenceLoads(result.getRecords());
        return result;
    }

    default List<T> list(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        List<T> records = listRaw(criteria, pageRequest, sorts);
        populateDeclaredReferenceLoads(records);
        return records;
    }

    /** Tenant/active-scoped storage facts, without references, children or business read hooks. */
    default List<T> listRaw(Criteria criteria, PageRequest pageRequest, Sort... sorts) {
        return getDao().query(activeCriteria(criteria), pageRequest, sorts);
    }

    default List<T> list(Criteria criteria, Sort... sorts) {
        List<T> records = getDao().list(activeCriteria(criteria), sorts);
        populateDeclaredReferenceLoads(records);
        return records;
    }

    /**
     * Internal post-read step shared by standard list reads and ability decorators.
     * Ordinary services do not call this directly; standard query methods invoke it automatically.
     */
    default void populateDeclaredReferenceLoads(Collection<T> records) {
        PlatformAbilityDispatcher.populateReferenceLoads(this, records == null ? List.of() : records);
    }

    default long count(Criteria criteria) {
        return getDao().count(activeCriteria(criteria));
    }

    /** Normalizes the business draft once for every standard insert and update. */
    default void normalizeBeforeMutation(T entity) {
    }

    default void beforeInsert(T entity) {
    }

    /**
     * Runs before the platform fills insert lifecycle fields. Use only for checks or normalization
     * that must happen before an empty id would be auto-generated.
     */
    default void beforePrepareInsert(T entity) {
    }

    default void beforeUpdate(T entity) {
    }

    /**
     * Write hook with the persisted record selected for this mutation. The single-argument hook
     * remains the compatibility extension point for ordinary static services.
     */
    default void beforeUpdate(T entity, T existing) {
        beforeUpdate(entity);
    }

    default void beforeDelete(String id) {
    }

    /** Receives explicit cascade metadata while retaining the legacy hook for ordinary services. */
    default void beforeDelete(String id, DeletionContext deletionContext) {
        beforeDelete(id);
    }

    default void afterPlatformInsert(String id, T entity) {
    }

    default void afterPlatformUpdate(T entity, int updated) {
    }

    default void afterPlatformDelete(String id, T entity, int deleted) {
    }

    default void afterPlatformSelect(T entity) {
    }

    default void afterInsert(String id, T entity) {
    }

    default void afterUpdate(T entity, int updated) {
    }

    default void afterDelete(String id, T entity, int deleted) {
    }

    default void afterChanged(T entity) {
    }

    default void afterSelect(T entity) {
    }

    default Integer nextVersionForUpdate(T entity) {
        return EntityLifecycle.nextVersion(entity.getVersion());
    }

    default Integer expectedVersionForUpdate(T entity) {
        if (entity.getVersion() != null) {
            return entity.getVersion();
        }
        T current = selectActiveRaw(entity.getId());
        if (current == null) {
            throw new IllegalArgumentException("record not found: " + entity.getId());
        }
        return current.getVersion();
    }

    /**
     * Computes the update version from the already scoped mutation snapshot when available.
     * Services with write-time rules can consume the same snapshot through the two-argument
     * {@link #beforeUpdate(EntityContract, EntityContract)} hook.
     */
    default Integer expectedVersionForUpdate(T entity, T existing) {
        if (entity.getVersion() != null) {
            return entity.getVersion();
        }
        if (existing != null) {
            return existing.getVersion();
        }
        return expectedVersionForUpdate(entity);
    }

    default boolean shouldPrepareTreeDefault(T entity) {
        return true;
    }

    default boolean shouldPrepareEnabledDefault(T entity) {
        return this instanceof EnableAbility<?>;
    }

    default Criteria activeCriteria(Criteria criteria) {
        return tenantCriteria(criteria);
    }

    /** Ownership scope shared by active reads, retained records and recovery sources. */
    default Criteria tenantCriteria(Criteria criteria) {
        Criteria scoped = Criteria.of();
        if (criteria != null && !criteria.isEmpty()) {
            scoped.andGroup(criteria.getRoot());
        }
        if (!(this instanceof GlobalScopedAbility<?>) && !TenantContext.tenantFilterBypassed()) {
            TenantContext.currentTenantId()
                    .ifPresent(tenantId -> scoped.eq(StandardEntitySchema.TENANT_ID_FIELD, tenantId));
        }
        return scoped;
    }

    default T selectActiveRaw(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        return getDao().query(activeCriteria(Criteria.of().eq(StandardEntitySchema.ID_FIELD, id)), new PageRequest(0, 1))
                .stream()
                .findFirst()
                .orElse(null);
    }

    default T selectExistingForScopedMutation(T entity) {
        if (entity == null || entity.getId() == null || entity.getId().isBlank()) {
            return null;
        }
        return entity instanceof net.ximatai.muyun.spring.common.model.capability.ApprovalCapable
                || TenantContext.currentTenantId().isPresent() || TenantContext.isSystem() || this instanceof SoftDeleteAbility<?>
                || (this instanceof net.ximatai.muyun.spring.ability.child.ChildAbility<?> child && child.mutationParentKey() != null)
                ? selectActiveRaw(entity.getId())
                : null;
    }

    private int updatePreparedRecord(T entity, T existing, Integer expectedVersion,
                                     boolean dispatchPlatformAfterUpdate, String organization) {
        int updated;
        try {
            try (FieldProtectionAbility.FieldProtectionMutation ignored = PlatformAbilityDispatcher.beforePersist(this, entity)) {
                if (organizationBound()) DataScopeOwnershipDefaults.requireUnchanged(entity, organization);
                updated = TenantUniqueConstraintSupport.persist(this, entity,
                        () -> getDao().updateByIdAndVersion(entity, expectedVersion));
            }
            if (updated <= 0) {
                throw new OptimisticLockException("record version conflict: " + entity.getId());
            }
            if (dispatchPlatformAfterUpdate) {
                PlatformAbilityDispatcher.afterUpdate(this, existing, entity, updated);
                afterUpdate(entity, updated);
            }
            afterChanged(entity);
            CacheInvalidationSupport.clearAfterChanged(this, entity);
            PlatformAbilityDispatcher.persisted(this, entity);
            return updated;
        } catch (RuntimeException failure) {
            PlatformAbilityDispatcher.persistFailed(this, entity, failure);
            throw failure;
        }
    }

    private void prepareAbilityDefaults(T entity) {
        if (entity instanceof TreeCapable tree
                && this instanceof TreeAbility<?>
                && shouldPrepareTreeDefault(entity)
                && (tree.getParentId() == null || tree.getParentId().isBlank())) {
            tree.setParentId(TreeAbility.ROOT_ID);
        }
        if (entity instanceof EnabledCapable enabled
                && shouldPrepareEnabledDefault(entity)
                && enabled.getEnabled() == null) {
            enabled.setEnabled(Boolean.TRUE);
        }
        if (entity instanceof DataScopeCapable dataScopeCapable) {
            DataScopeOwnershipDefaults.prepareInsert(getModuleAlias(), dataScopeCapable);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void prepareSortDefault(T entity) {
        if (entity instanceof SortCapable && this instanceof SortAbility sortAbility) {
            sortAbility.prepareSortOrderForInsert((SortCapable) entity);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void validateTreePlacementIfNeeded(T entity) {
        if (entity instanceof TreeCapable && this instanceof TreeAbility treeAbility) {
            treeAbility.validateTreePlacement((TreeCapable) entity);
        }
    }

}
